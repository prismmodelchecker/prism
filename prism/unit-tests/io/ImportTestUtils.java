package io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import io.github.pmctools.umbj.UMBException;
import io.github.pmctools.umbj.UMBIndex;
import io.github.pmctools.umbj.UMBType;
import io.github.pmctools.umbj.UMBWriter;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import param.BigRational;
import parser.ast.PropertiesFile;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.PrismLog;
import prism.PrismSettings;

/**
 * Utilities for testing the import of (small) models, in text and UMB formats, with each engine.
 */
public class ImportTestUtils
{
	/** The engines (as used for {@link #createPrism(String)}) */
	public static final List<String> ENGINES = Arrays.asList("explicit", "exact", "mtbdd", "sparse", "hybrid");
	/** The engines, but just one of the symbolic ones, since they import models in the same way */
	public static final List<String> ENGINES_IMPORT = Arrays.asList("explicit", "exact", "mtbdd");

	/**
	 * Create a Prism object for an engine. If it needs native code that is not available, the test is skipped.
	 */
	public static Prism createPrism(String engine) throws PrismException
	{
		return createPrism(engine, new PrismDevNullLog());
	}

	/**
	 * Create a Prism object for an engine, using the specified log.
	 */
	public static Prism createPrism(String engine, PrismLog log) throws PrismException
	{
		boolean symbolic = !(engine.equals("explicit") || engine.equals("exact"));
		if (symbolic) {
			try {
				System.loadLibrary("prism");
			} catch (UnsatisfiedLinkError e) {
				assumeFalse(true, e.getMessage());
			}
		}
		Prism prism = new Prism(log);
		if (engine.equals("exact")) {
			prism.getSettings().set(PrismSettings.PRISM_EXACT_ENABLED, true);
		} else {
			prism.setEngine(engine.equals("explicit") ? Prism.EXPLICIT : engine.equals("mtbdd") ? Prism.MTBDD : engine.equals("sparse") ? Prism.SPARSE : Prism.HYBRID);
		}
		return prism;
	}

	/**
	 * Write a transitions (.tra) file, and optionally (if non-null) a transition rewards (.trew) one, and return an importer for them.
	 */
	public static ExplicitModelImporter importerForText(File dir, String tra, String trew) throws PrismException
	{
		try {
			File traFile = new File(dir, "model.tra");
			Files.writeString(traFile.toPath(), tra);
			PrismExplicitImporter importer = new PrismExplicitImporter(traFile);
			if (trew != null) {
				File trewFile = new File(dir, "model.trew");
				Files.writeString(trewFile.toPath(), trew);
				importer.addTransitionRewardsFile(trewFile);
			}
			return importer;
		} catch (IOException e) {
			throw new PrismException(e.getMessage());
		}
	}

	/**
	 * Contents of a UMB file, with state 0 as the initial state. Fields not needed can be null.
	 */
	public static class UMBModel
	{
		UMBIndex.Time time = UMBIndex.Time.DISCRETE;
		boolean nondet = false;
		boolean interval = false;
		int numStates;
		long[] stateChoices;
		long[] choiceBranches;
		long[] targets;
		double[] probs;
		double[] exitRates;
		double[] rewards;
		double[] succRewards;

		/** A Markov chain */
		UMBModel(int numStates, long[] choiceBranches, long[] targets, double[] probs)
		{
			this.numStates = numStates;
			this.choiceBranches = choiceBranches;
			this.targets = targets;
			this.probs = probs;
		}

		/** An MDP */
		UMBModel(int numStates, long[] stateChoices, long[] choiceBranches, long[] targets, double[] probs)
		{
			this(numStates, choiceBranches, targets, probs);
			this.nondet = true;
			this.stateChoices = stateChoices;
		}

		/** Make this a CTMC */
		UMBModel exitRates(double... exitRates)
		{
			this.time = UMBIndex.Time.STOCHASTIC;
			this.exitRates = exitRates;
			return this;
		}

		/** Probabilities are intervals (each one is 2 values) */
		UMBModel intervals()
		{
			this.interval = true;
			return this;
		}

		/** Add rewards for branches (Markov chains) or choices (MDPs) */
		UMBModel rewards(double... rewards)
		{
			this.rewards = rewards;
			return this;
		}

		/** Add rewards for branches of an MDP, i.e., state-action-state ones (as well as any for choices) */
		UMBModel succRewards(double... succRewards)
		{
			this.succRewards = succRewards;
			return this;
		}

		/** Write to a file and return it. */
		File write(File dir) throws PrismException
		{
			try {
				UMBWriter writer = new UMBWriter();
				UMBIndex index = writer.getUmbIndex();
				index.setTime(time);
				index.setNumPlayers(nondet ? 1 : 0);
				index.setNumStates(numStates);
				index.setNumInitialStates(1);
				index.setNumChoices(choiceBranches.length - 1);
				index.setNumBranches(targets.length);
				index.setNumObservations(0);
				index.setNumChoiceActions(0);
				index.setNumBranchActions(0);
				index.setBranchProbabilityType(UMBType.contNum(false, interval));
				BitSet init = new BitSet();
				init.set(0);
				writer.addInitialStates(init);
				if (stateChoices != null) {
					writer.addStateChoiceOffsets(Arrays.stream(stateChoices).iterator());
				}
				if (exitRates != null) {
					index.setExitRateType(UMBType.contNum(false, false));
					writer.addExitRates(new DoubleArrayList(exitRates).iterator());
				}
				writer.addChoiceBranchOffsets(Arrays.stream(choiceBranches).iterator());
				writer.addBranchTargets(Arrays.stream(targets).iterator());
				writer.addBranchProbabilities(new DoubleArrayList(probs).iterator());
				if (rewards != null || succRewards != null) {
					String r = writer.addRewards("r", false);
					if (rewards != null) {
						if (nondet) {
							writer.addChoiceRewardsByID(r, new DoubleArrayList(rewards).iterator());
						} else {
							writer.addBranchRewardsByID(r, new DoubleArrayList(rewards).iterator());
						}
					}
					if (succRewards != null) {
						writer.addBranchRewardsByID(r, new DoubleArrayList(succRewards).iterator());
					}
				}
				File file = new File(dir, "model.umb");
				writer.export(file);
				return file;
			} catch (UMBException e) {
				throw new PrismException(e.getMessage());
			}
		}

		/** Write to a file and return an importer for it. */
		ExplicitModelImporter importer(File dir) throws PrismException
		{
			return new UMBImporter(write(dir));
		}
	}

	/**
	 * Check the result of a property (a number or Boolean) for the model that is loaded.
	 */
	public static void check(Prism prism, String property, Object expected) throws PrismException
	{
		PropertiesFile propertiesFile = prism.parsePropertiesString(property);
		Object result = prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult();
		if (expected instanceof Boolean) {
			assertEquals(expected, result, property);
		} else {
			double d = result instanceof BigRational ? ((BigRational) result).doubleValue() : (Double) result;
			assertEquals(((Number) expected).doubleValue(), d, 1e-4, property);
		}
	}

	/**
	 * Import a model with the specified engine and check the results of some properties:
	 * {@code propertiesAndResults} is a list of properties, each followed by its expected result.
	 */
	public static void check(String engine, ExplicitModelImporter importer, Object... propertiesAndResults) throws PrismException
	{
		Prism prism = createPrism(engine);
		try {
			prism.loadModelFromExplicitFiles(importer);
			for (int i = 0; i < propertiesAndResults.length; i += 2) {
				check(prism, (String) propertiesAndResults[i], propertiesAndResults[i + 1]);
			}
		} finally {
			prism.closeDown(false);
		}
	}

	/**
	 * Check that there is an error when importing a model with the specified engine and checking a property, and return it.
	 * (The Prism object is created first, so that the test is skipped, not failed, if native code is not available.)
	 */
	public static PrismException checkError(String engine, ExplicitModelImporter importer, String property) throws PrismException
	{
		Prism prism = createPrism(engine);
		try {
			return assertThrows(PrismException.class, () -> {
				prism.loadModelFromExplicitFiles(importer);
				PropertiesFile propertiesFile = prism.parsePropertiesString(property);
				prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0));
			}, engine + ": " + property);
		} finally {
			prism.closeDown(false);
		}
	}

	/**
	 * Write the text (.tra, .lab, etc.) files for a model, supplied as pairs of file extension and contents, and return an importer for them.
	 */
	public static ExplicitModelImporter importerForTextFiles(File dir, String... files) throws PrismException
	{
		File[] out = new File[4];
		List<String> extensions = Arrays.asList("sta", "tra", "lab", "obs");
		try {
			for (int i = 0; i < files.length; i += 2) {
				File file = new File(dir, "model." + files[i]);
				Files.writeString(file.toPath(), files[i + 1]);
				out[extensions.indexOf(files[i])] = file;
			}
		} catch (IOException e) {
			throw new PrismException(e.getMessage());
		}
		PrismExplicitImporter importer = new PrismExplicitImporter(out[0], out[1], out[2], null, null, null);
		if (out[3] != null) {
			importer.setObservationsFile(out[3]);
		}
		return importer;
	}

	/**
	 * Check that importing (and building) a model with the specified engine gives an error containing {@code message}.
	 */
	public static void checkFails(String engine, ExplicitModelImporter importer, String message) throws PrismException
	{
		Prism prism = createPrism(engine);
		try {
			PrismException e = assertThrows(PrismException.class, () -> {
				prism.loadModelFromExplicitFiles(importer);
				prism.buildModel();
			});
			assertTrue(e.getMessage().contains(message), e.getMessage());
		} finally {
			prism.closeDown(false);
		}
	}
}

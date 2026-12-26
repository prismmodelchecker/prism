package io;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.ImportTestUtils.UMBModel;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;

/**
 * Checks on the probabilities/rates of imported models, which should be the same for all file formats and engines.
 */
public class ImportProbabilitiesTest
{
	private static final long[] OFFSETS = { 0, 2, 3, 4 };
	private static final long[] TARGETS = { 1, 2, 1, 2 };

	@TempDir
	File dir;

	static List<String> engines()
	{
		return ImportTestUtils.ENGINES_IMPORT;
	}

	/** Create a DTMC/MDP/CTMC, in text and UMB formats, where the first choice of state 0 has the specified values */
	private ExplicitModelImporter[] importers(String type, String v1, String v2) throws PrismException
	{
		String s = "# Transitions (" + type + ")\n3 4\n0 1 " + v1 + "\n0 2 " + v2 + "\n1 1 1\n2 2 1\n";
		double d1 = Double.parseDouble(v1);
		double d2 = Double.parseDouble(v2);
		UMBModel umb = new UMBModel(3, OFFSETS, TARGETS, new double[] { d1, d2, 1, 1 });
		if (type.equals("MDP")) {
			s = "# Transitions (MDP)\n3 4 5\n0 0 2 1\n0 1 1 " + v1 + "\n0 1 2 " + v2 + "\n1 0 1 1\n2 0 2 1\n";
			umb = new UMBModel(3, new long[] { 0, 2, 3, 4 }, new long[] { 0, 1, 3, 4, 5 }, new long[] { 2, 1, 2, 1, 2 }, new double[] { 1, d1, d2, 1, 1 });
		} else if (type.equals("CTMC")) {
			umb.exitRates(1, 1, 1);
		}
		return new ExplicitModelImporter[] { ImportTestUtils.importerForText(dir, s, null), umb.importer(dir) };
	}

	private void checkFails(String engine, String message, String type, String v1, String v2) throws PrismException
	{
		for (ExplicitModelImporter importer : importers(type, v1, v2)) {
			ImportTestUtils.checkFails(engine, importer, message);
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testSums(String engine) throws PrismException
	{
		checkFails(engine, "which is less than 1 in state 0;", "DTMC", "0.5", "0.4");
		checkFails(engine, "which is less than 1 in choice 1 of state 0;", "MDP", "0.5", "0.4");
		checkFails(engine, "Probabilities sum to more than 1", "DTMC", "0.9", "0.9");
		checkFails(engine, "Probabilities sum to more than 1", "MDP", "0.9", "0.9");
		checkFails(engine, "Probabilities sum to", "DTMC", "0.5", "0.4999");
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testValues(String engine) throws PrismException
	{
		for (String type : new String[] { "DTMC", "MDP", "CTMC" }) {
			checkFails(engine, "is negative", type, "-0.5", "1.5");
			// (in exact mode, some of these are rejected when read from text)
			checkFails(engine, "", type, "Infinity", "1");
			checkFails(engine, "", type, "NaN", "1");
			checkFails(engine, "", type, "1", "NaN");
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testZeroChoice(String engine) throws PrismException
	{
		checkFails(engine, "Choice 1 of state 0 has no transitions", "MDP", "0", "0");
		// Not allowed even without the check on sums
		for (ExplicitModelImporter importer : importers("MDP", "0", "0")) {
			checkBuild(engine, importer, false, 1e-5, false);
		}
	}

	/** Check whether a model can be built, with the specified settings */
	private static void checkBuild(String engine, ExplicitModelImporter importer, boolean doProbChecks, double sumRoundOff, boolean ok) throws PrismException
	{
		Prism prism = ImportTestUtils.createPrism(engine);
		try {
			prism.setDoProbChecks(doProbChecks);
			prism.setSumRoundOff(sumRoundOff);
			prism.loadModelFromExplicitFiles(importer);
			if (ok) {
				assertDoesNotThrow(prism::buildModel);
			} else {
				assertThrows(PrismException.class, prism::buildModel);
			}
		} finally {
			prism.closeDown(false);
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testSettings(String engine) throws PrismException
	{
		for (String type : new String[] { "DTMC", "MDP" }) {
			for (int i = 0; i < 2; i++) {
				// Difference from 1 is 1e-6, 1e-4 or 0.1
				checkBuild(engine, importers(type, "0.5", "0.499999")[i], true, 1e-5, true);
				checkBuild(engine, importers(type, "0.5", "0.500001")[i], true, 1e-5, true);
				checkBuild(engine, importers(type, "0.5", "0.499999")[i], true, 1e-7, false);
				checkBuild(engine, importers(type, "0.5", "0.4999")[i], true, 1e-3, true);
				checkBuild(engine, importers(type, "0.5", "0.4")[i], true, 1e-3, false);
				checkBuild(engine, importers(type, "0.5", "0.4")[i], false, 1e-5, true);
				checkBuild(engine, importers(type, "-0.5", "1.5")[i], false, 1e-5, false);
				checkBuild(engine, importers(type, "NaN", "1")[i], false, 1e-5, false);
			}
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testCTMC(String engine) throws PrismException
	{
		// Rates can sum to anything, but probabilities in UMB files cannot
		ExplicitModelImporter[] importers = importers("CTMC", "0.5", "0.4");
		checkBuild(engine, importers[0], true, 1e-5, true);
		ImportTestUtils.checkFails(engine, importers[1], "which is less than 1 in state 0;");
		for (double rate : new double[] { -1, Double.NaN, Double.POSITIVE_INFINITY }) {
			UMBModel ctmc = new UMBModel(3, OFFSETS, TARGETS, new double[] { 0.5, 0.5, 1, 1 }).exitRates(1, rate, 1);
			ImportTestUtils.checkFails(engine, ctmc.importer(dir), "");
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testUnordered(String engine) throws PrismException
	{
		if (engine.equals("explicit")) {
			return;
		}
		// Transitions of choices are not together (and those of choice 0 of state 0 sum to nearly 1 at first)
		String header = "# Transitions (MDP)\n3 4 7\n";
		String transitions = "0 0 1 0.999999\n0 1 1 0.25\n2 0 2 1\n0 1 2 0.25\n1 0 1 1\n0 0 2 0.000001\n";
		checkBuild(engine, ImportTestUtils.importerForText(dir, header + transitions + "0 1 0 0.5\n", null), true, 1e-5, true);
		ImportTestUtils.checkFails(engine, ImportTestUtils.importerForText(dir, header + transitions + "0 1 0 0.25\n", null), "which is less than 1 in choice 1 of state 0;");
		ImportTestUtils.checkFails(engine, ImportTestUtils.importerForText(dir, header + transitions + "0 1 0 0.75\n", null), "Probabilities sum to more than 1");
	}

	private void checkIntervals(String message, double... bounds) throws PrismException
	{
		String i1 = "[" + bounds[0] + "," + bounds[1] + "]";
		String i2 = "[" + bounds[2] + "," + bounds[3] + "]";
		ExplicitModelImporter[] importers = {
			ImportTestUtils.importerForText(dir, "# Transitions (IDTMC)\n3 4\n0 1 " + i1 + "\n0 2 " + i2 + "\n1 1 [1,1]\n2 2 [1,1]\n", null),
			new UMBModel(3, OFFSETS, TARGETS, new double[] { bounds[0], bounds[1], bounds[2], bounds[3], 1, 1, 1, 1 }).intervals().importer(dir)
		};
		for (ExplicitModelImporter importer : importers) {
			if (message == null) {
				checkBuild("explicit", importer, true, 1e-5, true);
			} else {
				ImportTestUtils.checkFails("explicit", importer, message);
			}
		}
	}

	@Test
	public void testIntervals() throws PrismException
	{
		checkIntervals(null, 0.3, 0.6, 0.4, 0.7);
		checkIntervals(null, 0.3, 1.5, 0.4, 0.7);
		checkIntervals("bounds in the wrong order", 0.6, 0.3, 0.7, 0.4);
		checkIntervals("Probability upper bounds sum to 0.8 which is less than 1 in state 0;", 0.1, 0.4, 0.1, 0.4);
		checkIntervals("Probability lower bounds sum to more than 1", 0.6, 0.9, 0.6, 0.9);
		checkIntervals("is negative", -0.2, 0.5, 0.5, 1.2);
		checkIntervals("is not finite", Double.NaN, 0.6, 0.4, 0.7);
	}

	@Test
	public void testIntervalsUnordered() throws PrismException
	{
		// Transitions of state 0 are not together, but already have valid sums before the last one
		String transitions = "# Transitions (IDTMC)\n3 5\n0 1 [0.4,0.9]\n0 2 [0.3,0.5]\n1 1 [1,1]\n0 0 ";
		checkBuild("explicit", ImportTestUtils.importerForText(dir, transitions + "[0.2,0.3]\n2 2 [1,1]\n", null), true, 1e-5, true);
		ImportTestUtils.checkFails("explicit", ImportTestUtils.importerForText(dir, transitions + "[0.6,0.9]\n2 2 [1,1]\n", null), "Probability lower bounds sum to more than 1");
		checkBuild("explicit", ImportTestUtils.importerForText(dir, transitions + "[0.6,0.9]\n2 2 [1,1]\n", null), false, 1e-5, true);
	}

	private void checkWarning(ExplicitModelImporter importer, String engine, boolean doProbChecks, int numWarnings) throws PrismException
	{
		List<String> warnings = new ArrayList<>();
		Prism prism = ImportTestUtils.createPrism(engine, new PrismDevNullLog()
		{
			@Override
			public void printWarning(String s)
			{
				warnings.add(s);
			}
		});
		try {
			prism.setDoProbChecks(doProbChecks);
			prism.loadModelFromExplicitFiles(importer);
			prism.buildModel();
			assertEquals(numWarnings, warnings.size(), warnings.toString());
		} finally {
			prism.closeDown(false);
		}
	}

	@Test
	public void testExactWarning() throws PrismException
	{
		// There is a warning if probabilities have been rounded, but only in exact mode
		for (String type : new String[] { "DTMC", "MDP" }) {
			for (int i = 0; i < 2; i++) {
				checkWarning(importers(type, "0.3333333333333333", "0.6666666666666666")[i], "exact", true, 1);
				checkWarning(importers(type, "0.3333333333333333", "0.6666666666666666")[i], "exact", false, 0);
				checkWarning(importers(type, "0.3333333333333333", "0.6666666666666666")[i], "explicit", true, 0);
				checkWarning(importers(type, "0.3", "0.7")[i], "exact", true, 0);
			}
		}
		for (ExplicitModelImporter importer : importers("CTMC", "0.3333333333333333", "0.6666666666666666")) {
			checkWarning(importer, "exact", true, 0);
		}
		checkWarning(ImportTestUtils.importerForText(dir, "# Transitions (DTMC)\n2 3\n0 0 1/3\n0 1 2/3\n1 1 1\n", null), "exact", true, 0);
	}
}

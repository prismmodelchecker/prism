package io;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.BitSet;
import java.util.stream.Collectors;

import io.github.pmctools.umbj.UMBException;
import io.github.pmctools.umbj.UMBIndex;
import io.github.pmctools.umbj.UMBType;
import io.github.pmctools.umbj.UMBWriter;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import prism.Prism;
import prism.PrismException;

/**
 * Import of rewards from UMB files, for models where those for choices or branches are not supported.
 */
public class UMBRewardsTest
{
	private static final double[] REWARDS = { 1, 2, 3, 0 };

	@TempDir
	File dir;

	/**
	 * Create a UMB file for an LTS with transitions 0->1, 0->2, 1->2 and 2->2
	 * or a DTMC/CTMC with transitions 0->1, 1->2, 2->3 and 3->3.
	 */
	private UMBWriter createWriter(UMBIndex.ModelType modelType) throws UMBException
	{
		boolean lts = modelType == UMBIndex.ModelType.LTS;
		int numStates = lts ? 3 : 4;
		UMBWriter writer = new UMBWriter();
		UMBIndex index = writer.getUmbIndex();
		index.setTime(modelType == UMBIndex.ModelType.CTMC ? UMBIndex.Time.STOCHASTIC : UMBIndex.Time.DISCRETE);
		index.setNumPlayers(lts ? 1 : 0);
		index.setNumStates(numStates);
		index.setNumInitialStates(1);
		index.setNumChoices(4);
		index.setNumBranches(4);
		index.setNumObservations(0);
		index.setNumChoiceActions(0);
		index.setNumBranchActions(0);
		BitSet init = new BitSet();
		init.set(0);
		writer.addInitialStates(init);
		writer.addStateChoiceOffsets(Arrays.stream(lts ? new long[] { 0, 2, 3, 4 } : new long[] { 0, 1, 2, 3, 4 }).iterator());
		writer.addChoiceBranchOffsets(Arrays.stream(new long[] { 0, 1, 2, 3, 4 }).iterator());
		writer.addBranchTargets(Arrays.stream(lts ? new long[] { 1, 2, 2, 2 } : new long[] { 1, 2, 3, 3 }).iterator());
		if (!lts) {
			index.setBranchProbabilityType(UMBType.contNum(false, false));
			writer.addBranchProbabilities(new DoubleArrayList(new double[] { 1, 1, 1, 1 }).iterator());
		}
		if (modelType == UMBIndex.ModelType.CTMC) {
			index.setExitRateType(UMBType.contNum(false, false));
			writer.addExitRates(new DoubleArrayList(new double[] { 1, 1, 1, 1 }).iterator());
		}
		return writer;
	}

	/**
	 * Check that importing gives an error, every time that it is done.
	 */
	private void checkFails(UMBWriter writer, String message) throws UMBException, PrismException
	{
		File file = new File(dir, "model.umb");
		writer.export(file);
		UMBImporter importer = new UMBImporter(file);
		for (int i = 0; i < 2; i++) {
			ImportTestUtils.checkFails("explicit", importer, message);
		}
	}

	@Test
	public void testLTSChoiceRewards() throws Exception
	{
		Prism prism = ImportTestUtils.createPrism("explicit");
		try {
			UMBWriter writer = createWriter(UMBIndex.ModelType.LTS);
			writer.addChoiceRewards("r", false, new DoubleArrayList(REWARDS).iterator());
			File umb = new File(dir, "model.umb");
			writer.export(umb);
			prism.loadModelFromExplicitFiles(new UMBImporter(umb));
			File trew = new File(dir, "model.trew");
			prism.exportBuiltModelTransRewards(trew, ModelExportFormat.EXPLICIT);
			String rewards = Files.readAllLines(trew.toPath()).stream().filter(l -> l.matches("[0-9]+ [0-9]+ [0-9]+ .*")).collect(Collectors.joining(";"));
			assertEquals("0 0 1 1;0 1 2 2;1 0 2 3", rewards);
		} finally {
			prism.closeDown(false);
		}
	}

	@Test
	public void testLTSBranchRewards() throws Exception
	{
		for (boolean choiceRewards : new boolean[] { false, true }) {
			UMBWriter writer = createWriter(UMBIndex.ModelType.LTS);
			String id = writer.addRewards("r", false);
			if (choiceRewards) {
				writer.addChoiceRewardsByID(id, new DoubleArrayList(REWARDS).iterator());
			}
			writer.addBranchRewardsByID(id, new DoubleArrayList(REWARDS).iterator());
			checkFails(writer, "branch rewards from UMB files is not supported for LTSs");
		}
	}

	@ParameterizedTest
	@EnumSource(value = UMBIndex.ModelType.class, names = { "DTMC", "CTMC" })
	public void testMCChoiceRewards(UMBIndex.ModelType modelType) throws Exception
	{
		for (boolean otherRewards : new boolean[] { false, true }) {
			UMBWriter writer = createWriter(modelType);
			String id = writer.addRewards("r", false);
			if (otherRewards) {
				writer.addStateRewardsByID(id, new DoubleArrayList(REWARDS).iterator());
				writer.addBranchRewardsByID(id, new DoubleArrayList(REWARDS).iterator());
			}
			writer.addChoiceRewardsByID(id, new DoubleArrayList(REWARDS).iterator());
			checkFails(writer, "choice rewards from UMB files is not supported for " + modelType + "s");
		}
	}

	@Test
	public void testIntervalRewards() throws Exception
	{
		UMBWriter writer = createWriter(UMBIndex.ModelType.DTMC);
		String id = writer.addRewards("r", false);
		writer.getUmbIndex().getRewardAnnotationByID(id).type = UMBType.contNum(false, true);
		writer.addStateRewardsByID(id, new DoubleArrayList(new double[] { 1, 2, 0, 0, 0, 0, 0, 0 }).iterator());
		checkFails(writer, "interval rewards");
	}
}

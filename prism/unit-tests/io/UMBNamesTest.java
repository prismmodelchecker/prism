package io;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.github.pmctools.umbj.UMBBitPacking;
import io.github.pmctools.umbj.UMBBitString;
import io.github.pmctools.umbj.UMBException;
import io.github.pmctools.umbj.UMBIndex;
import io.github.pmctools.umbj.UMBType;
import io.github.pmctools.umbj.UMBWriter;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import prism.ModelType;
import prism.Prism;
import prism.PrismException;

/**
 * Names of rewards, labels and variables in imported UMB files, which can be omitted or not be valid PRISM identifiers.
 */
public class UMBNamesTest
{
	@TempDir
	File dir;

	static List<String> engines()
	{
		return ImportTestUtils.ENGINES_IMPORT;
	}

	// Names of reward structures in the UMB file (null if omitted) and in the imported model:
	// valid ones do not change, even if another one is converted to the same name
	private static final String[] UMB_NAMES = { null, "a", "3", "my cost", "my_cost", "max", null };
	private static final List<String> NAMES = Arrays.asList("", "a", "_3", "_my_cost", "my_cost", "_max", "");

	/**
	 * Write a DTMC that goes from state 0 to 1, with a reward of i in state 0 for the ith reward structure,
	 * and two labels and variables (which are true/1 in state 0 and in state 1, respectively).
	 */
	private File writeUMB() throws UMBException
	{
		UMBWriter writer = new UMBWriter();
		UMBIndex index = writer.getUmbIndex();
		index.setTime(UMBIndex.Time.DISCRETE);
		index.setNumPlayers(0);
		index.setNumStates(2);
		index.setNumInitialStates(1);
		index.setNumChoices(2);
		index.setNumBranches(2);
		index.setNumObservations(0);
		index.setNumChoiceActions(0);
		index.setNumBranchActions(0);
		index.setBranchProbabilityType(UMBType.contNum(false, false));
		BitSet init = new BitSet();
		init.set(0);
		writer.addInitialStates(init);
		writer.addChoiceBranchOffsets(Arrays.stream(new long[] { 0, 1, 2 }).iterator());
		writer.addBranchTargets(Arrays.stream(new long[] { 1, 1 }).iterator());
		writer.addBranchProbabilities(new DoubleArrayList(new double[] { 1, 1 }).iterator());
		for (int i = 0; i < UMB_NAMES.length; i++) {
			writer.addStateRewards(UMB_NAMES[i], false, new DoubleArrayList(new double[] { i + 1, 0 }).iterator());
		}
		BitSet other = new BitSet();
		other.set(1);
		writer.addStateAP("my label", init);
		writer.addStateAP("my_label", other);
		UMBBitPacking bitPacking = new UMBBitPacking();
		bitPacking.addVariable("my var", UMBType.create(UMBType.Type.UINT, 1));
		bitPacking.addVariable("my_var", UMBType.create(UMBType.Type.UINT, 1));
		bitPacking.padToByteBoundary();
		writer.addValuationDescription(UMBIndex.UMBEntity.STATES, true, bitPacking);
		List<UMBBitString> states = Arrays.asList(bitPacking.newBitString(), bitPacking.newBitString());
		bitPacking.setUIntVariableValue(states.get(0), 0, 1);
		bitPacking.setUIntVariableValue(states.get(1), 1, 1);
		writer.addStateValuations(states.iterator(), bitPacking);
		File file = new File(dir, "model.umb");
		writer.export(file);
		return file;
	}

	private void check(Prism prism) throws PrismException
	{
		// Values in the initial state
		ImportTestUtils.check(prism, "\"_my_label\" & !\"my_label\"", true);
		ImportTestUtils.check(prism, "_my_var=1 & my_var=0", true);
		assertEquals(NAMES, prism.getRewardInfo().getRewardStructNames());
		for (int i = 0; i < NAMES.size(); i++) {
			ImportTestUtils.check(prism, "R{" + (i + 1) + "}=? [ F my_var=1 ]", i + 1);
			if (!NAMES.get(i).isEmpty()) {
				ImportTestUtils.check(prism, "R{\"" + NAMES.get(i) + "\"}=? [ F my_var=1 ]", i + 1);
			}
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testNames(String engine) throws Exception
	{
		Prism prism = ImportTestUtils.createPrism(engine);
		try {
			prism.loadModelFromExplicitFiles(new UMBImporter(writeUMB()));
			check(prism);
			// Names are kept if the model is exported and imported again
			File pexp = new File(dir, "exported.pexp");
			prism.exportBuiltModel(pexp, ModelExportFormat.EXPLICIT);
			PrismExplicitImporter importer = new PrismExplicitImporter((ModelType) null);
			importer.addCombinedFile(pexp);
			prism.loadModelFromExplicitFiles(importer);
			check(prism);
			File umb = new File(dir, "exported.umb");
			prism.exportBuiltModel(umb, ModelExportFormat.UMB);
			prism.loadModelFromExplicitFiles(new UMBImporter(umb));
			check(prism);
		} finally {
			prism.closeDown(false);
		}
	}
}

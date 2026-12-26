package io;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.ImportTestUtils.UMBModel;
import prism.Prism;
import prism.PrismException;

/**
 * Import of models where a transition (same states and action) is repeated, so probabilities/rates should be added up.
 */
public class RepeatedTransitionsTest
{
	@TempDir
	File dir;

	static List<String> engines()
	{
		return ImportTestUtils.ENGINES_IMPORT;
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testText(String engine) throws PrismException
	{
		String trew = "3 2\n0 1 4\n1 2 10\n";
		ExplicitModelImporter dtmc = ImportTestUtils.importerForText(dir, "# Transitions (DTMC)\n3 5\n0 1 0.25\n0 1 0.25\n0 2 0.5\n1 2 1\n2 2 1\n", trew);
		ImportTestUtils.check(engine, dtmc, "P=? [ F x=1 ]", 0.5, "R=? [ F x=2 ]", 7);
		ExplicitModelImporter ctmc = ImportTestUtils.importerForText(dir, "# Transitions (CTMC)\n3 5\n0 1 1\n0 1 1\n0 2 2\n1 2 1\n2 0 1\n", trew);
		ImportTestUtils.check(engine, ctmc, "P=? [ F !(x=0|x=2) ]", 1, "P=? [ !x=2 U x=1 ]", 0.5, "R=? [ F x=2 ]", 7);
		ExplicitModelImporter mdp = ImportTestUtils.importerForText(dir, "# Transitions (MDP)\n3 3 5\n0 0 1 0.25\n0 0 1 0.25\n0 0 2 0.5\n1 0 2 1\n2 0 2 1\n", null);
		ImportTestUtils.check(engine, mdp, "Pmax=? [ F x=1 ]", 0.5, "Pmin=? [ F x=1 ]", 0.5);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testUMB(String engine) throws PrismException
	{
		// The repeated transitions have different rewards, and state 1 has one too
		long[] offsets = { 0, 3, 4, 5 };
		long[] targets = { 1, 1, 2, 2, 2 };
		double[] probs = { 0.25, 0.25, 0.5, 1, 1 };
		UMBModel dtmc = new UMBModel(3, offsets, targets, probs).rewards(8, 0, 0, 10, 0);
		ImportTestUtils.check(engine, dtmc.importer(dir), "P=? [ F x=1 ]", 0.5, "R=? [ F x=2 ]", 7);
		UMBModel ctmc = new UMBModel(3, offsets, new long[] { 1, 1, 2, 2, 0 }, probs).exitRates(4, 1, 1).rewards(8, 0, 0, 10, 0);
		ImportTestUtils.check(engine, ctmc.importer(dir), "P=? [ !x=2 U x=1 ]", 0.5, "R=? [ F x=2 ]", 7);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testIntervals(String engine) throws PrismException
	{
		if (!engine.equals("explicit")) {
			return;
		}
		ExplicitModelImporter idtmc = ImportTestUtils.importerForText(dir, "# Transitions (IDTMC)\n3 5\n0 1 [0.2,0.3]\n0 1 [0.2,0.3]\n0 2 [0.4,0.6]\n1 1 [1,1]\n2 2 [1,1]\n", null);
		ImportTestUtils.check(engine, idtmc, "Pmin=? [ F x=1 ]", 0.4, "Pmax=? [ F x=1 ]", 0.6);
	}

	@Test
	public void testSwitchEngine() throws PrismException
	{
		// Transition rewards are indexed differently for symbolic engines, and the importer is reused
		Prism prism = ImportTestUtils.createPrism("mtbdd");
		try {
			prism.loadModelFromExplicitFiles(ImportTestUtils.importerForText(dir, "# Transitions (DTMC)\n3 4\n0 1 0.5\n0 2 0.5\n1 2 1\n2 2 1\n", "3 2\n0 1 4\n0 2 6\n"));
			for (int engine : new int[] { Prism.MTBDD, Prism.EXPLICIT, Prism.MTBDD }) {
				prism.setEngine(engine);
				ImportTestUtils.check(prism, "R=? [ F x=2 ]", 5);
			}
		} finally {
			prism.closeDown(false);
		}
	}
}

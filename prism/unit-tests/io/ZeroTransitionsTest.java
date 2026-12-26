package io;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.ImportTestUtils.UMBModel;
import prism.PrismException;

/**
 * Import of models with transitions that have probability/rate zero, which should be ignored.
 */
public class ZeroTransitionsTest
{
	@TempDir
	File dir;

	static List<String> engines()
	{
		return ImportTestUtils.ENGINES_IMPORT;
	}

	// Properties that depend only on the graph of the model are the ones most affected
	private static final Object[] DTMC_RESULTS = { "P>0 [ F x=1 ]", false, "P=? [ F x=1 ]", 0, "P=? [ F x=2 ]", 1, "S=? [ x=2 ]", 1, "R=? [ F x=2 ]", 10 };

	@ParameterizedTest
	@MethodSource("engines")
	public void testDTMC(String engine) throws PrismException
	{
		ExplicitModelImporter text = ImportTestUtils.importerForText(dir, "# Transitions (DTMC)\n3 5\n0 0 0.5\n0 1 0\n0 2 0.5\n1 1 1\n2 2 1\n", "3 2\n0 1 7\n0 2 10\n");
		ImportTestUtils.check(engine, text, DTMC_RESULTS);
		UMBModel umb = new UMBModel(3, new long[] { 0, 3, 4, 5 }, new long[] { 0, 1, 2, 1, 2 }, new double[] { 0.5, 0, 0.5, 1, 1 }).rewards(0, 7, 10, 0, 0);
		ImportTestUtils.check(engine, umb.importer(dir), DTMC_RESULTS);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testCTMC(String engine) throws PrismException
	{
		// All rates from states 1 and 2 are zero, so they are deadlocks
		Object[] results = { "P>0 [ F x=2 ]", false, "P=? [ F x=1 ]", 1, "S=? [ x=1 ]", 1, "S=? [ \"deadlock\" ]", 1, "R=? [ F x=1 ]", 10 };
		ExplicitModelImporter text = ImportTestUtils.importerForText(dir, "# Transitions (CTMC)\n3 4\n0 2 0.0\n0 1 4\n1 2 0e5\n2 0 0\n", "3 3\n0 2 7\n0 1 10\n1 2 5\n");
		ImportTestUtils.check(engine, text, results);
		UMBModel umb = new UMBModel(3, new long[] { 0, 2, 3, 4 }, new long[] { 2, 1, 2, 0 }, new double[] { 0, 1, 1, 0 }).exitRates(4, 0, 0).rewards(7, 10, 5, 0);
		ImportTestUtils.check(engine, umb.importer(dir), results);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testMDP(String engine) throws PrismException
	{
		Object[] results = { "P<=0 [ F x=1 ]", true, "Pmax=? [ F x=1 ]", 0, "Pmax=? [ F x=2 ]", 1, "Pmin=? [ F x=2 ]", 0, "Rmin=? [ F x=2 ]", 10 };
		// (the reward for a choice is repeated for all its transitions)
		ExplicitModelImporter text = ImportTestUtils.importerForText(dir, "# Transitions (MDP)\n3 4 6\n0 0 0 1\n0 0 1 0\n0 1 1 0\n0 1 2 1\n1 0 1 1\n2 0 2 1\n", "3 4 2\n0 1 1 10\n0 1 2 10\n");
		ImportTestUtils.check(engine, text, results);
		UMBModel umb = new UMBModel(3, new long[] { 0, 2, 3, 4 }, new long[] { 0, 2, 4, 5, 6 }, new long[] { 0, 1, 1, 2, 1, 2 }, new double[] { 1, 0, 0, 1, 1, 1 }).rewards(0, 10, 0, 0);
		ImportTestUtils.check(engine, umb.importer(dir), results);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testDeadlocksUMB(String engine) throws PrismException
	{
		// State 1 has no choices (or, for the first Markov chain, one with no transitions), but then a later one has a reward
		Object[] results = { "P=? [ F x=1 ]", 1, "P=? [ F \"deadlock\" ]", 1 };
		ImportTestUtils.check(engine, new UMBModel(3, new long[] { 0, 1, 1, 2 }, new long[] { 1, 2 }, new double[] { 1, 1 }).importer(dir), results);
		UMBModel mdp = new UMBModel(3, new long[] { 0, 2, 2, 3 }, new long[] { 0, 1, 2, 3 }, new long[] { 1, 2, 1 }, new double[] { 1, 1, 1 }).rewards(0, 0, 10);
		ImportTestUtils.check(engine, mdp.importer(dir), "Pmax=? [ F x=1 ]", 1, "Pmin=? [ F \"deadlock\" ]", 1, "Rmax=? [ F x=1 ]", 10);
	}
}

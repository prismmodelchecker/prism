package io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.ImportTestUtils.UMBModel;
import prism.PrismException;

/**
 * Import of state-action-state rewards for MDPs where the transitions of the model are not
 * exactly those in the file: ones with probability zero are omitted, repeated ones are
 * (for some engines) merged, and self-loops are added to deadlocks.
 */
public class ImportTransitionSuccRewardsTest
{
	@TempDir
	File dir;

	static List<String> engines()
	{
		return ImportTestUtils.ENGINES_IMPORT;
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testZeroTransitions(String engine) throws PrismException
	{
		// From 0, go to 1 or 2 with reward 4 or 8 (and not to 3, with reward 100), then from 1 or 2 to 3, with reward 10 or 20
		Object[] results = { "Rmax=? [ F x=3 ]", 21, "Rmax=? [ F (x=1|x=2) ]", 6 };
		Object[] resultsLTL = { "Rmax=? [ true U (x=1|x=2) ]", 6 };
		String tra = "# Transitions (MDP)\n4 4 6\n0 0 3 0\n0 0 1 0.5\n0 0 2 0.5\n1 0 3 1\n2 0 3 1\n3 0 3 1\n";
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 5\n0 0 3 100\n0 0 1 4\n0 0 2 8\n1 0 3 10\n2 0 3 20\n"), results);
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 4\n0 0 1 4\n0 0 2 8\n1 0 3 10\n2 0 3 20\n"), results);
		UMBModel umb = new UMBModel(4, new long[] { 0, 1, 2, 3, 4 }, new long[] { 0, 3, 4, 5, 6 }, new long[] { 3, 1, 2, 3, 3, 3 }, new double[] { 0, 0.5, 0.5, 1, 1, 1 });
		ImportTestUtils.check(engine, umb.succRewards(100, 4, 8, 10, 20, 0).importer(dir), results);
		if (!engine.equals("exact")) {
			// (not supported for exact model checking)
			ImportTestUtils.check(engine, umb.importer(dir), resultsLTL);
		}
		// Also with rewards for choices
		ImportTestUtils.check(engine, umb.rewards(1, 0, 2, 0).importer(dir), "Rmax=? [ F x=3 ]", 23, "Rmax=? [ F (x=1|x=2) ]", 7);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testRepeatedTransitions(String engine) throws PrismException
	{
		// Rewards 4 (on average) and 2 from 0 to 1 and 2, and then 10 or 20
		Object[] results = { "Rmax=? [ F x=3 ]", 18, "Rmax=? [ F (x=1|x=2) ]", 3 };
		Object[] resultsLTL = { "Rmax=? [ true U (x=1|x=2) ]", 3 };
		String tra = "# Transitions (MDP)\n4 4 6\n0 0 1 0.25\n0 0 2 0.5\n0 0 1 0.25\n1 0 3 1\n2 0 3 1\n3 0 3 1\n";
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 4\n0 0 1 4\n0 0 2 2\n1 0 3 10\n2 0 3 20\n"), results);
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 5\n0 0 1 4\n0 0 2 2\n0 0 1 4\n1 0 3 10\n2 0 3 20\n"), results);
		UMBModel umb = new UMBModel(4, new long[] { 0, 1, 2, 3, 4 }, new long[] { 0, 3, 4, 5, 6 }, new long[] { 1, 2, 1, 3, 3, 3 }, new double[] { 0.25, 0.5, 0.25, 1, 1, 1 });
		ImportTestUtils.check(engine, umb.succRewards(8, 2, 0, 10, 20, 0).importer(dir), results);
		if (!engine.equals("exact")) {
			// (not supported for exact model checking)
			ImportTestUtils.check(engine, umb.importer(dir), resultsLTL);
		}
		// A reward that is the same for all successors, given either for each transition or just once for the repeated ones
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 1 4\n0 0 2 4\n0 0 1 4\n"), "Rmax=? [ F x=3 ]", 4);
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 2\n0 0 1 4\n0 0 2 4\n"), "Rmax=? [ F x=3 ]", 4);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testRepeatedRewardsDiffer(String engine) throws PrismException
	{
		// There is no way to know which of the repeated transitions each reward is for
		ExplicitModelImporter text = ImportTestUtils.importerForText(dir, "# Transitions (MDP)\n3 3 5\n0 0 1 0.25\n0 0 2 0.5\n0 0 1 0.25\n1 0 1 1\n2 0 2 1\n", "3 3 3\n0 0 1 4\n0 0 2 2\n0 0 1 6\n");
		PrismException e = ImportTestUtils.checkError(engine, text, "Rmax=? [ F x>0 ]");
		assertTrue(e.getMessage().contains("different rewards"), e.getMessage());
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testNoMatchingTransition(String engine) throws PrismException
	{
		ExplicitModelImporter text = ImportTestUtils.importerForText(dir, "# Transitions (MDP)\n3 3 3\n0 0 1 1\n1 0 1 1\n2 0 2 1\n", "3 3 2\n0 0 1 4\n0 0 2 2\n");
		ImportTestUtils.checkError(engine, text, "Rmax=? [ F x>0 ]");
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testMissingRows(String engine) throws PrismException
	{
		// State 0 goes to 1, 2 and 3 with probability 0.5, 0.25 and 0.25. All rewards given are 6, and there
		// are as many rows as successors, but not one for each, so the missing ones are zero
		String tra = "# Transitions (MDP)\n4 4 6\n0 0 1 0.5\n0 0 2 0.25\n0 0 3 0.25\n1 0 1 1\n2 0 2 1\n3 0 3 1\n";
		String prop = "Rmax=? [ F x>0 ]";
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 1 6\n0 0 1 6\n0 0 1 6\n"), prop, 3);
		// Row for a successor that does not exist
		ExplicitModelImporter bad = ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 0 6\n0 0 1 6\n0 0 2 6\n");
		ImportTestUtils.checkError(engine, bad, prop);
		// Row for a successor with probability zero, but not for one of the others
		tra = "# Transitions (MDP)\n4 4 6\n0 0 1 0.5\n0 0 2 0.5\n0 0 3 0\n1 0 1 1\n2 0 2 1\n3 0 3 1\n";
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 2\n0 0 1 6\n0 0 3 6\n"), prop, 3);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testZeroTransitionsNoMatch(String engine) throws PrismException
	{
		// The transition from 0 to 3 has probability zero, and that from 0 to 2 is repeated, once with probability zero
		String tra = "# Transitions (MDP)\n4 4 7\n0 0 1 0.5\n0 0 2 0\n0 0 2 0.5\n0 0 3 0.0\n1 0 1 1\n2 0 2 1\n3 0 3 1\n";
		String prop = "Rmax=? [ F x>0 ]";
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 1 6\n0 0 2 4\n0 0 3 9\n"), prop, 5);
		// Rewards for transitions that are not in the file, even with probability zero, are still an error
		for (String row : new String[] { "0 0 0 9", "0 1 3 9", "1 0 3 9" }) {
			ExplicitModelImporter bad = ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 1 6\n0 0 2 4\n" + row + "\n");
			ImportTestUtils.checkError(engine, bad, prop);
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testRowsNotTogether(String engine) throws PrismException
	{
		String tra = "# Transitions (MDP)\n4 4 5\n0 0 1 0.5\n0 0 2 0.5\n1 0 3 1\n2 0 3 1\n3 0 3 1\n";
		String prop = "Rmax=? [ F x=3 ]";
		// Same reward for both successors, different rewards, and a repeated row
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 1 4\n1 0 3 2\n0 0 2 4\n"), prop, 5);
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 1 4\n1 0 3 2\n0 0 2 6\n"), prop, 6);
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 1 4\n1 0 3 2\n0 0 1 4\n"), prop, 3);
		// Different rewards for the same transition
		ExplicitModelImporter bad = ImportTestUtils.importerForText(dir, tra, "4 4 3\n0 0 1 4\n1 0 3 2\n0 0 1 5\n");
		PrismException e = ImportTestUtils.checkError(engine, bad, prop);
		assertTrue(e.getMessage().contains("different rewards"), e.getMessage());
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testChoicesNotInOrder(String engine) throws PrismException
	{
		// Transitions not in order of choice: all successors of choice 0 have the same reward, or not
		// (rows are then either for a choice or for successors, but this makes no difference to the results)
		String tra = "# Transitions (MDP)\n4 5 6\n0 1 3 1\n0 0 1 0.5\n0 0 2 0.5\n1 0 3 1\n2 0 3 1\n3 0 3 1\n";
		String prop = "Rmax=? [ F x=3 ]";
		for (String rew2 : new String[] { "4", "6" }) {
			ExplicitModelImporter text = ImportTestUtils.importerForText(dir, tra, "4 5 3\n0 0 1 4\n0 0 2 " + rew2 + "\n1 0 3 2\n");
			assertEquals(rew2.equals("6"), text.getRewardInfo().rewardStructHasTransitionSuccRewards(0));
			// (the explicit engine needs transitions to be in order)
			if (!engine.equals("explicit")) {
				ImportTestUtils.check(engine, text, prop, rew2.equals("6") ? 6 : 5);
			}
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testHugeExponent(String engine) throws PrismException
	{
		ExplicitModelImporter text = ImportTestUtils.importerForText(dir, "# Transitions (MDP)\n2 2 2\n0 0 1 1\n1 0 1 1\n", "2 2 1\n0 0 1 1e999999999\n");
		PrismException e = ImportTestUtils.checkError(engine, text, "Rmax=? [ F x>0 ]");
		assertTrue(e.getMessage().contains("invalid value \"1e999999999\") at line 2"), e.getMessage());
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testNonExistentChoice(String engine) throws PrismException
	{
		// State 0 has 2 choices, and the others have 1
		String tra = "# Transitions (MDP)\n3 4 4\n0 0 1 1\n0 1 2 1\n1 0 2 1\n2 0 2 1\n";
		for (int i = 1; i <= 2; i++) {
			// Rows with value zero make no difference
			ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "3 4 2\n0 0 1 4\n1 " + i + " 2 0\n"), "Rmax=? [ F x=2 ]", 4);
			ExplicitModelImporter bad = ImportTestUtils.importerForText(dir, tra, "3 4 2\n0 0 1 4\n1 " + i + " 2 5\n");
			PrismException e = ImportTestUtils.checkError(engine, bad, "Rmax=? [ F x=2 ]");
			assertTrue(e.getMessage().matches("(?s).*(No matching transition|no choice with index).* at line 3 of.*"), e.getMessage());
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testBadTransitionsFile(String engine) throws PrismException
	{
		ExplicitModelImporter text = ImportTestUtils.importerForText(dir, "# Transitions (MDP)\n2 2 2\n0 0 1 1\n1\n", "2 2 1\n0 0 1 4\n");
		PrismException e = ImportTestUtils.checkError(engine, text, "Rmax=? [ F x>0 ]");
		assertTrue(e.getMessage().contains("too few entries"), e.getMessage());
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testDeadlocks(String engine) throws PrismException
	{
		// State 1 is a deadlock, so gets a self-loop, which has no reward; state 2 then has rewards
		UMBModel umb = new UMBModel(4, new long[] { 0, 1, 1, 2, 3 }, new long[] { 0, 1, 3, 4 }, new long[] { 2, 1, 3, 3 }, new double[] { 1, 0.5, 0.5, 1 });
		ImportTestUtils.check(engine, umb.succRewards(3, 4, 8, 0).importer(dir), "Rmax=? [ F (x=1|x=3) ]", 9);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testIntervals(String engine) throws PrismException
	{
		if (!engine.equals("explicit")) {
			return;
		}
		// The transition with probability zero needs no reward, for this to be the same for all successors
		// (rewards that differ would not be supported when solving interval MDPs)
		ExplicitModelImporter imdp = ImportTestUtils.importerForText(dir, "# Transitions (IMDP)\n4 4 6\n0 0 3 [0,0]\n0 0 1 [0.4,0.6]\n0 0 2 [0.4,0.6]\n1 0 1 [1,1]\n2 0 2 [1,1]\n3 0 3 [1,1]\n", "4 4 2\n0 0 1 4\n0 0 2 4\n");
		ImportTestUtils.check(engine, imdp, "Rmaxmax=? [ F (x=1|x=2) ]", 4);
		// The same applies if the rows for a choice are not all together
		imdp = ImportTestUtils.importerForText(dir, "# Transitions (IMDP)\n4 4 5\n0 0 1 [0.4,0.6]\n0 0 2 [0.4,0.6]\n1 0 3 [1,1]\n2 0 3 [1,1]\n3 0 3 [1,1]\n", "4 4 3\n0 0 1 4\n1 0 3 2\n0 0 2 4\n");
		ImportTestUtils.check(engine, imdp, "Rmaxmax=? [ F x=3 ]", 5.2);
	}
}

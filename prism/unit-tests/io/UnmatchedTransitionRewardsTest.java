package io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import explicit.rewards.Rewards;
import prism.Prism;
import prism.PrismException;

/**
 * Import of transition rewards files with rows that do not match a transition in the model.
 * (See also ImportTransitionSuccRewardsTest, for MDPs.)
 */
public class UnmatchedTransitionRewardsTest
{
	@TempDir
	File dir;

	static List<String> engines()
	{
		return ImportTestUtils.ENGINES_IMPORT;
	}

	private void checkError(String engine, String tra, String trew, String property) throws PrismException
	{
		PrismException e = ImportTestUtils.checkError(engine, ImportTestUtils.importerForText(dir, tra, trew), property);
		assertTrue(e.getMessage().matches("(?s).*No matching transition for transition reward [0-9,]+->[0-9]+\\) at line [0-9]+ of.*"), e.getMessage());
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testMarkovChains(String engine) throws PrismException
	{
		for (String type : new String[] { "DTMC", "CTMC" }) {
			// The transition from 0 to 0 has probability zero, and that from 0 to 2 is repeated, once with probability zero
			String tra = "# Transitions (" + type + ")\n3 6\n0 0 0\n0 1 0.5\n0 2 0.0\n0 2 0.5\n1 2 1\n2 2 1\n";
			String prop = "R=? [ F x=2 ]";
			ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "3 3\n0 0 9\n0 1 4\n0 2 6\n"), prop, 5);
			checkError(engine, tra, "3 2\n0 1 4\n1 0 17\n", prop);
			checkError(engine, tra, "3 2\n0 1 4\n1 1 17\n", prop);
			// Rows with value zero make no difference
			ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, tra, "3 2\n0 1 4\n1 1 0\n"), prop, 2);
		}
	}

	@Test
	public void testLTSs() throws PrismException
	{
		// State 2 is a deadlock, so gets a self-loop, which can have a reward
		String tra = "# Transitions (LTS)\n3 3 3\n0 0 1\n0 1 2\n1 0 2\n";
		// Rows with value zero make no difference
		Rewards<Double> rewards = importLTSRewards(tra, "3 4 4\n0 0 2 0\n0 0 1 5\n1 1 2 0\n2 0 2 7\n");
		assertEquals(5.0, rewards.getTransitionReward(0, 0));
		assertEquals(0.0, rewards.getTransitionReward(0, 1));
		assertEquals(0.0, rewards.getTransitionReward(1, 0));
		assertEquals(7.0, rewards.getTransitionReward(2, 0));
		// Wrong successor (on its own, or after the right one), choice that does not exist, wrong successor of a deadlock
		for (String rows : new String[] { "0 0 2 5\n", "0 0 1 5\n0 0 2 5\n", "1 1 2 5\n", "2 0 1 5\n" }) {
			PrismException e = assertThrows(PrismException.class, () -> importLTSRewards(tra, "3 4 1\n" + rows));
			assertTrue(e.getMessage().matches("(?s).*No matching transition for transition reward [0-9,]+->[0-9]+\\) at line [0-9]+ of.*"), e.getMessage());
		}
	}

	/**
	 * Import the rewards for an LTS (there are no reward properties to check for these).
	 */
	@SuppressWarnings("unchecked")
	private Rewards<Double> importLTSRewards(String tra, String trew) throws PrismException
	{
		Prism prism = ImportTestUtils.createPrism("explicit");
		try {
			prism.loadModelFromExplicitFiles(ImportTestUtils.importerForText(dir, tra, trew));
			prism.buildModel();
			return (Rewards<Double>) prism.getRewardGenerator().getRewardObject(0);
		} finally {
			prism.closeDown(false);
		}
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testDeadlocks(String engine) throws PrismException
	{
		// (exact mode does not support the C operator)
		if (engine.equals("exact")) {
			return;
		}
		// State 2 is a deadlock, so gets a self-loop, which can have a reward
		String dtmc = "# Transitions (DTMC)\n3 1\n0 2 1\n";
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, dtmc, "3 1\n2 2 5\n"), "R=? [ C<=3 ]", 10);
		checkError(engine, dtmc, "3 1\n2 1 5\n", "R=? [ C<=3 ]");
		checkError(engine, dtmc, "3 1\n0 0 5\n", "R=? [ C<=3 ]");
		String mdp = "# Transitions (MDP)\n3 1 1\n0 0 2 1\n";
		ImportTestUtils.check(engine, ImportTestUtils.importerForText(dir, mdp, "3 1 1\n2 0 2 5\n"), "Rmax=? [ C<=3 ]", 10);
		checkError(engine, mdp, "3 1 1\n2 0 1 5\n", "Rmax=? [ C<=3 ]");
		checkError(engine, mdp, "3 1 1\n0 0 0 5\n", "Rmax=? [ C<=3 ]");
	}
}

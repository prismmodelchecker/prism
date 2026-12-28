package explicit.rewards;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import explicit.CTMDPSimple;
import explicit.DTMCSimple;
import explicit.Distribution;
import explicit.LTSSimple;
import explicit.MDPSimple;
import explicit.ModelExplicit;
import explicit.STPGModelChecker;
import explicit.STPGSimple;
import prism.Evaluator;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.PrismNotSupportedException;
import prism.RewardGenerator;

/**
 * Tests for building rewards from a {@link RewardGenerator} with state-action-state rewards,
 * for model types for which these cannot be tested with a PRISM model (or without actions).
 */
public class ConstructRewardsTransitionSuccTest
{
	private static final Prism prism = new Prism(new PrismDevNullLog());

	/**
	 * Reward for all transitions from state 0: 6 to state 1, 2 to state 2 (whatever the action),
	 * plus a (possibly zero) state-action reward.
	 */
	private static class TestRewardGenerator implements RewardGenerator<Double>
	{
		private final double rewSA;

		TestRewardGenerator(double rewSA)
		{
			this.rewSA = rewSA;
		}

		@Override
		public List<String> getRewardStructNames()
		{
			return Arrays.asList("r");
		}

		@Override
		public boolean rewardStructHasTransitionRewards(int r)
		{
			return rewSA != 0.0;
		}

		@Override
		public boolean rewardStructHasTransitionSuccRewards(int r)
		{
			return true;
		}

		@Override
		public boolean isRewardLookupSupported(RewardLookup lookup)
		{
			return lookup == RewardLookup.BY_STATE_INDEX;
		}

		@Override
		public Double getStateReward(int r, int s, boolean allowNegative)
		{
			return 0.0;
		}

		@Override
		public Double getStateActionReward(int r, int s, Object action, boolean allowNegative) throws PrismException
		{
			if (!allowNegative && rewSA < 0) {
				throw new PrismException("Reward is negative (" + rewSA + ")");
			}
			return s > 0 ? 0.0 : rewSA;
		}

		@Override
		public Double getStateActionStateReward(int r, int s, Object action, int s2, boolean allowNegative)
		{
			return s > 0 ? 0.0 : (s2 == 1 ? 6.0 : 2.0);
		}
	}

	private static final RewardGenerator<Double> rewardGen = new TestRewardGenerator(0.0);

	/** Add choices to 3 states: "a" (1 or 2) and "b" (2) in state 0; self-loops in states 1 and 2 */
	private static void addChoices(MDPSimple<Double> mdp, double p1, double p2)
	{
		mdp.addInitialState(0);
		Distribution<Double> distr = new Distribution<>(Evaluator.forDouble());
		distr.add(1, p1);
		distr.add(2, p2);
		mdp.addActionLabelledChoice(0, distr, "a");
		mdp.addActionLabelledChoice(0, dirac(2), "b");
		mdp.addActionLabelledChoice(1, dirac(1), null);
		mdp.addActionLabelledChoice(2, dirac(2), null);
	}

	private static Distribution<Double> dirac(int s)
	{
		Distribution<Double> distr = new Distribution<>(Evaluator.forDouble());
		distr.add(s, 1.0);
		return distr;
	}

	private static void checkStoredBySuccessor(Rewards<Double> rewards)
	{
		assertTrue(rewards.hasTransitionSuccRewards());
		assertFalse(rewards.hasTransitionRewards());
		assertEquals(6.0, rewards.getTransitionSuccReward(0, 0, 0));
		assertEquals(2.0, rewards.getTransitionSuccReward(0, 0, 1));
		assertEquals(2.0, rewards.getTransitionSuccReward(0, 1, 0));
	}

	@Test
	public void dtmcWithoutActions() throws PrismException
	{
		// The generator needs the successor state, but the rewards built are just transition rewards
		DTMCSimple<Double> dtmc = new DTMCSimple<>(3);
		dtmc.setProbability(0, 1, 0.25);
		dtmc.setProbability(0, 2, 0.75);
		Rewards<Double> rewards = new ConstructRewards(prism).buildRewardStructure(dtmc, rewardGen, 0);
		assertFalse(rewards.hasTransitionSuccRewards());
		assertTrue(rewards.hasTransitionRewards());
		assertEquals(6.0, rewards.getTransitionReward(0, 0));
		assertEquals(2.0, rewards.getTransitionReward(0, 1));
	}

	@Test
	public void stpg() throws PrismException
	{
		STPGSimple<Double> stpg = new STPGSimple<>(3);
		addChoices(stpg, 0.25, 0.75);
		for (int s = 0; s < 3; s++) {
			stpg.setPlayer(s, 0);
		}
		checkStoredBySuccessor(new ConstructRewards(prism).buildRewardStructure(stpg, rewardGen, 0));
		// Expected rewards: 0.25*6 + 0.75*2 = 3 for "a", 2 for "b"
		Rewards<Double> expected = new ConstructRewards(prism).setExpectedRewards(true).buildRewardStructure(stpg, rewardGen, 0);
		assertFalse(expected.hasTransitionSuccRewards());
		assertEquals(3.0, expected.getTransitionReward(0, 0), 1e-12);
		assertEquals(2.0, expected.getTransitionReward(0, 1), 1e-12);
		// Player 1 owns all states, so only their objective matters
		BitSet target = new BitSet();
		target.set(1, 3);
		STPGModelChecker mc = new STPGModelChecker(prism);
		assertEquals(2.0, mc.computeReachRewards(stpg, (STPGRewards<Double>) expected, target, true, false).soln[0], 1e-9);
		assertEquals(3.0, mc.computeReachRewards(stpg, (STPGRewards<Double>) expected, target, false, true).soln[0], 1e-9);
	}

	@Test
	public void ctmdp() throws PrismException
	{
		// Can be stored, but not converted to expected rewards (which would need the exit rates)
		CTMDPSimple<Double> ctmdp = new CTMDPSimple<>(3);
		addChoices(ctmdp, 0.5, 1.5);
		checkStoredBySuccessor(new ConstructRewards(prism).buildRewardStructure(ctmdp, rewardGen, 0));
		assertThrows(PrismNotSupportedException.class, () -> new ConstructRewards(prism).setExpectedRewards(true).buildRewardStructure(ctmdp, rewardGen, 0));
	}

	/** MDP from {@link #addChoices} with an attached reward structure, giving rewards for choice "a" and its successors */
	private static MDPSimple<Double> buildMDP(double p1, double rewChoice, double rewSucc1, double rewSucc2)
	{
		MDPSimple<Double> mdp = new MDPSimple<>(3);
		addChoices(mdp, p1, 1.0 - p1);
		RewardsSimple<Double> rews = new RewardsSimple<>(3);
		rews.setTransitionReward(0, 0, rewChoice);
		rews.setTransitionSuccReward(0, 0, 0, rewSucc1);
		rews.setTransitionSuccReward(0, 0, 1, rewSucc2);
		mdp.addRewards("r", rews);
		return mdp;
	}

	private static Rewards<Double> getRewards(MDPSimple<Double> mdp, boolean expected, boolean allowNegative) throws PrismException
	{
		return ConstructRewards.getExpectedRewards(mdp.getRewards(0), mdp, Evaluator.forDouble(), expected, allowNegative);
	}

	@Test
	public void negativeRewardsNonNegativeTotal() throws PrismException
	{
		// Totals for "a" are 1 and 4, then 5 and 0
		for (double[] rews : new double[][] { { -2.0, 3.0, 6.0 }, { 3.0, 2.0, -3.0 } }) {
			MDPSimple<Double> mdp = buildMDP(0.25, rews[0], rews[1], rews[2]);
			double expected = rews[0] + 0.25 * rews[1] + 0.75 * rews[2];
			assertEquals(expected, getRewards(mdp, true, false).getTransitionReward(0, 0), 1e-12);
			assertEquals(rews[0], getRewards(mdp, false, false).getTransitionReward(0, 0), 1e-12);
			assertEquals(rews[1], getRewards(mdp, false, false).getTransitionSuccReward(0, 0, 0), 1e-12);
		}
	}

	@Test
	public void negativeRewardsFromGenerator() throws PrismException
	{
		LTSSimple<Double> lts = new LTSSimple<>(3);
		lts.addActionLabelledTransition(0, 1, "a");
		lts.addActionLabelledTransition(0, 2, "b");
		MDPSimple<Double> mdp = new MDPSimple<>(3);
		addChoices(mdp, 0.25, 0.75);
		// Totals are 4 and 0
		RewardGenerator<Double> rewGen = new TestRewardGenerator(-2.0);
		Rewards<Double> rewards = new ConstructRewards(prism).buildRewardStructure(lts, rewGen, 0);
		assertEquals(4.0, rewards.getTransitionReward(0, 0), 1e-12);
		assertEquals(0.0, rewards.getTransitionReward(0, 1), 1e-12);
		rewards = new ConstructRewards(prism).buildRewardStructure(mdp, rewGen, 0);
		assertEquals(-2.0, rewards.getTransitionReward(0, 0), 1e-12);
		assertEquals(6.0, rewards.getTransitionSuccReward(0, 0, 0), 1e-12);
		rewards = new ConstructRewards(prism).setExpectedRewards(true).buildRewardStructure(mdp, rewGen, 0);
		assertEquals(1.0, rewards.getTransitionReward(0, 0), 1e-12);
		// Totals are 3 and -1
		RewardGenerator<Double> rewGenNeg = new TestRewardGenerator(-3.0);
		for (ModelExplicit<Double> model : Arrays.asList(lts, mdp)) {
			for (boolean expected : new boolean[] { false, true }) {
				PrismException e = assertThrows(PrismException.class,
						() -> new ConstructRewards(prism).setExpectedRewards(expected).buildRewardStructure(model, rewGenNeg, 0));
				assertTrue(e.getMessage().contains("negative (-1.0)"), e.getMessage());
			}
		}
	}

	@Test
	public void negativeTotal() throws PrismException
	{
		// Total is -1 for one successor of "a", but the expected value is positive
		MDPSimple<Double> mdp = buildMDP(0.25, 3.0, -4.0, 1.0);
		for (boolean expected : new boolean[] { false, true }) {
			PrismException e = assertThrows(PrismException.class, () -> getRewards(mdp, expected, false));
			assertTrue(e.getMessage().contains("negative (-1.0)"), e.getMessage());
		}
		assertEquals(2.75, getRewards(mdp, true, true).getTransitionReward(0, 0), 1e-12);
	}

	@Test
	public void negativeRewardsZeroTotal() throws PrismException
	{
		// Expected value has to be exactly 0, although -1+0.7+0.2+0.1 is not
		MDPSimple<Double> mdp = new MDPSimple<>(4);
		Distribution<Double> distr = new Distribution<>(Evaluator.forDouble());
		distr.add(1, 0.7);
		distr.add(2, 0.2);
		distr.add(3, 0.1);
		mdp.addActionLabelledChoice(0, distr, "a");
		RewardsSimple<Double> rews = new RewardsSimple<>(4);
		rews.setTransitionReward(0, 0, -1.0);
		for (int j = 0; j < 3; j++) {
			rews.setTransitionSuccReward(0, 0, j, 1.0);
		}
		mdp.addRewards("r", rews);
		assertEquals(0.0, getRewards(mdp, true, false).getTransitionReward(0, 0));
	}
}

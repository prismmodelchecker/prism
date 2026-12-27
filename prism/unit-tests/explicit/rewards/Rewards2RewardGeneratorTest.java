package explicit.rewards;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import explicit.DTMCSimple;
import explicit.Distribution;
import explicit.MDPSimple;
import explicit.Model;
import prism.BasicRewardInfo;
import prism.Evaluator;
import prism.PrismException;
import prism.PrismNotSupportedException;
import prism.RewardGenerator.TransitionRewardLookup;

/**
 * Tests for looking up transition rewards that are stored in a {@link Rewards} object
 * via a {@link prism.RewardGenerator}, i.e., for {@link Rewards2RewardGenerator}.
 */
public class Rewards2RewardGeneratorTest
{
	private static Rewards2RewardGenerator<Double> generator(Model<Double> model, Rewards<Double> rewards, boolean trans, boolean succ) throws PrismException
	{
		BasicRewardInfo info = new BasicRewardInfo();
		info.addReward("r");
		info.setHasTransitionRewards(0, trans);
		info.setHasTransitionSuccRewards(0, succ);
		return new Rewards2RewardGenerator<Double>(info, model, Evaluator.forDouble())
		{
			@Override
			public Rewards<Double> getTheRewardObject(int r)
			{
				return rewards;
			}
		};
	}

	/** Transition rewards 6 and 2 for the first two transitions of state 0, of 3 states */
	private static RewardsSimple<Double> rewards()
	{
		RewardsSimple<Double> rewards = new RewardsSimple<>(3);
		rewards.setTransitionReward(0, 0, 6.0);
		rewards.setTransitionReward(0, 1, 2.0);
		return rewards;
	}

	private static void assertByIndexOnly(Rewards2RewardGenerator<Double> gen)
	{
		assertTrue(gen.isTransitionRewardLookupSupported(0, TransitionRewardLookup.BY_INDEX));
		assertFalse(gen.isTransitionRewardLookupSupported(0, TransitionRewardLookup.BY_ACTION));
		assertThrows(PrismNotSupportedException.class, () -> gen.getStateActionReward(0, 0, "a"));
		assertThrows(PrismNotSupportedException.class, () -> gen.getStateActionStateReward(0, 0, "a", 1));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	public void dtmc(boolean succ) throws PrismException
	{
		// The reward info could be from a file (just transition rewards)
		// or, e.g., from an MDP that a strategy has been applied to (state-action-state rewards).
		// Either way, the index of a transition is enough to look up its reward.
		DTMCSimple<Double> dtmc = new DTMCSimple<>(3);
		dtmc.setProbability(0, 1, 0.25);
		dtmc.setProbability(0, 2, 0.75);
		Rewards2RewardGenerator<Double> gen = generator(dtmc, rewards(), !succ, succ);
		assertByIndexOnly(gen);
		assertTrue(gen.rewardStructHasTransitionRewards(0));
		assertFalse(gen.rewardStructHasTransitionSuccRewards(0));
		assertEquals(6.0, gen.getTransitionReward(0, 0, 0, false));
		assertEquals(2.0, gen.getTransitionReward(0, 0, 1, false));
	}

	@Test
	public void dtmcWithoutTransitionRewards() throws PrismException
	{
		Rewards2RewardGenerator<Double> gen = generator(new DTMCSimple<>(3), new RewardsSimple<>(3), false, false);
		assertFalse(gen.rewardStructHasTransitionRewards(0));
		assertFalse(gen.rewardStructHasTransitionSuccRewards(0));
	}

	@Test
	public void mdp() throws PrismException
	{
		// Rewards for choices and for their successors are stored, and looked up, separately.
		// There are two choices with the same action and successors, but different rewards.
		MDPSimple<Double> mdp = new MDPSimple<>(3);
		mdp.setAllowDupes(true);
		for (int i = 0; i < 2; i++) {
			Distribution<Double> distr = new Distribution<>(Evaluator.forDouble());
			distr.add(1, 0.25);
			distr.add(2, 0.75);
			mdp.addActionLabelledChoice(0, distr, "a");
		}
		RewardsSimple<Double> rewards = new RewardsSimple<>(3);
		rewards.setTransitionReward(0, 0, 10.0);
		rewards.setTransitionSuccReward(0, 0, 0, 6.0);
		rewards.setTransitionSuccReward(0, 0, 1, 2.0);
		rewards.setTransitionSuccReward(0, 1, 1, -3.0);
		Rewards2RewardGenerator<Double> gen = generator(mdp, rewards, true, true);
		assertByIndexOnly(gen);
		assertTrue(gen.rewardStructHasTransitionRewards(0));
		assertTrue(gen.rewardStructHasTransitionSuccRewards(0));
		assertEquals(10.0, gen.getTransitionReward(0, 0, 0, false));
		assertEquals(0.0, gen.getTransitionReward(0, 0, 1, false));
		assertEquals(6.0, gen.getTransitionSuccReward(0, 0, 0, 0, false));
		assertEquals(2.0, gen.getTransitionSuccReward(0, 0, 0, 1, false));
		assertEquals(0.0, gen.getTransitionSuccReward(0, 0, 1, 0, false));
		assertEquals(-3.0, gen.getTransitionSuccReward(0, 0, 1, 1, true));
		assertThrows(PrismException.class, () -> gen.getTransitionSuccReward(0, 0, 1, 1, false));
		assertFalse(generator(mdp, rewards, true, false).rewardStructHasTransitionSuccRewards(0));
	}
}

package explicit;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import common.Interval;
import explicit.rewards.RewardsSimple;
import param.BigRational;
import prism.Evaluator;
import prism.PrismException;
import prism.PrismNotSupportedException;
import strat.FMDStrategyStep;
import strat.MDStrategyArray;
import strat.MRStrategy;
import strat.StrategyExportOptions.InducedModelMode;
import strat.StrategyInfo.UndefinedReason;
import strat.UndefinedChoicePolicy;
import strat.UndefinedChoicePolicy.Resolution;

/**
 * Tests for {@link ConstructInducedModel} where several choices in a state
 * have the same action label. Strategy decisions are action-based, so a decision
 * picking such an action is ambiguous, and should be reported as an error
 * (unless the strategy is undefined, in which case any one choice can be used).
 */
public class ConstructInducedModelTest
{
	/**
	 * MDP with states 0..3; state 0 has two unlabelled choices
	 * (to 1, and to 2) and one choice labelled "b" (to 3);
	 * states 1..3 have a single (unlabelled) self-loop.
	 */
	private MDPSimple<Double> buildMDP()
	{
		MDPSimple<Double> mdp = new MDPSimple<>(4);
		mdp.addInitialState(0);
		mdp.addActionLabelledChoice(0, dirac(1), null);
		mdp.addActionLabelledChoice(0, dirac(2), null);
		mdp.addActionLabelledChoice(0, dirac(3), "b");
		for (int s = 1; s < 4; s++) {
			mdp.addActionLabelledChoice(s, dirac(s), null);
		}
		return mdp;
	}

	private Distribution<Double> dirac(int s)
	{
		Distribution<Double> distr = new Distribution<>(prism.Evaluator.forDouble());
		distr.add(s, 1.0);
		return distr;
	}

	private DTMCSimple<Double> induce(MDPSimple<Double> mdp, int[] choices) throws PrismException
	{
		ConstructInducedModel cim = new ConstructInducedModel().setMode(InducedModelMode.REDUCE).setReachOnly(false);
		return (DTMCSimple<Double>) cim.constructInducedModel(mdp, new MDStrategyArray<>(mdp, choices));
	}

	@Test
	public void uniqueActionIsInduced() throws PrismException
	{
		DTMCSimple<Double> dtmc = induce(buildMDP(), new int[] { 2, 0, 0, 0 });
		assertEquals(1, dtmc.getNumTransitions(0));
		assertEquals(1.0, dtmc.getTransitions(0).get(3), 1e-12);
	}

	@Test
	public void ambiguousActionIsAnError()
	{
		PrismException e = assertThrows(PrismException.class, () -> induce(buildMDP(), new int[] { 1, 0, 0, 0 }));
		assertTrue(e.getMessage().contains("ambiguous"), e.getMessage());
	}

	@Test
	public void undefinedChoiceUsesOneChoice() throws PrismException
	{
		// Undefined (arbitrary) choice in state 0: the first choice is used, but only one
		DTMCSimple<Double> dtmc = induce(buildMDP(), new int[] { -2, 0, 0, 0 });
		assertEquals(1, dtmc.getNumTransitions(0));
		assertEquals(1.0, dtmc.getTransitions(0).get(1), 1e-12);
	}
	private DTMCSimple<Double> induce(MDPSimple<Double> mdp, int[] choices, UndefinedChoicePolicy policy) throws PrismException
	{
		ConstructInducedModel cim = new ConstructInducedModel().setMode(InducedModelMode.REDUCE).setReachOnly(false).setUndefinedChoicePolicy(policy);
		return (DTMCSimple<Double>) cim.constructInducedModel(mdp, new MDStrategyArray<>(mdp, choices));
	}

	@Test
	public void undefinedChoicePolicies() throws PrismException
	{
		int[] choices = new int[] { UndefinedReason.SATISFIED.getCode(), 0, 0, 0 };
		// STOP: no transitions
		DTMCSimple<Double> dtmc = induce(buildMDP(), choices, new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.STOP));
		assertEquals(0, dtmc.getNumTransitions(0));
		// LOOP: a self-loop (marked as a deadlock, as for fixed deadlocks)
		dtmc = induce(buildMDP(), choices, new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.LOOP));
		assertEquals(1, dtmc.getNumTransitions(0));
		assertEquals(1.0, dtmc.getTransitions(0).get(0), 1e-12);
		assertTrue(dtmc.isDeadlockState(0));
		// ALL: uniform over all 3 choices
		dtmc = induce(buildMDP(), choices, new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.ALL));
		assertEquals(3, dtmc.getNumTransitions(0));
		assertEquals(1.0 / 3, dtmc.getTransitions(0).get(3), 1e-12);
		// ERROR
		assertThrows(PrismException.class, () -> induce(buildMDP(), choices, new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.ERROR)));
		// Default: UNKNOWN gives an error
		assertThrows(PrismException.class, () -> induce(buildMDP(), new int[] { UndefinedReason.UNKNOWN.getCode(), 0, 0, 0 }, new UndefinedChoicePolicy()));
	}

	/**
	 * In "restrict" mode, the choices picked by a randomised decision are merged
	 * into one choice, labelled with the decision's support in choice order.
	 */
	@Test
	public void randomisedDecisionLabels() throws PrismException
	{
		// State 0 has choices "a", "b", "c" (to 1, 2, 3); states 1..3 have self-loops
		MDPSimple<Double> mdp = new MDPSimple<>(4);
		mdp.addInitialState(0);
		mdp.addActionLabelledChoice(0, dirac(1), "a");
		mdp.addActionLabelledChoice(0, dirac(2), "b");
		mdp.addActionLabelledChoice(0, dirac(3), "c");
		for (int s = 1; s < 4; s++) {
			mdp.addActionLabelledChoice(s, dirac(s), "d");
		}
		// Randomised: support in choice order ("a_c"), regardless of the order set
		MRStrategy<Double> strat = new MRStrategy<>(mdp);
		strat.setChoiceProbability(0, 2, 0.25);
		strat.setChoiceProbability(0, 0, 0.75);
		for (int s = 1; s < 4; s++) {
			strat.setChoiceProbability(s, 0, 1.0);
		}
		ConstructInducedModel cim = new ConstructInducedModel().setMode(InducedModelMode.RESTRICT).setReachOnly(false);
		MDPSimple<Double> induced = (MDPSimple<Double>) cim.constructInducedModel(mdp, strat);
		assertEquals(1, induced.getNumChoices(0));
		assertEquals("a_c", induced.getAction(0, 0));
		assertEquals(0.75, induced.getChoice(0, 0).get(1), 1e-12);
		assertEquals(0.25, induced.getChoice(0, 0).get(3), 1e-12);
		// Probability 1 on one action: the action is kept
		assertEquals("d", induced.getAction(1, 0));
	}

	/**
	 * For a randomised strategy, an undefined choice resolved with ALL is
	 * kept separate from the strategy's own randomisation: in "reduce" mode,
	 * all choices are picked uniformly; in "restrict" mode, they are kept
	 * as separate choices (each with its own action, unscaled), whereas
	 * the choices picked by a randomised decision are merged into one.
	 */
	@Test
	public void randomisedStrategyWithAll() throws PrismException
	{
		// State 0 has choices "a", "b" (to 1, 2); state 1 has choices "c", "e" (to 1, 3);
		// states 2, 3 have self-loops
		MDPSimple<Double> mdp = new MDPSimple<>(4);
		mdp.addInitialState(0);
		mdp.addActionLabelledChoice(0, dirac(1), "a");
		mdp.addActionLabelledChoice(0, dirac(2), "b");
		mdp.addActionLabelledChoice(1, dirac(1), "c");
		mdp.addActionLabelledChoice(1, dirac(3), "e");
		mdp.addActionLabelledChoice(2, dirac(2), "f");
		mdp.addActionLabelledChoice(3, dirac(3), "f");
		// Randomised in state 0; undefined (satisfied) in state 1
		MRStrategy<Double> strat = new MRStrategy<>(mdp);
		strat.setChoiceProbability(0, 0, 0.25);
		strat.setChoiceProbability(0, 1, 0.75);
		strat.setUndefinedReason(1, UndefinedReason.SATISFIED);
		strat.setChoiceProbability(2, 0, 1.0);
		strat.setChoiceProbability(3, 0, 1.0);
		UndefinedChoicePolicy policy = new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.ALL);
		// Reduce: strategy's probabilities in state 0, uniform in state 1
		ConstructInducedModel cim = new ConstructInducedModel().setMode(InducedModelMode.REDUCE).setReachOnly(false).setUndefinedChoicePolicy(policy);
		DTMCSimple<Double> dtmc = (DTMCSimple<Double>) cim.constructInducedModel(mdp, strat);
		assertEquals(0.25, dtmc.getTransitions(0).get(1), 1e-12);
		assertEquals(0.75, dtmc.getTransitions(0).get(2), 1e-12);
		assertEquals(0.5, dtmc.getTransitions(1).get(1), 1e-12);
		assertEquals(0.5, dtmc.getTransitions(1).get(3), 1e-12);
		// Restrict: one merged choice in state 0, two separate choices in state 1
		cim = new ConstructInducedModel().setMode(InducedModelMode.RESTRICT).setReachOnly(false).setUndefinedChoicePolicy(policy);
		MDPSimple<Double> induced = (MDPSimple<Double>) cim.constructInducedModel(mdp, strat);
		assertEquals(1, induced.getNumChoices(0));
		assertEquals("a_b", induced.getAction(0, 0));
		assertEquals(0.25, induced.getChoice(0, 0).get(1), 1e-12);
		assertEquals(0.75, induced.getChoice(0, 0).get(2), 1e-12);
		assertEquals(2, induced.getNumChoices(1));
		assertEquals("c", induced.getAction(1, 0));
		assertEquals(1.0, induced.getChoice(1, 0).get(1), 1e-12);
		assertEquals("e", induced.getAction(1, 1));
		assertEquals(1.0, induced.getChoice(1, 1).get(3), 1e-12);
	}

	/**
	 * In "restrict" mode, all choices picked for an undefined choice (ALL) are kept as
	 * separate choices, even if some are identical, with their transition rewards.
	 */
	@Test
	public void allKeepsIdenticalChoices() throws PrismException
	{
		// State 0 has choices "a", "a" (identical, to 1) and "b" (to 2), with transition rewards 2, 7, 11
		MDPSimple<Double> mdp = new MDPSimple<>(3);
		mdp.setAllowDupes(true);
		mdp.addInitialState(0);
		mdp.addActionLabelledChoice(0, dirac(1), "a");
		mdp.addActionLabelledChoice(0, dirac(1), "a");
		mdp.addActionLabelledChoice(0, dirac(2), "b");
		mdp.addActionLabelledChoice(1, dirac(1), "c");
		mdp.addActionLabelledChoice(2, dirac(2), "c");
		explicit.rewards.RewardsSimple<Double> rews = new explicit.rewards.RewardsSimple<>(3);
		rews.setEvaluator(prism.Evaluator.forDouble());
		rews.setTransitionReward(0, 0, 2.0);
		rews.setTransitionReward(0, 1, 7.0);
		rews.setTransitionReward(0, 2, 11.0);
		mdp.addRewards("r", rews);
		// Undefined (satisfied) choice in state 0
		int[] choices = new int[] { UndefinedReason.SATISFIED.getCode(), 0, 0 };
		UndefinedChoicePolicy policy = new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.ALL);
		ConstructInducedModel cim = new ConstructInducedModel().setMode(InducedModelMode.RESTRICT).setReachOnly(false).setUndefinedChoicePolicy(policy);
		MDPSimple<Double> induced = (MDPSimple<Double>) cim.constructInducedModel(mdp, new MDStrategyArray<>(mdp, choices));
		assertEquals(3, induced.getNumChoices(0));
		assertEquals("a", induced.getAction(0, 0));
		assertEquals("a", induced.getAction(0, 1));
		assertEquals("b", induced.getAction(0, 2));
		assertEquals(2.0, induced.getRewards(0).getTransitionReward(0, 0), 1e-12);
		assertEquals(7.0, induced.getRewards(0).getTransitionReward(0, 1), 1e-12);
		assertEquals(11.0, induced.getRewards(0).getTransitionReward(0, 2), 1e-12);
	}

	/**
	 * MDP to test transition rewards: state 0 has choices "a" (to 1 or 2, with probability 0.5 each)
	 * and {@code act2} (to 2 or 1, with probability 0.75 and 0.25). Reward structure "r" has reward 100 for "a",
	 * plus 10 (to 1) or 20 (to 2); and reward 0 for {@code act2}, plus 4 (to 2) and 0 (to 1).
	 * Reward structure "sa" just has the rewards for the choices, "s" just has state rewards.
	 */
	private MDPSimple<Double> buildRewardsMDP(String act2)
	{
		MDPSimple<Double> mdp = new MDPSimple<>(3);
		mdp.addInitialState(0);
		Distribution<Double> distr = new Distribution<>(Evaluator.forDouble());
		distr.add(1, 0.5);
		distr.add(2, 0.5);
		mdp.addActionLabelledChoice(0, distr, "a");
		distr = new Distribution<>(Evaluator.forDouble());
		distr.add(2, 0.75);
		distr.add(1, 0.25);
		mdp.addActionLabelledChoice(0, distr, act2);
		mdp.addActionLabelledChoice(1, dirac(1), "c");
		mdp.addActionLabelledChoice(2, dirac(2), "c");
		addTestRewards(mdp, true);
		return mdp;
	}

	private void addTestRewards(ModelExplicit<Double> model, boolean succ)
	{
		RewardsSimple<Double> rews = new RewardsSimple<>(3);
		rews.setStateReward(0, 1.0);
		rews.setTransitionReward(0, 0, 100.0);
		if (succ) {
			rews.setTransitionSuccReward(0, 0, 0, 10.0);
			rews.setTransitionSuccReward(0, 0, 1, 20.0);
			rews.setTransitionSuccReward(0, 1, 0, 4.0);
		}
		model.addRewards("r", rews);
		rews = new RewardsSimple<>(3);
		rews.setTransitionReward(0, 0, 100.0);
		model.addRewards("sa", rews);
		rews = new RewardsSimple<>(3);
		rews.setStateReward(0, 7.0);
		model.addRewards("s", rews);
	}

	/** Randomised strategy picking the two choices of state 0 with probability 0.2 and 0.8 */
	private MRStrategy<Double> randomised(MDPSimple<Double> mdp)
	{
		MRStrategy<Double> strat = new MRStrategy<>(mdp);
		strat.setChoiceProbability(0, 0, 0.2);
		strat.setChoiceProbability(0, 1, 0.8);
		strat.setChoiceProbability(1, 0, 1.0);
		strat.setChoiceProbability(2, 0, 1.0);
		return strat;
	}

	private ConstructInducedModel construct(InducedModelMode mode)
	{
		return new ConstructInducedModel().setMode(mode).setReachOnly(false);
	}

	/** Check transition {@code i} of state 0 of a DTMC: its successor, probability, action and rewards ("r", "sa") */
	private void checkTransition(DTMCSimple<Double> dtmc, int i, int s2, double prob, String act, double rew, double rewSA)
	{
		assertEquals(s2, dtmc.succ.get(0).get(i));
		assertEquals(prob, dtmc.trans.get(0).get(i), 1e-12);
		assertEquals(act, dtmc.actions.getAction(0, i));
		assertEquals(rew, dtmc.getRewards(0).getTransitionReward(0, i), 1e-12);
		assertEquals(rewSA, dtmc.getRewards(1).getTransitionReward(0, i), 1e-12);
	}

	private void checkStateRewards(Model<Double> induced)
	{
		assertEquals(1.0, induced.getRewards(0).getStateReward(0), 1e-12);
		assertEquals(0.0, induced.getRewards(1).getStateReward(0), 1e-12);
		assertEquals(7.0, induced.getRewards(2).getStateReward(0), 1e-12);
		assertFalse(induced.getRewards(2).hasTransitionRewards());
	}

	@Test
	public void rewardsDeterministic() throws PrismException
	{
		MDPSimple<Double> mdp = buildRewardsMDP("b");
		MDStrategyArray<Double> strat = new MDStrategyArray<>(mdp, new int[] { 0, 0, 0 });
		DTMCSimple<Double> dtmc = (DTMCSimple<Double>) construct(InducedModelMode.REDUCE).constructInducedModel(mdp, strat);
		checkStateRewards(dtmc);
		checkTransition(dtmc, 0, 1, 0.5, "a", 110.0, 100.0);
		checkTransition(dtmc, 1, 2, 0.5, "a", 120.0, 100.0);
		// Still an MDP: rewards for the choice and its successors are separate
		MDPSimple<Double> induced = (MDPSimple<Double>) construct(InducedModelMode.RESTRICT).constructInducedModel(mdp, strat);
		checkStateRewards(induced);
		assertEquals(100.0, induced.getRewards(0).getTransitionReward(0, 0), 1e-12);
		assertEquals(10.0, induced.getRewards(0).getTransitionSuccReward(0, 0, 0), 1e-12);
		assertEquals(20.0, induced.getRewards(0).getTransitionSuccReward(0, 0, 1), 1e-12);
		assertFalse(induced.getRewards(1).hasTransitionSuccRewards());
	}

	@Test
	public void rewardsRandomised() throws PrismException
	{
		MDPSimple<Double> mdp = buildRewardsMDP("b");
		// Transitions with different actions are not merged
		DTMCSimple<Double> dtmc = (DTMCSimple<Double>) construct(InducedModelMode.REDUCE).constructInducedModel(mdp, randomised(mdp));
		checkStateRewards(dtmc);
		assertEquals(4, dtmc.getNumTransitions(0));
		checkTransition(dtmc, 0, 1, 0.1, "a", 110.0, 100.0);
		checkTransition(dtmc, 1, 2, 0.1, "a", 120.0, 100.0);
		checkTransition(dtmc, 2, 2, 0.6, "b", 4.0, 0.0);
		checkTransition(dtmc, 3, 1, 0.2, "b", 0.0, 0.0);
		// The two choices are merged into one, with average rewards for the choice (0.2*100)
		// and for each successor (including those with zero reward)
		MDPSimple<Double> induced = (MDPSimple<Double>) construct(InducedModelMode.RESTRICT).constructInducedModel(mdp, randomised(mdp));
		checkStateRewards(induced);
		assertEquals(1, induced.getNumChoices(0));
		assertEquals(0.3, induced.getChoice(0, 0).get(1), 1e-12);
		assertEquals(0.7, induced.getChoice(0, 0).get(2), 1e-12);
		assertEquals(20.0, induced.getRewards(0).getTransitionReward(0, 0), 1e-12);
		assertEquals((0.1 * 10 + 0.2 * 0) / 0.3, induced.getRewards(0).getTransitionSuccReward(0, 0, 0), 1e-12);
		assertEquals((0.1 * 20 + 0.6 * 4) / 0.7, induced.getRewards(0).getTransitionSuccReward(0, 0, 1), 1e-12);
		assertEquals(20.0, induced.getRewards(1).getTransitionReward(0, 0), 1e-12);
	}

	@Test
	public void rewardsMergedTransitions() throws PrismException
	{
		// All choices are picked, uniformly, and both have action "a", so transitions are merged
		MDPSimple<Double> mdp = buildRewardsMDP("a");
		int[] choices = new int[] { UndefinedReason.SATISFIED.getCode(), 0, 0 };
		UndefinedChoicePolicy policy = new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.ALL);
		DTMCSimple<Double> dtmc = (DTMCSimple<Double>) construct(InducedModelMode.REDUCE).setUndefinedChoicePolicy(policy)
				.constructInducedModel(mdp, new MDStrategyArray<>(mdp, choices));
		checkStateRewards(dtmc);
		assertEquals(2, dtmc.getNumTransitions(0));
		checkTransition(dtmc, 0, 1, 0.375, "a", (0.25 * 110 + 0.125 * 0) / 0.375, 0.25 * 100 / 0.375);
		checkTransition(dtmc, 1, 2, 0.625, "a", (0.25 * 120 + 0.375 * 4) / 0.625, 0.25 * 100 / 0.625);
	}

	/**
	 * Exact MDP where state 0 has three choices, with probability 1/2, 1/4, 1/8 of going to 1 (and otherwise to 2),
	 * reward 1, 2, 3 for the choice and, additionally, 10, 20, 30 if going to 1.
	 */
	private MDPSimple<BigRational> buildExactRewardsMDP(String... acts)
	{
		MDPSimple<BigRational> mdp = new MDPSimple<>(3);
		mdp.setEvaluator(Evaluator.forBigRational());
		mdp.addInitialState(0);
		RewardsSimple<BigRational> rews = new RewardsSimple<>(3);
		rews.setEvaluator(Evaluator.forBigRational());
		for (int j = 0; j < 3; j++) {
			Distribution<BigRational> distr = new Distribution<>(Evaluator.forBigRational());
			BigRational p = new BigRational(1, 2 << j);
			distr.add(1, p);
			distr.add(2, BigRational.ONE.subtract(p));
			mdp.addActionLabelledChoice(0, distr, acts[j]);
			rews.setTransitionReward(0, j, new BigRational(j + 1));
			rews.setTransitionSuccReward(0, j, 0, new BigRational(10 * (j + 1)));
		}
		for (int s = 1; s < 3; s++) {
			Distribution<BigRational> distr = new Distribution<>(Evaluator.forBigRational());
			distr.add(s, BigRational.ONE);
			mdp.addActionLabelledChoice(s, distr, "c");
		}
		mdp.addRewards("r", rews);
		return mdp;
	}

	@Test
	public void rewardsThreeMergedTransitionsExact() throws PrismException
	{
		// DTMC: all choices are picked, uniformly, and have the same action
		MDPSimple<BigRational> mdp = buildExactRewardsMDP("a", "a", "a");
		int[] choices = new int[] { UndefinedReason.SATISFIED.getCode(), 0, 0 };
		UndefinedChoicePolicy policy = new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.ALL);
		DTMCSimple<BigRational> dtmc = (DTMCSimple<BigRational>) construct(InducedModelMode.REDUCE).setUndefinedChoicePolicy(policy)
				.constructInducedModel(mdp, new MDStrategyArray<>(mdp, choices));
		assertEquals(2, dtmc.getNumTransitions(0));
		assertEquals(new BigRational(7, 24), dtmc.trans.get(0).get(0));
		// (1/2*11 + 1/4*22 + 1/8*33) / (7/8) and (1/2*1 + 3/4*2 + 7/8*3) / (17/8)
		assertEquals(new BigRational(121, 7), dtmc.getRewards(0).getTransitionReward(0, 0));
		assertEquals(new BigRational(37, 17), dtmc.getRewards(0).getTransitionReward(0, 1));
		// MDP: a randomised strategy merges the choices
		mdp = buildExactRewardsMDP("a", "b", "d");
		MRStrategy<BigRational> strat = new MRStrategy<>(mdp);
		for (int j = 0; j < 3; j++) {
			strat.setChoiceProbability(0, j, new BigRational(1, 3));
		}
		strat.setChoiceProbability(1, 0, BigRational.ONE);
		strat.setChoiceProbability(2, 0, BigRational.ONE);
		Model<BigRational> induced = construct(InducedModelMode.RESTRICT).constructInducedModel(mdp, strat);
		assertEquals(1, ((MDPSimple<BigRational>) induced).getNumChoices(0));
		// (1+2+3)/3, then (1/2*10 + 1/4*20 + 1/8*30) / (7/8)
		assertEquals(new BigRational(2), induced.getRewards(0).getTransitionReward(0, 0));
		assertEquals(new BigRational(110, 7), induced.getRewards(0).getTransitionSuccReward(0, 0, 0));
		assertEquals(BigRational.ZERO, induced.getRewards(0).getTransitionSuccReward(0, 0, 1));
	}

	@Test
	public void rewardsZeroProbabilityTransition() throws PrismException
	{
		// The probability of the first transition of "a" becomes 0 (due to underflow) when multiplied by
		// that of the choice, so the transition is omitted, and rewards for later ones need to match this
		MDPSimple<Double> mdp = new MDPSimple<>(3);
		mdp.addInitialState(0);
		Distribution<Double> distr = new Distribution<>(Evaluator.forDouble());
		distr.add(1, 1e-200);
		distr.add(2, 1.0);
		mdp.addActionLabelledChoice(0, distr, "a");
		mdp.addActionLabelledChoice(0, dirac(1), "b");
		mdp.addActionLabelledChoice(1, dirac(1), "c");
		mdp.addActionLabelledChoice(2, dirac(2), "c");
		RewardsSimple<Double> rews = new RewardsSimple<>(3);
		rews.setTransitionSuccReward(0, 0, 0, 10.0);
		rews.setTransitionSuccReward(0, 0, 1, 20.0);
		rews.setTransitionSuccReward(0, 1, 0, 30.0);
		mdp.addRewards("r", rews);
		MRStrategy<Double> strat = new MRStrategy<>(mdp);
		strat.setChoiceProbability(0, 0, 1e-200);
		strat.setChoiceProbability(0, 1, 1.0);
		strat.setChoiceProbability(1, 0, 1.0);
		strat.setChoiceProbability(2, 0, 1.0);
		DTMCSimple<Double> dtmc = (DTMCSimple<Double>) construct(InducedModelMode.REDUCE).constructInducedModel(mdp, strat);
		assertEquals(2, dtmc.getNumTransitions(0));
		assertEquals(2, dtmc.succ.get(0).get(0));
		assertEquals(20.0, dtmc.getRewards(0).getTransitionReward(0, 0), 1e-12);
		assertEquals(1, dtmc.succ.get(0).get(1));
		assertEquals(30.0, dtmc.getRewards(0).getTransitionReward(0, 1), 1e-12);
	}

	@Test
	public void rewardsWithMemory() throws PrismException
	{
		// "a" in the first step, then "c": successors are added to the product as they are found
		MDPSimple<Double> mdp = buildRewardsMDP("b");
		FMDStrategyStep<Double> strat = new FMDStrategyStep<>(mdp, 1);
		strat.setStepChoices(0, new int[] { 0, 0, 0 });
		strat.setTail(new MDStrategyArray<>(mdp, new int[] { 1, 0, 0 }));
		DTMCSimple<Double> dtmc = (DTMCSimple<Double>) new ConstructStrategyProduct().setMode(InducedModelMode.REDUCE).constructProductModel(mdp, strat);
		checkStateRewards(dtmc);
		checkTransition(dtmc, 0, 1, 0.5, "a", 110.0, 100.0);
		checkTransition(dtmc, 1, 2, 0.5, "a", 120.0, 100.0);
	}

	/** Interval version of {@link #buildRewardsMDP}, optionally without transition successor rewards */
	private IMDPSimple<Double> buildRewardsIMDP(String act2, boolean succ)
	{
		IMDPSimple<Double> imdp = new IMDPSimple<>(3);
		imdp.setAllowDupes(true);
		imdp.addInitialState(0);
		for (String act : new String[] { "a", act2 }) {
			Distribution<Interval<Double>> distr = new Distribution<>(Evaluator.forDoubleInterval());
			distr.add(1, new Interval<>(0.25, 0.75));
			distr.add(2, new Interval<>(0.25, 0.75));
			imdp.addActionLabelledChoice(0, distr, act);
		}
		for (int s = 1; s < 3; s++) {
			Distribution<Interval<Double>> distr = new Distribution<>(Evaluator.forDoubleInterval());
			distr.add(s, new Interval<>(1.0, 1.0));
			imdp.addActionLabelledChoice(s, distr, "c");
		}
		addTestRewards(imdp, succ);
		return imdp;
	}

	@Test
	public void rewardsIntervals() throws PrismException
	{
		// Without successor rewards, transition rewards are added to state rewards for an IDTMC
		// (as needed to solve it), whereas those for an IMDP stay with the choice
		IMDPSimple<Double> imdp = buildRewardsIMDP("b", false);
		MDStrategyArray<Double> strat = new MDStrategyArray<>(imdp, new int[] { 0, 0, 0 });
		Model<Double> induced = construct(InducedModelMode.REDUCE).constructInducedModel(imdp, strat);
		assertFalse(induced.getRewards(0).hasTransitionRewards());
		assertEquals(101.0, induced.getRewards(0).getStateReward(0), 1e-12);
		induced = construct(InducedModelMode.RESTRICT).constructInducedModel(imdp, strat);
		assertEquals(1.0, induced.getRewards(0).getStateReward(0), 1e-12);
		assertEquals(100.0, induced.getRewards(0).getTransitionReward(0, 0), 1e-12);
		// With successor rewards, there is no expected value, so they stay with the transitions
		imdp = buildRewardsIMDP("b", true);
		strat = new MDStrategyArray<>(imdp, new int[] { 0, 0, 0 });
		induced = construct(InducedModelMode.REDUCE).constructInducedModel(imdp, strat);
		assertEquals(1.0, induced.getRewards(0).getStateReward(0), 1e-12);
		assertEquals(110.0, induced.getRewards(0).getTransitionReward(0, 0), 1e-12);
		assertEquals(120.0, induced.getRewards(0).getTransitionReward(0, 1), 1e-12);
		assertEquals(100.0, induced.getRewards(1).getStateReward(0), 1e-12);
		induced = construct(InducedModelMode.RESTRICT).constructInducedModel(imdp, strat);
		assertEquals(100.0, induced.getRewards(0).getTransitionReward(0, 0), 1e-12);
		assertEquals(10.0, induced.getRewards(0).getTransitionSuccReward(0, 0, 0), 1e-12);
		assertEquals(20.0, induced.getRewards(0).getTransitionSuccReward(0, 0, 1), 1e-12);
	}

	@Test
	public void rewardsIntervalsMerged() throws PrismException
	{
		// Transitions with different rewards are merged, but cannot be averaged for intervals
		IMDPSimple<Double> imdp = buildRewardsIMDP("a", true);
		int[] choices = new int[] { UndefinedReason.SATISFIED.getCode(), 0, 0 };
		UndefinedChoicePolicy policy = new UndefinedChoicePolicy().set(UndefinedReason.SATISFIED, Resolution.ALL);
		assertThrows(PrismNotSupportedException.class, () -> construct(InducedModelMode.REDUCE).setUndefinedChoicePolicy(policy)
				.constructInducedModel(imdp, new MDStrategyArray<>(imdp, choices)));
		// But this is fine if the rewards are the same
		RewardsSimple<Double> rews = (RewardsSimple<Double>) imdp.getRewards(0);
		rews.setTransitionReward(0, 1, 100.0);
		rews.setTransitionSuccReward(0, 1, 0, 10.0);
		rews.setTransitionSuccReward(0, 1, 1, 20.0);
		Model<Double> induced = construct(InducedModelMode.REDUCE).setUndefinedChoicePolicy(policy)
				.constructInducedModel(imdp, new MDStrategyArray<>(imdp, choices));
		assertEquals(110.0, induced.getRewards(0).getTransitionReward(0, 0), 1e-12);
		assertEquals(120.0, induced.getRewards(0).getTransitionReward(0, 1), 1e-12);
	}

	@Test
	public void stateMapMemoryless() throws PrismException
	{
		// Choice "b" in state 0 goes to 3, so (reachable) induced states are 0, 3
		MDPSimple<Double> mdp = buildMDP();
		ConstructInducedModel cim = new ConstructInducedModel().setMode(InducedModelMode.REDUCE).setReachOnly(true).setStoreStateMap(true);
		Model<Double> induced = cim.constructInducedModel(mdp, new MDStrategyArray<>(mdp, new int[] { 2, 0, 0, 0 }));
		assertEquals(2, induced.getNumStates());
		assertEquals(0, cim.getOriginalState(0));
		assertEquals(3, cim.getOriginalState(1));
		// Not stored unless requested
		ConstructInducedModel cimNoMap = new ConstructInducedModel().setMode(InducedModelMode.REDUCE);
		cimNoMap.constructInducedModel(mdp, new MDStrategyArray<>(mdp, new int[] { 2, 0, 0, 0 }));
		assertThrows(IllegalStateException.class, () -> cimNoMap.getOriginalState(0));
	}

	@Test
	public void stateMapFiniteMemory() throws PrismException
	{
		// Chain 0 -> 1 -> 2 (self-loop), plus an unreachable state 3;
		// a step-bounded strategy with k=2 gives product states (0,0), (1,1), (2,2)
		MDPSimple<Double> mdp = new MDPSimple<>(4);
		mdp.addInitialState(0);
		mdp.addActionLabelledChoice(0, dirac(1), null);
		mdp.addActionLabelledChoice(1, dirac(2), null);
		mdp.addActionLabelledChoice(2, dirac(2), null);
		mdp.addActionLabelledChoice(3, dirac(3), null);
		FMDStrategyStep<Double> strat = new FMDStrategyStep<>(mdp, 2);
		strat.setStepChoices(0, new int[] { 0, 0, 0, 0 });
		strat.setStepChoices(1, new int[] { 0, 0, 0, 0 });
		strat.setTail(new MDStrategyArray<>(mdp, new int[] { 0, 0, 0, 0 }));
		ConstructStrategyProduct csp = new ConstructStrategyProduct().setMode(InducedModelMode.REDUCE).setStoreStateMap(true);
		Model<Double> prod = csp.constructProductModel(mdp, strat);
		assertEquals(3, prod.getNumStates());
		for (int i = 0; i < 3; i++) {
			assertEquals(i, csp.getOriginalState(i));
			assertEquals(i, csp.getMemory(i));
		}
	}
}

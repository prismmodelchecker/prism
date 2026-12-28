package simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import parser.State;
import parser.ast.ModulesFile;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.PrismLangException;

/**
 * Tests for state-action-state rewards in the modelling language,
 * i.e., transition reward items that refer to primed variables (x').
 */
public class TransitionSuccRewardsTest
{
	private static final String MODULE = "module M x : [0..2] init 0; [a] x=0 -> 0.5:(x'=1) + 0.5:(x'=2); [] x>0 -> true; endmodule\n";

	private static final Prism prism = new Prism(new PrismDevNullLog());

	private static ModulesFile parse(String rewards) throws PrismException
	{
		return prism.parseModelString("mdp\n" + MODULE + rewards);
	}

	private static State state(int x)
	{
		return new State(1).setValue(0, x);
	}

	@Test
	public void flags() throws PrismException
	{
		ModulesFile mf = parse("rewards \"sa\" [a] true : 1; endrewards\n"
				+ "rewards \"sas\" [a] true : x'; endrewards\n"
				+ "rewards \"both\" [a] x'=1 : 2; [a] true : 3; x=0 : 4; endrewards\n");
		assertTrue(mf.rewardStructHasTransitionRewards(0));
		assertFalse(mf.rewardStructHasTransitionSuccRewards(0));
		assertFalse(mf.rewardStructHasTransitionRewards(1));
		assertTrue(mf.rewardStructHasTransitionSuccRewards(1));
		assertTrue(mf.rewardStructHasTransitionRewards(2));
		assertTrue(mf.rewardStructHasTransitionSuccRewards(2));
		assertTrue(mf.rewardStructHasStateRewards(2));
		assertTrue(mf.getRewardStruct(2).getRewardStructItem(0).isTransitionSuccReward());
		assertFalse(mf.getRewardStruct(2).getRewardStructItem(1).isTransitionSuccReward());
		assertFalse(mf.getRewardStruct(2).getRewardStructItem(2).isTransitionSuccReward());
	}

	@Test
	public void rewardLookups() throws PrismException
	{
		ModulesFile mf = parse("rewards [a] x'=1 : 2; [a] true : 3*x'; [a] true : 5; [] true : x'; x=0 : 7; endrewards\n");
		ModulesFileModelGenerator<?> modelGen = ModulesFileModelGenerator.create(mf, prism);
		// State-action rewards only include items without primes
		assertEquals(5.0, modelGen.getStateActionReward(0, state(0), "a"));
		assertEquals(7.0, modelGen.getStateReward(0, state(0)));
		// State-action-state rewards only include items with primes
		assertEquals(5.0, modelGen.getStateActionStateReward(0, state(0), "a", state(1)));
		assertEquals(6.0, modelGen.getStateActionStateReward(0, state(0), "a", state(2)));
		assertEquals(1.0, modelGen.getStateActionStateReward(0, state(1), null, state(1)));
	}

	@Test
	public void formulas() throws PrismException
	{
		// Items are also state-action-state rewards if the primed variables are in formulas (or formulas used by these)
		ModulesFile mf = parse("formula next = x'; formula twice = 2*next; formula one = next=1; formula now = x;\n"
				+ "rewards [a] one : 2; [a] true : twice; [a] true : 5+now; endrewards\n");
		assertTrue(mf.getRewardStruct(0).getRewardStructItem(0).isTransitionSuccReward());
		assertTrue(mf.getRewardStruct(0).getRewardStructItem(1).isTransitionSuccReward());
		assertFalse(mf.getRewardStruct(0).getRewardStructItem(2).isTransitionSuccReward());
		ModulesFileModelGenerator<?> modelGen = ModulesFileModelGenerator.create(mf, prism);
		assertEquals(5.0, modelGen.getStateActionReward(0, state(0), "a"));
		assertEquals(4.0, modelGen.getStateActionStateReward(0, state(0), "a", state(1)));
		assertEquals(4.0, modelGen.getStateActionStateReward(0, state(0), "a", state(2)));
	}

	@Test
	public void negativeRewards() throws PrismException
	{
		ModulesFile mf = parse("rewards [a] true : 1-x'; endrewards\n");
		ModulesFileModelGenerator<?> modelGen = ModulesFileModelGenerator.create(mf, prism);
		assertThrows(PrismLangException.class, () -> modelGen.getStateActionStateReward(0, state(0), "a", state(2)));
		assertEquals(-1.0, modelGen.getStateActionStateReward(0, state(0), "a", state(2), true));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"rewards x'=1 : 1; endrewards           | Primed variables are only allowed in updates and transition rewards",
			"rewards true : x'; endrewards          | Primed variables are only allowed in updates and transition rewards",
			"rewards [a] true : unif([0..1]); endrewards | Distributions are only allowed in updates",
			"rewards [a] true : N'; endrewards      | Only variables can be primed, not constant N",
			"formula f = N'; rewards [a] true : f; endrewards | Only variables can be primed, not constant N",
			"formula f = x'; rewards true : f; endrewards | Primed variables are only allowed in updates and transition rewards",
	})
	public void errors(String rewards, String message)
	{
		PrismLangException e = assertThrows(PrismLangException.class, () -> parse("const int N = 1;\n" + rewards + "\n"));
		assertTrue(e.getMessage().contains(message), e.getMessage());
	}
}

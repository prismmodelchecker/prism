package symbolic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import parser.State;
import parser.ast.DeclarationInt;
import parser.ast.DeclarationType;
import parser.ast.Expression;
import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import parser.type.Type;
import parser.type.TypeInt;
import prism.ModelGenerator;
import prism.ModelType;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.RewardGenerator;
import simulator.ModulesFileModelGenerator;

/**
 * Tests for rewards from a {@link ModelGenerator}, in all engines.
 */
public class ModelGeneratorRewardsTest
{
	/**
	 * DTMC going through states 0, 1, 2 (with a self-loop on 2). Reward structures "state" and "trans"
	 * have (state or transition) reward -2 for state 1, and 1 for other states.
	 */
	private static class TestGenerator implements ModelGenerator<Double>, RewardGenerator<Double>
	{
		private State state;

		@Override
		public ModelType getModelType()
		{
			return ModelType.DTMC;
		}

		@Override
		public List<String> getVarNames()
		{
			return Arrays.asList("x");
		}

		@Override
		public List<Type> getVarTypes()
		{
			return Arrays.asList(TypeInt.getInstance());
		}

		@Override
		public DeclarationType getVarDeclarationType(int i)
		{
			return new DeclarationInt(Expression.Int(0), Expression.Int(2));
		}

		@Override
		public State getInitialState()
		{
			return new State(1).setValue(0, 0);
		}

		@Override
		public void exploreState(State exploreState)
		{
			state = exploreState;
		}

		@Override
		public int getNumChoices()
		{
			return 1;
		}

		@Override
		public int getNumTransitions(int i)
		{
			return 1;
		}

		@Override
		public Object getTransitionAction(int i, int offset)
		{
			return "a";
		}

		@Override
		public Double getTransitionProbability(int i, int offset)
		{
			return 1.0;
		}

		@Override
		public State computeTransitionTarget(int i, int offset)
		{
			return new State(1).setValue(0, Math.min(2, (Integer) state.varValues[0] + 1));
		}

		@Override
		public List<String> getRewardStructNames()
		{
			return Arrays.asList("state", "trans");
		}

		private Double getReward(State state, boolean allowNegative) throws PrismException
		{
			double rew = (Integer) state.varValues[0] == 1 ? -2.0 : 1.0;
			if (!allowNegative && rew < 0) {
				throw new PrismException("Reward is negative (" + rew + ")");
			}
			return rew;
		}

		@Override
		public Double getStateReward(int r, State state, boolean allowNegative) throws PrismException
		{
			return r == 0 ? getReward(state, allowNegative) : 0.0;
		}

		@Override
		public Double getStateActionReward(int r, State state, Object action, boolean allowNegative) throws PrismException
		{
			return r == 1 ? getReward(state, allowNegative) : 0.0;
		}
	}

	private Prism prism;

	/**
	 * The symbolic engines need native code: skip the tests if it cannot be loaded.
	 */
	@BeforeEach
	public void initialise() throws PrismException
	{
		try {
			System.loadLibrary("prism");
		} catch (UnsatisfiedLinkError e) {
			assumeFalse(true, e.getMessage());
		}
		prism = new Prism(new PrismDevNullLog());
		prism.initialise();
	}

	@AfterEach
	public void closeDown()
	{
		if (prism != null) {
			prism.closeDown(false);
		}
	}

	private double check(int engine, String property) throws PrismException
	{
		prism.setEngine(engine);
		prism.loadModelGenerator(new TestGenerator());
		PropertiesFile propertiesFile = prism.parsePropertiesString(property);
		return ((Number) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult()).doubleValue();
	}

	/**
	 * Check a property for a PRISM model, in all engines, both directly and via a model generator.
	 */
	private void checkAll(double expected, String model, String property) throws PrismException
	{
		ModulesFile modulesFile = prism.parseModelString(model);
		PropertiesFile propertiesFile = prism.parsePropertiesString(modulesFile, property);
		for (int engine : new int[] { Prism.EXPLICIT, Prism.MTBDD, Prism.SPARSE, Prism.HYBRID }) {
			prism.setEngine(engine);
			for (boolean gen : new boolean[] { false, true }) {
				if (gen) {
					prism.loadModelGenerator(ModulesFileModelGenerator.create(modulesFile, prism));
				} else {
					prism.loadPRISMModel(modulesFile);
				}
				double res = ((Number) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult()).doubleValue();
				assertEquals(expected, res, 1e-6, "engine " + engine + (gen ? ", generator: " : ": ") + model);
			}
		}
	}

	/**
	 * Transitions with the same source and target: rewards are not counted twice
	 * within a choice and, for Markov chains, are averaged over actions.
	 */
	@Test
	public void duplicateTransitions() throws PrismException
	{
		String vars = "module m s:[0..2] init 0; ";
		String rewards = "endmodule rewards [a] true : 1; [b] true : 3; endrewards";
		String loop = "[c] s>0 -> true; [b] false -> true; ";
		// Same choice
		checkAll(1, "dtmc " + vars + "[a] s=0 -> 1/2:(s'=1) + 1/2:(s'=1); " + loop + rewards, "R=? [ C<=1 ]");
		checkAll(1, "dtmc " + vars + "[a] s=0 -> 1/4:(s'=1) + 1/2:(s'=2) + 1/4:(s'=1); " + loop + rewards, "R=? [ C<=1 ]");
		checkAll(1, "ctmc " + vars + "[a] s=0 -> 2:(s'=1) + 3:(s'=1); " + loop + rewards, "R=? [ F s=1 ]");
		String mdp = "mdp " + vars + "[a] s=0 -> 1/2:(s'=1) + 1/2:(s'=1); [b] s=0 -> 1/2:(s'=1) + 1/2:(s'=1); " + loop + rewards;
		checkAll(1, mdp, "Rmin=? [ C<=1 ]");
		checkAll(3, mdp, "Rmax=? [ C<=1 ]");
		// Different choices (for Markov chains, the average, weighted by probability/rate)
		checkAll(2, "dtmc " + vars + "[a] s=0 -> (s'=1); [b] s=0 -> (s'=1); " + loop + rewards, "R=? [ C<=1 ]");
		checkAll(2.5, "ctmc " + vars + "[a] s=0 -> 1:(s'=1); [b] s=0 -> 3:(s'=1); " + loop + rewards, "R=? [ F s=1 ]");
		checkAll(2.5, "ctmc " + vars + "[a] s=0 -> 1:(s'=1); [b] s=0 -> 1:(s'=1) + 2:(s'=1); " + loop + rewards, "R=? [ F s=1 ]");
	}

	/**
	 * Transitions in the same choice of a Markov chain can have different actions.
	 */
	@Test
	public void differentActions() throws PrismException
	{
		for (int engine : new int[] { Prism.EXPLICIT, Prism.MTBDD, Prism.SPARSE, Prism.HYBRID }) {
			for (boolean sameTarget : new boolean[] { false, true }) {
				prism.setEngine(engine);
				prism.loadModelGenerator(new TestGenerator()
				{
					@Override
					public int getNumTransitions(int i)
					{
						return 2;
					}

					@Override
					public Object getTransitionAction(int i, int offset)
					{
						return offset == 0 ? "a" : "b";
					}

					@Override
					public Double getTransitionProbability(int i, int offset)
					{
						return offset == 0 ? 0.25 : 0.75;
					}

					@Override
					public State computeTransitionTarget(int i, int offset)
					{
						return new State(1).setValue(0, sameTarget || offset == 0 ? 2 : 1);
					}

					@Override
					public Double getStateActionReward(int r, State state, Object action, boolean allowNegative)
					{
						return r == 0 ? 0.0 : "a".equals(action) ? 1.0 : 3.0;
					}
				});
				PropertiesFile propertiesFile = prism.parsePropertiesString("R{\"trans\"}=? [ C<=1 ]");
				double res = ((Number) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult()).doubleValue();
				assertEquals(2.5, res, 1e-6, "engine " + engine + ", same target: " + sameTarget);
			}
		}
	}

	@Test
	public void negativeRewards() throws PrismException
	{
		for (int engine : new int[] { Prism.EXPLICIT, Prism.MTBDD, Prism.SPARSE, Prism.HYBRID }) {
			assertEquals(1.0, check(engine, "P=? [ F x=2 ]"), 1e-9);
			assertEquals(-2.0, check(engine, "R{\"state\"}=? [ I=1 ]"), 1e-9);
			assertEquals(0.0, check(engine, "R{\"trans\"}=? [ I=1 ]"), 1e-9);
			for (String r : new String[] { "state", "trans" }) {
				PrismException e = assertThrows(PrismException.class, () -> check(engine, "R{\"" + r + "\"}=? [ F x=2 ]"));
				assertTrue(e.getMessage().contains("negative (-2.0)"), e.getMessage());
			}
		}
	}
}

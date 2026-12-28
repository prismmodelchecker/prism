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
import parser.ast.PropertiesFile;
import parser.type.Type;
import parser.type.TypeInt;
import prism.ModelGenerator;
import prism.ModelType;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.RewardGenerator;

/**
 * Tests for negative rewards from a {@link ModelGenerator}: these are allowed
 * when building the model, and only an error for properties that accumulate rewards.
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

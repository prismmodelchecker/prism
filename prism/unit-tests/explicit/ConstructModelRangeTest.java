package explicit;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import parser.State;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.TestModelGenerator;

/**
 * Tests for the check in {@link ConstructModel} that the values of variables in states
 * from a model generator are within their declared ranges.
 */
public class ConstructModelRangeTest
{
	/**
	 * A random walk on x in [0..n] whose generator steps from n to n+1 (out of range).
	 */
	private static class OverflowingModelGenerator extends TestModelGenerator
	{
		public OverflowingModelGenerator(int n)
		{
			super(n);
		}

		@Override
		public State computeTransitionTarget(int i, int offset) throws PrismException
		{
			if (x == n) {
				State s = new State(1);
				s.varValues[0] = n + 1;
				return s;
			}
			return super.computeTransitionTarget(i, offset);
		}
	}

	@Test
	public void statesInRangeAreAccepted() throws PrismException
	{
		ConstructModel constructModel = new ConstructModel(new Prism(new PrismDevNullLog()));
		assertEquals(5, constructModel.constructModel(new TestModelGenerator(4)).getNumStates());
	}

	@Test
	public void stateOutOfRangeIsAnError() throws PrismException
	{
		ConstructModel constructModel = new ConstructModel(new Prism(new PrismDevNullLog()));
		PrismException e = assertThrows(PrismException.class, () -> constructModel.constructModel(new OverflowingModelGenerator(4)));
		assertEquals("Value 5 of variable x is out of range [0..4] in state (x=5), a successor of state (x=4)", e.getMessage());
	}
}

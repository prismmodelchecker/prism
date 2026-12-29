package symbolic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import parser.State;
import prism.NativeLibrary;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import symbolic.model.Model;
import symbolic.states.StateListMTBDD;

/**
 * Finding the index of a state, from the values of its variables, in a symbolically stored set of states.
 */
public class StateIndexLookUpTest
{
	private Prism prism;

	@BeforeEach
	public void setUp() throws PrismException
	{
		try {
			NativeLibrary.check();
		} catch (PrismException e) {
			assumeFalse(true, e.getMessage());
		}
		prism = new Prism(new PrismDevNullLog());
		prism.setEngine(Prism.SPARSE);
	}

	@AfterEach
	public void closeDown()
	{
		if (prism != null) {
			prism.closeDown(true);
		}
	}

	/**
	 * Look up every state of a model with variables s:[0..7] and t:[0..3], reachable or not.
	 */
	private void check(String init, String command, int numReachable) throws PrismException
	{
		prism.loadPRISMModel(prism.parseModelString("dtmc\nmodule m " + init + " " + command + " endmodule\n"));
		prism.buildModel();
		StateListMTBDD reach = (StateListMTBDD) ((Model) prism.getBuiltModel()).getReachableStates();
		// States are listed in order of their index
		List<State> states = reach.getAsListOfStates();
		assertEquals(numReachable, states.size());
		for (int s = 0; s <= 7; s++) {
			for (int t = 0; t <= 3; t++) {
				State state = new State(2).setValue(0, s).setValue(1, t);
				assertEquals(states.indexOf(state), reach.getIndexOfState(state), state + " in " + states);
			}
		}
	}

	/**
	 * Models with a single state, i.e., each path through the BDD.
	 */
	@Test
	public void testOneState() throws PrismException
	{
		for (int s = 0; s <= 7; s++) {
			for (int t = 0; t <= 3; t++) {
				check("s:[0..7] init " + s + "; t:[0..3] init " + t + ";", "[] true -> true;", 1);
			}
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "s:[0..7] init 4; t:[0..3] init 0;", "s:[0..7] init 7; t:[0..3] init 3;", "s:[0..7] init 0; t:[0..3] init 1;" })
	public void testSeveralStates(String init) throws PrismException
	{
		// The initial state, and 5 others
		check(init, "[] true -> 0.2:(s'=1)&(t'=2) + 0.2:(s'=2)&(t'=2) + 0.2:(s'=4)&(t'=3) + 0.2:(s'=6)&(t'=0) + 0.2:(s'=6)&(t'=1);", 6);
	}

	@Test
	public void testAllStates() throws PrismException
	{
		check("s:[0..7] init 5; t:[0..3] init 2;", "[] true -> 0.5:(s'=mod(s+1,8)) + 0.5:(t'=mod(t+1,4));", 32);
	}
}

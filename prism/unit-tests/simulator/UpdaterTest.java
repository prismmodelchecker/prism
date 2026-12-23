package simulator;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import parser.State;
import parser.VarList;
import parser.ast.ModulesFile;
import prism.Evaluator;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.PrismLangException;

/**
 * Tests for the transitions that {@link Updater} computes from the (new) update syntax:
 * primed variables on right-hand sides (in values, weights and conditions),
 * and distributions in the branches of ?:.
 */
public class UpdaterTest
{
	private Prism prism = new Prism(new PrismDevNullLog());

	/**
	 * Compute the transitions from the initial state of a model,
	 * as a map from target states (as strings) to probabilities/rates, summed.
	 */
	private Map<String, Double> transitions(String model) throws PrismException
	{
		return transitionsAndUpdates(model, null);
	}

	private Map<String, Double> transitionsAndUpdates(String model, Map<String, String> updateStrings) throws PrismException
	{
		ModulesFile mf = prism.parseModelString(model);
		VarList varList = mf.createVarList();
		Updater<Double> updater = new Updater<>(mf, varList, Evaluator.forDouble(), prism);
		TransitionList<Double> tl = new TransitionList<>(Evaluator.forDouble());
		State init = mf.getDefaultInitialState();
		updater.calculateTransitions(init, tl);
		Map<String, Double> map = new TreeMap<>();
		for (int i = 0; i < tl.getNumTransitions(); i++) {
			String target = tl.computeTransitionTarget(i, init, varList).toString();
			map.merge(target, tl.getTransitionProbability(i), Double::sum);
			if (updateStrings != null) {
				updateStrings.put(target, tl.getTransitionUpdateString(i, init));
			}
		}
		return map;
	}

	private static String model(String type, String cmds)
	{
		return type + "\nmodule M\n x:[0..3] init 0; y:[0..3] init 0;\n" + cmds + "\nendmodule\n";
	}

	private static void assertTransitions(Map<String, Double> map, Object... targetsAndProbs)
	{
		assertEquals(targetsAndProbs.length / 2, map.size(), map.toString());
		for (int i = 0; i < targetsAndProbs.length; i += 2) {
			Double p = map.get(targetsAndProbs[i]);
			assertNotNull(p, "missing target " + targetsAndProbs[i] + " in " + map);
			assertEquals(((Number) targetsAndProbs[i + 1]).doubleValue(), p, 1e-12, targetsAndProbs[i].toString());
		}
	}

	@Test
	public void primedValuesInDependencyOrder() throws PrismException
	{
		// y' needs x' (assigned after it): assignments are evaluated in dependency order
		assertTransitions(transitions(model("dtmc", "[] true -> y'=x'+1 & x'=2;")), "(2,3)", 1);
		assertTransitions(transitions(model("dtmc", "[] true -> 0.5:(y'=x'+1)&(x'=1) + 0.5:(x'=y'+1)&(y'=2);")), "(1,2)", 0.5, "(3,2)", 0.5);
		// A primed variable that is not assigned refers to its current (= next) value
		assertTransitions(transitions(model("dtmc", "[] true -> x'=y'+1;")), "(1,0)", 1);
		// Each outcome of a distribution
		assertTransitions(transitions(model("dtmc", "[] true -> x' = 0.25:1 + 0.75:2 & y'=x';")), "(1,1)", 0.25, "(2,2)", 0.75);
	}

	@Test
	public void primedValuesAcrossModules() throws PrismException
	{
		String m = "mdp\nmodule M\n x:[0..3] init 0;\n [a] true -> x' = 0.5:1 + 0.5:2;\nendmodule\n"
				+ "module N\n y:[0..3] init 0;\n [a] true -> y'=x'+1;\nendmodule\n";
		assertTransitions(transitions(m), "(1,2)", 0.5, "(2,3)", 0.5);
	}

	@Test
	public void primedWeightsAndConditions() throws PrismException
	{
		// The distribution of y depends on the sampled value of x
		assertTransitions(transitions(model("dtmc", "[] true -> ((x'=0 ? 0.2 : 0.6):(y'=1) + (x'=0 ? 0.8 : 0.4):(y'=0)) & x' = 0.5:0 + 0.5:1;")),
				"(0,0)", 0.4, "(0,1)", 0.1, "(1,0)", 0.2, "(1,1)", 0.3);
		// Condition of ?: on a primed variable, with a distribution in a branch
		assertTransitions(transitions(model("dtmc", "[] true -> y' = x'=1 ? (0.5:2 + 0.5:3) : 0 & x' = 0.25:1 + 0.75:2;")),
				"(1,2)", 0.125, "(1,3)", 0.125, "(2,0)", 0.75);
	}

	@Test
	public void distributionsInConditionals() throws PrismException
	{
		assertTransitions(transitions(model("dtmc", "[] true -> x' = x=0 ? (0.25:1 + 0.75:2) : 3;")), "(1,0)", 0.25, "(2,0)", 0.75);
		assertTransitions(transitions(model("dtmc", "[] true -> x' = x=1 ? (0.25:1 + 0.75:2) : 3;")), "(3,0)", 1);
		// Nested, and as a term of a distribution
		assertTransitions(transitions(model("dtmc", "[] true -> x' = 0.5:(x=0 ? (0.5:1 + 0.5:2) : 0) + 0.5:3;")), "(1,0)", 0.25, "(2,0)", 0.25, "(3,0)", 0.5);
		// CTMC: the rate is split
		assertTransitions(transitions(model("ctmc", "[] x=0 -> 4:(x' = y=0 ? (0.25:1 + 0.75:2) : 3);")), "(1,0)", 1, "(2,0)", 3);
	}

	@Test
	public void updateStringsUseNextValues() throws PrismException
	{
		Map<String, String> strings = new TreeMap<>();
		transitionsAndUpdates(model("dtmc", "[] true -> y'=x'+1 & x'=2;"), strings);
		assertEquals("y'=3, x'=2", strings.get("(2,3)"));
	}

	@Test
	public void errors() throws PrismException
	{
		String[][] cases = {
				{ "[] true -> x'=y' & y'=x';", "Cyclic dependency between primed variables in update" },
				// (each operand of & is taken as a whole, whichever terms/branches are used)
				{ "[] true -> (x'=x=0 ? 1 : y') & (y'=x=0 ? x' : 1);", "Cyclic dependency between primed variables in update" },
				{ "[] true -> (x=0 ? (x'=1) : (x'=y')) & (x=0 ? (y'=x') : (y'=1));", "Cyclic dependency between primed variables in update" },
				{ "[] true -> (0.5:(x'=1) + 0.5:(x'=y')) & (y'=x');", "Cyclic dependency between primed variables in update" },
				{ "[] true -> 0.5:(x'=1) + 0.5:((x'=y') & (y'=x'));", "Cyclic dependency between primed variables in update" },
				{ "[] true -> (x',y') = (1,x');", "the value of an assignment refers to a variable whose next value it determines" },
				{ "[] true -> x'=min(x'+1,3);", "Cyclic dependency between primed variables" },
				{ "[] true -> (x'=0 ? 0.5 : 0.5):(x'=1) + 0.5:(x'=2);", "Cyclic dependency: a probability/rate, condition or range" },
				{ "[] true -> (y'=0 ? 0.5 : 0.5):(x'=1) + 0.5:(x'=2);", "must be assigned by the same command" },
				{ "[] true -> x' = (0.5:1 + 0.5:2) + 1;", "Distributions can only appear" },
				{ "[] true -> x'=y'+4;", "Value 4 of variable x is out of range [0..3] in state (x=0,y=0) (\"(x'=y'+4)\", line 4" },
				{ "[] true -> x'=x-1;", "Value -1 of variable x is out of range [0..3]" },
				{ "[] true -> 0.5:(x'=1) + 0.5:(y'=x+5);", "Value 5 of variable y is out of range [0..3]" },
				{ "[] true -> x'=unif([2..4]);", "Value 4 of variable x is out of range [0..3]" },
				{ "[] true -> y'=2 & x'=y'*2;", "Value 4 of variable x is out of range [0..3]" },
		};
		for (String[] c : cases) {
			PrismLangException e = assertThrows(PrismLangException.class, () -> transitions(model("dtmc", c[0])), c[0]);
			assertTrue(e.getMessage().contains(c[1]), c[0] + ": " + e.getMessage());
		}
		// Values at the ends of the range are fine, and outcomes with probability 0 are not checked
		assertTransitions(transitions(model("dtmc", "[] true -> 0.5:(x'=3) + 0.5:(x'=0);")), "(3,0)", 0.5, "(0,0)", 0.5);
		assertTransitions(transitions(model("dtmc", "[] true -> 1:(x'=1) + 0:(x'=4);")), "(1,0)", 1);
		// Nor are values of unif, if a weight that refers to the value is 0: the others keep their weights
		assertTransitions(transitions(model("ctmc", "[] true -> 1:((x'=unif([2..5])) & ((x'>3 ? 0 : 1):(y'=1)));")), "(2,1)", 0.25, "(3,1)", 0.25);
		PrismLangException eUnif = assertThrows(PrismLangException.class, () -> transitions(model("ctmc", "[] true -> 1:((x'=unif([2..5])) & ((x'=4 ? 0 : 1):(y'=1)));")));
		assertTrue(eUnif.getMessage().contains("Value 5 of variable x is out of range [0..3]"), eUnif.getMessage());
		// Not a cycle: the two dependencies are in different terms or branches
		assertTransitions(transitions(model("dtmc", "[] true -> 0.5:(x'=y') + 0.5:(y'=x');")), "(0,0)", 1);
		assertTransitions(transitions(model("dtmc", "[] true -> x=0 ? (x'=1)&(y'=x') : (y'=1)&(x'=y');")), "(1,1)", 1);
		// Not an error: never enabled
		assertTransitions(transitions(model("dtmc", "[] x=3 -> x'=y' & y'=x'; [] x<3 -> x'=1;")), "(1,0)", 1);
	}
}

package parser;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import parser.ast.Expression;
import parser.ast.ExpressionTupleAssignment;
import parser.ast.ModulesFile;
import prism.Evaluator;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.PrismLangException;
import simulator.TransitionList;
import simulator.Updater;

/**
 * Tests for the (new) update syntax in commands: unbracketed assignments,
 * distributions as values, products ({@code &}) and weighted sums of updates.
 * Each new form is compared with the equivalent old-style command, via the transitions
 * it gives (from the initial state), or the outcomes of its {@link FactoredUpdate}.
 */
public class UpdateSyntaxTest
{
	/**
	 * A model of the given type with the given commands (in a module with variables s, x, y, b, c).
	 */
	private static String model(String modelType, String cmds)
	{
		return modelType + "\nconst int N = 1;\nformula f = s + 1;\nmodule M\n s:[0..4] init 0; x:[0..3] init 0; y:[0..1] init 0; b:bool init false; c:bool init true;\n" + cmds + "\nendmodule\n";
	}

	private static ModulesFile parse(String modelType, String cmds) throws PrismException
	{
		return new Prism(new PrismDevNullLog()).parseModelString(model(modelType, cmds));
	}

	/**
	 * The transitions from the initial state of a model with the given commands,
	 * as a map from target states (as strings) to probabilities/rates (summed).
	 */
	private static Map<String, Double> transitions(String modelType, String cmds) throws PrismException
	{
		Prism prism = new Prism(new PrismDevNullLog());
		ModulesFile mf = prism.parseModelString(model(modelType, cmds));
		VarList varList = mf.createVarList();
		Updater<Double> updater = new Updater<>(mf, varList, Evaluator.forDouble(), prism);
		TransitionList<Double> tl = new TransitionList<>(Evaluator.forDouble());
		State init = mf.getDefaultInitialState();
		updater.calculateTransitions(init, tl);
		Map<String, Double> map = new TreeMap<>();
		for (int i = 0; i < tl.getNumTransitions(); i++) {
			map.merge(tl.computeTransitionTarget(i, init, varList).toString(), tl.getTransitionProbability(i), Double::sum);
		}
		return map;
	}

	private static void assertSameTransitions(String modelType, String expectedCmd, String cmd) throws PrismException
	{
		Map<String, Double> expected = transitions(modelType, expectedCmd);
		Map<String, Double> actual = transitions(modelType, cmd);
		assertEquals(expected.keySet(), actual.keySet());
		for (String target : expected.keySet()) {
			assertEquals(expected.get(target), actual.get(target), 1e-12, target);
		}
	}

	/**
	 * The outcomes of the (factored) update of the first command, expanded, as strings
	 * "w1*...*wk:assignments" (without evaluating anything).
	 */
	private static List<String> outcomes(String modelType, String cmd) throws PrismException
	{
		ModulesFile mf = parse(modelType, cmd);
		return outcomes(new FactoredUpdate(mf.getModule(0).getCommand(0)).getRoot());
	}

	private static List<String> outcomes(FactoredUpdate.Node node)
	{
		List<String> list = new ArrayList<>();
		if (node instanceof FactoredUpdate.Leaf) {
			list.add(":" + ((FactoredUpdate.Leaf) node).assignment);
		} else if (node instanceof FactoredUpdate.Sum) {
			FactoredUpdate.Sum sum = (FactoredUpdate.Sum) node;
			for (int i = 0; i < sum.terms.size(); i++) {
				for (String o : outcomes(sum.terms.get(i))) {
					list.add(sum.weights.get(i) + (o.startsWith(":") ? "" : "*") + o);
				}
			}
		} else if (node instanceof FactoredUpdate.Product) {
			list.add(":");
			for (FactoredUpdate.Node factor : ((FactoredUpdate.Product) node).factors) {
				List<String> combined = new ArrayList<>();
				for (String o1 : list) {
					for (String o2 : outcomes(factor)) {
						String w1 = o1.substring(0, o1.indexOf(':')), w2 = o2.substring(0, o2.indexOf(':'));
						String a1 = o1.substring(o1.indexOf(':') + 1), a2 = o2.substring(o2.indexOf(':') + 1);
						String w = w1.isEmpty() ? w2 : w2.isEmpty() ? w1 : w1 + "*" + w2;
						combined.add(w + ":" + (a1.isEmpty() ? a2 : a1 + "&" + a2));
					}
				}
				list = combined;
			}
		}
		return list;
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			// Unbracketed assignments and products
			"[] s=0 -> s'=1;                                  | [] s=0 -> (s'=1);",
			"[] s=0 -> s'=1 & x'=2;                           | [] s=0 -> (s'=1)&(x'=2);",
			"[] s=0 -> 0.5: s'=1 & x'=1 + 0.5: s'=2;          | [] s=0 -> 0.5:(s'=1)&(x'=1) + 0.5:(s'=2);",
			// Distributions as values
			"[] s=0 -> x' = 0.25:1 + 0.75:2;                  | [] s=0 -> 0.25:(x'=1) + 0.75:(x'=2);",
			"[] s=0 -> (x' = (0.25:1 + 0.75:2));              | [] s=0 -> 0.25:(x'=1) + 0.75:(x'=2);",
			"[] s=0 -> s'=1 & x' = 0.5:0 + 0.5:1;             | [] s=0 -> 0.5:(s'=1)&(x'=0) + 0.5:(s'=1)&(x'=1);",
			// Product of distributions: weights multiply
			"[] s=0 -> x' = 0.5:0 + 0.5:1 & y' = 0.2:0 + 0.8:1; | [] s=0 -> 0.5*0.2:(x'=0)&(y'=0) + 0.5*0.8:(x'=0)&(y'=1) + 0.5*0.2:(x'=1)&(y'=0) + 0.5*0.8:(x'=1)&(y'=1);",
			// Nested sums: weights multiply
			"[] s=0 -> 0.5:(0.5:(x'=1) + 0.5:(x'=2)) + 0.5:(x'=3); | [] s=0 -> 0.5*0.5:(x'=1) + 0.5*0.5:(x'=2) + 0.5:(x'=3);",
			// Values containing +, -, *, functions (in terms of weighted sums)
			"[] s=0 -> 0.5: x'=x+1 + 0.5: x'=0;               | [] s=0 -> 0.5:(x'=x+1) + 0.5:(x'=0);",
			"[] s=0 -> x' = 0.5:x+1 + 0.25:3-x*1 + 0.25:min(x+2,3); | [] s=0 -> 0.5:(x'=x+1) + 0.25:(x'=3-x*1) + 0.25:(x'=min(x+2,3));",
			// Weights: conditional, and (in old syntax) containing +
			"[] s=0 -> s<1 ? 0.5 : 0.3 : (x'=1) + 0.25+0.25:(x'=2); | [] s=0 -> s<1?0.5:0.3:(x'=1) + 0.25+0.25:(x'=2);",
			// Boolean values: & not followed by an assignment, and = in values
			"[] s=0 -> b' = c & s=0 & x'=1;                   | [] s=0 -> (b'=c&s=0)&(x'=1);",
			"[] s=0 -> b'=s=1 & c'=false;                     | [] s=0 -> (b'=s=1)&(c'=false);",
			// Conditional values
			"[] s=0 -> x' = s<2 ? 1 : 2 & y'=1;               | [] s=0 -> (x'=s<2?1:2)&(y'=1);",
			// Empty update
			"[] s=0 -> true;                                  | [] s=0 -> true;",
	})
	public void newSyntaxEqualsOld(String newCmd, String oldCmd) throws PrismException
	{
		assertSameTransitions("dtmc", oldCmd, newCmd);
		// For deterministic or old-style commands, the expanded outcomes also match exactly
		if (!newCmd.contains("0.5:(0.5:") && !newCmd.contains("& y' = 0.2")) {
			assertEquals(outcomes("dtmc", oldCmd), outcomes("dtmc", newCmd));
		}
	}

	@Test
	public void distributionsInConditionals() throws PrismException
	{
		// In the initial state (s=0), s<2 holds
		assertSameTransitions("dtmc", "[] s=0 -> 0.5:(x'=1) + 0.5:(x'=2);", "[] s=0 -> x' = s<2 ? (0.5:1+0.5:2) : 3;");
		assertSameTransitions("dtmc", "[] s=0 -> (x'=3);", "[] s=0 -> x' = s>2 ? (0.5:1+0.5:2) : 3;");
	}

	@Test
	public void andInBracketedValues() throws PrismException
	{
		// Within brackets in a value, "&" is conjunction, even before a primed variable and "="
		// (y is not assigned, so y' is its current value, 0)
		assertSameTransitions("dtmc", "[] s=0 -> (b'=c&y=0)&(x'=1);", "[] s=0 -> b' = (c & (y'=0)) & x'=1;");
		assertSameTransitions("dtmc", "[] s=0 -> (b'=c&y=0)&(x'=1);", "[] s=0 -> b' = (c & y'=0) & x'=1;");
		// But a bracketed assignment after "&" outside brackets is an update
		assertSameTransitions("dtmc", "[] s=0 -> (b'=c)&(y'=1);", "[] s=0 -> b' = c & (y'=1);");
	}

	@Test
	public void conditionsOnPrimesInDistributions() throws PrismException
	{
		// A bracketed group containing "y'=" in a later term of a distribution is a value...
		String model = "dtmc\nmodule M\n x:[0..3] init 0; y:[0..3] init 0;\n [] true -> %s;\nendmodule\n";
		String update = "(y'=1) & (x'=0.5:1 + 0.5:(y'=1?2:3))";
		ModulesFile mf = new Prism(new PrismDevNullLog()).parseModelString(String.format(model, update));
		assertEquals(update, mf.getModule(0).getCommand(0).getUpdate().toString());
		update = "(y'=1) & (x'=0.5:1 + 0.5:((y'=1)?2:3))";
		mf = new Prism(new PrismDevNullLog()).parseModelString(String.format(model, update));
		assertEquals(update, mf.getModule(0).getCommand(0).getUpdate().toString());
		// ... but, inside a weighted sum of updates, it is the next update
		mf = new Prism(new PrismDevNullLog()).parseModelString(String.format(model, "0.5:x'=0.5:1+0.5:2 + 0.5:(y'=2)"));
		assertEquals("0.5 : (x'=0.5:1 + 0.5:2) + 0.5 : (y'=2)", mf.getModule(0).getCommand(0).getUpdate().toString());
	}

	@Test
	public void longExpressionsParseQuickly()
	{
		// (this took over a minute when the time for looking ahead was quadratic)
		StringBuilder sb = new StringBuilder("dtmc\nmodule M\n x:[0..1] init 0;\nendmodule\nrewards\n true : max(0");
		for (int i = 0; i < 20000; i++) {
			sb.append(",(x=").append(i).append("?1:0)");
		}
		sb.append(");\nendrewards\n");
		assertTimeoutPreemptively(java.time.Duration.ofSeconds(20), () -> new Prism(new PrismDevNullLog()).parseModelString(sb.toString()));
	}

	@Test
	public void primesOnRightHandSides() throws PrismException
	{
		// Primed variables in values, and in weights (a bracketed group followed by ":" is a weight)
		ModulesFile mf = new Prism(new PrismDevNullLog()).parseModelString(
				"dtmc\nmodule M\n x:[0..3] init 0; y:[0..3] init 0;\n [] true -> x'=y'+1 & ((x'=0 ? 0.2 : 0.8):(y'=1) + (x'=0 ? 0.8 : 0.2):(y'=0));\nendmodule\n");
		assertEquals("(x'=y'+1) & ((x'=0?0.2:0.8) : (y'=1) + (x'=0?0.8:0.2) : (y'=0))", mf.getModule(0).getCommand(0).getUpdate().toString());
	}

	@Test
	public void ctmcRatesAreSplitByNestedDistributions() throws PrismException
	{
		assertSameTransitions("ctmc", "[] s=0 -> 2*0.5:(x'=1) + 2*0.5:(x'=2) + 3:(x'=3);", "[] s=0 -> 2:(x' = 0.5:1 + 0.5:2) + 3:(x'=3);");
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"[] s=0 -> x' = 2:1 + 3:2;",
			"[] s=0 -> 2:(x' = 0.5:1 + 0.6:2);",
			"[] s=0 -> (x',y') = 2:(1,0) + 3:(2,1);",
			"[] s=0 -> s'=1 & (x' = s>0 ? 1 : (0.5:1 + 0.4:2));",
	})
	public void ctmcDistributionsInValuesSumToOne(String cmd)
	{
		// Rates are only the weights of updates
		PrismException e = assertThrows(PrismException.class, () -> transitions("ctmc", cmd));
		assertTrue(e.getMessage().contains("sum to"), e.getMessage());
	}

	@Test
	public void intervalWeightsInValues() throws PrismException
	{
		assertEquals(outcomes("mdp", "[] s=0 -> [0.4,0.6]:(x'=1) + [0.4,0.6]:(x'=2);"),
				outcomes("mdp", "[] s=0 -> x' = [0.4,0.6]:1 + [0.4,0.6]:2;"));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			// Brackets containing "x'," or "x'=" that are not (tuple) assignments: the arguments of functions
			"[] s=0 -> (y'=1) & (x' = 0.5:1 + 0.5:(max(y',s')+1));      | [] s=0 -> 0.5:(y'=1)&(x'=1) + 0.5:(y'=1)&(x'=2);",
			"[] s=0 -> (y'=1) & (s'=0) & (max(y',s')=1 ? (x'=1) : (x'=2)); | [] s=0 -> (y'=1)&(s'=0)&(x'=1);",
			"[] s=0 -> (y'=1) & b' = c & (max(y',s')=1);                | [] s=0 -> (y'=1)&(b'=true);",
			"[] s=0 -> (y'=1) & (x' = 0.5:max(y'=1 ? 2 : 0, 1) + 0.5:0); | [] s=0 -> 0.5:(y'=1)&(x'=2) + 0.5:(y'=1)&(x'=0);",
			"[] s=0 -> (y'=1) & b' = c & max(y'=1 ? 2 : 0, 1)=2;        | [] s=0 -> (y'=1)&(b'=true);",
			// ... conditions in later terms of a distribution
			"[] s=0 -> (y'=1) & (x' = 0.5:1 + 0.5:(y'=1 ? 2 : 3));      | [] s=0 -> 0.5:(y'=1)&(x'=1) + 0.5:(y'=1)&(x'=2);",
			"[] s=0 -> (y'=1) & (x' = 0.5:1 + 0.5:((y'=1) ? 2 : 3));    | [] s=0 -> 0.5:(y'=1)&(x'=1) + 0.5:(y'=1)&(x'=2);",
			"[] s=0 -> y'=1 & b' = 0.5:true + 0.5:(y'=1);              | [] s=0 -> (y'=1)&(b'=true);",
			// ... and tuples of primed variables as values
			"[] s=0 -> (x'=2) & (y'=1) & ((s',b') = 0.5:(x',c') + 0.5:(y',b)); | [] s=0 -> 0.5:(x'=2)&(y'=1)&(s'=2)&(b'=true) + 0.5:(x'=2)&(y'=1)&(s'=1)&(b'=false);",
	})
	public void bracketsThatAreNotUpdates(String cmd, String expectedCmd) throws PrismException
	{
		assertSameTransitions("dtmc", expectedCmd, cmd);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			// unif([a..b]) is a weighted sum with weights 1/(b-a+1)
			"[] s=0 -> x' = unif([1..3]);                     | [] s=0 -> 1/3:(x'=1) + 1/3:(x'=2) + 1/3:(x'=3);",
			"[] s=0 -> x' = unif([N..N]);                     | [] s=0 -> (x'=1);",
			// Bounds depending on the state (s=0 initially) and on primed variables
			"[] s=0 -> x' = unif([s..s+1]);                   | [] s=0 -> 0.5:(x'=0) + 0.5:(x'=1);",
			"[] s=0 -> y' = unif([0..1]) & x' = unif([y'..2]); | [] s=0 -> 0.5/3:(y'=0)&(x'=0) + 0.5/3:(y'=0)&(x'=1) + 0.5/3:(y'=0)&(x'=2) + 0.25:(y'=1)&(x'=1) + 0.25:(y'=1)&(x'=2);",
			// As a term of a weighted sum (a mixture), as a branch of ?:, and in a product
			"[] s=0 -> x' = 0.5:unif([1..2]) + 0.5:3;          | [] s=0 -> 0.25:(x'=1) + 0.25:(x'=2) + 0.5:(x'=3);",
			"[] s=0 -> x' = s<2 ? unif([1..2]) : 3;           | [] s=0 -> 0.5:(x'=1) + 0.5:(x'=2);",
			"[] s=0 -> s'=1 & x' = unif([0..1]);              | [] s=0 -> 0.5:(s'=1)&(x'=0) + 0.5:(s'=1)&(x'=1);",
	})
	public void unifEqualsWeightedSum(String unifCmd, String sumCmd) throws PrismException
	{
		assertSameTransitions("dtmc", sumCmd, unifCmd);
	}

	@Test
	public void unifSplitsCtmcRates() throws PrismException
	{
		assertSameTransitions("ctmc", "[] s=0 -> 2/3:(x'=1) + 2/3:(x'=2) + 2/3:(x'=3);", "[] s=0 -> 2:(x' = unif([1..3]));");
	}

	@Test
	public void unifPrintsAndReparses() throws PrismException
	{
		ModulesFile mf = parse("dtmc", "[] s=0 -> x' = 0.5:unif([1..N+1]) + 0.5:3 & y' = s>0 ? unif([0..1]) : 0;");
		String printed = mf.getModule(0).getCommand(0).getUpdate().toString();
		assertEquals("(x'=0.5:unif([1..N+1]) + 0.5:3) & (y'=s>0?unif([0..1]):0)", printed);
		ModulesFile mf2 = parse("dtmc", "[] s=0 -> " + printed + ";");
		assertEquals(printed, mf2.getModule(0).getCommand(0).getUpdate().toString());
	}

	@Test
	public void unifIsAnOrdinaryIdentifierWithoutArguments() throws PrismException
	{
		ModulesFile mf = new Prism(new PrismDevNullLog()).parseModelString("dtmc\nconst int unif = 2;\nmodule M\n x:[0..3] init 0;\n [] x=0 -> x'=unif;\nendmodule\n");
		assertEquals("(x'=unif)", mf.getModule(0).getCommand(0).getUpdate().toString());
	}

	@Test
	public void unifWithEmptyRangeIsAnError()
	{
		PrismLangException e = assertThrows(PrismLangException.class, () -> transitions("dtmc", "[] s=0 -> x' = unif([2..s]);"));
		assertTrue(e.getMessage().contains("Empty range [2..0] in unif"), e.getMessage());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			// Branches may assign different variables, and be products, sums or true
			"[] s=0 -> c ? (x'=1) : (y'=1);                         | [] s=0 -> (x'=1);",
			"[] s=0 -> b ? (x'=1) : (y'=1);                         | [] s=0 -> (y'=1);",
			"[] s=0 -> c ? (x'=1) & (y'=1) : true;                  | [] s=0 -> (x'=1)&(y'=1);",
			"[] s=0 -> b ? (x'=1) & (y'=1) : true;                  | [] s=0 -> true;",
			"[] s=0 -> b ? (x'=1) : (0.5:(x'=2) + 0.5:(x'=3));      | [] s=0 -> 0.5:(x'=2) + 0.5:(x'=3);",
			// Chains, and conditional updates inside sums and products
			"[] s=0 -> b ? (x'=1) : s>0 ? (x'=2) : (x'=3);          | [] s=0 -> (x'=3);",
			"[] s=0 -> 0.5:(c ? (x'=1) : (x'=2)) + 0.5:(x'=3);      | [] s=0 -> 0.5:(x'=1) + 0.5:(x'=3);",
			"[] s=0 -> (c ? (x'=1) : (x'=2)) & (y'=1);              | [] s=0 -> (x'=1)&(y'=1);",
			// Conditions over the current state, Boolean operators, and primed variables
			"[] s=0 -> x=0 & c ? (x'=1) : (x'=2);                   | [] s=0 -> (x'=1);",
			"[] s=0 -> (x' = 0.5:0 + 0.5:1) & (x'>0 ? (y'=1) : (y'=0)); | [] s=0 -> 0.5:(x'=0)&(y'=0) + 0.5:(x'=1)&(y'=1);",
			"[] s=0 -> (x' = 0.5:0 + 0.5:1) & ((x'=0) ? (y'=1) : (y'=0)); | [] s=0 -> 0.5:(x'=0)&(y'=1) + 0.5:(x'=1)&(y'=0);",
	})
	public void conditionalUpdates(String condCmd, String expectedCmd) throws PrismException
	{
		assertSameTransitions("dtmc", expectedCmd, condCmd);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			// Deterministic, joint and product distributions over tuples
			"[] s=0 -> (x',y') = (1,0);                              | [] s=0 -> (x'=1)&(y'=0);",
			"[] s=0 -> (x',y') = 0.3:(0,0) + 0.7:(1,1);              | [] s=0 -> 0.3:(x'=0)&(y'=0) + 0.7:(x'=1)&(y'=1);",
			"[] s=0 -> (x',y') = unif([0..1]) & (0.5:0 + 0.5:1);     | [] s=0 -> (x'=unif([0..1])) & (y'=0.5:0+0.5:1);",
			"[] s=0 -> (x',y') = 0.5:(unif([1..2]) & (1:0)) + 0.5:(3,1); | [] s=0 -> 0.25:(x'=1)&(y'=0) + 0.25:(x'=2)&(y'=0) + 0.5:(x'=3)&(y'=1);",
			// Products of distributions over tuples concatenate, and are associative
			"[] s=0 -> (x',y',s') = (0.3:(0,0) + 0.7:(1,1)) & unif([0..1]); | [] s=0 -> (0.3:(x'=0)&(y'=0) + 0.7:(x'=1)&(y'=1)) & (s'=unif([0..1]));",
			"[] s=0 -> (s',x',y') = unif([0..1]) & (0.3:(0,0) + 0.7:(1,1)); | [] s=0 -> (0.3:(x'=0)&(y'=0) + 0.7:(x'=1)&(y'=1)) & (s'=unif([0..1]));",
			"[] s=0 -> (s',x',y') = unif([0..1]) & unif([1..2]) & (1:1); | [] s=0 -> (s'=unif([0..1])) & (x'=unif([1..2])) & (y'=1);",
			"[] s=0 -> (s',x',y') = unif([0..1]) & (unif([1..2]) & (1:1)); | [] s=0 -> (s'=unif([0..1])) & (x'=unif([1..2])) & (y'=1);",
			// Products of distributions over Booleans, with ?: operands, and followed by another assignment
			"[] s=0 -> (b',x') = (0.5:true + 0.5:false) & unif([0..1]); | [] s=0 -> (b'=0.5:true+0.5:false) & (x'=unif([0..1]));",
			"[] s=0 -> (x',y') = (s=0 ? unif([0..1]) : 3) & (b ? unif([0..1]) : 1); | [] s=0 -> (x'=unif([0..1])) & (y'=1);",
			"[] s=0 -> (x',y') = c ? (unif([0..1]) & unif([0..1])) : (1,1); | [] s=0 -> (x'=unif([0..1])) & (y'=unif([0..1]));",
			"[] s=0 -> (x',y') = unif([0..1]) & unif([0..1]) & (s'=1); | [] s=0 -> (x'=unif([0..1])) & (y'=unif([0..1])) & (s'=1);",
			// Conditionals, other variable types, and tuple assignments within updates
			"[] s=0 -> (x',y') = c ? (1,0) : (0.5:(2,1) + 0.5:(3,1)); | [] s=0 -> (x'=1)&(y'=0);",
			// Primed variables of other assignments
			"[] s=0 -> (x',y') = unif([0..s']) & (1:s') & (s'=1);     | [] s=0 -> (x'=unif([0..1])) & (y'=1) & (s'=1);",
			"[] s=0 -> (s'=x'+y') & (x',y') = (2,1);                 | [] s=0 -> (x'=2)&(y'=1)&(s'=3);",
			"[] s=0 -> (x',y',b') = (1, 0, !b);                      | [] s=0 -> (x'=1)&(y'=0)&(b'=true);",
			"[] s=0 -> (s'=1) & (x',y') = (2,1);                     | [] s=0 -> (s'=1)&(x'=2)&(y'=1);",
			"[] s=0 -> 0.5:((x',y')=(1,1)) + 0.5:true;               | [] s=0 -> 0.5:(x'=1)&(y'=1) + 0.5:true;",
			"[] s=0 -> c ? ((x',y')=(1,1)) : true;                   | [] s=0 -> (x'=1)&(y'=1);",
	})
	public void tupleAssignments(String tupleCmd, String expectedCmd) throws PrismException
	{
		assertSameTransitions("dtmc", expectedCmd, tupleCmd);
	}

	@Test
	public void tupleAssignmentsSplitCtmcRates() throws PrismException
	{
		assertSameTransitions("ctmc", "[] s=0 -> 1:(x'=1)&(y'=0) + 1:(x'=2)&(y'=0);", "[] s=0 -> 2:((x',y') = unif([1..2]) & (1:0));");
	}

	@Test
	public void tupleAssignmentsPrintAndReparse() throws PrismException
	{
		ModulesFile mf = parse("dtmc", "[] s=0 -> (s'=1) & (x',y') = 0.3:(0,0) + 0.7:(unif([1..2]) & (1:x+1));");
		String printed = mf.getModule(0).getCommand(0).getUpdate().toString();
		assertEquals("(s'=1) & ((x',y')=0.3:(0,0) + 0.7:(unif([1..2])&(1:(x+1))))", printed);
		ModulesFile mf2 = parse("dtmc", "[] s=0 -> " + printed + ";");
		assertEquals(printed, mf2.getModule(0).getCommand(0).getUpdate().toString());
	}

	@Test
	public void productsOfDistributionsAreNotSimplifiedAsBooleans() throws PrismException
	{
		ModulesFile mf = (ModulesFile) new Prism(new PrismDevNullLog()).parseModelString("dtmc\nmodule M\n b:bool;\n d:bool;\n"
				+ " [] true -> (b',d') = (true ? true : (0.5:true + 0.5:false)) & (0.5:true + 0.5:false);\nendmodule\n").simplify();
		Expression update = ((ExpressionTupleAssignment) mf.getModule(0).getCommand(0).getUpdate()).toUpdate();
		assertEquals("(b'=true) & (d'=0.5:true + 0.5:false)", update.toString());
	}

	@Test
	public void conditionalUpdatesPrintAndReparse() throws PrismException
	{
		ModulesFile mf = parse("dtmc", "[] s=0 -> c ? (x'=1) & (y'=1) : b ? (0.5:(x'=1) + 0.5:(x'=2)) : true;");
		String printed = mf.getModule(0).getCommand(0).getUpdate().toString();
		assertEquals("c ? (x'=1) & (y'=1) : b ? (0.5 : (x'=1) + 0.5 : (x'=2)) : true", printed);
		ModulesFile mf2 = parse("dtmc", "[] s=0 -> " + printed + ";");
		assertEquals(printed, mf2.getModule(0).getCommand(0).getUpdate().toString());
		// A conditional update as a term of a sum, or an operand of a product, is bracketed
		mf = parse("dtmc", "[] s=0 -> 0.5:((c ? (x'=1) : (x'=2)) & (y'=1)) + 0.5:(x'=3);");
		printed = mf.getModule(0).getCommand(0).getUpdate().toString();
		assertEquals("0.5 : (c ? (x'=1) : (x'=2)) & (y'=1) + 0.5 : (x'=3)", printed);
		mf2 = parse("dtmc", "[] s=0 -> " + printed + ";");
		assertEquals(printed, mf2.getModule(0).getCommand(0).getUpdate().toString());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"[] x'=1 -> (x'=1);                    | Primed variables are only allowed in updates",
			"[] x=unif([0..1]) -> (x'=1);          | Distributions are only allowed in updates",
			"[] s=0 -> x'=unif([0..1])+1;          | Distributions can only appear as the whole value",
			"[] s=0 -> unif([1..2]):(x'=1);        | Distributions can only appear as the whole value",
			"[] s=0 -> x'=unif([0..0.5]);          | bounds of the range in unif must be integers",
			"[] s=0 -> b'=unif([0..1]);            | Type error in update to variable",
			"[] s=0 -> x'=unif(0,1);               | Too many arguments to \"unif\" function",
			"[] s=0 -> x'=unif(1);                 | the argument of unif must be a range [a..b]",
			"[] s=0 -> x'=min([0..1]);             | a range is only allowed as the argument of unif",
			"[] s=max(0,[0..1]) -> x'=1;        | a range is only allowed as the argument of unif",
			"[] s=0 -> x'=unif([0..x']);           | Cyclic dependency",
			"[] s=0 -> (x',y') = (1,x');           | Cyclic dependency",
			"[] s=0 -> (x',y') = 0.5:(1,x') + 0.5:(2,0);| Cyclic dependency",
			"[] s=0 -> (x',y') = unif([0..1]) & unif([0..x']);| Cyclic dependency",
			"[] s=0 -> (x',y') = unif([0..1]) & (1:x');| Cyclic dependency",
			"[] s=0 -> (x',y') = (1,s') & (s'=x'); | Cyclic dependency",
			"[] s=0 -> (x',y') = 0.5:(1,s') + 0.5:(2,0) & (s'=x');| Cyclic dependency",
			"[] s=0 -> (x'=N');                    | Only variables can be primed, not constant N",
			"[] s=0 -> (x'=f');                    | Only variables can be primed, not formula f",
			"[] s=0 -> (x'=1) + 0.5:(x'=2);        | Missing probability/rate",
			"[] s=0 -> c ? x'=1 : x'=2;            | The branches of ? : between updates need brackets",
			"[] s=0 -> c ? (x'=1) : x'=2;          | The branches of ? : between updates need brackets",
			"[] s=0 -> x ? (x'=1) : (x'=2);        | condition of ? operator is not Boolean",
			"[] s=0 -> c ? (x'=1) : (x'=2) & (x'=3); | is set twice in the same update",
			"[] s=0 -> y'>0 ? (x'=1) : (x'=2);     | must be assigned by the same command",
			"[] s=0 -> (x',y') = (1,0,1);          | the value must be a tuple with 2 components",
			"[] s=0 -> (x',y') = 1;                | the value must be a tuple with 2 components",
			"[] s=0 -> (x',x') = (1,0);            | is set twice in the same update",
			"[] s=0 -> (x',y') = (1,0) & (x'=1);   | is set twice in the same update",
			"[] s=0 -> (x',b') = (1,0);            | Type error in update to variable \"b\"",
			"[] s=0 -> x' = (1,0);                 | Type error in update to variable \"x\"",
			"[] s=0 -> (x',y') = (1,(0,1));        | tuples cannot be nested",
			"[] s=0 -> (x',y') = (unif([0..1]),1); | tuples cannot contain distributions",
			"[] s=0 -> (x',y') = unif([0..1]) & 1; | & cannot combine a distribution with a value",
			"[] s=0 -> (x',y') = 1 & unif([0..1]); | & cannot combine a distribution with a value",
			"[] s=0 -> b' = b & (0.5:true + 0.5:false); | & cannot combine a distribution with a value",
			"[] s=0 -> (x',y') = (1,0) & 1;        | & applied to non-Boolean expression",
			"[] s=0 -> (x',y') = unif([0..1]);     | the value must be a tuple with 2 components",
			"[] s=0 -> (x',y') = unif([0..1]) & unif([0..1]) & unif([0..1]); | the value must be a tuple with 2 components",
			"[] s=0 -> x' = unif([0..1]) & unif([0..1]); | Type error in update to variable \"x\"",
			"[] s=0 -> b' = (0.5:true + 0.5:false) & (0.5:true + 0.5:false); | Type error in update to variable \"b\"",
			"[] s=0 -> (x',b') = unif([0..1]) & unif([0..1]); | Type error in update to variable \"b\"",
			"[] s=0 -> x'=max(unif([0..1]),1);     | Distributions can only appear as the whole value",
			"[] s=0 -> b'=!(0.5:true + 0.5:false); | Distributions can only appear as the whole value",
			"[] s=0 -> (x',y') = 0.5:(1,0) + 0.5:(1,0,1); | values in distribution have incompatible types",
			"[] s=0 -> c ? (x',y')=(1,0) : true;   | The branches of ? : between updates need brackets",
			"[] (x,y)=(0,0) -> (x'=1);             | Tuples are only allowed in updates",
			"[] s=0 -> x'=floor((0,1));            | a tuple is not allowed as an argument to function \"floor\"",
			"[] s=0 -> x'=max(1,(0,1));            | a tuple is not allowed as an argument to function \"max\"",
	})
	public void errors(String cmd, String message)
	{
		PrismLangException e = assertThrows(PrismLangException.class, () -> new FactoredUpdate(parse("dtmc", cmd).getModule(0).getCommand(0)));
		assertTrue(e.getMessage().contains(message), e.getMessage());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"[] s=0 -> x' = s=0 ? (0.5:1+0.5:2) : (0.2:0+0.8:3);   | (x'=s=0?(0.5:1 + 0.5:2):(0.2:0 + 0.8:3))",
			"[] s=0 -> (x',y') = c ? (0.5:(1,0)+0.5:(2,1)) : (0,0); | ((x',y')=c?(0.5:(1,0) + 0.5:(2,1)):(0,0))",
	})
	public void weightedSumsAsOperandsKeepBrackets(String cmd, String expected) throws PrismException
	{
		// Simplifying removes the brackets in the source, so they must come from precedence when printing
		ModulesFile mf = (ModulesFile) parse("dtmc", cmd).simplify();
		String printed = mf.getModule(0).getCommand(0).getUpdate().toString();
		assertEquals(expected, printed);
		ModulesFile mf2 = parse("dtmc", "[] s=0 -> " + printed + ";");
		assertEquals(printed, mf2.getModule(0).getCommand(0).getUpdate().toString());
	}

	@Test
	public void productOperandsKeepBracketsAfterSimplification() throws PrismException
	{
		// Simplification removes the brackets in the source
		ModulesFile mf = (ModulesFile) parse("dtmc", "[] s=0 -> (x',y') = (0.5:1 + 0.5:2) & (1:0);").simplify();
		String printed = mf.getModule(0).getCommand(0).getUpdate().toString();
		assertEquals("((x',y')=(0.5:1 + 0.5:2)&(1:0))", printed);
		parse("dtmc", "[] s=0 -> " + printed + ";");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"0.5:1 + 0.5:2           | Distributions are only allowed in updates, not (yet) in formulas",
			"s>0 ? (0.5:1+0.5:2) : 0 | Distributions are only allowed in updates, not (yet) in formulas",
			"unif([0..1])          | Distributions are only allowed in updates, not (yet) in formulas",
	})
	public void updateOnlySyntaxNotAllowedInFormulas(String def, String message)
	{
		String model = "dtmc\nformula g = " + def + ";\nmodule M\n x:[0..3] init 0;\n [] x=0 -> (x'=g);\nendmodule\n";
		PrismLangException e = assertThrows(PrismLangException.class, () -> new Prism(new PrismDevNullLog()).parseModelString(model));
		assertTrue(e.getMessage().contains(message), e.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"[] x=0 -> (x'=1) & (y'=f);",
			"[] x=0 -> (x'=1) & (y'=g);",
			"[] x=0 -> (x'=1) & (b'=h);",
			"[] x=0 -> (x'=1) & (h ? (y'=2) : (y'=1));",
			"[] x=0 -> (x'=1) & (y'=unif([f..f]));",
			"[] x=0 -> (x'=1) & (f/2:(y'=2) + 0:(y'=1));",
	})
	public void formulasWithPrimesInUpdates(String command) throws PrismException
	{
		ModulesFile mf = new Prism(new PrismDevNullLog()).parseModelString(formulasWithPrimes(command, ""));
		// Formulas are replaced by their definitions
		String printed = mf.getModule(0).getCommand(0).getUpdate().toString();
		assertTrue(printed.contains("x'") && !printed.matches(".*\\b[fgh]\\b.*"), printed);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"[] x=0 -> (x'=f);                       | Cyclic dependency between primed variables",
			"[] x=0 -> (x'=h ? 1 : 2);               | Cyclic dependency between primed variables",
			"[] x=0 -> (x'=y') & (y'=f);             | Cyclic dependency between primed variables",
			"[] x=0 -> f/2:(y'=1) + 1-f/2:(y'=2);    | must be assigned by the same command",
			"[] x=0 -> (y'=unif([0..f]));            | must be assigned by the same command",
	})
	public void formulasWithPrimesMisusedInUpdates(String command, String message) throws PrismException
	{
		// The rules for primed variables are the same as if the formula was written out
		ModulesFile mf = new Prism(new PrismDevNullLog()).parseModelString(formulasWithPrimes(command, ""));
		PrismLangException e = assertThrows(PrismLangException.class, () -> new FactoredUpdate(mf.getModule(0).getCommand(0)));
		assertTrue(e.getMessage().contains(message), e.getMessage());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"[] f=0 -> true;                 |",
			"[] g=0 -> (x'=1);               |",
			"[] h -> (x'=1);                 |",
			"[] true -> true;                | label \"a\" = h;",
			"[] true -> true;                | rewards true : f; endrewards",
			"[] true -> true;                | rewards h : 1; endrewards",
			"[] true -> true;                | rewards [] h : f; true : g; endrewards",
			"[] true -> true;                | const int c = f;",
			"[] true -> true;                | global z:[0..f];",
			"[] true -> true;                | global z:[0..1] init f;",
	})
	public void formulasWithPrimesNotAllowedElsewhere(String command, String item)
	{
		String model = formulasWithPrimes(command, item == null ? "" : item);
		PrismLangException e = assertThrows(PrismLangException.class, () -> new Prism(new PrismDevNullLog()).parseModelString(model));
		assertTrue(e.getMessage().contains("Primed variables are only allowed in updates and transition rewards"), e.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"P=? [ F f=1 ]",
			"P=? [ F g=1 ]",
			"label \"a\" = h; P=? [ F \"a\" ]",
	})
	public void formulasWithPrimesNotAllowedInProperties(String props) throws PrismException
	{
		Prism prism = new Prism(new PrismDevNullLog());
		ModulesFile mf = prism.parseModelString(formulasWithPrimes("[] x=0 -> (x'=1) & (y'=f);", ""));
		prism.parsePropertiesString(mf, "P=? [ F y=1 ]");
		PrismLangException e = assertThrows(PrismLangException.class, () -> prism.parsePropertiesString(mf, props));
		assertTrue(e.getMessage().contains("Primed variables are only allowed in updates and transition rewards"), e.getMessage());
	}

	private static String formulasWithPrimes(String command, String item)
	{
		return "dtmc\nformula g = f+1;\nformula f = x'+1;\nformula h = x'=1 & y=0;\n" + item
				+ "\nmodule M\n x:[0..3] init 0;\n y:[0..3] init 0;\n b:bool init false;\n " + command + "\nendmodule\n";
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"label \"a\" = 0.5:true + 0.5:false;",
			"const double c = 0.5:1 + 0.5:2;",
			"observable \"o\" = 0.5:x + 0.5:0;",
			"rewards true : 0.5:1 + 0.5:2; endrewards",
			"rewards (0.5:true + 0.5:false) : 1; endrewards",
			"init (0.5:(x=0) + 0.5:(x=1)) endinit",
	})
	public void distributionsParsedButNotAllowedOutsideUpdates(String item)
	{
		String model = "pomdp\nobservables x endobservables\n" + item + "\nmodule M\n x:[0..3] init 0;\n [] x=0 -> (x'=1);\nendmodule\n";
		PrismLangException e = assertThrows(PrismLangException.class, () -> new Prism(new PrismDevNullLog()).parseModelString(model));
		assertTrue(e.getMessage().contains("Distributions are only allowed in updates"), e.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"(0.5:true + 0.5:false) ? (x'=1) : true",
			"x' = (0.5:true + 0.5:false) ? 1 : 2",
			"x' = unif([(0.5:0 + 0.5:1)..2])",
			"[(0.5:0.2 + 0.5:0.3), 0.6]:(x'=1) + [0.4,0.8]:(x'=2)",
			"(0.5:0.5 + 0.5:0.5):(x'=1) + 0.5:true",
	})
	public void bracketedDistributionsMisplacedInUpdates(String update)
	{
		// These parse, but are rejected by type checking
		PrismLangException e = assertThrows(PrismLangException.class, () -> new FactoredUpdate(((ModulesFile) parse("mdp", "[] x=0 -> " + update + ";").simplify()).getModule(0).getCommand(0)));
		assertTrue(e.getMessage().contains("Distributions can only appear as"), e.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"P=? [ F x=(0.5:1 + 0.5:2) ]",
			"0.5:1 + 0.5:2",
			"\"n\": 0.5:P=? [ F x=1 ] + 0.5:1",
			"filter(max, 0.5:1 + 0.5:2)",
			"filter(max, P=? [ F x=1 ], 0.5:true + 0.5:false)",
	})
	public void distributionsNotAllowedInProperties(String props) throws PrismException
	{
		Prism prism = new Prism(new PrismDevNullLog());
		ModulesFile mf = prism.parseModelString("dtmc\nmodule M x:[0..2] init 0; [] true -> (x'=1); endmodule\n");
		PrismLangException e = assertThrows(PrismLangException.class, () -> prism.parsePropertiesString(mf, props));
		assertTrue(e.getMessage().contains("Distributions are only allowed in updates"), e.getMessage());
	}

	@Test
	public void primesNotAllowedInProperties() throws PrismException
	{
		Prism prism = new Prism(new PrismDevNullLog());
		ModulesFile mf = prism.parseModelString("dtmc\nmodule M x:[0..1] init 0; [] true -> (x'=1); endmodule\n");
		PrismLangException e = assertThrows(PrismLangException.class, () -> prism.parsePropertiesString(mf, "P=? [ F x'=1 ]"));
		assertTrue(e.getMessage().contains("Primed variables are only allowed in updates"), e.getMessage());
	}
}

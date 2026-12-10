package parser;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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
 * it gives (from the initial state), or its lowering to the old {@link parser.ast.Updates} form.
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
	 * The update of the first command, lowered to the old Updates form, as a string.
	 */
	private static String outcomes(String modelType, String cmd) throws PrismException
	{
		ModulesFile mf = parse(modelType, cmd);
		return mf.getModule(0).getCommand(0).getUpdates().toString();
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

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"[] s=0 -> (x'=1) & (y'=x');                | Primed variables on the right-hand side of updates are not yet supported",
			"[] s=0 -> x' = unif([1..2]);               | Uniform distributions (unif) are not yet supported",
			"[] s=0 -> c ? (x'=1) : (x'=2);             | Conditional updates are not yet supported",
			"[] s=0 -> (x',y') = (1,0);                 | Tuple assignments are not yet supported",
	})
	public void notYetSupported(String cmd, String message)
	{
		PrismLangException e = assertThrows(PrismLangException.class, () -> transitions("dtmc", cmd));
		assertTrue(e.getMessage().contains(message), e.getMessage());
	}

	@Test
	public void ctmcRatesAreSplitByNestedDistributions() throws PrismException
	{
		assertSameTransitions("ctmc", "[] s=0 -> 2*0.5:(x'=1) + 2*0.5:(x'=2) + 3:(x'=3);", "[] s=0 -> 2:(x' = 0.5:1 + 0.5:2) + 3:(x'=3);");
	}

	@Test
	public void intervalWeightsInValues() throws PrismException
	{
		assertEquals(outcomes("mdp", "[] s=0 -> [0.4,0.6]:(x'=1) + [0.4,0.6]:(x'=2);"),
				outcomes("mdp", "[] s=0 -> x' = [0.4,0.6]:1 + [0.4,0.6]:2;"));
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
	public void tupleAssignmentsPrintAndReparse() throws PrismException
	{
		ModulesFile mf = parse("dtmc", "[] s=0 -> (s'=1) & (x',y') = 0.3:(0,0) + 0.7:(unif([1..2]) & (1:x'+1));");
		String printed = mf.getModule(0).getCommand(0).getUpdate().toString();
		assertEquals("(s'=1) & ((x',y')=0.3:(0,0) + 0.7:(unif([1..2])&(1:(x'+1))))", printed);
		ModulesFile mf2 = parse("dtmc", "[] s=0 -> " + printed + ";");
		assertEquals(printed, mf2.getModule(0).getCommand(0).getUpdate().toString());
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

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"0.5:1 + 0.5:2           | Distributions are only allowed in updates, not (yet) in formulas",
			"s>0 ? (0.5:1+0.5:2) : 0 | Distributions are only allowed in updates, not (yet) in formulas",
			"x'+1                  | Primed variables are only allowed in updates, not (yet) in formulas",
			"unif([0..1])          | Distributions are only allowed in updates, not (yet) in formulas",
	})
	public void updateOnlySyntaxNotAllowedInFormulas(String def, String message)
	{
		String model = "dtmc\nformula g = " + def + ";\nmodule M\n x:[0..3] init 0;\n [] x=0 -> (x'=g);\nendmodule\n";
		PrismLangException e = assertThrows(PrismLangException.class, () -> new Prism(new PrismDevNullLog()).parseModelString(model));
		assertTrue(e.getMessage().contains(message), e.getMessage());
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

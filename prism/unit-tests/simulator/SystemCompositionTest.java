package simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import parser.State;
import parser.ast.ModulesFile;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;

/**
 * Tests for the construction of models with system...endsystem
 * (explicit engine only, so no native code is needed).
 */
public class SystemCompositionTest
{
	private static final String MODEL = "mdp\n"
			+ "module M1 x:[0..3]; [a] true -> (x'=1); [a] true -> (x'=2); [b] true -> (x'=3); [] true -> (x'=0); endmodule\n"
			+ "module M2 y:[0..3]; [a] true -> (y'=1); [a] true -> 0.5:(y'=2) + 0.5:(y'=3); [] true -> (y'=3); endmodule\n"
			+ "module M3 z:[0..3]; [b] true -> (z'=1); [a] true -> (z'=2); [c] true -> (z'=3); endmodule\n";

	/** Get the choices in the initial state, in order, as strings */
	private static List<String> getChoices(String system) throws PrismException
	{
		Prism prism = new Prism(new PrismDevNullLog());
		prism.setEngine(Prism.EXPLICIT);
		ModulesFile modulesFile = prism.parseModelString(MODEL + system);
		ModulesFileModelGenerator<Double> modelGen = ModulesFileModelGenerator.createForDoubles(modulesFile, prism);
		modelGen.exploreState(modelGen.getInitialState());
		List<String> choices = new ArrayList<>();
		for (int i = 0; i < modelGen.getNumChoices(); i++) {
			StringBuilder sb = new StringBuilder("[" + (modelGen.getChoiceAction(i) == null ? "" : modelGen.getChoiceAction(i)) + "]");
			for (int j = 0; j < modelGen.getNumTransitions(i); j++) {
				State target = modelGen.computeTransitionTarget(i, j);
				sb.append(" " + modelGen.getTransitionProbability(i, j) + ":" + target);
			}
			choices.add(sb.toString());
		}
		return choices;
	}

	@Test
	public void defaultComposition() throws PrismException
	{
		// Same choices, in the same order, as without system...endsystem
		List<String> choices = getChoices("");
		assertEquals(8, choices.size());
		assertEquals(choices, getChoices("system M1 || M2 || M3 endsystem"));
		assertEquals(choices, getChoices("system (M1 || M2) |[a,b]| M3 endsystem"));
		assertEquals(choices, getChoices("system \"Sub\" || M3 endsystem system \"Sub\" M1 || M2 endsystem"));
	}

	@Test
	public void interleaving() throws PrismException
	{
		assertEquals(10, getChoices("system M1 ||| M2 ||| M3 endsystem").size());
	}

	@Test
	public void unlabelledAction() throws PrismException
	{
		// The actions of a model include the unlabelled one if actions are hidden, also within another block
		String modules = "mdp module M1 x:[0..1]; [a] true -> true; endmodule module M2 y:[0..1]; [b] true -> true; endmodule\n";
		Prism prism = new Prism(new PrismDevNullLog());
		List<Object> withNull = Arrays.asList(null, "a", "b");
		assertEquals(List.of("a", "b"), prism.parseModelString(modules + "system M1 || M2 endsystem").getActions());
		assertEquals(withNull, prism.parseModelString(modules + "system M1/{a} || M2 endsystem").getActions());
		assertEquals(withNull, prism.parseModelString(modules + "system \"Sub\" || M2 endsystem system \"Sub\" M1/{a} endsystem").getActions());
	}
}

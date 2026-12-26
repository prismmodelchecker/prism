package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import parser.Values;
import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;

/**
 * There are warnings for options that are ignored for exact/parametric model checking.
 */
public class ExactIgnoredOptionsTest
{
	private static final String MODULE = "module m s : [0..2] init 0; [a] s=0 -> 0.5:(s'=1) + 0.5:(s'=2); [] s>0 -> true; endmodule\n";

	/** Check a property, returning any warnings */
	private List<String> check(String type, boolean exact, boolean genStrat, boolean storeVector, boolean testStrat) throws PrismException
	{
		List<String> warnings = new ArrayList<>();
		Prism prism = new Prism(new PrismDevNullLog()
		{
			@Override
			public void printWarning(String s)
			{
				warnings.add(s.substring(0, s.indexOf(" is not supported")));
			}
		});
		try {
			prism.setEngine(Prism.EXPLICIT);
			prism.getSettings().set(PrismSettings.PRISM_EXACT_ENABLED, exact);
			prism.setGenStrat(genStrat);
			prism.setStoreVector(storeVector);
			prism.setTestStrat(testStrat);
			ModulesFile modulesFile = prism.parseModelString(type + "\n" + MODULE);
			prism.loadPRISMModel(modulesFile);
			prism.setPRISMModelConstants(new Values(), exact);
			PropertiesFile propertiesFile = prism.parsePropertiesString(modulesFile, type.equals("mdp") ? "Pmax=? [ F s=1 ]" : "P=? [ F s=1 ]");
			Result result = prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0));
			if (exact) {
				assertNull(result.getStrategy());
				assertNull(result.getVector());
			}
		} finally {
			prism.closeDown(false);
		}
		return warnings;
	}

	@Test
	public void testWarnings() throws PrismException
	{
		String strat = "Strategy generation", vector = "Storing results for all states";
		assertEquals(List.of(), check("mdp", true, false, false, false));
		assertEquals(List.of(strat, vector), check("mdp", true, true, true, false));
		// Strategies are only for nondeterministic models
		assertEquals(List.of(vector), check("dtmc", true, true, true, false));
		// Strategy testing generates strategies itself, and reports this separately
		assertEquals(List.of(), check("mdp", true, false, false, true));
		// No warnings if supported
		assertEquals(List.of(), check("mdp", false, true, true, false));
	}
}

package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import parser.ast.PropertiesFile;

/**
 * Sums and counts over states that do not fit in an integer are errors.
 */
public class FilterOverflowTest
{
	// The values of s in the (reachable) states sum to 10
	private static final String MODEL = "dtmc\nmodule m s : [0..6] init 0;\n"
			+ "[] s=0 -> 0.25:(s'=2) + 0.75:(s'=3); [] s=2 -> true; [] s=3 -> 0.5:(s'=5) + 0.5:(s'=2); [] s=5 -> true; endmodule\n";

	// A model with 2^34 states
	private static final String BIG_MODEL = "dtmc\nmodule m x:[0..131071]; [] true -> true; endmodule\n"
			+ "module n y:[0..131071]; [] true -> true; endmodule\ninit true endinit\n";

	private Prism prism;

	@BeforeEach
	public void setUp()
	{
		prism = new Prism(new PrismDevNullLog());
	}

	@AfterEach
	public void closeDown()
	{
		prism.closeDown(true);
	}

	private void load(int engine, String model) throws PrismException
	{
		if (engine != Prism.EXPLICIT) {
			try {
				NativeLibrary.check();
			} catch (PrismException e) {
				assumeFalse(true, e.getMessage());
			}
		}
		prism.setEngine(engine);
		prism.loadPRISMModel(prism.parseModelString(model));
	}

	private Object check(String property) throws PrismException
	{
		PropertiesFile pf = prism.parsePropertiesString(property);
		return prism.modelCheck(pf, pf.getPropertyObject(0)).getResult();
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testSum(int engine) throws PrismException
	{
		load(engine, MODEL);
		assertEquals(2147483640, check("filter(sum, s*214748364)"));
		assertEquals(-2147483640, check("filter(sum, -s*214748364)"));
		assertEquals(3e9, check("filter(sum, s*300000000.0)"));
		for (String property : new String[] { "filter(sum, s*300000000)", "filter(sum, -s*300000000)", "filter(sum, filter(print, s*300000000))" }) {
			PrismException e = assertThrows(PrismException.class, () -> check(property));
			assertTrue(e.getMessage().startsWith("Integer overflow: sum over states is "), e.getMessage());
		}
	}

	@Test
	public void testCount() throws PrismException
	{
		load(Prism.MTBDD, BIG_MODEL);
		PrismException e = assertThrows(PrismException.class, () -> check("filter(count, true)"));
		assertEquals("Integer overflow: count of states is 17179869184", e.getMessage());
		assertEquals(131072, check("filter(count, x=0)"));
	}
}

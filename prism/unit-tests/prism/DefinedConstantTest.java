package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Definitions of constants with a range of values ({@link DefinedConstant}).
 */
public class DefinedConstantTest
{
	@ParameterizedTest
	@CsvSource({
			// The range is one step, but the difference is less than the step in floating point
			"0.4, 0.1, 0.5, 2", "0.1, 0.2, 0.3, 2", "0.7, 0.1, 0.8, 2",
			// Several steps, also with rounding
			"0, 0.1, 0.3, 4", "0.4, 0.1, 0.7, 4",
			// A step that does not reach the end of the range
			"0, 0.3, 0.5, 2", "0, 1, 1, 2" })
	public void testDoubleRange(String low, String step, String high, int numSteps) throws PrismException
	{
		DefinedConstant.DefinedDouble c = DefinedConstant.defineDouble("p", low, high, step);
		assertEquals(numSteps, c.getNumSteps());
		assertEquals(Double.parseDouble(low), c.getValue(0));
		assertEquals(Double.parseDouble(low) + (numSteps - 1) * Double.parseDouble(step), c.getHigh(), 1e-12);
		// Iterating gives the same number of values
		c.setValue(c.getLow());
		int n = 1;
		while (!c.incr()) {
			n++;
		}
		assertEquals(numSteps, n);
	}

	@Test
	public void testDoubleRangeStepTooBig()
	{
		for (String step : new String[] { "0.11", "0.101", "1" }) {
			PrismException e = assertThrows(PrismException.class, () -> DefinedConstant.defineDouble("p", "0.4", "0.5", step));
			assertTrue(e.getMessage().contains("bigger than the difference"), e.getMessage());
		}
	}
}

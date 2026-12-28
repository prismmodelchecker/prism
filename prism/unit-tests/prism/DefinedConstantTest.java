package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Vector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import param.BigRational;
import parser.Values;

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

	@ParameterizedTest
	@CsvSource({
			"0.4, 0.1, 0.7, 2/5 1/2 3/5 7/10", "0, 1/3, 1, 0 1/3 2/3 1", "1, 1/4, 3/2, 1 5/4 3/2",
			// A step that does not reach the end of the range
			"1/2, 1/3, 1, 1/2 5/6" })
	public void testExactRange(String low, String step, String high, String expected) throws PrismException
	{
		DefinedConstant.DefinedBigRational c = DefinedConstant.defineBigRational("p", low, high, step);
		String[] values = expected.split(" ");
		assertEquals(values.length, c.getNumSteps());
		// Iterating and looking up by index give the same values
		c.setValue(c.getLow());
		for (int i = 0; i < values.length; i++) {
			BigRational value = BigRational.from(values[i]);
			assertEquals(value, c.getValue());
			assertEquals(value, c.getValue(i));
			assertEquals(i, c.getValueIndex(value));
			assertEquals(i == values.length - 1, c.incr());
		}
	}

	@Test
	public void testExactRangeInResults() throws PrismException
	{
		// Results are shown with the values of the constant that they are for
		DefinedConstant.DefinedBigRational c = DefinedConstant.defineBigRational("p", "0.4", "0.6", "0.1");
		Vector<DefinedConstant> constants = new Vector<>(List.of(c));
		ResultsCollection results = new ResultsCollection(constants, 1, 0, new Values(), "Result");
		for (String value : new String[] { "2/5", "1/2", "3/5" }) {
			Values values = new Values();
			values.addValue("p", BigRational.from(value));
			results.setResult(values, "r" + value);
		}
		List<String> rows = new ArrayList<>();
		for (String[] row : results.toArrayList()) {
			rows.add(String.join(" ", row));
		}
		assertEquals(List.of("2/5 r2/5", "1/2 r1/2", "3/5 r3/5"), rows);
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

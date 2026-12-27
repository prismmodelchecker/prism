package param;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import prism.PrismException;
import prism.PrismSettings;

public class FunctionFactoryTest
{
	private static FunctionFactory create(String lower, String upper) throws PrismException
	{
		return FunctionFactory.create(new String[] { "p" }, new String[] { lower }, new String[] { upper }, new PrismSettings());
	}

	@Test
	public void testBounds() throws PrismException
	{
		FunctionFactory factory = create("-1/3", "1e-1");
		assertEquals(new BigRational(-1, 3), factory.getLowerBound(0));
		assertEquals(new BigRational(1, 10), factory.getUpperBound(0));
	}

	@ParameterizedTest
	@CsvSource({ "a,1", "0,b", "0,Inf", "NaN,1", "0,1/0", "0,''" })
	public void testInvalidBounds(String lower, String upper)
	{
		PrismException e = assertThrows(PrismException.class, () -> create(lower, upper));
		assertEquals("Invalid bound \"" + (lower.equals("0") ? upper : lower) + "\" for parameter p", e.getMessage());
	}

	@ParameterizedTest
	@CsvSource({ "1,0", "0.5,1/2" })
	public void testEmptyRange(String lower, String upper)
	{
		PrismException e = assertThrows(PrismException.class, () -> create(lower, upper));
		assertEquals("Invalid range \"" + lower + ":" + upper + "\" for parameter p: the lower bound must be less than the upper bound", e.getMessage());
	}
}

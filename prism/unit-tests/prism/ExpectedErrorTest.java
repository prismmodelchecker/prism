package prism;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import parser.ast.Expression;
import parser.ast.Property;

/**
 * Tests for the checking of expected errors, as specified by "RESULT: Error:...".
 */
public class ExpectedErrorTest
{
	private static final PrismException ERROR = new PrismException("Reward is negative (-1.0) in state (x=2,z=0)");

	private static boolean check(String comment) throws PrismException
	{
		return new Property(Expression.True(), null, comment).checkAgainstExpectedResult(ERROR);
	}

	@Test
	public void testMatches() throws PrismException
	{
		for (String s : new String[] { "Error", "Error   ; a comment", "Error:negative", "Error:reward is Negative (-1.0) in  ",
				"Error:in state, (-1.0)", "Error:negative,(-1.0),(x=2,z=0)", "Error: negative (-1.0)\nOther text" }) {
			assertTrue(check("RESULT: " + s), s);
		}
	}

	@Test
	public void testMismatches()
	{
		for (String s : new String[] { "Error:positive", "Error:negative (-2.0)", "Error:negative,(-2.0)", "Error:negative, in transition", "Error:", "1.0 Error:negative" }) {
			assertThrows(PrismException.class, () -> check("RESULT: " + s), s);
		}
	}
}

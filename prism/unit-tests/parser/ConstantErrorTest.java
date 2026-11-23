package parser;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import parser.ast.ExpressionConstant;
import parser.type.TypeInt;
import prism.PrismLangException;

/**
 * Errors for constants without a value say why it could not be computed, if known.
 */
public class ConstantErrorTest
{
	@Test
	public void testReason()
	{
		Values values = new Values();
		values.addError("c", "the reason");
		EvaluateContext ec = new EvaluateContextConstants(values);
		ExpressionConstant c = new ExpressionConstant("c", TypeInt.getInstance());
		for (PrismLangException e : new PrismLangException[] {
				assertThrows(PrismLangException.class, () -> c.evaluate(ec)),
				assertThrows(PrismLangException.class, () -> c.evaluateExact(ec)) }) {
			assertTrue(e.getMessage().contains("Could not evaluate constant (the reason)"), e.getMessage());
		}
	}
}

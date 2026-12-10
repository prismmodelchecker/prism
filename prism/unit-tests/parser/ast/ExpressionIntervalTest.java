package parser.ast;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import common.Interval;
import param.BigRational;
import parser.EvaluateContext;
import parser.EvaluateContext.EvalMode;
import parser.type.TypeInt;
import prism.PrismLangException;

/**
 * Tests for {@link ExpressionInterval}.
 */
public class ExpressionIntervalTest
{
	private static Expression div(int n, int d)
	{
		return new ExpressionBinaryOp(ExpressionBinaryOp.DIVIDE, new ExpressionLiteral(TypeInt.getInstance(), n), new ExpressionLiteral(TypeInt.getInstance(), d));
	}

	@Test
	public void testEvaluateExactKeepsRationalBounds() throws PrismLangException
	{
		ExpressionInterval e = new ExpressionInterval(div(1, 3), div(2, 3));
		Object value = e.evaluate(EvaluateContext.create(EvalMode.EXACT));
		Interval<?> ival = (Interval<?>) value;
		assertEquals(new BigRational(1, 3), ival.getLower());
		assertEquals(new BigRational(2, 3), ival.getUpper());
	}

	@Test
	public void testEvaluateFP() throws PrismLangException
	{
		ExpressionInterval e = new ExpressionInterval(div(1, 4), div(3, 4));
		Interval<?> ival = (Interval<?>) e.evaluate(EvaluateContext.create(EvalMode.FP));
		assertEquals(0.25, ival.getLower());
		assertEquals(0.75, ival.getUpper());
	}

	@Test
	public void testEvaluateInvalidBounds()
	{
		ExpressionInterval e = new ExpressionInterval(div(2, 3), div(1, 3));
		assertThrows(PrismLangException.class, () -> e.evaluate(EvaluateContext.create(EvalMode.FP)));
		assertThrows(PrismLangException.class, () -> e.evaluate(EvaluateContext.create(EvalMode.EXACT)));
	}

	@Test
	public void testEquals()
	{
		ExpressionInterval e1 = new ExpressionInterval(div(1, 3), div(2, 3));
		ExpressionInterval e2 = new ExpressionInterval(div(1, 3), div(2, 3));
		ExpressionInterval e3 = new ExpressionInterval(div(1, 4), div(2, 3));
		assertEquals(e1, e2);
		assertEquals(e1.hashCode(), e2.hashCode());
		assertNotEquals(e1, e3);
		assertNotEquals(e1, div(1, 3));
	}
}

package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import parser.ast.ExpressionIdent;

public class PrismLangExceptionTest
{
	@Test
	public void prependKeepsOnePosition()
	{
		ExpressionIdent e = new ExpressionIdent("x");
		e.setPosition(4, 16, 4, 16);
		PrismLangException ex = new PrismLangException("Some error", e).prepend("Prefix: ");
		assertEquals("Prefix: Some error (\"x\", line 4, column 16)", ex.getMessage());
		assertEquals(e, ex.getASTElement());
	}
}

//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <david.parker@comlab.ox.ac.uk> (University of Oxford, formerly University of Birmingham)
//	
//------------------------------------------------------------------------------
//	
//	This file is part of PRISM.
//	
//	PRISM is free software; you can redistribute it and/or modify
//	it under the terms of the GNU General Public License as published by
//	the Free Software Foundation; either version 2 of the License, or
//	(at your option) any later version.
//	
//	PRISM is distributed in the hope that it will be useful,
//	but WITHOUT ANY WARRANTY; without even the implied warranty of
//	MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
//	GNU General Public License for more details.
//	
//	You should have received a copy of the GNU General Public License
//	along with PRISM; if not, write to the Free Software Foundation,
//	Inc., 59 Temple Place, Suite 330, Boston, MA  02111-1307  USA
//	
//==============================================================================

package parser.visitor;

import parser.ast.*;
import parser.type.TypeDistribution;
import parser.type.TypeDouble;
import prism.PrismLangException;

/**
 * Simplify expressions (constant propagation, ...)
 */
public class Simplify extends ASTTraverseModify
{
	public Object visit(ExpressionBinaryOp e) throws PrismLangException
	{
		// Apply recursively
		e.setOperand1((Expression) (e.getOperand1().accept(this)));
		e.setOperand2((Expression) (e.getOperand2().accept(this)));
		// Products of distributions (&) are not simplified further (they are not Boolean operators)
		if (e.getType() instanceof TypeDistribution) {
			return e;
		}
		// If all operands are literals, replace with literal
		if (e.getOperand1() instanceof ExpressionLiteral && e.getOperand2() instanceof ExpressionLiteral) {
			return replace(e, new ExpressionLiteral(e.getType(), e.evaluate()));
		}
		// Other special cases
		switch (e.getOperator()) {
		case ExpressionBinaryOp.IMPLIES:
			if (Expression.isFalse(e.getOperand1()) || Expression.isTrue(e.getOperand2()))
				return replace(e, Expression.True());
			if (Expression.isFalse(e.getOperand2()))
				return replace(e, Expression.Not(e.getOperand1()));
			if (Expression.isTrue(e.getOperand1()))
				return replace(e, e.getOperand2());
			break;
		case ExpressionBinaryOp.IFF:
			if (Expression.isFalse(e.getOperand1())) {
				if (Expression.isFalse(e.getOperand2())) {
					return replace(e, Expression.True());
				} else if (Expression.isTrue(e.getOperand2())) {
					return replace(e, Expression.False());
				}
			}
			if (Expression.isTrue(e.getOperand1())) {
				if (Expression.isFalse(e.getOperand2())) {
					return replace(e, Expression.False());
				} else if (Expression.isTrue(e.getOperand2())) {
					return replace(e, Expression.True());
				}
			}
			break;
		case ExpressionBinaryOp.OR:
			if (Expression.isTrue(e.getOperand1()) || Expression.isTrue(e.getOperand2()))
				return replace(e, Expression.True());
			if (Expression.isFalse(e.getOperand2()))
				return replace(e, e.getOperand1());
			if (Expression.isFalse(e.getOperand1()))
				return replace(e, e.getOperand2());
			break;
		case ExpressionBinaryOp.AND:
			if (Expression.isFalse(e.getOperand1()) || Expression.isFalse(e.getOperand2()))
				return replace(e, Expression.False());
			if (Expression.isTrue(e.getOperand2()))
				return replace(e, e.getOperand1());
			if (Expression.isTrue(e.getOperand1()))
				return replace(e, e.getOperand2());
			break;
		case ExpressionBinaryOp.PLUS:
			if (Expression.isInt(e.getOperand2()) && e.getOperand2().evaluateInt() == 0)
				return replace(e, e.getOperand1());
			if (Expression.isInt(e.getOperand1()) && e.getOperand1().evaluateInt() == 0)
				return replace(e, e.getOperand2());
			if (Expression.isDouble(e.getOperand2()) && e.getOperand2().evaluateDouble() == 0.0) {
				// Need to be careful that type is preserved
				e.getOperand1().setType(e.getType());
				return replace(e, e.getOperand1());
			}
			if (Expression.isDouble(e.getOperand1()) && e.getOperand1().evaluateDouble() == 0.0) {
				// Need to be careful that type is preserved
				e.getOperand2().setType(e.getType());
				return replace(e, e.getOperand2());
			}
			break;
		case ExpressionBinaryOp.MINUS:
			if (Expression.isInt(e.getOperand2()) && e.getOperand2().evaluateInt() == 0)
				return replace(e, e.getOperand1());
			if (Expression.isInt(e.getOperand1()) && e.getOperand1().evaluateInt() == 0) {
				ExpressionUnaryOp simplified = new ExpressionUnaryOp(ExpressionUnaryOp.MINUS, e.getOperand2());
				// preserve type
				simplified.setType(e.getType());
				return replace(e, simplified);
			}
			if (Expression.isDouble(e.getOperand2()) && e.getOperand2().evaluateDouble() == 0.0) {
				// Need to be careful that type is preserved
				e.getOperand1().setType(e.getType());
				return replace(e, e.getOperand1());
			}
			if (Expression.isDouble(e.getOperand1()) && e.getOperand1().evaluateDouble() == 0.0) {
				ExpressionUnaryOp simplified = new ExpressionUnaryOp(ExpressionUnaryOp.MINUS, e.getOperand2());
				// preserve type
				simplified.setType(e.getType());
				return replace(e, simplified);
			}
			break;
		case ExpressionBinaryOp.TIMES:
			if (Expression.isInt(e.getOperand2()) && e.getOperand2().evaluateInt() == 1)
				return replace(e, e.getOperand1());
			if (Expression.isInt(e.getOperand1()) && e.getOperand1().evaluateInt() == 1)
				return replace(e, e.getOperand2());
			if (Expression.isDouble(e.getOperand2()) && e.getOperand2().evaluateDouble() == 1.0) {
				// Need to be careful that type is preserved
				e.getOperand1().setType(e.getType());
				return replace(e, e.getOperand1());
			}
			if (Expression.isDouble(e.getOperand1()) && e.getOperand1().evaluateDouble() == 1.0) {
				// Need to be careful that type is preserved
				e.getOperand2().setType(e.getType());
				return replace(e, e.getOperand2());
			}
			if (Expression.isInt(e.getOperand2()) && e.getOperand2().evaluateInt() == 0) {
				// Need to be careful that type is preserved
				return replace(e, (e.getType() instanceof TypeDouble) ? Expression.Double(0.0) : Expression.Int(0));
			}
			if (Expression.isInt(e.getOperand1()) && e.getOperand1().evaluateInt() == 0) {
				// Need to be careful that type is preserved
				return replace(e, (e.getType() instanceof TypeDouble) ? Expression.Double(0.0) : Expression.Int(0));
			}
			if (Expression.isDouble(e.getOperand2()) && e.getOperand2().evaluateDouble() == 0.0) {
				// Need to be careful that type is preserved
				return replace(e, (e.getType() instanceof TypeDouble) ? Expression.Double(0.0) : Expression.Int(0));
			}
			if (Expression.isDouble(e.getOperand1()) && e.getOperand1().evaluateDouble() == 0.0) {
				// Need to be careful that type is preserved
				return replace(e, (e.getType() instanceof TypeDouble) ? Expression.Double(0.0) : Expression.Int(0));
			}
			break;
		}
		return e;
	}

	public Object visit(ExpressionUnaryOp e) throws PrismLangException
	{
		// Apply recursively
		e.setOperand((Expression) (e.getOperand().accept(this)));
		// If operand is a literal, replace with literal
		// (whose type is that of a single value, even if e was, before simplification, a distribution)
		if (e.getOperand() instanceof ExpressionLiteral) {
			return replace(e, new ExpressionLiteral(TypeDistribution.valueType(e.getType()), e.evaluate()));
		}
		// Even if not a literal, remove any parentheses
		if (e.getOperator() == ExpressionUnaryOp.PARENTH) {
			return replace(e, e.getOperand());
		}
		return e;
	}

	public Object visit(ExpressionITE e) throws PrismLangException
	{
		// Apply recursively
		e.setOperand1((Expression) (e.getOperand1().accept(this)));
		e.setOperand2((Expression) (e.getOperand2().accept(this)));
		e.setOperand3((Expression) (e.getOperand3().accept(this)));

		// If 'if' operand is true, replace with 'then' part
		if (Expression.isTrue(e.getOperand1())) {
			return replace(e, e.getOperand2());
		}

		// If 'if' operand is false, replace with 'else' part
		if (Expression.isFalse(e.getOperand1())) {
			return replace(e, e.getOperand3());
		}

		return e;
	}

	public Object visit(ExpressionFunc e) throws PrismLangException
	{
		int i, n;
		boolean literal;
		// Apply recursively
		n = e.getNumOperands();
		for (i = 0; i < n; i++) {
			if (e.getOperand(i) != null) e.setOperand(i, (Expression)(e.getOperand(i).accept(this)));
		}
		// If all operands are literals, replace with literal
		literal = true;
		n = e.getNumOperands();
		for (i = 0; i < n; i++) {
			if (!(e.getOperand(i) instanceof ExpressionLiteral)) {
				literal = false;
				break;
			}
		}
		if (literal) {
			return replace(e, new ExpressionLiteral(e.getType(), e.evaluate()));
		}
		return e;
	}
	
	public Object visit(ExpressionFormula e) throws PrismLangException
	{
		// If formula has an attached definition, just replace it with that
		return replace(e, e.getDefinition() != null ? e.getDefinition() : e);
	}
	
	private Expression replace(Expression eOld, Expression eNew)
	{
		eNew.setPosition(eOld);
		return eNew;
	}
}

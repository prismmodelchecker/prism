//==============================================================================
//	
//	Copyright (c) 2026-
//	Authors:
//	* Dave Parker <david.parker@cs.ox.ac.uk> (University of Oxford)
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

package parser.ast;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import parser.EvaluateContext;
import parser.visitor.ASTVisitor;
import parser.visitor.DeepCopy;
import prism.PrismLangException;

/**
 * A weighted sum {@code p1:e1 + p2:e2 + ...} of values, i.e., a (discrete) probability
 * distribution over values, e.g., the right-hand side of {@code x'=0.9:1+0.1:2}.
 */
public class ExpressionWeighted extends Expression
{
	// Weights and values
	protected List<Expression> weights = new ArrayList<>();
	protected List<Expression> values = new ArrayList<>();

	// Constructors

	public ExpressionWeighted()
	{
	}

	// Set methods

	public void addTerm(Expression weight, Expression value)
	{
		weights.add(weight);
		values.add(value);
	}

	public void setWeight(int i, Expression weight)
	{
		weights.set(i, weight);
	}

	public void setValue(int i, Expression value)
	{
		values.set(i, value);
	}

	// Get methods

	public int getNumTerms()
	{
		return weights.size();
	}

	public Expression getWeight(int i)
	{
		return weights.get(i);
	}

	public Expression getValue(int i)
	{
		return values.get(i);
	}

	// Methods required for Expression:

	@Override
	public boolean isConstant()
	{
		for (int i = 0; i < weights.size(); i++) {
			if (!weights.get(i).isConstant() || !values.get(i).isConstant()) {
				return false;
			}
		}
		return true;
	}

	@Override
	public boolean isProposition()
	{
		return false;
	}

	@Override
	public Object evaluate(EvaluateContext ec) throws PrismLangException
	{
		throw new PrismLangException("Cannot evaluate a distribution to a single value", this);
	}

	@Override
	public boolean returnsSingleValue()
	{
		return false;
	}

	@Override
	public Precedence getPrecedence()
	{
		// Lowest, so that a weighted sum is bracketed whenever it is an operand
		return Precedence.WEIGHTED_SUM;
	}

	// Methods required for ASTElement:

	@Override
	public Object accept(ASTVisitor v) throws PrismLangException
	{
		return v.visit(this);
	}

	@Override
	public ExpressionWeighted deepCopy(DeepCopy copier) throws PrismLangException
	{
		copier.copyAll(weights);
		copier.copyAll(values);
		return this;
	}

	@Override
	public ExpressionWeighted clone()
	{
		ExpressionWeighted clone = (ExpressionWeighted) super.clone();
		clone.weights = new ArrayList<>(weights);
		clone.values = new ArrayList<>(values);
		return clone;
	}

	// Standard methods

	/**
	 * String for a weight in a weighted sum, bracketed if it could be misread
	 * (e.g., a conditional, whose ":" would be ambiguous).
	 */
	static String weightString(Expression w)
	{
		return w instanceof ExpressionITE ? "(" + w + ")" : w.toString();
	}

	/**
	 * String for a value (term) in a weighted sum, bracketed unless it is atomic,
	 * since a term cannot contain e.g. an unbracketed "+".
	 */
	static String termString(Expression v)
	{
		boolean atomic = v instanceof ExpressionLiteral || v instanceof ExpressionIdent || v instanceof ExpressionVar
				|| v instanceof ExpressionConstant || v instanceof ExpressionFunc || v instanceof ExpressionTuple || v instanceof ExpressionFormula
				|| (v instanceof ExpressionUnaryOp && ((ExpressionUnaryOp) v).getOperator() == ExpressionUnaryOp.PARENTH);
		return atomic ? v.toString() : "(" + v + ")";
	}

	@Override
	public String toString()
	{
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < weights.size(); i++) {
			if (i > 0) {
				sb.append(" + ");
			}
			sb.append(weightString(weights.get(i))).append(":").append(termString(values.get(i)));
		}
		return sb.toString();
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(weights, values);
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
			return true;
		if (obj == null || getClass() != obj.getClass())
			return false;
		ExpressionWeighted other = (ExpressionWeighted) obj;
		return Objects.equals(weights, other.weights) && Objects.equals(values, other.values);
	}
}

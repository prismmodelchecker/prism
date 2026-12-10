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

import java.util.Objects;

import parser.EvaluateContext;
import parser.visitor.ASTVisitor;
import parser.visitor.DeepCopy;
import prism.PrismLangException;

/**
 * A range {@code [a..b]}: the integers from a to b (inclusive).
 * In expressions, this is only allowed as the argument of the built-in function {@code unif},
 * as in {@code x'=unif([1..6])}, a uniform distribution over the range (see {@link ExpressionFunc#UNIF}).
 * The bounds may depend on the state.
 */
public class ExpressionRange extends Expression
{
	// Bounds of the range
	protected Expression low;
	protected Expression high;

	// Constructors

	public ExpressionRange(Expression low, Expression high)
	{
		this.low = low;
		this.high = high;
	}

	// Set methods

	public void setLow(Expression low)
	{
		this.low = low;
	}

	public void setHigh(Expression high)
	{
		this.high = high;
	}

	// Get methods

	public Expression getLow()
	{
		return low;
	}

	public Expression getHigh()
	{
		return high;
	}

	// Methods required for Expression:

	@Override
	public boolean isConstant()
	{
		// Not a single value, so never evaluated (or simplified) as one
		return false;
	}

	@Override
	public boolean isProposition()
	{
		return false;
	}

	@Override
	public Object evaluate(EvaluateContext ec) throws PrismLangException
	{
		throw new PrismLangException("Cannot evaluate a range to a single value", this);
	}

	@Override
	public boolean returnsSingleValue()
	{
		return false;
	}

	// Methods required for ASTElement:

	@Override
	public Object accept(ASTVisitor v) throws PrismLangException
	{
		return v.visit(this);
	}

	@Override
	public ExpressionRange deepCopy(DeepCopy copier) throws PrismLangException
	{
		low = copier.copy(low);
		high = copier.copy(high);
		return this;
	}

	@Override
	public ExpressionRange clone()
	{
		return (ExpressionRange) super.clone();
	}

	// Standard methods

	@Override
	public String toString()
	{
		return "[" + low + ".." + high + "]";
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(low, high);
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
			return true;
		if (obj == null || getClass() != obj.getClass())
			return false;
		ExpressionRange other = (ExpressionRange) obj;
		return Objects.equals(low, other.low) && Objects.equals(high, other.high);
	}
}

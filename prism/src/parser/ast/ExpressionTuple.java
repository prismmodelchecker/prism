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
 * A tuple {@code (e1,...,en)} (n &ge; 2), of type {@link parser.type.TypeTuple}.
 * Currently, tuples are only allowed in updates, as (parts of) the values of tuple assignments
 * ({@link ExpressionTupleAssignment}), e.g., {@code (x',y') = 0.5:(0,1) + 0.5:(1,0)}.
 * The components are values, not distributions: the (independent) product of distributions
 * is written with {@code &}, e.g., {@code (x',y') = unif([0..1]) & unif([0..1])}.
 */
public class ExpressionTuple extends Expression
{
	// Components
	protected List<Expression> components = new ArrayList<>();

	// Constructors

	public ExpressionTuple(List<Expression> components)
	{
		this.components = new ArrayList<>(components);
	}

	// Set methods

	public void setComponent(int i, Expression e)
	{
		components.set(i, e);
	}

	// Get methods

	public int getNumComponents()
	{
		return components.size();
	}

	public Expression getComponent(int i)
	{
		return components.get(i);
	}

	public List<Expression> getComponents()
	{
		return components;
	}

	// Methods required for Expression:

	@Override
	public boolean isConstant()
	{
		return components.stream().allMatch(Expression::isConstant);
	}

	@Override
	public boolean isProposition()
	{
		return false;
	}

	@Override
	public Object evaluate(EvaluateContext ec) throws PrismLangException
	{
		// Tuples are not (yet) values that can be evaluated: they only appear in tuple assignments,
		// which are rewritten into assignments to the individual variables
		throw new PrismLangException("Cannot evaluate a tuple", this);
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
	public ExpressionTuple deepCopy(DeepCopy copier) throws PrismLangException
	{
		copier.copyAll(components);
		return this;
	}

	@Override
	public ExpressionTuple clone()
	{
		ExpressionTuple clone = (ExpressionTuple) super.clone();
		clone.components = new ArrayList<>(components);
		return clone;
	}

	// Standard methods

	@Override
	public String toString()
	{
		StringBuilder sb = new StringBuilder("(");
		for (int i = 0; i < components.size(); i++) {
			sb.append(i > 0 ? "," : "").append(components.get(i));
		}
		return sb.append(")").toString();
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(components);
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
			return true;
		if (obj == null || getClass() != obj.getClass())
			return false;
		return Objects.equals(components, ((ExpressionTuple) obj).components);
	}
}

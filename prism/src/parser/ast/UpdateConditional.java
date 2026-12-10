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
 * A conditional update {@code c ? u1 : u2}: update {@code u1} if (Boolean) condition {@code c} is true,
 * and update {@code u2} otherwise. The two updates may assign different variables;
 * variables not assigned by the chosen one are unchanged.
 * (For a choice between values, e.g., {@code x' = c ? 1 : 2}, see {@link ExpressionITE}.)
 */
public class UpdateConditional extends Expression
{
	// Condition and the two updates
	protected Expression condition;
	protected Expression thenUpdate;
	protected Expression elseUpdate;

	// Constructors

	public UpdateConditional(Expression condition, Expression thenUpdate, Expression elseUpdate)
	{
		this.condition = condition;
		this.thenUpdate = thenUpdate;
		this.elseUpdate = elseUpdate;
	}

	// Set methods

	public void setCondition(Expression condition)
	{
		this.condition = condition;
	}

	public void setThenUpdate(Expression thenUpdate)
	{
		this.thenUpdate = thenUpdate;
	}

	public void setElseUpdate(Expression elseUpdate)
	{
		this.elseUpdate = elseUpdate;
	}

	// Get methods

	public Expression getCondition()
	{
		return condition;
	}

	public Expression getThenUpdate()
	{
		return thenUpdate;
	}

	public Expression getElseUpdate()
	{
		return elseUpdate;
	}

	// Methods required for Expression:

	@Override
	public boolean isConstant()
	{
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
		throw new PrismLangException("Cannot evaluate an update", this);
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
	public UpdateConditional deepCopy(DeepCopy copier) throws PrismLangException
	{
		condition = copier.copy(condition);
		thenUpdate = copier.copy(thenUpdate);
		elseUpdate = copier.copy(elseUpdate);
		return this;
	}

	@Override
	public UpdateConditional clone()
	{
		return (UpdateConditional) super.clone();
	}

	// Standard methods

	@Override
	public String toString()
	{
		// Branches are bracketed, unless they print as assignments (already bracketed),
		// "true" or a product of those; a conditional may follow directly in the else branch
		String c = condition instanceof ExpressionITE ? "(" + condition + ")" : condition.toString();
		return c + " ? " + branchString(thenUpdate, false) + " : " + branchString(elseUpdate, true);
	}

	/**
	 * String for an update used as a branch of a conditional update
	 * (or an operand of a product, or a term of a weighted sum, with {@code isElse} false),
	 * bracketed where needed to parse back in the same way.
	 */
	public static String branchString(Expression u, boolean isElse)
	{
		boolean brackets = u instanceof UpdateWeightedSum || (u instanceof UpdateConditional && !isElse);
		return brackets ? "(" + u + ")" : u.toString();
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(condition, thenUpdate, elseUpdate);
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
			return true;
		if (obj == null || getClass() != obj.getClass())
			return false;
		UpdateConditional other = (UpdateConditional) obj;
		return Objects.equals(condition, other.condition) && Objects.equals(thenUpdate, other.thenUpdate) && Objects.equals(elseUpdate, other.elseUpdate);
	}
}

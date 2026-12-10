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
 * A conjunction {@code u1 & u2 & ...} of updates: their (independent) product.
 * With no operands, this is the empty update {@code true}.
 */
public class UpdateAnd extends Expression
{
	// Operands (updates)
	protected List<Expression> operands = new ArrayList<>();

	// Constructors

	/**
	 * Create an empty conjunction (i.e., the update {@code true}).
	 */
	public UpdateAnd()
	{
	}

	// Set methods

	public void addOperand(Expression e)
	{
		operands.add(e);
	}

	public void setOperand(int i, Expression e)
	{
		operands.set(i, e);
	}

	// Get methods

	public int getNumOperands()
	{
		return operands.size();
	}

	public Expression getOperand(int i)
	{
		return operands.get(i);
	}

	public List<Expression> getOperands()
	{
		return operands;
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
	public UpdateAnd deepCopy(DeepCopy copier) throws PrismLangException
	{
		copier.copyAll(operands);
		return this;
	}

	@Override
	public UpdateAnd clone()
	{
		UpdateAnd clone = (UpdateAnd) super.clone();
		clone.operands = new ArrayList<>(operands);
		return clone;
	}

	// Standard methods

	@Override
	public String toString()
	{
		if (operands.isEmpty()) {
			return "true";
		}
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < operands.size(); i++) {
			if (i > 0) {
				sb.append(" & ");
			}
			Expression op = operands.get(i);
			sb.append(UpdateConditional.branchString(op, false));
		}
		return sb.toString();
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(operands);
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
			return true;
		if (obj == null || getClass() != obj.getClass())
			return false;
		return Objects.equals(operands, ((UpdateAnd) obj).operands);
	}
}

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
 * A weighted sum {@code p1:u1 + p2:u2 + ...} of updates, i.e., a probability distribution
 * over updates (or rates, for CTMCs; or intervals, for interval models).
 */
public class UpdateWeightedSum extends Expression
{
	// Weights and updates
	protected List<Expression> weights = new ArrayList<>();
	protected List<Expression> updates = new ArrayList<>();

	// Constructors

	public UpdateWeightedSum()
	{
	}

	// Set methods

	public void addTerm(Expression weight, Expression update)
	{
		weights.add(weight);
		updates.add(update);
	}

	public void setWeight(int i, Expression weight)
	{
		weights.set(i, weight);
	}

	public void setUpdate(int i, Expression update)
	{
		updates.set(i, update);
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

	public Expression getUpdate(int i)
	{
		return updates.get(i);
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
	public UpdateWeightedSum deepCopy(DeepCopy copier) throws PrismLangException
	{
		copier.copyAll(weights);
		copier.copyAll(updates);
		return this;
	}

	@Override
	public UpdateWeightedSum clone()
	{
		UpdateWeightedSum clone = (UpdateWeightedSum) super.clone();
		clone.weights = new ArrayList<>(weights);
		clone.updates = new ArrayList<>(updates);
		return clone;
	}

	// Standard methods

	@Override
	public String toString()
	{
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < weights.size(); i++) {
			if (i > 0) {
				sb.append(" + ");
			}
			Expression w = weights.get(i);
			Expression u = updates.get(i);
			sb.append(ExpressionWeighted.weightString(w)).append(" : ");
			sb.append(UpdateConditional.branchString(u, false));
		}
		return sb.toString();
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(weights, updates);
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
			return true;
		if (obj == null || getClass() != obj.getClass())
			return false;
		UpdateWeightedSum other = (UpdateWeightedSum) obj;
		return Objects.equals(weights, other.weights) && Objects.equals(updates, other.updates);
	}
}

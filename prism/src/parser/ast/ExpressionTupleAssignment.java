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
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import parser.EvaluateContext;
import parser.type.Type;
import parser.type.TypeDistribution;
import parser.type.TypeTuple;
import parser.visitor.ASTVisitor;
import parser.visitor.DeepCopy;
import prism.PrismLangException;

/**
 * An assignment to a tuple of variables {@code (x1',...,xn')=e} (n &ge; 2) in an update,
 * where the value {@code e} is a tuple, or a distribution over tuples, e.g.,
 * {@code (x',y') = 0.3:(0,0) + 0.7:(1,1)} (a joint distribution) or
 * {@code (x',y') = unif([0..2]) & (0.5:0 + 0.5:1)} (a product of distributions).
 * It is equivalent to an update over the individual variables, given by {@link #toUpdate()},
 * e.g., {@code 0.3:(x'=0)&(y'=0) + 0.7:(x'=1)&(y'=1)} or
 * {@code (x'=unif([0..2])) & (y'=0.5:0+0.5:1)}. (Only tuples are split up:
 * products and {@code unif} are not expanded into their possible values.)
 */
public class ExpressionTupleAssignment extends Expression
{
	// Variables being assigned (unprimed names)
	protected List<ExpressionIdent> vars;
	// Value assigned (a tuple, or a distribution over tuples)
	protected Expression value;
	// Types of the variables assigned (null if not yet known)
	protected Type[] varTypes;
	// Indices of the variables assigned (in the model's variable list; -1 if not yet known)
	protected int[] varIndices;

	// Constructors

	public ExpressionTupleAssignment(List<ExpressionIdent> vars, Expression value)
	{
		this.vars = new ArrayList<>(vars);
		this.value = value;
		varTypes = new Type[vars.size()];
		varIndices = new int[vars.size()];
		Arrays.fill(varIndices, -1);
	}

	// Set methods

	public void setVar(int i, ExpressionIdent var)
	{
		vars.set(i, var);
	}

	public void setValue(Expression value)
	{
		this.value = value;
	}

	/**
	 * Set the type of the {@code i}th variable assigned.
	 */
	public void setVarType(int i, Type varType)
	{
		varTypes[i] = varType;
	}

	/**
	 * Set the index of the {@code i}th variable assigned (in the model's variable list).
	 */
	public void setVarIndex(int i, int varIndex)
	{
		varIndices[i] = varIndex;
	}

	// Get methods

	public int getNumVars()
	{
		return vars.size();
	}

	public ExpressionIdent getVar(int i)
	{
		return vars.get(i);
	}

	public String getVarName(int i)
	{
		return vars.get(i).getName();
	}

	public Expression getValue()
	{
		return value;
	}

	/**
	 * Get the type of the {@code i}th variable assigned (null if not yet known).
	 */
	public Type getVarType(int i)
	{
		return varTypes[i];
	}

	/**
	 * Get the index of the {@code i}th variable assigned (-1 if not yet known).
	 */
	public int getVarIndex(int i)
	{
		return varIndices[i];
	}

	/**
	 * Get the equivalent update over the individual variables:
	 * a tuple {@code (e1,...,en)} gives {@code (x1'=e1)&...&(xn'=en)},
	 * a weighted sum of tuples gives a weighted sum of updates,
	 * a product of distributions {@code d1 & d2} gives a product of updates,
	 * each assigning as many of the variables (in order) as its distribution has components,
	 * and {@code c ? t1 : t2} gives the conditional update {@code c ? u1 : u2}.
	 * The resulting assignments have the variables' types and indices (if known).
	 * The parts of the value are not copied.
	 * This requires type checking to have been done.
	 */
	public Expression toUpdate() throws PrismLangException
	{
		return toUpdate(value, 0, getNumVars());
	}

	/**
	 * Get the update assigning {@code v} to the {@code n} variables from the {@code first}th.
	 */
	private Expression toUpdate(Expression v, int first, int n) throws PrismLangException
	{
		// Single variable, for one operand of a product
		if (n == 1) {
			return toAssignment(v, first);
		}
		// Remove brackets
		while (Expression.isParenth(v)) {
			v = ((ExpressionUnaryOp) v).getOperand();
		}
		if (v instanceof ExpressionTuple) {
			ExpressionTuple tuple = (ExpressionTuple) v;
			if (tuple.getNumComponents() != n) {
				throw new PrismLangException("Tuple has " + tuple.getNumComponents() + " components, but " + n + " variables are assigned", v);
			}
			UpdateAnd and = new UpdateAnd();
			for (int i = 0; i < n; i++) {
				and.addOperand(toAssignment(tuple.getComponent(i), first + i));
			}
			and.setPosition(v);
			return and;
		}
		if (v instanceof ExpressionWeighted) {
			ExpressionWeighted distr = (ExpressionWeighted) v;
			UpdateWeightedSum sum = new UpdateWeightedSum();
			for (int i = 0; i < distr.getNumTerms(); i++) {
				sum.addTerm(distr.getWeight(i), toUpdate(distr.getValue(i), first, n));
			}
			sum.setPosition(v);
			return sum;
		}
		if (v instanceof ExpressionITE) {
			ExpressionITE ite = (ExpressionITE) v;
			UpdateConditional cond = new UpdateConditional(ite.getOperand1(), toUpdate(ite.getOperand2(), first, n), toUpdate(ite.getOperand3(), first, n));
			cond.setPosition(v);
			return cond;
		}
		if (v instanceof ExpressionBinaryOp && ((ExpressionBinaryOp) v).getOperator() == ExpressionBinaryOp.AND) {
			// Product of distributions: split the variables between them
			ExpressionBinaryOp product = (ExpressionBinaryOp) v;
			Type t1 = TypeDistribution.valueType(product.getOperand1().getType());
			int n1 = t1 instanceof TypeTuple ? ((TypeTuple) t1).getNumComponents() : 1;
			UpdateAnd and = new UpdateAnd();
			and.addOperand(toUpdate(product.getOperand1(), first, n1));
			and.addOperand(toUpdate(product.getOperand2(), first + n1, n - n1));
			and.setPosition(v);
			return and;
		}
		throw new PrismLangException("The value of a tuple assignment must be a tuple, a weighted sum or product (&) of distributions, or ? : between them", v);
	}

	/**
	 * Get the assignment of {@code v} (a value or distribution) to the {@code i}th variable.
	 */
	private ExpressionAssignment toAssignment(Expression v, int i)
	{
		ExpressionAssignment assign = new ExpressionAssignment(vars.get(i), v);
		assign.setVarType(varTypes[i]);
		assign.setVarIndex(varIndices[i]);
		assign.setPosition(v);
		return assign;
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
	public ExpressionTupleAssignment deepCopy(DeepCopy copier) throws PrismLangException
	{
		copier.copyAll(vars);
		value = copier.copy(value);
		return this;
	}

	@Override
	public ExpressionTupleAssignment clone()
	{
		ExpressionTupleAssignment clone = (ExpressionTupleAssignment) super.clone();
		clone.vars = new ArrayList<>(vars);
		clone.varTypes = varTypes.clone();
		clone.varIndices = varIndices.clone();
		return clone;
	}

	// Standard methods

	@Override
	public String toString()
	{
		StringBuilder sb = new StringBuilder("((");
		for (int i = 0; i < vars.size(); i++) {
			sb.append(i > 0 ? "," : "").append(vars.get(i).getName()).append("'");
		}
		return sb.append(")=").append(value).append(")").toString();
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(vars, value);
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
			return true;
		if (obj == null || getClass() != obj.getClass())
			return false;
		ExpressionTupleAssignment other = (ExpressionTupleAssignment) obj;
		return Objects.equals(vars, other.vars) && Objects.equals(value, other.value);
	}
}

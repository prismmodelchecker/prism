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
import parser.type.Type;
import parser.visitor.ASTVisitor;
import parser.visitor.DeepCopy;
import prism.PrismLangException;

/**
 * An assignment {@code x'=e} in an update: variable {@code x} gets value {@code e}
 * (which may be a distribution, e.g. a weighted sum {@link ExpressionWeighted}).
 */
public class ExpressionAssignment extends Expression
{
	// Variable being assigned (unprimed name)
	protected ExpressionIdent var;
	// Value assigned (may be a distribution)
	protected Expression value;
	// Type of the variable assigned (null if not yet known)
	protected Type varType = null;
	// Index of the variable assigned (in the model's variable list; -1 if not yet known)
	protected int varIndex = -1;

	// Constructors

	public ExpressionAssignment(ExpressionIdent var, Expression value)
	{
		this.var = var;
		this.value = value;
	}

	// Set methods

	public void setVar(ExpressionIdent var)
	{
		this.var = var;
	}

	public void setValue(Expression value)
	{
		this.value = value;
	}

	/**
	 * Set the type of the variable assigned.
	 */
	public void setVarType(Type varType)
	{
		this.varType = varType;
	}

	/**
	 * Set the index of the variable assigned (in the model's variable list).
	 */
	public void setVarIndex(int varIndex)
	{
		this.varIndex = varIndex;
	}

	// Get methods

	public ExpressionIdent getVar()
	{
		return var;
	}

	public String getVarName()
	{
		return var.getName();
	}

	public Expression getValue()
	{
		return value;
	}

	/**
	 * Get the type of the variable assigned (null if not yet known).
	 */
	public Type getVarType()
	{
		return varType;
	}

	/**
	 * Get the index of the variable assigned (in the model's variable list; -1 if not yet known).
	 */
	public int getVarIndex()
	{
		return varIndex;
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
	public ExpressionAssignment deepCopy(DeepCopy copier) throws PrismLangException
	{
		var = copier.copy(var);
		value = copier.copy(value);
		return this;
	}

	@Override
	public ExpressionAssignment clone()
	{
		return (ExpressionAssignment) super.clone();
	}

	// Standard methods

	@Override
	public String toString()
	{
		return "(" + var.getName() + "'=" + value + ")";
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(var, value);
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
			return true;
		if (obj == null || getClass() != obj.getClass())
			return false;
		ExpressionAssignment other = (ExpressionAssignment) obj;
		return Objects.equals(var, other.var) && Objects.equals(value, other.value);
	}
}

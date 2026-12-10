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

package parser.ast;

import parser.visitor.ASTVisitor;
import parser.visitor.DeepCopy;
import prism.PrismLangException;

public class Command extends ASTElement
{
	// Action label
	private String synch;
	// Index of action label in model's list of all actions ("synchs")
	// This is 1-indexed, with 0 denoting an independent ("tau"-labelled) command.
	// -1 denotes not (yet) known.
	private int synchIndex;
	// Guard
	private Expression guard;
	// Update (ExpressionAssignment, ExpressionTupleAssignment, UpdateAnd, UpdateWeightedSum, UpdateConditional, ...)
	private Expression update;
	// Parent module
	private Module parent;
	
	// Constructor
	
	public Command()
	{
		synch = "";
		synchIndex = -1;
		guard = null;
		update = null;
	}
	
	// Set methods
	
	public void setSynch(String s)
	{
		synch = s;
	}
	
	public void setSynchIndex(int i)
	{
		synchIndex = i;
	}
	
	public void setGuard(Expression g)
	{
		guard = g;
	}
	
	/**
	 * Set the update of this command (an {@link ExpressionAssignment}, {@link ExpressionTupleAssignment},
	 * {@link UpdateAnd}, {@link UpdateWeightedSum} or {@link UpdateConditional}).
	 */
	public void setUpdate(Expression u)
	{
		update = u;
	}
	
	public void setParent(Module m)
	{
		parent = m;
	}

	// Get methods

	/**
	 * Get the action label for this command. For independent ("tau"-labelled) commands,
	 * this is the empty string "" (it should never be null).
	 */
	public String getSynch()
	{
		return synch;
	}
	
	/**
	 * Get the index of the action label for this command (in the model's list of actions).
	 * This is 1-indexed, with 0 denoting an independent ("tau"-labelled) command.
	// -1 denotes not (yet) known.
	 */
	public int getSynchIndex()
	{
		return synchIndex;
	}

	/**
	 * Returns true if this is an unlabelled command ("[] ..."),
	 * i.e., if there is no synchronous action label attached to it.
	 */
	public boolean isUnlabelled()
	{
		return "".equals(getSynch());
	}

	public Expression getGuard()
	{
		return guard;
	}
	
	/**
	 * Get the update of this command (an {@link ExpressionAssignment}, {@link ExpressionTupleAssignment},
	 * {@link UpdateAnd}, {@link UpdateWeightedSum} or {@link UpdateConditional}).
	 */
	public Expression getUpdate()
	{
		return update;
	}

	/**
	 * Get the update of this command in the old {@link Updates} form
	 * (probabilities/rates, each with a conjunction of deterministic assignments).
	 * This is constructed on each call, from the update (see {@link #getUpdate()}),
	 * expanding distributions and products. It is temporary, for the parts of PRISM
	 * (model construction) that have not been ported to the new representation.
	 */
	public Updates getUpdates() throws PrismLangException
	{
		Updates ups = parser.UpdateLowering.lower(update);
		ups.setParent(this);
		return ups;
	}
	
	public Module getParent()
	{
		return parent;
	}
	
	// Methods required for ASTElement:
	
	/**
	 * Visitor method.
	 */
	public Object accept(ASTVisitor v) throws PrismLangException
	{
		return v.visit(this);
	}
	
	/**
	 * Convert to string.
	 */
	public String toString()
	{
		String s = "[" + synch;
		s += "] " + guard + " -> " + update;
		return s;
	}
	
	@Override
	public Command deepCopy(DeepCopy copier) throws PrismLangException
	{
		guard = copier.copy(guard);
		update = copier.copy(update);

		return this;
	}

	@Override
	public Command clone()
	{
		return (Command) super.clone();
	}
}

//------------------------------------------------------------------------------

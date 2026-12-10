//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <d.a.parker@cs.bham.ac.uk> (University of Birmingham)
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

package simulator;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

import parser.State;
import parser.VarList;
import parser.ast.Command;
import parser.ast.Expression;
import parser.EvaluateContext;
import parser.EvaluateContext.EvalMode;
import parser.EvaluateContextState;
import parser.EvaluateContextStateAndNextState;
import parser.FactoredUpdate;
import parser.ast.ExpressionAssignment;
import prism.Evaluator;
import prism.ModelType;
import prism.PrismException;
import prism.PrismLangException;

/**
 * A mutable implementation of {@link simulator.Choice},
 * i.e, a representation of a single (nondeterministic) choice in a PRISM model,
 * in the form of a list of transitions, each specified by updates to variables.
 */
public class ChoiceListFlexi<Value> implements Choice<Value>
{
	// Evaluator for values/states
	protected Evaluator<Value> eval;
	
	// Module/action info, encoded as an integer.
	// For an independent (non-synchronous) choice, this is -i,
	// where i is the 1-indexed module index.
	// For a synchronous choice, this is the 1-indexed action index.
	protected int moduleOrActionIndex;

	// Command that the choice comes from (for a synchronous choice, that of the first module)
	protected Command command;
	// List of multiple updates and associated probabilities/rates
	// Probabilities/rates are already (partially) evaluated,
	// target states are just stored as lists of (deterministic) assignments (for efficiency)
	protected List<List<ExpressionAssignment>> updates;
	protected List<Value> probability;
	// If the values of some assignments refer to primed variables, the variables that each such
	// assignment refers to primed (so that assignments are evaluated in the right order); otherwise null
	protected Map<ExpressionAssignment, BitSet> primedReads;
	
	// For real-time models, the clock guard,
	// i.e., an expression over clock variables
	// denoting when it can be taken.
	protected Expression clockGuard;

	/**
	 * Create empty choice.
	 */
	public ChoiceListFlexi(Evaluator<Value> eval)
	{
		// Store evaluator
		this.eval = eval;
		// Initialise
		updates = new ArrayList<>();
		probability = new ArrayList<Value>();
		clockGuard = null;
	}

	/**
	 * Copy constructor.
	 * NB: Does a shallow, not deep, copy with respect to references to probability/update objects.
	 */
	public ChoiceListFlexi(ChoiceListFlexi<Value> ch)
	{
		eval = ch.eval;
		moduleOrActionIndex = ch.moduleOrActionIndex;
		command = ch.command;
		updates = new ArrayList<>(ch.updates.size());
		for (List<ExpressionAssignment> list : ch.updates) {
			updates.add(new ArrayList<>(list));
		}
		probability = new ArrayList<Value>(ch.size());
		for (Value p : ch.probability) {
			probability.add(p);
		}
		clockGuard = ch.clockGuard;
		primedReads = ch.primedReads;
	}

	// Set methods

	/**
	 * Set the module/action for this choice, encoded as an integer
	 * (-i for independent in ith module, i for synchronous on ith action)
	 * (in both cases, modules/actions are 1-indexed)
	 */
	public void setModuleOrActionIndex(int moduleOrActionIndex)
	{
		this.moduleOrActionIndex = moduleOrActionIndex;
	}

	/**
	 * Set the command that the choice comes from
	 * (for a synchronous choice, that of the first module).
	 */
	public void setCommand(Command command)
	{
		this.command = command;
	}

	/**
	 * Set, for assignments whose values refer to primed variables, the variables that each refers to primed
	 * (null if there are none); assignments are then evaluated in an order respecting these dependencies.
	 */
	public void setPrimedReads(Map<ExpressionAssignment, BitSet> primedReads)
	{
		this.primedReads = primedReads;
	}

	/**
	 * Set the clock guard
	 */
	public void setClockGuard(Expression clockGuard)
	{
		this.clockGuard = clockGuard;
	}

	/**
	 * Add a transition to this choice.
	 * @param probability Probability (or rate) of the transition
	 * @param ups List of (deterministic) assignments defining transition
	 */
	public void add(Value probability, List<ExpressionAssignment> ups)
	{
		this.updates.add(ups);
		this.probability.add(probability);
	}

	@Override
	public void scaleProbabilitiesBy(Value d)
	{
		int i, n;
		n = size();
		for (i = 0; i < n; i++) {
			probability.set(i, eval.multiply(probability.get(i), d));
		}
	}

	/**
	 * Modify this choice, constructing product of it with another.
	 */
	public void productWith(ChoiceListFlexi<Value> ch)
	{
		List<ExpressionAssignment> list;
		int i, j, n, n2;
		Value pi;

		n = ch.size();
		n2 = size();
		// Loop through each (ith) element of new choice (skipping first)
		for (i = 1; i < n; i++) {
			pi = ch.getProbability(i);
			// Loop through each (jth) element of existing choice
			for (j = 0; j < n2; j++) {
				// Create new element (i,j) of product 
				list = new ArrayList<>(updates.get(j).size() + ch.updates.get(i).size());
				list.addAll(updates.get(j));
				list.addAll(ch.updates.get(i));
				add(eval.multiply(pi, getProbability(j)), list);
			}
		}
		// Modify elements of current choice to get (0,j) elements of product
		pi = ch.getProbability(0);
		for (j = 0; j < n2; j++) {
			updates.get(j).addAll(ch.updates.get(0));
			probability.set(j, eval.multiply(pi, probability.get(j)));
		}
		if (ch.clockGuard != null) {
			clockGuard = (clockGuard == null) ? ch.clockGuard : Expression.And(clockGuard, ch.clockGuard);
		}
		if (primedReads == null) {
			primedReads = ch.primedReads;
		}
	}

	// Get methods

	@Override
	public int getModuleOrActionIndex()
	{
		return moduleOrActionIndex;
	}

	@Override
	public String getModuleOrAction()
	{
		// Action label (or absence of) will be the same for all updates in a choice
		Command c = command;
		if ("".equals(c.getSynch()))
			return c.getParent().getName();
		else
			return "[" + c.getSynch() + "]";
	}

	@Override
	public Expression getClockGuard()
	{
		return clockGuard;
	}
	
	@Override
	public int size()
	{
		return probability.size();
	}

	@Override
	public String getUpdateString(int i, State currentState) throws PrismLangException
	{
		// If values refer to primed variables, compute the new state first
		State newState = primedReads == null ? null : computeTarget(i, currentState, null);
		String s = "";
		boolean first = true;
		for (ExpressionAssignment a : updates.get(i)) {
			if (first)
				first = false;
			else
				s += ", ";
			s += a.getVarName() + "'=" + (newState == null ? a.getValue().evaluate(currentState) : newState.varValues[a.getVarIndex()]);
		}
		return s;
	}

	@Override
	public String getUpdateStringFull(int i)
	{
		String s = "";
		boolean first = true;
		for (ExpressionAssignment a : updates.get(i)) {
			if (first)
				first = false;
			else
				s += " & ";
			s += a;
		}
		return s;
	}

	@Override
	public State computeTarget(int i, State currentState, VarList varList) throws PrismLangException
	{
		State newState = new State(currentState);
		computeTarget(i, currentState, newState, varList);
		return newState;
	}

	@Override
	public void computeTarget(int i, State currentState, State newState, VarList varList) throws PrismLangException
	{
		EvalMode evalMode = eval.exact() ? EvalMode.EXACT : EvalMode.FP;
		// If values refer to primed variables, evaluate assignments in dependency order
		if (primedReads != null) {
			EvaluateContextStateAndNextState ec = new EvaluateContextStateAndNextState(currentState, newState);
			ec.setEvaluationMode(evalMode);
			FactoredUpdate.applyAssignments(updates.get(i), primedReads, currentState, newState, ec);
			return;
		}
		EvaluateContext ec = new EvaluateContextState(currentState);
		ec.setEvaluationMode(evalMode);
		for (ExpressionAssignment a : updates.get(i)) {
			newState.setValue(a.getVarIndex(), a.getVarType().castValueTo(a.getValue().evaluate(ec)));
		}
	}

	@Override
	public Value getProbability(int i)
	{
		return probability.get(i);
	}

	@Override
	public Value getProbabilitySum()
	{
		Value sum = eval.zero();
		for (Value p : probability) {
			sum = eval.add(sum, p);
		}
		return sum;
	}

	@Override
	public int getIndexByProbabilitySum(Value x)
	{
		Value d = eval.zero();
		int n = size();
		int i;
		for (i = 0; eval.geq(x, d) && i < n; i++) {
			d = eval.add(d, probability.get(i));
		}
		return i - 1;
	}
	
	@Override
	public void checkValid(ModelType modelType) throws PrismException
	{
		// Currently nothing to do here:
		// Checks for bad probabilities/rates done earlier.
	}
	
	@Override
	public void checkForErrors(State currentState, VarList varList) throws PrismException
	{
		int i, n;
		n = size();
		for (i = 0; i < n; i++) {
			// If values refer to primed variables, compute the new state first
			State newState = primedReads == null ? null : computeTarget(i, currentState, varList);
			for (ExpressionAssignment a : updates.get(i)) {
				int index = a.getVarIndex();
				Object val = newState == null ? a.getValue().evaluate(currentState) : newState.varValues[index];
				int valNew = varList.encodeToInt(index, val);
				if (valNew < varList.getLow(index) || valNew > varList.getHigh(index))
					throw new PrismLangException("Value of variable " + a.getVarName() + " overflows", a.getValue());
			}
		}
	}
	
	@Override
	public String toString()
	{
		int i, n;
		boolean first = true;
		String s = "";
		if (clockGuard != null) {
			s += "(" + clockGuard + ")";
		}
		n = size();
		for (i = 0; i < n; i++) {
			if (first)
				first = false;
			else
				s += " + ";
			s += getProbability(i) + ":" + updates.get(i);
		}
		return s;
	}
}

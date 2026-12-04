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

package strat;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import explicit.InducedStateMap;
import explicit.Model;
import explicit.NondetModel;
import explicit.Product;
import explicit.SuccessorsIterator;
import prism.PrismException;
import prism.PrismLog;

/**
 * A finite-memory strategy for a model, given by a strategy (which may itself be randomised
 * and have memory) for the product of the model with a deterministic automaton.
 * The memory is a pair of an automaton state and a memory value of the product's strategy.
 * As for {@link FMDStrategyProduct}, the automaton is deterministic, so its state after moving
 * to a model state depends only on its current state and that model state; the product's
 * choices at a product state are those of its model state, in the same order.
 */
public class FMStrategyProduct<Value> extends StrategyExplicit<Value>
{
	/** The product */
	private Product<?> product;
	/** Strategy for the product model */
	private StrategyExplicit<Value> strat;
	/** Number of memory values of {@code strat} (1 if it is memoryless) */
	private int stratMemSize;
	/** Product state for each (model state, automaton state) pair, keyed by s * autSize + q */
	private Map<Long, Integer> productStates = new HashMap<>();
	/** Automaton state after moving to model state sNext from automaton state q, keyed by q * numModelStates + sNext */
	private Map<Long, Integer> automatonUpdates = new HashMap<>();

	/**
	 * Create a strategy for the original model of {@code product},
	 * from a strategy {@code strat} for its product model.
	 */
	@SuppressWarnings("unchecked")
	public FMStrategyProduct(Product<?> product, StrategyExplicit<Value> strat)
	{
		super((NondetModel<Value>) product.getOriginalModel());
		this.product = product;
		this.strat = strat;
		stratMemSize = strat.hasMemory() ? strat.getMemorySize() : 1;
		int autSize = product.getAutomatonSize();
		int numModelStates = model.getNumStates();
		explicit.Model<?> prodModel = product.getProductModel();
		int n = prodModel.getNumStates();
		for (int i = 0; i < n; i++) {
			int q = product.getAutomatonState(i);
			productStates.put((long) product.getModelState(i) * autSize + q, i);
			for (SuccessorsIterator succ = prodModel.getSuccessors(i); succ.hasNext(); ) {
				int j = succ.nextInt();
				automatonUpdates.put((long) q * numModelStates + product.getModelState(j), product.getAutomatonState(j));
			}
		}
	}

	/**
	 * Get the product state for model state s and memory value m, or -1 if there is none.
	 */
	private int productState(int s, int m)
	{
		if (m < 0) {
			return -1;
		}
		Integer i = productStates.get((long) s * product.getAutomatonSize() + m / stratMemSize);
		return i == null ? -1 : i;
	}

	/**
	 * Get the memory value of the product's strategy, for memory value m
	 * (-1, for any value, if that strategy is memoryless).
	 */
	private int stratMemory(int m)
	{
		return strat.hasMemory() ? m % stratMemSize : -1;
	}

	/**
	 * Combine an automaton state and a memory value of the product's strategy into a memory value
	 * (-1 if the latter is unknown).
	 */
	private int memory(int q, int mStrat)
	{
		if (!strat.hasMemory()) {
			return q;
		}
		return mStrat < 0 ? -1 : q * stratMemSize + mStrat;
	}

	// Memory

	@Override
	public Memory memory()
	{
		return Memory.FINITE;
	}

	@Override
	public int getMemorySize()
	{
		return product.getAutomatonSize() * stratMemSize;
	}

	@Override
	public int getInitialMemory(int sInit)
	{
		for (int i : product.getProductModel().getInitialStates()) {
			if (product.getModelState(i) == sInit) {
				return memory(product.getAutomatonState(i), strat.getInitialMemory(i));
			}
		}
		return -1;
	}

	@Override
	public int getUpdatedMemory(int m, Object action, int sNext)
	{
		if (m < 0) {
			return -1;
		}
		Integer qNext = automatonUpdates.get((long) (m / stratMemSize) * model.getNumStates() + sNext);
		if (qNext == null) {
			return -1;
		}
		if (!strat.hasMemory()) {
			return qNext;
		}
		Integer iNext = productStates.get((long) sNext * product.getAutomatonSize() + qNext);
		if (iNext == null) {
			return -1;
		}
		return memory(qNext, strat.getUpdatedMemory(stratMemory(m), action, iNext));
	}

	@Override
	public String getMemoryString(int m)
	{
		if (m < 0) {
			return "?";
		}
		String q = Integer.toString(m / stratMemSize);
		if (!strat.hasMemory()) {
			return q;
		}
		// A tuple: the automaton state, then the product strategy's memory (flattened, if a tuple)
		String mStrat = strat.getMemoryString(stratMemory(m));
		return "(" + q + "," + (mStrat.startsWith("(") ? mStrat.substring(1) : mStrat + ")");
	}

	// Decisions

	@Override
	public boolean isRandomised()
	{
		return strat.isRandomised();
	}

	@Override
	public Object getChoiceAction(int s, int m)
	{
		int i = productState(s, m);
		return i == -1 ? UNDEFINED : strat.getChoiceAction(i, stratMemory(m));
	}

	@Override
	public int getChoiceIndex(int s, int m)
	{
		int i = productState(s, m);
		return i == -1 ? whyUndefined(s, m).getCode() : strat.getChoiceIndex(i, stratMemory(m));
	}

	@Override
	public UndefinedReason whyUndefined(int s, int m)
	{
		if (m < 0) {
			return UndefinedReason.UNKNOWN;
		}
		// No matching product state: (s,m) cannot be reached
		int i = productState(s, m);
		if (i == -1) {
			return UndefinedReason.UNREACHABLE;
		}
		return strat.whyUndefined(i, stratMemory(m));
	}

	@Override
	public String getChoiceIndexString(int s, int m) throws PrismException
	{
		int i = productState(s, m);
		if (i == -1) {
			throw new PrismException("No choice index for an undefined choice");
		}
		return strat.getChoiceIndexString(i, stratMemory(m));
	}

	// Induced models and export

	@Override
	public Model<Value> constructInducedModel(StrategyExportOptions options, Consumer<InducedStateMap> stateMapConsumer) throws PrismException
	{
		return constructInducedModelWithMemory(options, stateMapConsumer);
	}

	@Override
	public void exportActions(PrismLog out, StrategyExportOptions options) throws PrismException
	{
		exportWithMemory(out, options, false);
	}

	@Override
	public void exportIndices(PrismLog out, StrategyExportOptions options) throws PrismException
	{
		exportWithMemory(out, options, true);
	}

	@Override
	public void clear()
	{
		strat.clear();
	}

	@Override
	public String toString()
	{
		return "[product strategy, " + getMemorySize() + " memory values: " + strat + "]";
	}
}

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

package explicit;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import io.ModelExportFormat;
import io.StateExportOptions;
import parser.State;
import prism.PrismLog;
import prism.PrismNotSupportedException;

/**
 * Class for explicit-state storage of a set of states of a model.
 */
public class StateSet implements prism.StateSet
{
	/** Indices of the states in the set */
	private BitSet states;
	/** The model */
	private Model<?> model;

	/**
	 * Create a set of states from a BitSet, which is stored directly, not copied.
	 * @param states Indices of the states in the set
	 * @param model The model
	 */
	public StateSet(BitSet states, Model<?> model)
	{
		this.states = states;
		this.model = model;
	}

	/**
	 * Create a list of sets of states, one from each of a list of BitSets, which are stored directly, not copied.
	 * @param list Indices of the states in each set
	 * @param model The model
	 */
	public static List<prism.StateSet> createList(List<BitSet> list, Model<?> model)
	{
		List<prism.StateSet> sets = new ArrayList<>(list.size());
		for (BitSet states : list) {
			sets.add(new StateSet(states, model));
		}
		return sets;
	}

	@Override
	public int size()
	{
		return states.cardinality();
	}

	@Override
	public String sizeString()
	{
		return Integer.toString(size());
	}

	@Override
	public BitSet getBitSet()
	{
		return (BitSet) states.clone();
	}

	@Override
	public List<State> getStatesList()
	{
		List<State> statesList = model.getStatesList();
		if (statesList == null) {
			return null;
		}
		List<State> list = new ArrayList<>(size());
		for (int i = states.nextSetBit(0); i >= 0; i = states.nextSetBit(i + 1)) {
			list.add(statesList.get(i));
		}
		return list;
	}

	@Override
	public void print(PrismLog log)
	{
		StateValues.createFromBitSet(states, model).print(log);
	}

	@Override
	public void print(PrismLog log, StateExportOptions exportOptions) throws PrismNotSupportedException
	{
		exportOptions.checkFormatSupported("set of states");
		List<State> statesList = model.getStatesList();
		if (exportOptions.getFormat() == ModelExportFormat.MATLAB) {
			// One row of variable values for each state (or just its index, if these are not known)
			long count = 0;
			for (int i = states.nextSetBit(0); i >= 0 && count < exportOptions.getLimit(); i = states.nextSetBit(i + 1)) {
				log.println(statesList == null ? Integer.toString(i) : statesList.get(i).toStringNoParentheses());
				count++;
			}
		} else {
			// Print as a vector of Booleans, only showing those that are true
			boolean showStates = exportOptions.getShowStates() && statesList != null;
			boolean showIndices = exportOptions.getShowIndices() || !showStates;
			StateExportOptions vectorOptions = exportOptions.clone().setNonZeroOnly(true).setShowStates(showStates).setShowIndices(showIndices);
			StateValues.createFromBitSet(states, model).print(log, vectorOptions);
		}
	}

	@Override
	public void clear()
	{
		// Nothing to do: wait for later garbage collection
	}

	@Override
	public String toString()
	{
		return states.toString();
	}
}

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

package prism;

import java.util.BitSet;
import java.util.List;

import io.StateExportOptions;
import parser.State;

/**
 * Interface for classes providing read-access to a set of states of a model
 * (e.g. a strongly connected component).
 * <br>
 * States are listed, and printed, in order of their index in the model.
 * For the symbolic engines, this can only be used while the model that the set is for is still built.
 */
public interface StateSet
{
	/**
	 * Get the number of states in the set.
	 * Returns -1 if the number is too big to fit in an integer: see {@link #sizeString()}.
	 */
	public int size();

	/**
	 * Get the number of states in the set as a string
	 * (useful when the number is too big to fit in an integer).
	 */
	public String sizeString();

	/**
	 * Get (a copy of) the indices of the states in the set.
	 * This is not supported if the model has too many states for indices to be integers.
	 */
	public BitSet getBitSet() throws PrismNotSupportedException;

	/**
	 * Get the states in the set
	 * (the values of each one's variables are in the order of the model's variables).
	 * Returns null if this is not known, e.g. for a model whose states were not provided.
	 */
	public List<State> getStatesList() throws PrismException;

	/**
	 * Print the states to a log, one on each line, with their indices.
	 */
	public void print(PrismLog log);

	/**
	 * Print the states to a log, one on each line. In Matlab format, these are the rows
	 * of a matrix, containing the values of the variables for each state.
	 * If states are not to be shown, or are not known, their indices are, and vice versa.
	 * @param log The log
	 * @param exportOptions The options for printing
	 */
	public void print(PrismLog log, StateExportOptions exportOptions) throws PrismNotSupportedException;

	/**
	 * Clear the set, i.e. free any used memory.
	 */
	public void clear();
}

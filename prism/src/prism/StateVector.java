//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <d.a.parker@cs.bham.ac.uk> (University of Birmingham/Oxford)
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

import java.util.List;

import param.BigRational;
import parser.State;

/**
 * Interface for classes supporting read-access to state-indexed vectors of values. 
 */
public interface StateVector
{
	/**
	 * Return the size of the vector (i.e. the number of elements).
	 * This is usually the number of states of the model, but it can be smaller, if values
	 * are only available for some states (e.g. for fast adaptive uniformisation).
	 */
	public int getSize();

	/**
	 * Get the value of the ith element of the vector, as an Object.
	 */
	public Object getValue(int i) throws PrismNotSupportedException;
	
	/**
	 * Get (a copy of) all elements of the vector, in order, as an array of doubles.
	 * Integers are converted, and Booleans are given as 1 and 0. Other types of value,
	 * including rationals (which might be rounded), are not supported: see {@link #getValue(int)}.
	 */
	public default double[] getDoubleArray() throws PrismNotSupportedException
	{
		double[] array = new double[getSize()];
		for (int i = 0; i < array.length; i++) {
			array[i] = toDouble(getValue(i));
		}
		return array;
	}

	/**
	 * Get the states that the elements of the vector are for, in order
	 * (the values of each one's variables are in the order of the model's variables).
	 * Returns null if this is not known, e.g. for a model whose states were not provided.
	 * This is only possible while the model that the vector is for is still built,
	 * for the symbolic engines: get the states before using a different model or constants.
	 */
	public default List<State> getStatesList() throws PrismException
	{
		return null;
	}

	/**
	 * Clear the vector, i.e. free any used memory.
	 */
	public void clear();
	
	/**
	 * Print vector to a log/file (non-zero/non-false entries only).
	 */
	public void print(PrismLog log, boolean printSparse, boolean printMatlab, boolean printStates, boolean printIndices) throws PrismException;

	/**
	 * Convert an element of a vector to a double, for {@link #getDoubleArray()}.
	 */
	private static double toDouble(Object value) throws PrismNotSupportedException
	{
		if (value instanceof Double || value instanceof Integer) {
			return ((Number) value).doubleValue();
		}
		if (value instanceof Boolean) {
			return ((Boolean) value) ? 1.0 : 0.0;
		}
		String type = value == null ? "null" : value instanceof BigRational ? "rationals" : value.getClass().getSimpleName();
		throw new PrismNotSupportedException("Cannot get a vector of " + type + " as doubles");
	}
}

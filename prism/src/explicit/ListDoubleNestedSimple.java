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
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * A list of lists of lists of values. Mutable, but not especially efficient.
 * Storage is minimised by only storing the list (and sublists) as needed.
 * This partly depends on the definition of a "zero" value (null by default).
 * The actual size of the list and sublists is not known/stored.
 * Like {@link ListNestedSimple}, but one level deeper.
 */
public class ListDoubleNestedSimple<E>
{
	/**
	 * The values, stored as a list of lists of lists.
	 * Can be null, implying all zero. So can sublists/sub-sublists.
	 **/
	protected List<List<List<E>>> values;

	/** Value for "zero" entries (defaults to null) */
	protected E zero = null;

	/** Test if a value is "zero" */
	protected Predicate<E> isZero = Objects::isNull;

	/**
	 * Constructor: zero list
	 */
	public ListDoubleNestedSimple()
	{
		this(null, Objects::isNull);
	}

	/**
	 * Constructor: zero list
	 * @param zero Zero value
	 * @param isZero Test for zero
	 */
	public ListDoubleNestedSimple(E zero, Predicate<E> isZero)
	{
		// Initially list is just null (denoting all zero)
		values = null;
		setZero(zero, isZero);
	}

	/**
	 * Copy constructor
	 * @param listn ListDoubleNestedSimple to copy
	 */
	public ListDoubleNestedSimple(ListDoubleNestedSimple<E> listn)
	{
		if (listn.values == null) {
			values = null;
		} else {
			int n = listn.values.size();
			values = new ArrayList<>(n);
			for (List<List<E>> list : listn.values) {
				if (list == null) {
					values.add(null);
				} else {
					List<List<E>> list2 = new ArrayList<>(list.size());
					for (List<E> subList : list) {
						list2.add(subList == null ? null : new ArrayList<>(subList));
					}
					values.add(list2);
				}
			}
		}
		setZero(listn.zero, listn.isZero);
	}

	/**
	 * Set the "zero" value for the list, and a test for it.
	 * @param zero Zero value
	 * @param isZero Test for zero
	 */
	public void setZero(E zero, Predicate<E> isZero)
	{
		this.zero = zero;
		this.isZero = isZero;
	}

	/**
	 * Set the value for index {@code i}, {@code j}, {@code k} to {@code value}.
	 */
	public void setValue(int i, int j, int k, E value)
	{
		// Create main list if not done yet
		if (values == null) {
			if (isZero.test(value)) {
				return;
			}
			values = new ArrayList<>();
		}
		// Expand main list up to index i if needed,
		// storing null for newly added items
		if (i >= values.size()) {
			if (isZero.test(value)) {
				return;
			}
			values.addAll(Collections.nCopies(i - values.size() + 1, null));
		}
		// Create sublist for index i if needed
		List<List<E>> list;
		if ((list = values.get(i)) == null) {
			if (isZero.test(value)) {
				return;
			}
			values.set(i, (list = new ArrayList<>()));
		}
		// Expand sublist up to index j if needed,
		// storing null for newly added items
		if (j >= list.size()) {
			if (isZero.test(value)) {
				return;
			}
			list.addAll(Collections.nCopies(j - list.size() + 1, null));
		}
		// Create sub-sublist for index j if needed
		List<E> subList;
		if ((subList = list.get(j)) == null) {
			if (isZero.test(value)) {
				return;
			}
			list.set(j, (subList = new ArrayList<>()));
		}
		// Expand sub-sublist up to index k if needed,
		// storing zero for newly added items
		if (k >= subList.size()) {
			if (isZero.test(value)) {
				return;
			}
			int n = k - subList.size() + 1;
			for (int k2 = 0; k2 < n; k2++) {
				subList.add(zero);
			}
		}
		// Store the value
		subList.set(k, value);
	}

	/**
	 * Set the list at index {@code i}, copy the list from index {code i2} of another {@link ListDoubleNestedSimple}.
	 * @param i Index to set
	 * @param listn ListDoubleNestedSimple to copy from
	 * @param i2 Index to copy from
	 */
	public void copyFrom(int i, ListDoubleNestedSimple<E> listn, int i2)
	{
		// Create main list if not done yet
		if (values == null) {
			values = new ArrayList<>();
		}
		// Expand main list up to index i if needed,
		// storing null for newly added items
		if (i >= values.size()) {
			values.addAll(Collections.nCopies(i - values.size() + 1, null));
		}
		// Copy list
		List<List<E>> list = listn.getSubList(i2);
		if (list == null) {
			values.set(i, null);
		} else {
			List<List<E>> list2 = new ArrayList<>(list.size());
			for (List<E> subList : list) {
				list2.add(subList == null ? null : new ArrayList<>(subList));
			}
			values.set(i, list2);
		}
	}

	/**
	 * Clear the list at index {@code i}.
	 * @param i Index
	 */
	public void clear(int i)
	{
		if (values != null && values.size() > i && values.get(i) != null) {
			values.set(i, null);
		}
	}

	/**
	 * Get the value for index {@code i}, {@code j}, {@code k}.
	 */
	public E getValue(int i, int j, int k)
	{
		List<List<E>> list;
		List<E> subList;
		if (values == null || i >= values.size() || (list = values.get(i)) == null)
			return zero;
		if (j >= list.size() || (subList = list.get(j)) == null)
			return zero;
		if (k >= subList.size())
			return zero;
		return subList.get(k);
	}

	/**
	 * Get the sublist for index {@code i}.
	 */
	protected List<List<E>> getSubList(int i)
	{
		return (values == null || i >= values.size()) ? null : values.get(i);
	}

	/**
	 * Returns true if the list is all zero.
	 * BUT: This is done via a quick check. for efficiency.
	 * If it returns true, the list is definitely all zero,
	 * but the converse is not necessarily true.
	 */
	public boolean allZero()
	{
		return values == null;
	}

	@Override
	public String toString()
	{
		return values == null ? "[]" : values.toString();
	}
}

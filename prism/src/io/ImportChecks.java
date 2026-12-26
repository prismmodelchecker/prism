//==============================================================================
//
//	Copyright (c) 2024-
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

package io;

import java.util.TreeSet;

import prism.ModelInfo;
import prism.PrismException;

/**
 * Checks on the transitions of a model, made while it is being imported.
 * {@link #transition(int, int)} should be called for every transition, before it is stored,
 * and then {@link #done()} at the end. The checks made are:
 * <ul>
 * <li> the indices of the choices in each state have no gaps
 * <li> the total number of choices is as expected
 * </ul>
 * Usually, all transitions for a choice are together, and little needs to be stored,
 * but transitions can be provided in any order.
 */
public class ImportChecks
{
	/** Are there choices? */
	private final boolean nondet;
	/** Total number of choices expected */
	private final int numChoices;

	/** Number of choices seen so far in each state, including any missing ones */
	private final int[] stateNumChoices;
	/** Total number of choices seen so far, including any missing ones */
	private int totalChoices = 0;
	/** Choices, of those seen so far, that are missing */
	private final TreeSet<Long> missing = new TreeSet<>();

	/** Current state */
	private int sCurrent = -1;
	/** Current choice */
	private int iCurrent = -1;

	/**
	 * Create checks for a model.
	 * @param modelInfo Info about the model
	 * @param numStates The number of states in the model
	 * @param numChoices The expected number of choices in the model (ignored for Markov chains)
	 */
	public ImportChecks(ModelInfo modelInfo, int numStates, int numChoices)
	{
		this.nondet = modelInfo.getModelType().nondeterministic();
		this.numChoices = numChoices;
		stateNumChoices = new int[numStates];
	}

	/**
	 * Check a transition.
	 * @param s State (assumed to be valid)
	 * @param i Choice (0 for Markov chains)
	 */
	public void transition(int s, int i) throws PrismException
	{
		if (s != sCurrent || i != iCurrent) {
			startChoice(s, i);
		}
	}

	/**
	 * Check that a transition is the only one for its choice (for non-probabilistic models).
	 * @param s State (assumed to be valid)
	 * @param i Choice
	 */
	public void onlyTransition(int s, int i) throws PrismException
	{
		if (i < stateNumChoices[s] && !missing.contains(key(s, i))) {
			throw new PrismException("choice " + i + " of state " + s + " has more than one transition");
		}
		transition(s, i);
	}

	/**
	 * Move to a different choice from the current one, possibly one that has been seen before.
	 */
	private void startChoice(int s, int i) throws PrismException
	{
		sCurrent = s;
		iCurrent = i;
		int n = stateNumChoices[s];
		if (i < n) {
			missing.remove(key(s, i));
			return;
		}
		// New choice, perhaps leaving a gap
		if (nondet && (long) totalChoices + i + 1 - n > numChoices) {
			throw new PrismException("choice index " + i + " of state " + s + " means there are more than the expected number of choices (" + numChoices + ")");
		}
		for (int k = n; k < i; k++) {
			missing.add(key(s, k));
		}
		stateNumChoices[s] = i + 1;
		totalChoices += i + 1 - n;
	}

	/**
	 * Do the final checks, once all transitions have been provided.
	 */
	public void done() throws PrismException
	{
		if (!missing.isEmpty()) {
			long key = missing.first();
			throw new PrismException("choice " + (int) key + " of state " + (key >> 32) + " is missing");
		}
		if (nondet && totalChoices != numChoices) {
			throw new PrismException("there are " + totalChoices + " choices, not the expected number (" + numChoices + ")");
		}
	}

	/**
	 * Combine a state and choice into a single value (ordered first by state).
	 */
	private static long key(int s, int i)
	{
		return ((long) s << 32) | i;
	}
}

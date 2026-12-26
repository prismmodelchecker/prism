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

import java.util.TreeMap;

import common.Interval;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import param.BigRational;
import prism.Evaluator;
import prism.ModelType;
import prism.PrismException;

/**
 * Checks on the transitions of a model, made while it is being imported.
 * {@link #transition(int, int, Object)} should be called for every transition, before it is stored
 * (and including any with probability zero), and then {@link #done()} at the end. The checks made are:
 * <ul>
 * <li> the indices of the choices in each state have no gaps, and the total number of choices is as expected
 * <li> probabilities/rates are finite and non-negative, and bounds of intervals are in order
 * <li> choices (but not states of Markov chains) have a transition whose probability is not zero
 * <li> optionally, the probabilities for each choice sum to 1, up to some tolerance (or, for intervals, could do)
 * </ul>
 * Usually, all transitions for a choice are together, and little needs to be stored,
 * but transitions can be provided in any order.
 */
public class ImportChecks<Value>
{
	/** The sum of the probabilities/rates of a choice (or, for intervals, of the lower/upper bounds) */
	private static class Sum
	{
		Object lower;
		Object upper;

		Sum(Object lower, Object upper)
		{
			this.lower = lower;
			this.upper = upper;
		}
	}

	/** Are there choices? */
	private final boolean nondet;
	/** Total number of choices expected */
	private final int numChoices;
	/** Should we check that probabilities sum to 1? */
	private final boolean checkSums;

	/** Evaluator for the values (or the bounds, if they are intervals); null if these are not numerical so cannot be checked */
	private final Evaluator<Object> eval;
	/** Are values intervals? */
	private final boolean intervals;
	/** Minimum/maximum sum of probabilities */
	private Object sumMin, sumMax;

	/** Number of choices seen so far in each state, including any missing ones */
	private final int[] stateNumChoices;
	/** Total number of choices seen so far, including any missing ones */
	private int totalChoices = 0;
	/** Choices, of those before the current one, that are not (yet) valid: either missing (null) or with an incomplete sum */
	private final TreeMap<Long, Sum> incomplete = new TreeMap<>();
	/** For intervals, the sums of the lower bounds of all other choices before the current one, since more transitions could make these too big */
	private final Long2ObjectOpenHashMap<Object> lowerSums = new Long2ObjectOpenHashMap<>();
	/** A state where probabilities sum to 1 only approximately, despite being stored exactly (-1 if there are none) */
	private int inexactState = -1;

	/** Current state */
	private int sCurrent = -1;
	/** Current choice */
	private int iCurrent = -1;
	/** Sum for current choice */
	private Object lower, upper;

	/**
	 * Create checks for a model.
	 * @param modelType The type of the model
	 * @param numStates The number of states in the model
	 * @param numChoices The expected number of choices in the model (ignored for Markov chains)
	 * @param checkSums Whether to check that probabilities sum to 1
	 * @param sumRoundOff The largest difference from 1 allowed for this
	 * @param eval Evaluator for the values that will be provided
	 */
	@SuppressWarnings("unchecked")
	public ImportChecks(ModelType modelType, int numStates, int numChoices, boolean checkSums, double sumRoundOff, Evaluator<Value> eval)
	{
		this.nondet = modelType.nondeterministic();
		this.numChoices = numChoices;
		stateNumChoices = new int[numStates];
		Object one = eval.one();
		intervals = one instanceof Interval;
		if (intervals) {
			one = ((Interval<?>) one).getLower();
		}
		if (one instanceof Double) {
			this.eval = (Evaluator<Object>) (Evaluator<?>) Evaluator.forDouble();
			sumMin = 1.0 - sumRoundOff;
			sumMax = 1.0 + sumRoundOff;
		} else if (one instanceof BigRational) {
			this.eval = (Evaluator<Object>) (Evaluator<?>) Evaluator.forBigRational();
			BigRational tolerance = new BigRational(Double.toString(sumRoundOff));
			sumMin = BigRational.ONE.subtract(tolerance);
			sumMax = BigRational.ONE.add(tolerance);
		} else {
			this.eval = null;
		}
		this.checkSums = checkSums && this.eval != null;
	}

	/**
	 * Check a transition.
	 * @param s State (assumed to be valid)
	 * @param i Choice (0 for Markov chains)
	 * @param v Probability/rate
	 */
	public void transition(int s, int i, Value v) throws PrismException
	{
		if (s != sCurrent || i != iCurrent) {
			startChoice(s, i);
		}
		if (eval == null) {
			return;
		}
		Object vLower = v, vUpper = v;
		if (intervals) {
			vLower = ((Interval<?>) v).getLower();
			vUpper = ((Interval<?>) v).getUpper();
		}
		if (!eval.isFinite(vLower) || !eval.isFinite(vUpper)) {
			throw new PrismException("Probability/rate " + v + " in state " + s + " is not finite");
		}
		if (!eval.geq(vLower, eval.zero())) {
			throw new PrismException("Probability/rate " + v + " in state " + s + " is negative");
		}
		if (intervals && !eval.geq(vUpper, vLower)) {
			throw new PrismException("Interval " + v + " in state " + s + " has its bounds in the wrong order");
		}
		lower = eval.add(lower, vLower);
		upper = intervals ? eval.add(upper, vUpper) : lower;
		// Since values are not negative, a sum that is too big can be reported straight away
		if (checkSums && eval.gt(lower, sumMax)) {
			throw new PrismException((intervals ? "Probability lower bounds" : "Probabilities") + " sum to more than 1 (at least " + lower + ") in " + describe(s, i) + advice());
		}
	}

	/**
	 * Check a transition of a non-probabilistic model, where there should be just one for each choice.
	 * @param s State (assumed to be valid)
	 * @param i Choice
	 */
	public void transition(int s, int i) throws PrismException
	{
		if (i < stateNumChoices[s] && !incomplete.containsKey(key(s, i))) {
			throw new PrismException("Choice " + i + " of state " + s + " has more than one transition");
		}
		startChoice(s, i);
		if (eval != null) {
			lower = upper = eval.one();
		}
	}

	/**
	 * Move to a different choice from the current one, possibly one that has been seen before.
	 */
	private void startChoice(int s, int i) throws PrismException
	{
		endChoice();
		sCurrent = s;
		iCurrent = i;
		int n = stateNumChoices[s];
		if (i < n) {
			long key = key(s, i);
			if (incomplete.containsKey(key)) {
				Sum sum = incomplete.remove(key);
				setSum(sum);
			} else if (eval != null) {
				// The sum was valid: approximately 1 or, for intervals (where just that of the lower bounds was kept), could be
				lower = intervals && checkSums ? lowerSums.get(key) : eval.one();
				upper = eval.one();
			}
			return;
		}
		// New choice, perhaps leaving a gap
		if (nondet && (long) totalChoices + i + 1 - n > numChoices) {
			throw new PrismException("Choice index " + i + " of state " + s + " means there are more than the expected number of choices (" + numChoices + ")");
		}
		for (int k = n; k < i; k++) {
			incomplete.put(key(s, k), null);
		}
		stateNumChoices[s] = i + 1;
		totalChoices += i + 1 - n;
		setSum(null);
	}

	/**
	 * Finish with the current choice (if any), at least for now, recording if its sum is not valid.
	 */
	private void endChoice()
	{
		if (sCurrent == -1 || eval == null) {
			return;
		}
		if (checkSums ? eval.geq(upper, sumMin) : (!nondet || !eval.isZero(upper))) {
			if (checkSums && !intervals && eval.exact() && inexactState == -1 && !eval.isOne(lower)) {
				inexactState = sCurrent;
			}
			if (checkSums && intervals) {
				lowerSums.put(key(sCurrent, iCurrent), lower);
			}
		} else {
			incomplete.put(key(sCurrent, iCurrent), new Sum(lower, upper));
		}
	}

	/**
	 * Set the sum for the current choice (null means zero).
	 */
	private void setSum(Sum sum)
	{
		if (eval != null) {
			lower = sum == null ? eval.zero() : sum.lower;
			upper = sum == null ? eval.zero() : sum.upper;
		}
	}

	/**
	 * Do the final checks, once all transitions have been provided.
	 */
	public void done() throws PrismException
	{
		endChoice();
		sCurrent = -1;
		if (!incomplete.isEmpty()) {
			long key = incomplete.firstKey();
			int s = (int) (key >> 32);
			int i = (int) key;
			Sum sum = incomplete.get(key);
			if (sum == null) {
				throw new PrismException("Choice " + i + " of state " + s + " is missing");
			}
			if (nondet && eval.isZero(sum.upper)) {
				throw new PrismException("Choice " + i + " of state " + s + " has no transitions with non-zero probability");
			}
			throw new PrismException((intervals ? "Probability upper bounds" : "Probabilities") + " sum to " + sum.upper + " which is less than 1 in " + describe(s, i) + advice());
		}
		if (nondet && totalChoices != numChoices) {
			throw new PrismException("There are " + totalChoices + " choices, not the expected number (" + numChoices + ")");
		}
	}

	/**
	 * Get a state where probabilities sum to 1 up to the tolerance used, but not exactly, despite being stored exactly.
	 * Returns -1 if there are none, or if this was not checked.
	 */
	public int getInexactState()
	{
		return inexactState;
	}

	/** Description of a choice for error messages */
	private String describe(int s, int i)
	{
		return nondet ? "choice " + i + " of state " + s : "state " + s;
	}

	/** Advice to include in error messages about sums */
	private static String advice()
	{
		return "; use -sumroundoff to change the threshold for this check, or -noprobchecks to disable it";
	}

	/**
	 * Combine a state and choice into a single value (ordered first by state).
	 */
	private static long key(int s, int i)
	{
		return ((long) s << 32) | i;
	}
}

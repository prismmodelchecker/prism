//==============================================================================
//
//	Copyright (c) 2024-
//	Authors:
//	* Dave Parker <david.parker@cs.oc.ac.uk> (University of Oxford)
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

import parser.ast.DeclarationInt;
import parser.ast.DeclarationType;
import parser.ast.Expression;
import parser.type.Type;
import parser.type.TypeInt;
import prism.Evaluator;
import prism.ModelInfo;
import prism.ModelType;
import prism.PrismException;
import prism.RewardInfo;

import java.util.Arrays;
import java.util.BitSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Base class for importers from explicit model sources.
 * <p>
 * An importer is first queried for information about the model,
 * e.g. {@link #getModelInfo()} and {@link #getRewardInfo()}, and then the model
 * itself is extracted from it, via the various {@code extract...} methods.
 * This is typically done by a class that builds a model from the importer,
 * e.g. {@link explicit.ExplicitFiles2Model} or {@link symbolic.build.ExplicitFiles2MTBDD}.
 * Extraction methods can be called more than once, and an importer can be retained
 * after a model has been built, to extract further data later on.
 * <p>
 * To make extraction more efficient, an importer may hold data in memory between calls.
 * When a caller has finished importing (e.g., once it has built a model),
 * it should call {@link #importDone()} so that this can be freed.
 * Doing so never affects the correctness of the data subsequently extracted:
 * the importer remains fully usable, but later extraction (or re-extraction) may be slower.
 * An importer may also free some data itself, once it has been extracted (e.g., all transitions),
 * again with no effect on correctness, only on the speed of any later re-extraction.
 */
public abstract class ExplicitModelImporter
{
	// Importer config or cached information

	/** How transition rewards are indexed */
	public enum TransitionRewardIndexing {
		OFFSET, // Offset within rewards for state/choice
		STATE // Index of successor state
	};
	protected TransitionRewardIndexing transitionRewardIndexing = TransitionRewardIndexing.OFFSET;

	/** Should deadlocks be detected and fixed (by adding a self-loop) on import? */
	protected boolean fixdl;

	/**
	 * Specify whether should deadlocks be detected and fixed (by adding a self-loop) on import
	 */
	public void setFixDeadlocks(boolean fixdl)
	{
		this.fixdl = fixdl;
	}

	/** Should we check that probabilities sum to 1? */
	protected boolean checkSums = true;

	/** The largest difference from 1 allowed when checking that probabilities sum to 1 */
	protected double sumRoundOff = 1.0e-5;

	/** A state found, when extracting transitions, where probabilities sum to 1, but not exactly (or -1) */
	protected int inexactState = -1;

	/**
	 * Specify whether to check that probabilities sum to 1, when extracting transitions.
	 * Other checks, e.g., that they are not negative, are always done.
	 */
	public void setCheckSums(boolean checkSums)
	{
		this.checkSums = checkSums;
	}

	/**
	 * Specify the largest difference from 1 that is allowed when checking that probabilities sum to 1.
	 */
	public void setSumRoundOff(double sumRoundOff)
	{
		this.sumRoundOff = sumRoundOff;
	}

	/**
	 * After extracting transitions using an exact evaluator, get a state where probabilities
	 * sum to 1, but only approximately, e.g. because they were rounded when exported.
	 * Returns -1 if there is no such state, or if sums were not checked.
	 */
	public int getInexactState()
	{
		return inexactState;
	}

	/**
	 * Create an object to check transitions as they are extracted.
	 * @param numChoices The expected number of choices
	 * @param eval Evaluator for the transition probabilities/rates
	 */
	protected <Value> ImportChecks<Value> createChecks(int numChoices, Evaluator<Value> eval) throws PrismException
	{
		ModelType modelType = getModelInfo().getModelType();
		return new ImportChecks<>(modelType, getNumStates(), numChoices, checkSums && modelType.choicesSumToOne(), sumRoundOff, eval);
	}

	/**
	 * Specify how transition rewards should be supplied when extracted.
	 */
	public void setTransitionRewardIndexing(TransitionRewardIndexing transitionRewardIndexing)
	{
		this.transitionRewardIndexing = transitionRewardIndexing;
	}

	/**
	 * Access provide to a model (usually constructed earlier using this importer)
	 * which can be looked up to identify transition info (usually for extracting rewards).
	 */
	protected explicit.Model modelLookup;

	/**
	 * Provide access to a model (usually constructed earlier using this importer)
	 * which can be looked up to identify transition info (usually for extracting rewards).
	 */
	public void setModel(explicit.Model modelLookup)
	{
		this.modelLookup = modelLookup;
	}

	// Methods to be implemented by an importer

	/**
	 * Does this importer provide info about state definitions?
	 */
	public abstract boolean providesStates();

	/**
	 * Does this importer provide info about observation definitions?
	 */
	public abstract boolean providesObservations();

	/**
	 * Does this importer provide info about labels?
	 */
	public abstract boolean providesLabels();

	/**
	 * Get a string summarising the source, e.g. the list of files read in.
	 */
	public abstract String sourceString();

	/**
	 * Get info about the model (type, variables, labels, etc.).
	 * If {@link #providesLabels()} returns false, this will report zero labels.
	 * If {@link #providesStates()} returns false, this will report a single
	 * integer-valued variable with name {@link #defaultVariableName()}.
	 */
	public abstract ModelInfo getModelInfo() throws PrismException;

	/**
	 * Get the number of states.
	 */
	public abstract int getNumStates() throws PrismException;

	/**
	 * Get the total number of choices (for nondeterministic models).
	 */
	public abstract int getNumChoices() throws PrismException;

	/**
	 * Get the total number of transitions.
	 * This includes any that have probability/rate zero, although these are omitted when extracting transitions.
	 */
	public abstract int getNumTransitions() throws PrismException;

	/**
	 * Get the number of observations.
	 */
	public abstract int getNumObservations() throws PrismException;

	/**
	 * Get the indices of the states which are/were deadlocks.
	 */
	public abstract BitSet getDeadlockStates() throws PrismException;

	/**
	 * Get the number of states which are/were deadlocks.
	 */
	public abstract int getNumDeadlockStates() throws PrismException;

	/**
	 * Get a string stating the model type and how it was obtained.
	 */
	public String getModelTypeString() throws PrismException
	{
		// By default, just return the type, no explanation
		return getModelInfo().getModelType().toString();
	}

	/**
	 * Get info about the rewards.
	 */
	public abstract RewardInfo getRewardInfo() throws PrismException;

	/**
	 * Extract state definitions (variable values).
	 * Calls {@code storeStateDefn(s, i, v)} for each state s, variable (index) i and variable value v.
	 * If {@link #providesStates()} returns false, this should report a single
	 * integer-valued variable ranging between 0 and {@link #getNumStates()} - 1.
	 * @param storeStateDefn Function to be called for each variable value of each state
	 */
	public void extractStates(IOUtils.StateDefnConsumer storeStateDefn) throws PrismException
	{
		// Default implementation - assume one integer variable
		int numStates = getNumStates();
		for (int s = 0; s < numStates; s++) {
			storeStateDefn.accept(s, 0, s);
		}
	}

	/**
	 * Extract observation definitions (observable values).
	 * Calls {@code storeObservationDefn(o, i, v)} for each observation o, observable (index) i and observable value v.
	 * If {@link #providesObservations()} returns false, this should report a single
	 * integer-valued observable ranging between 0 and {@link #getNumObservations()} - 1.
	 * @param storeObservationDefn Function to be called for each variable value of each state
	 */
	public void extractObservationDefinitions(IOUtils.StateDefnConsumer storeObservationDefn) throws PrismException
	{
		// Default implementation - assume one integer observable
		int numObs = getNumObservations();
		for (int o = 0; o < numObs; o++) {
			storeObservationDefn.accept(o, 0, o);
		}
	}

	/**
	 * Compute the maximum number of choices (in a nondeterministic model).
	 */
	public abstract int computeMaxNumChoices() throws PrismException;

	/**
	 * Extract the (Markov chain) transitions, omitting any that have probability/rate zero.
	 * The transition probabilities/rates are assumed to be of type double.
	 * @param storeTransition Function to be called for each transition
	 */
	public void extractMCTransitions(IOUtils.MCTransitionConsumer<Double> storeTransition) throws PrismException
	{
		extractMCTransitions(storeTransition, Evaluator.forDouble());
	}

	/**
	 * Extract the (Markov chain) transitions, omitting any that have probability/rate zero.
	 * The transition probabilities/rates are assumed to be of type Value.
	 * @param storeTransition Function to be called for each transition
	 * @param eval Evaluator for Value objects
	 */
	public abstract <Value> void extractMCTransitions(IOUtils.MCTransitionConsumer<Value> storeTransition, Evaluator<Value> eval) throws PrismException;

	/**
	 * Extract the (Markov decision process) transitions, omitting any that have probability zero.
	 * The transition probabilities/rates are assumed to be of type double.
	 * @param storeTransition Function to be called for each transition
	 */
	public void extractMDPTransitions(IOUtils.MDPTransitionConsumer<Double> storeTransition) throws PrismException
	{
		extractMDPTransitions(storeTransition, Evaluator.forDouble());
	}

	/**
	 * Extract the (Markov decision process) transitions, omitting any that have probability zero.
	 * The transition probabilities/rates are assumed to be of type Value.
	 * @param storeTransition Function to be called for each transition
	 * @param eval Evaluator for Value objects
	 */
	public abstract <Value> void extractMDPTransitions(IOUtils.MDPTransitionConsumer<Value> storeTransition, Evaluator<Value> eval) throws PrismException;

	/**
	 * Extract the (labelled transition system) transitions.
	 * @param storeTransition Function to be called for each transition
	 */
	public abstract void extractLTSTransitions(IOUtils.LTSTransitionConsumer storeTransition) throws PrismException;

	/**
	 * Extract the (Markov chain) transitions, as doubles, all at once, in sparse matrix form.
	 * By default, this is built using {@link #extractMCTransitions(IOUtils.MCTransitionConsumer)},
	 * but importers can override this if they can do so more efficiently.
	 */
	public IOUtils.SparseMCTransitions extractMCTransitionsSparse() throws PrismException
	{
		int numStates = getNumStates();
		int numTransitions = getNumTransitions();
		IOUtils.SparseMCTransitions trans = new IOUtils.SparseMCTransitions();
		trans.rowStarts = new int[numStates + 1];
		trans.successors = new int[numTransitions];
		trans.probabilities = new double[numTransitions];
		trans.actions = new Object[numTransitions];
		int[] last = { -1 }; // last state seen
		int[] count = { 0 }; // number of transitions seen
		IOUtils.MCTransitionConsumer<Double> cons = (s, s2, d, a) -> {
			if (s < last[0]) {
				throw new PrismException("Imported states/transitions must be in ascending order");
			}
			while (last[0] < s) {
				trans.rowStarts[++last[0]] = count[0];
			}
			trans.successors[count[0]] = s2;
			trans.probabilities[count[0]] = d;
			trans.actions[count[0]] = a;
			count[0]++;
		};
		extractMCTransitions(cons);
		// Complete the info for any remaining states (including the end of the last one)
		while (last[0] < numStates) {
			trans.rowStarts[++last[0]] = count[0];
		}
		// There can be fewer transitions than expected, since zeros are omitted
		if (count[0] < numTransitions) {
			trans.successors = Arrays.copyOf(trans.successors, count[0]);
			trans.probabilities = Arrays.copyOf(trans.probabilities, count[0]);
			trans.actions = Arrays.copyOf(trans.actions, count[0]);
		}
		return trans;
	}

	/**
	 * Extract the (Markov decision process) transitions, as doubles, all at once, in sparse matrix form.
	 * By default, this is built using {@link #extractMDPTransitions(IOUtils.MDPTransitionConsumer)},
	 * but importers can override this if they can do so more efficiently.
	 */
	public IOUtils.SparseMDPTransitions extractMDPTransitionsSparse() throws PrismException
	{
		int numStates = getNumStates();
		int numChoices = getNumChoices();
		int numTransitions = getNumTransitions();
		IOUtils.SparseMDPTransitions trans = new IOUtils.SparseMDPTransitions();
		trans.rowStarts = new int[numStates + 1];
		trans.choiceStarts = new int[numChoices + 1];
		trans.successors = new int[numTransitions];
		trans.probabilities = new double[numTransitions];
		trans.actions = new Object[numChoices];
		int[] last = { -1, -1 }; // last state/choice seen
		int[] count = { 0, 0 }; // number of choices/transitions seen
		IOUtils.MDPTransitionConsumer<Double> cons = (s, i, s2, d, a) -> {
			if (s < last[0] || (s == last[0] && i < last[1])) {
				throw new PrismException("Imported states/transitions must be in ascending order");
			}
			while (last[0] < s) {
				trans.rowStarts[++last[0]] = count[0];
				last[1] = -1;
			}
			if (i != last[1]) {
				trans.choiceStarts[count[0]] = count[1];
				trans.actions[count[0]] = a;
				count[0]++;
				last[1] = i;
			}
			trans.successors[count[1]] = s2;
			trans.probabilities[count[1]] = d;
			count[1]++;
		};
		extractMDPTransitions(cons);
		// Complete the info for any remaining states/choices (including the end of the last ones)
		while (last[0] < numStates) {
			trans.rowStarts[++last[0]] = count[0];
		}
		trans.choiceStarts[count[0]] = count[1];
		// There can be fewer choices/transitions than expected, since zeros are omitted
		if (count[0] < numChoices) {
			trans.choiceStarts = Arrays.copyOf(trans.choiceStarts, count[0] + 1);
			trans.actions = Arrays.copyOf(trans.actions, count[0]);
		}
		if (count[1] < numTransitions) {
			trans.successors = Arrays.copyOf(trans.successors, count[1]);
			trans.probabilities = Arrays.copyOf(trans.probabilities, count[1]);
		}
		return trans;
	}

	/**
	 * Extract info about state labellings and initial states.
	 * Calls {@code storeLabel(s, i)} for each state s satisfying label l,
	 * where l is 0-indexed and matches the label list from {@link #getModelInfo()}.
	 * Calls {@code storeInit(s)} for each initial state s.
	 * Any "deadlock" labels are ignored.
	 * @param storeLabel Function to be called for each state satisfying a label
	 * @param storeInit Function to be called for each initial stat
	 */
	public void extractLabelsAndInitialStates(BiConsumer<Integer, Integer> storeLabel, Consumer<Integer> storeInit) throws PrismException
	{
		extractLabelsAndInitialStates(storeLabel, storeInit, null);
	}

	/**
	 * Extract info about state labellings and initial states.
	 * Calls {@code storeLabel(s, i)} for each state s satisfying label l,
	 * where l is 0-indexed and matches the label list from {@link #getModelInfo()}.
	 * Calls {@code storeInit(s)} for each initial state s.
	 * If {@code storeDeadlock} is non-null, it will be called for each state labelled
	 * with "deadlock", regardless of whether it has been detected as a deadlock and/or fixed.
	 * @param storeLabel Function to be called for each state satisfying a label
	 * @param storeInit Function to be called for each initial state
	 * @param storeDeadlock Function to be called for each state marked as a deadlock
	 */
	public abstract void extractLabelsAndInitialStates(BiConsumer<Integer, Integer> storeLabel, Consumer<Integer> storeInit, Consumer<Integer> storeDeadlock) throws PrismException;

	/**
	 * Extract info about (deterministic, state-based) observations.
	 * Calls {@code storeObservation(s, o)} for each state s giving its observation o.
	 * @param storeObservation Function to be called for each state
	 */
	public abstract void extractObservations(IOUtils.StateIntConsumer storeObservation) throws PrismException;

	/**
	 * Extract the state rewards for a given reward structure index.
	 * The transition probabilities/rates are assumed to be of type double.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 */
	public void extractStateRewards(int rewardIndex, BiConsumer<Integer, Double> storeReward) throws PrismException
	{
		extractStateRewards(rewardIndex, storeReward, Evaluator.forDouble());
	}

	/**
	 * Extract the state rewards for a given reward structure index.
	 * The transition probabilities/rates are assumed to be of type Value.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 * @param eval Evaluator for Value objects
	 */
	public abstract <Value> void extractStateRewards(int rewardIndex, BiConsumer<Integer, Value> storeReward, Evaluator<Value> eval) throws PrismException;

	/**
	 * Extract the (Markov chain) transition rewards for a given reward structure index.
	 * These are supplied as tuples (s,i,v) where s is the (source) state and v is the reward value.
	 * The index i is either the offset within the state or the index of the successor state,
	 * depending on what has been specified with {@link #setTransitionRewardIndexing(TransitionRewardIndexing)}.
	 * The reward values are assumed to be of type double.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 */
	public void extractMCTransitionRewards(int rewardIndex, IOUtils.TransitionRewardConsumer<Double> storeReward) throws PrismException
	{
		extractMCTransitionRewards(rewardIndex, storeReward, Evaluator.forDouble());
	}

	/**
	 * Extract the (Markov chain) transition rewards for a given reward structure index.
	 * These are supplied as tuples (s,i,v) where s is the (source) state and v is the reward value.
	 * The index i is either the offset within the state or the index of the successor state,
	 * depending on what has been specified with {@link #setTransitionRewardIndexing(TransitionRewardIndexing)}.
	 * The reward values are assumed to be of type Value.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 * @param eval Evaluator for Value objects
	 */
	public abstract <Value> void extractMCTransitionRewards(int rewardIndex, IOUtils.TransitionRewardConsumer<Value> storeReward, Evaluator<Value> eval) throws PrismException;

	/**
	 * Extract the (Markov decision process) transition rewards for a given reward structure index.
	 * These are supplied as tuples (s,i,v) where s is the (source) state,
	 * i is the choice index and v is the reward value.
	 * The reward values are assumed to be of type double.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 */
	public void extractMDPTransitionRewards(int rewardIndex, IOUtils.TransitionRewardConsumer<Double> storeReward) throws PrismException
	{
		extractMDPTransitionRewards(rewardIndex, storeReward, Evaluator.forDouble());
	}

	/**
	 * Extract the (Markov decision process) transition rewards for a given reward structure index.
	 * These are supplied as tuples (s,i,v) where s is the (source) state,
	 * i is the choice index and v is the reward value.
	 * The reward values are assumed to be of type Value.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 * @param eval Evaluator for Value objects
	 */
	public abstract <Value> void extractMDPTransitionRewards(int rewardIndex, IOUtils.TransitionRewardConsumer<Value> storeReward, Evaluator<Value> eval) throws PrismException;

	/**
	 * Extract the transition successor rewards for a given reward structure index,
	 * i.e., those that can be different for each successor of a choice.
	 * These are supplied as tuples (s,i,j,v) where s is the (source) state, i is the choice
	 * index, j is the successor index within that choice, and v is the reward value.
	 * The reward values are assumed to be of type double.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 */
	public void extractMDPTransitionSuccRewards(int rewardIndex, IOUtils.TransitionSuccRewardConsumer<Double> storeReward) throws PrismException
	{
		extractMDPTransitionSuccRewards(rewardIndex, storeReward, Evaluator.forDouble());
	}

	/**
	 * Extract the transition successor rewards for a given reward structure index,
	 * i.e., those that can be different for each successor of a choice.
	 * These are supplied as tuples (s,i,j,v) where s is the (source) state, i is the choice
	 * index, j is the successor index within that choice, and v is the reward value.
	 * The reward values are assumed to be of type Value.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 * @param eval Evaluator for Value objects
	 */
	public abstract <Value> void extractMDPTransitionSuccRewards(int rewardIndex, IOUtils.TransitionSuccRewardConsumer<Value> storeReward, Evaluator<Value> eval) throws PrismException;

	/**
	 * Like {@link #extractMDPTransitionSuccRewards(int, IOUtils.TransitionSuccRewardConsumer)},
	 * but identifies each successor by its target state, not its index within the choice.
	 * Rewards are supplied as tuples (s,i,s2,v) where s is the (source) state, i is the choice
	 * index, s2 is the target state of the successor, and v is the reward value.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 */
	public void extractMDPTransitionSuccRewardsByTarget(int rewardIndex, IOUtils.TransitionStateSuccRewardConsumer<Double> storeReward) throws PrismException
	{
		extractMDPTransitionSuccRewardsByTarget(rewardIndex, storeReward, Evaluator.forDouble());
	}

	/**
	 * Like {@link #extractMDPTransitionSuccRewards(int, IOUtils.TransitionSuccRewardConsumer, Evaluator)},
	 * but identifies each successor by its target state, not its index within the choice.
	 * Rewards are supplied as tuples (s,i,s2,v) where s is the (source) state, i is the choice
	 * index, s2 is the target state of the successor, and v is the reward value.
	 * @param rewardIndex Index of reward structure to extract (0-indexed)
	 * @param storeReward Function to be called for each reward
	 * @param eval Evaluator for Value objects
	 */
	public abstract <Value> void extractMDPTransitionSuccRewardsByTarget(int rewardIndex, IOUtils.TransitionStateSuccRewardConsumer<Value> storeReward, Evaluator<Value> eval) throws PrismException;

	/**
	 * Can the same reward structure have both transition rewards (for choices) and transition successor rewards, extracted via
	 * {@link #extractMDPTransitionRewards} and {@link #extractMDPTransitionSuccRewards}, respectively?
	 * If not (the default), {@link RewardInfo#rewardStructHasTransitionSuccRewards} says which one to use.
	 */
	public boolean supportsIndependentTransAndTransSuccRewards()
	{
		// By default, no
		return false;
	}

	/**
	 * Notify the importer that the caller has finished importing (e.g., a model has been built),
	 * so that it can free any data it is holding to make extraction more efficient.
	 * This does not affect the correctness of any data extracted afterwards:
	 * later extraction (or re-extraction) remains possible, but may be slower.
	 */
	public void importDone()
	{
		// By default, do nothing
	}

	// Defaults for a single variable when none is specified

	/**
	 * Get the default name for the (single) variable when none is specified.
	 * By default, this is "x".
	 */
	public String defaultVariableName()
	{
		return "x";
	}

	/**
	 * Get the default type for the (single) variable when none is specified.
	 * By default, this is {@code int}.
	 */
	public Type defaultVariableType()
	{
		return TypeInt.getInstance();
	}

	/**
	 * Get the default type declaration for the (single) variable when none is specified.
	 * By default, this is {@code [0..(numStates-1)]}
	 * (or {@code [0..1]} if there is one state, since a range needs at least two values).
	 */
	public DeclarationType defaultVariableDeclarationType() throws PrismException
	{
		return new DeclarationInt(Expression.Int(0), Expression.Int(Math.max(getNumStates() - 1, 1)));
	}

	// Defaults for a single observable when none is specified

	/**
	 * Get the default name for the (single) observable when none is specified.
	 * By default, this is "o".
	 */
	public String defaultObservableName()
	{
		return "o";
	}

	/**
	 * Get the default type for the (single) observable when none is specified.
	 * By default, this is {@code int}.
	 */
	public Type defaultObservableType()
	{
		return TypeInt.getInstance();
	}
}

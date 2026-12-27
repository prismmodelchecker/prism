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

import explicit.CTMC;
import explicit.DTMC;
import explicit.Model;
import explicit.NondetModel;
import explicit.PartiallyObservableModel;
import explicit.rewards.ConstructRewards;
import explicit.rewards.Rewards;
import explicit.rewards.RewardsSimple;
import prism.Evaluator;
import prism.ModelType;
import prism.PrismException;
import prism.PrismLog;
import prism.PrismNotSupportedException;
import prism.PrismUtils;
import prism.RewardGenerator;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Class to manage export of built models to Storm's DRN file format.
 */
public class DRNExporter<Value> extends ModelExporter<Value>
{
	/**
	 * Construct a DRNExporter with default export options.
	 */
	public DRNExporter()
	{
		super();
	}

	/**
	 * Construct a DRNExporter with the specified export options.
	 */
	public DRNExporter(ModelExportOptions modelExportOptions)
	{
		super(modelExportOptions);
	}

	@Override
	public void exportModel(Model<Value> model, PrismLog out) throws PrismException
	{
		// Get model info and options
		setEvaluator(model.getEvaluator());
		Evaluator<Value> evalRewards = getRewardEvaluator();
		ModelType modelType = model.getModelType();
		int numRewards = getNumRewards();
		int numLabels = getNumLabels();
		int numStates = model.getNumStates();
		// By default, we only show actions for nondeterministic models
		boolean showActions = modelExportOptions.getShowActions(modelType.nondeterministic());

		// The .drn format has no syntax for a reward that varies per successor of a choice
		// (transition successor rewards), so, for any reward struct that has such rewards, collapse
		// them to their expected (probability-weighted) value for the choice first - the same
		// conversion used before solving (see ConstructRewards.getExpectedRewards)
		// Likewise, for Markov chains, which have a single action reward per state in .drn,
		// use the expected value for any states where rewards vary between transitions
		List<Rewards<Value>> drnRewards = new ArrayList<>(getRewards().size());
		for (Rewards<Value> rews : getRewards()) {
			if (rews.hasTransitionSuccRewards()) {
				rews = ConstructRewards.getExpectedRewards(rews, model, model.getEvaluator(), true, true);
			} else if (!modelType.nondeterministic() && hasNonUniformTransitionRewards(model, rews)) {
				rews = getExpectedActionRewards(model, rews);
			}
			drnRewards.add(rews);
		}

		// Output header
		out.println("// Exported by prism");
		out.println("// Original model type: " + modelType);
		out.println("@type: " + modelType);

		// No parameters
		out.println("@parameters");
		out.println();

		// Output reward structure info
		out.println("@reward_models");
		out.println(String.join(" ", PrismUtils.listReversed(getRewardNames())));

		// Output model stats
		out.println("@nr_states");
		out.println(model.getNumStates());
		out.println("@nr_choices");
		if (modelType.nondeterministic()) {
			out.println(((NondetModel<Value>) model).getNumChoices());
		} else {
			out.println(model.getNumStates());
		}

		// Output states and transitions
		out.println("@model");

		// Iterate through states
		for (int s = 0; s < numStates; s++) {

			// Output state info
			out.print("state " + s);
			if (modelType.partiallyObservable()) {
				out.print(" {" + ((PartiallyObservableModel<Value>) model).getObservation(s) +"}");
			}
			if (modelType.continuousTime()) {
				out.print(" !" + ((CTMC<Value>) model).getExitRate(s));
			}
			if (numRewards > 0) {
				out.print(" " + getStateRewardTuple(drnRewards, s).toStringReversed(e -> formatValue(e, evalRewards), ", "));
			}
			for (int i = 0; i < numLabels; i++) {
				if (getLabel(i).get(s)) {
					out.print(" " + getLabelName(i));
				}
			}
			out.println();

			// Iterate through choices
			int numChoices = 1;
			if (modelType.nondeterministic()) {
				numChoices = ((NondetModel<Value>) model).getNumChoices(s);
			}
			for (int j = 0; j < numChoices; j++) {
				out.print("\taction ");
				if (modelType.nondeterministic() && showActions) {
					Object action = ((NondetModel<Value>) model).getAction(s, j);
					out.print(action != null ? action : "__NOLABEL__");
				} else {
					out.print(j);
				}
				if (numRewards > 0) {
					out.print(" " + getTransitionRewardTuple(drnRewards, s, j).toStringReversed(e -> formatValue(e, evalRewards), ", "));
				}
				out.println();
				// Print out (sorted) transitions
				for (Transition<?> transition : getSortedTransitionsIterator(model, s, j, showActions)) {
					out.println("\t\t" + transition.target + " : " + transition.toString(modelExportOptions));
				}
			}
		}
	}

	/**
	 * Check whether a Markov chain has transition rewards that differ between the transitions of a state.
	 */
	private static <Value> boolean hasNonUniformTransitionRewards(Model<Value> model, Rewards<Value> rewards)
	{
		if (!rewards.hasTransitionRewards()) {
			return false;
		}
		int numStates = model.getNumStates();
		for (int s = 0; s < numStates; s++) {
			if (hasNonUniformTransitionRewards(model, rewards, s)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Check whether state {@code s} of a Markov chain has transition rewards that differ between its transitions.
	 */
	private static <Value> boolean hasNonUniformTransitionRewards(Model<Value> model, Rewards<Value> rewards, int s)
	{
		int numTrans = model.getNumTransitions(s);
		for (int i = 1; i < numTrans; i++) {
			if (!rewards.getTransitionReward(s, i).equals(rewards.getTransitionReward(s, 0))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Convert the rewards for a Markov chain to have a single transition reward for each state (with index 0),
	 * i.e., the expected value, if this varies between transitions. State rewards are unchanged.
	 */
	private static <Value> Rewards<Value> getExpectedActionRewards(Model<Value> model, Rewards<Value> rewards) throws PrismException
	{
		ModelType modelType = model.getModelType();
		if (!(model instanceof DTMC) || modelType.uncertain()) {
			throw new PrismNotSupportedException("Can't construct expected rewards for " + modelType + "s");
		}
		Evaluator<Value> eval = rewards.getEvaluator();
		int numStates = model.getNumStates();
		RewardsSimple<Value> rewardsNew = new RewardsSimple<>(numStates);
		rewardsNew.setEvaluator(eval);
		for (int s = 0; s < numStates; s++) {
			rewardsNew.setStateReward(s, rewards.getStateReward(s));
			if (!hasNonUniformTransitionRewards(model, rewards, s)) {
				if (model.getNumTransitions(s) > 0) {
					rewardsNew.setTransitionReward(s, 0, rewards.getTransitionReward(s, 0));
				}
				continue;
			}
			Value sum = eval.zero();
			Iterator<Map.Entry<Integer, Value>> iter = ((DTMC<Value>) model).getTransitionsIterator(s);
			for (int i = 0; iter.hasNext(); i++) {
				sum = eval.add(sum, eval.multiply(iter.next().getValue(), rewards.getTransitionReward(s, i)));
			}
			// For CTMCs, transitions have rates, not probabilities
			if (modelType.continuousTime()) {
				sum = eval.divide(sum, ((CTMC<Value>) model).getExitRate(s));
			}
			rewardsNew.setTransitionReward(s, 0, sum);
		}
		return rewardsNew;
	}
}

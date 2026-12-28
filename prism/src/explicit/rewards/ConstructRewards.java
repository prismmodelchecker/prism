//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <david.parker@comlab.ox.ac.uk> (University of Oxford)
//	* Vojtech Forejt <vojtech.forejt@cs.ox.ac.uk> (University of Oxford)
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

package explicit.rewards;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import common.Interval;
import explicit.DTMC;
import explicit.IDTMC;
import explicit.LTS;
import explicit.MDP;
import explicit.Model;
import explicit.NondetModel;
import explicit.SuccessorsIterator;
import parser.State;
import parser.Values;
import parser.ast.ASTElement;
import parser.ast.Expression;
import parser.ast.RewardStruct;
import prism.Evaluator;
import prism.ModelType;
import prism.Pair;
import prism.PrismComponent;
import prism.PrismException;
import prism.PrismLangException;
import prism.PrismNotSupportedException;
import prism.RewardGenerator;
import prism.RewardGenerator.RewardLookup;

public class ConstructRewards extends PrismComponent
{
	public ConstructRewards(PrismComponent parent)
	{
		super(parent);
	}

	/** Allow negative rewards, i.e., weights. Defaults to false. */
	protected boolean allowNegative = false;

	/** Set flag that negative rewards are allowed. */
	public ConstructRewards allowNegativeRewards()
	{
		setAllowNegativeRewards(true);
		return this;
	}

	/** Set whether negative rewards are allowed. */
	public ConstructRewards setAllowNegativeRewards(boolean allowNegative)
	{
		this.allowNegative = allowNegative;
		return this;
	}

	/**
	 * Construct expected reward, i.e., using probability-weighted sum for any rewards
	 * attached to transitions, assigning them to states/choices. Defaults to false.
	 */
	protected boolean expectedRewards = false;

	/**
	 * Specify whether to construct expected reward, i.e., using probability-weighted sum for any rewards
	 * attached to transitions, assigning them to states/choices. Defaults to false.
	 */
	public ConstructRewards setExpectedRewards(boolean expectedRewards)
	{
		this.expectedRewards = expectedRewards;
		return this;
	}

	/**
	 * Construct the rewards for a model from a reward generator. 
	 * @param model The model
	 * @param rewardGen The RewardGenerator defining the rewards
	 * @param r The index of the reward structure to build
	 */
	@SuppressWarnings("unchecked")
	public <Value> Rewards<Value> buildRewardStructure(Model<Value> model, RewardGenerator<Value> rewardGen, int r) throws PrismException
	{
		// If the RewardGenerator already has the rewards built, use this (after checking)
		if (rewardGen.isRewardLookupSupported(r, RewardLookup.BY_REWARD_OBJECT)) {
			Rewards<Value> rewardsObj = rewardGen.getRewardObject(r);
			rewardsObj = getExpectedRewards(rewardsObj, rewardGen.getRewardObjectModel(), rewardGen.getRewardEvaluator(), expectedRewards, allowNegative);
			return rewardsObj;
		}
		// Extract some model info
		int numStates = model.getNumStates();
		List<State> statesList = model.getStatesList();
		// Create reward structure object of appropriate type
		// (can be more efficient if just double-valued state rewards)
		RewardsExplicit<Value> rewards;
		boolean nondet = model.getModelType().nondeterministic();
		boolean dbl = rewardGen.getRewardEvaluator().one() instanceof Double;
		boolean hasTrans = rewardGen.rewardStructHasTransitionRewards(r);
		boolean hasSucc = rewardGen.rewardStructHasTransitionSuccRewards(r);
		boolean sr = !((hasTrans || hasSucc) && !(expectedRewards && !nondet));
		if (dbl && sr) {
			rewards = (RewardsExplicit<Value>) new StateRewardsArray(numStates);
		} else {
			rewards = new RewardsSimple<>(numStates);
		}
		rewards.setEvaluator(rewardGen.getRewardEvaluator());
		Evaluator<Value> eval = rewardGen.getRewardEvaluator();
		// (for LTSs, choices have a single successor, so these rewards are just added to the choice reward)
		if (hasSucc && nondet && !(model instanceof LTS) && !(expectedRewards ? supportsExpectedTransitionSuccRewards(model) : model.getModelType().supportsTransitionSuccRewards())) {
			throw new PrismNotSupportedException("State-action-state rewards not supported for " + model.getModelType() + "s");
		}
		// Add rewards
		for (int s = 0; s < numStates; s++) {
			// State rewards
			if (rewardGen.rewardStructHasStateRewards(r)) {
				Value rew = getAndCheckStateReward(s, rewardGen, r, statesList);
				rewards.addToStateReward(s, rew);
			}
			// Transition rewards
			if (hasTrans || hasSucc) {
				// Don't add rewards to transitions added to "fix" deadlock states
				if (model.isDeadlockState(s)) {
					continue;
				}
				// Nondet models (reward on choice/action)
				if (nondet) {
					NondetModel<Value> nondetModel = (NondetModel<Value>) model;
					int numChoices = nondetModel.getNumChoices(s);
					for (int k = 0; k < numChoices; k++) {
						Object action = nondetModel.getAction(s, k);
						Value rew = hasTrans ? getAndCheckStateActionReward(s, action, rewardGen, r, statesList) : eval.zero();
						// State-action-state rewards: for LTSs, added to the choice reward
						if (hasSucc && model instanceof LTS) {
							rew = eval.add(rew, getAndCheckStateActionStateReward(s, action, ((LTS<Value>) model).getSuccessor(s, k), rew, rewardGen, r, statesList));
						}
						// For expected rewards, the total for each successor is weighted by probability
						// (see getExpectedTransitionReward)
						else if (hasSucc && expectedRewards) {
							Value sum = eval.zero();
							boolean allZero = true;
							Iterator<Map.Entry<Integer, Value>> iter = ((MDP<Value>) model).getTransitionsIterator(s, k);
							while (iter.hasNext()) {
								Map.Entry<Integer, Value> e = iter.next();
								Value rewSucc = getAndCheckStateActionStateReward(s, action, e.getKey(), rew, rewardGen, r, statesList);
								allZero = allZero && eval.isZero(rewSucc);
								sum = eval.add(sum, eval.multiply(e.getValue(), eval.add(rew, rewSucc)));
							}
							rew = allZero ? rew : sum;
						}
						// Otherwise, stored for each successor (as transition successor rewards)
						else if (hasSucc) {
							SuccessorsIterator iter = nondetModel.getSuccessors(s, k);
							for (int j = 0; iter.hasNext(); j++) {
								Value rewSucc = getAndCheckStateActionStateReward(s, action, iter.nextInt(), rew, rewardGen, r, statesList);
								if (!eval.isZero(rewSucc)) {
									rewards.setTransitionSuccReward(s, k, j, rewSucc);
								}
							}
						}
						if (hasTrans || !eval.isZero(rew)) {
							rewards.addToTransitionReward(s, k, rew);
						}
					}
				}
				// Markov chain models (rewards on transitions)
				else if (model instanceof DTMC) {
					DTMC<Value> mcModel = (DTMC<Value>) model;
					Iterator<Map.Entry<Integer, Pair<Value, Object>>> iter = mcModel.getTransitionsAndActionsIterator(s);
					int i = 0;
					while (iter.hasNext()) {
						Map.Entry<Integer, Pair<Value, Object>> e = iter.next();
						Value rew = hasTrans ? getAndCheckStateActionReward(s, e.getValue().second, rewardGen, r, statesList) : eval.zero();
						if (hasSucc) {
							rew = eval.add(rew, getAndCheckStateActionStateReward(s, e.getValue().second, e.getKey(), rew, rewardGen, r, statesList));
						}
						if (eval.isZero(rew)) {
							i++;
							continue;
						}
						if (expectedRewards) {
							Value rewWeighted = eval.multiply(e.getValue().first, rew);
							rewards.addToStateReward(s, rewWeighted);
						} else {
							rewards.addToTransitionReward(s, i, rew);
						}
						i++;
					}
				} else if (model.getModelType() == ModelType.IDTMC) {
					IDTMC<Value> mcModel = (IDTMC<Value>) model;
					Iterator<Map.Entry<Integer, Pair<Interval<Value>, Object>>> iter = mcModel.getIntervalTransitionsAndActionsIterator(s);
					int i = 0;
					while (iter.hasNext()) {
						Map.Entry<Integer, Pair<Interval<Value>, Object>> e = iter.next();
						Value rew = hasTrans ? getAndCheckStateActionReward(s, e.getValue().second, rewardGen, r, statesList) : eval.zero();
						if (hasSucc) {
							rew = eval.add(rew, getAndCheckStateActionStateReward(s, e.getValue().second, e.getKey(), rew, rewardGen, r, statesList));
						}
						if (eval.isZero(rew)) {
							i++;
							continue;
						}
						if (expectedRewards) {
							throw new PrismException("Can't construct expected rewards for IDTMCs");
						} else {
							rewards.addToTransitionReward(s, i, rew);
						}
						i++;
					}
				} else {
					throw new PrismException("Cannot build rewards for " + model.getModelType() + "s");
				}
			}
		}
		return rewards;
	}

	/**
	 * Get a state reward for a specific state and reward structure from a RewardGenerator.
	 * Also check that the state reward is legal. Throw an exception if not.
	 * @param s The index of the state
	 * @param rewardGen The RewardGenerator defining the rewards
	 * @param r The index of the reward structure to build
	 * @param statesList List of states (maybe needed for state look up)
	 */
	private <Value> Value getAndCheckStateReward(int s, RewardGenerator<Value> rewardGen, int r, List<State> statesList) throws PrismException
	{
		Evaluator<Value> eval = rewardGen.getRewardEvaluator();
		Value rew = eval.zero();
		Object stateIndex = null;
		if (rewardGen.isRewardLookupSupported(r, RewardLookup.BY_STATE)) {
			State state = statesList.get(s);
			stateIndex = state;
			rew = rewardGen.getStateReward(r, state, allowNegative);
		} else if (rewardGen.isRewardLookupSupported(r, RewardLookup.BY_STATE_INDEX)) {
			stateIndex = s;
			rew = rewardGen.getStateReward(r, s, allowNegative);
		} else {
			throw new PrismException("Unknown reward lookup mechanism for reward generator");
		}
		checkStateReward(rew, eval, stateIndex, null);
		return rew;
	}

	/**
	 * Get a state-action reward for a specific state and reward structure from a RewardGenerator.
	 * Also check that the reward is legal. Throw an exception if not.
	 * If there are also state-action-state rewards, this can be negative, since only the total matters
	 * (see {@link #getAndCheckStateActionStateReward}).
	 * @param s The index of the state
	 * @param rewardGen The RewardGenerator defining the rewards
	 * @param r The index of the reward structure to build
	 * @param statesList List of states (maybe needed for state look up)
	 */
	private <Value> Value getAndCheckStateActionReward(int s, Object action, RewardGenerator<Value> rewardGen, int r, List<State> statesList) throws PrismException
	{
		Evaluator<Value> eval = rewardGen.getRewardEvaluator();
		Value rew = eval.zero();
		Object stateIndex = null;
		boolean allowNegativeSA = allowNegative || rewardGen.rewardStructHasTransitionSuccRewards(r);
		if (rewardGen.isRewardLookupSupported(r, RewardLookup.BY_STATE)) {
			State state = statesList.get(s);
			stateIndex = state;
			rew = rewardGen.getStateActionReward(r, state, action, allowNegativeSA);
		} else if (rewardGen.isRewardLookupSupported(r, RewardLookup.BY_STATE_INDEX)) {
			stateIndex = s;
			rew = rewardGen.getStateActionReward(r, s, action, allowNegativeSA);
		} else {
			throw new PrismException("Unknown reward lookup mechanism for reward generator");
		}
		checkTransitionReward(rew, eval, stateIndex, null, allowNegativeSA);
		return rew;
	}

	/**
	 * Get a state-action-state reward for a specific transition and reward structure from a RewardGenerator.
	 * Also check that the reward is legal, including the total reward for the transition,
	 * i.e., when added to the state-action reward. Throw an exception if not.
	 * @param s The index of the state
	 * @param action The action
	 * @param s2 The index of the successor state
	 * @param rewSA The state-action reward
	 * @param rewardGen The RewardGenerator defining the rewards
	 * @param r The index of the reward structure to build
	 * @param statesList List of states (maybe needed for state look up)
	 */
	private <Value> Value getAndCheckStateActionStateReward(int s, Object action, int s2, Value rewSA, RewardGenerator<Value> rewardGen, int r, List<State> statesList) throws PrismException
	{
		Evaluator<Value> eval = rewardGen.getRewardEvaluator();
		Value rew = eval.zero();
		Object stateIndex = null;
		if (rewardGen.isRewardLookupSupported(r, RewardLookup.BY_STATE)) {
			State state = statesList.get(s);
			stateIndex = state;
			rew = rewardGen.getStateActionStateReward(r, state, action, statesList.get(s2), true);
		} else if (rewardGen.isRewardLookupSupported(r, RewardLookup.BY_STATE_INDEX)) {
			stateIndex = s;
			rew = rewardGen.getStateActionStateReward(r, s, action, s2, true);
		} else {
			throw new PrismException("Unknown reward lookup mechanism for reward generator");
		}
		checkTransitionReward(rew, eval, stateIndex, null, true);
		if (!allowNegative) {
			checkTotalTransitionReward(rewSA, rew, rewardGen, r, stateIndex, action, stateIndex instanceof State ? statesList.get(s2) : s2);
		}
		return rew;
	}

	/**
	 * Check that the total reward for a transition, i.e., the sum of its state-action
	 * and state-action-state rewards, is non-negative. Throw an exception if not.
	 * @param rewSA The state-action reward
	 * @param rewSAS The state-action-state reward
	 * @param rewardGen The RewardGenerator defining the rewards
	 * @param r The index of the reward structure
	 * @param state The state (or its index)
	 * @param action The action
	 * @param nextState The successor state (or its index)
	 */
	public static <Value> void checkTotalTransitionReward(Value rewSA, Value rewSAS, RewardGenerator<Value> rewardGen, int r, Object state, Object action, Object nextState) throws PrismException
	{
		Evaluator<Value> eval = rewardGen.getRewardEvaluator();
		// We omit the check in symbolic (parametric) cases - too expensive
		if (eval.isSymbolic()) {
			return;
		}
		Value rew = eval.add(rewSA, rewSAS);
		if (eval.geq(rew, eval.zero())) {
			return;
		}
		// If the total is from just one of the two, look that up again, not allowing negative values,
		// since this can give a more detailed error message
		if (state instanceof State) {
			if (eval.isZero(rewSA)) {
				rewardGen.getStateActionStateReward(r, (State) state, action, (State) nextState, false);
			} else if (eval.isZero(rewSAS)) {
				rewardGen.getStateActionReward(r, (State) state, action, false);
			}
		}
		throw new PrismException("Reward structure is negative (" + rew + ") for transition " + state + "->" + nextState);
	}

	/**
	 * Construct rewards from a model and reward structure. 
	 * @param model The model
	 * @param rewStr The reward structure
	 * @param constantValues Values for any undefined constants needed
	 */
	public Rewards<Double> buildRewardStructure(Model<Double> model, RewardStruct rewStr, Values constantValues) throws PrismException
	{
		// Special case: constant rewards
		if (rewStr.getNumStateItems() == 1 && Expression.isTrue(rewStr.getStates(0)) && rewStr.getReward(0).isConstant()) {
			double rew = rewStr.getReward(0).evaluateDouble(constantValues);
			checkStateReward(rew, null, rewStr.getReward(0));
			return new StateRewardsConstant<>(rew);
		}
		// Extract some model info
		int numStates = model.getNumStates();
		List<State> statesList = model.getStatesList();
		// Create reward structure object of appropriate type
		// (can be more efficient if just (double-valued) state rewards)
		RewardsExplicit<Double> rewards;
		boolean nondet = model.getModelType().nondeterministic();
		boolean sr = !(rewStr.getNumTransItems() > 0 && !(expectedRewards && !nondet));
		if (sr) {
			rewards = new StateRewardsArray(numStates);
		} else {
			rewards = new RewardsSimple<>(numStates);
		}
		// Add rewards
		int n = rewStr.getNumItems();
		for (int i = 0; i < n; i++) {
			Expression guard = rewStr.getStates(i);
			String action = rewStr.getSynch(i);
			for (int s = 0; s < numStates; s++) {
				// Is guard satisfied?
				if (guard.evaluateBoolean(constantValues, statesList.get(s))) {
					// Transition reward
					if (rewStr.getRewardStructItem(i).isTransitionReward()) {
						// Don't add rewards to transitions added to "fix" deadlock states
						if (model.isDeadlockState(s)) {
							continue;
						}
						// Nondet models (reward on choice/action)
						if (nondet) {
							NondetModel<Double> nondetModel = (NondetModel<Double>) model;
							int numChoices = nondetModel.getNumChoices(s);
							for (int k = 0; k < numChoices; k++) {
								Object mdpAction = nondetModel.getAction(s, k);
								if (mdpAction == null ? (action.isEmpty()) : mdpAction.equals(action)) {
									double rew = rewStr.getReward(i).evaluateDouble(constantValues, statesList.get(s));
									checkTransitionReward(rew, statesList.get(s), rewStr.getReward(i));
									rewards.addToTransitionReward(s, k, rew);
								}
							}
						} else {
							DTMC<Double> mcModel = (DTMC<Double>) model;
							Iterator<Map.Entry<Integer, Pair<Double, Object>>> iter = mcModel.getTransitionsAndActionsIterator(s);
							int j = 0;
							while (iter.hasNext()) {
								Map.Entry<Integer, Pair<Double, Object>> e = iter.next();
								Object mcAction = e.getValue().second;
								if (mcAction == null ? (action.isEmpty()) : mcAction.equals(action)) {
									double rew = rewStr.getReward(i).evaluateDouble(constantValues, statesList.get(s));
									if (expectedRewards) {
										double rewWeighted = e.getValue().first * rew;
										rewards.addToStateReward(s, rewWeighted);
									} else {
										rewards.addToTransitionReward(s, j, rew);
									}
								}
								j++;
							}
						}
					}
					// State reward
					else {
						double rew = rewStr.getReward(i).evaluateDouble(constantValues, statesList.get(s));
						checkStateReward(rew, statesList.get(s), rewStr.getReward(i));
						rewards.addToStateReward(s, rew);
					}
				}
			}
		}
		return rewards;
	}

	/**
	 * Construct the rewards for a Markov chain (DTMC or CTMC) from files exported explicitly by PRISM. 
	 * @param mc The DTMC or CTMC
	 * @param rews The file containing state rewards (ignored if null)
	 * @param rewt The file containing transition rewards (ignored if null)
	 */
	public MCRewards<Double> buildMCRewardsFromPrismExplicit(DTMC<Double> mc, File rews, File rewt) throws PrismException
	{
		String s, ss[];
		int i, lineNum = 0;
		double reward;
		StateRewardsArray rewSA = new StateRewardsArray(mc.getNumStates());

		if (rews != null) {
			// Open state rewards file, automatic close
			try (BufferedReader in = new BufferedReader(new FileReader(rews))) {
				// Ignore first line
				s = in.readLine();
				lineNum = 1;
				if (s == null) {
					throw new PrismException("Missing first line of state rewards file");
				}
				// Go though list of state rewards in file
				s = in.readLine();
				lineNum++;
				while (s != null) {
					s = s.trim();
					if (s.length() > 0) {
						ss = s.split(" ");
						i = Integer.parseInt(ss[0]);
						reward = Double.parseDouble(ss[1]);
						checkStateReward(reward, i, null);
						rewSA.setStateReward(i, reward);
					}
					s = in.readLine();
					lineNum++;
				}
			} catch (IOException e) {
				throw new PrismException("Could not read state rewards from file \"" + rews + "\"" + e);
			} catch (NumberFormatException e) {
				throw new PrismException("Problem in state rewards file (line " + lineNum + ") for MDP");
			}
		}

		if (rewt != null) {
			throw new PrismNotSupportedException("Explicit engine does not yet handle transition rewards for D/CTMCs");
		}

		return rewSA;
	}
	
	/**
	 * Construct the rewards for an MDP from files exported explicitly by PRISM.
	 * @param mdp The MDP
	 * @param rews The file containing state rewards (ignored if null)
	 * @param rewt The file containing transition rewards (ignored if null)
	 */
	public MDPRewards<Double> buildMDPRewardsFromPrismExplicit(MDP<Double> mdp, File rews, File rewt) throws PrismException
	{
		String s, ss[];
		int i, j, lineNum = 0;
		double reward;
		MDPRewardsSimple<Double> rs = new MDPRewardsSimple<>(mdp.getNumStates());

		if (rews != null) {
			// Open state rewards file, automatic close
			try (BufferedReader in = new BufferedReader(new FileReader(rews))) {
				// Ignore first line
				s = in.readLine();
				lineNum = 1;
				if (s == null) {
					throw new PrismException("Missing first line of state rewards file");
				}
				// Go though list of state rewards in file
				s = in.readLine();
				lineNum++;
				while (s != null) {
					s = s.trim();
					if (s.length() > 0) {
						ss = s.split(" ");
						i = Integer.parseInt(ss[0]);
						reward = Double.parseDouble(ss[1]);
						checkStateReward(reward, i, null);
						rs.setStateReward(i, reward);
					}
					s = in.readLine();
					lineNum++;
				}
			} catch (IOException e) {
				throw new PrismException("Could not read state rewards from file \"" + rews + "\"" + e);
			} catch (NumberFormatException e) {
				throw new PrismException("Problem in state rewards file (line " + lineNum + ") for MDP");
			}
		}

		if (rewt != null) {
			// Open transition rewards file, automatic close
			try (BufferedReader in = new BufferedReader(new FileReader(rewt))) {
				// Ignore first line
				s = in.readLine();
				lineNum = 1;
				if (s == null) {
					throw new PrismException("Missing first line of transition rewards file");
				}
				// Go though list of transition rewards in file
				s = in.readLine();
				lineNum++;
				while (s != null) {
					s = s.trim();
					if (s.length() > 0) {
						ss = s.split(" ");
						i = Integer.parseInt(ss[0]);
						j = Integer.parseInt(ss[1]);
						reward = Double.parseDouble(ss[3]);
						checkTransitionReward(reward, i, null);
						rs.setTransitionReward(i, j, reward);
					}
					s = in.readLine();
					lineNum++;
				}

			} catch (IOException e) {
				throw new PrismException("Could not read transition rewards from file \"" + rewt + "\"" + e);
			} catch (NumberFormatException e) {
				throw new PrismException("Problem in transition rewards file (line " + lineNum + ") for MDP");
			}
		}

		return rs;
	}

	/**
	 * Check that a state reward is legal. Throw an exception if not.
	 * Optionally, provide a state where the error occurs (as an Object),
	 * and/or a pointer to where the error occurs syntactically (as an ASTElement) 
	 * @param rew The reward value
	 * @param eval Evaluator matching the type {@code Value} of the reward value
	 * @param stateIndex The index of the state, for error reporting (optional)
	 * @param ast Where the error occurred, for error reporting (optional)
	 */
	private <Value> void checkStateReward(Value rew, Evaluator<Value> eval, Object stateIndex, ASTElement ast) throws PrismException
	{
		checkStateReward(rew, eval, stateIndex, ast, allowNegative);
	}

	/**
	 * Check that a state reward is legal. Throw an exception if not.
	 * Optionally, provide a state where the error occurs (as an Object),
	 * and/or a pointer to where the error occurs syntactically (as an ASTElement)
	 * @param rew The reward value
	 * @param eval Evaluator matching the type {@code Value} of the reward value
	 * @param stateIndex The index of the state, for error reporting (optional)
	 * @param ast Where the error occurred, for error reporting (optional)
	 * @param allowNegative Whether negative rewards (i.e., weights) are allowed
	 */
	private static <Value> void checkStateReward(Value rew, Evaluator<Value> eval, Object stateIndex, ASTElement ast, boolean allowNegative) throws PrismException
	{
		String error = null;
		// We omit the check in symbolic (parametric) cases - too expensive
		if (!eval.isSymbolic()) {
			if (!eval.isFinite(rew)) {
				error = "State reward is not finite";
			} else if (!allowNegative && !eval.geq(rew, eval.zero())) {
				error = "State reward is negative (" + rew + ")";
			}
		}
		if (error != null) {
			if (stateIndex != null) {
				error += " at state " + stateIndex;
			}
			if (ast != null) {
				throw new PrismLangException(error, ast);
			} else {
				throw new PrismException(error);
			}
		}
	}

	/**
	 * Check that a transition reward is legal. Throw an exception if not.
	 * Optionally, provide a state where the error occurs (as an Object),
	 * and/or a pointer to where the error occurs syntactically (as an ASTElement) 
	 * @param rew The reward value
	 * @param eval Evaluator matching the type {@code Value} of the reward value
	 * @param stateIndex The index of the state, for error reporting (optional)
	 * @param ast Where the error occurred, for error reporting (optional)
	 */
	private <Value> void checkTransitionReward(Value rew, Evaluator<Value> eval, Object stateIndex, ASTElement ast) throws PrismException
	{
		checkTransitionReward(rew, eval, stateIndex, ast, allowNegative);
	}

	/**
	 * Check that a transition reward is legal. Throw an exception if not.
	 * Optionally, provide a state where the error occurs (as an Object),
	 * and/or a pointer to where the error occurs syntactically (as an ASTElement)
	 * @param rew The reward value
	 * @param eval Evaluator matching the type {@code Value} of the reward value
	 * @param stateIndex The index of the state, for error reporting (optional)
	 * @param ast Where the error occurred, for error reporting (optional)
	 * @param allowNegative Whether negative rewards (i.e., weights) are allowed
	 */
	private static <Value> void checkTransitionReward(Value rew, Evaluator<Value> eval, Object stateIndex, ASTElement ast, boolean allowNegative) throws PrismException
	{
		String error = null;
		// We omit the check in symbolic (parametric) cases - too expensive
		if (!eval.isSymbolic()) {
			if (!eval.isFinite(rew)) {
				error = "Transition reward is not finite";
			} else if (!allowNegative && !eval.geq(rew, eval.zero())) {
				error = "Transition reward is negative (" + rew + ")";
			}
		}
		if (error != null) {
			if (stateIndex != null) {
				error += " at state " + stateIndex;
			}
			if (ast != null) {
				throw new PrismLangException(error, ast);
			} else {
				throw new PrismException(error);
			}
		}
	}

	/**
	 * Caches of the result of {@link #getExpectedRewards}, keyed on the identity of the
	 * {@code rewards} object passed in (weakly, so entries disappear once that object is
	 * no longer referenced elsewhere), and then, within that, on the identity of the
	 * {@code model} passed in (also weakly). The per-model level is needed because the
	 * same {@link Rewards} object can be checked/converted against different models
	 * (e.g., a model view such as {@code DTMCAlteredDistributions} delegates
	 * {@code getRewards*()} to an underlying model while presenting different transitions
	 * of its own), and the (Markov chain) transition-to-expected-state-reward conversion
	 * depends on the transition structure of the model passed in, not just the rewards.
	 * A separate cache is kept for each combination of the {@code expectedRewards}/
	 * {@code allowNegative} flags, since the result differs.
	 * <br>
	 * This exists because a {@link Rewards} object obtained from an external source
	 * (e.g., imported from file, or attached directly to a {@link Model}) may be checked
	 * and/or converted repeatedly for the same underlying object - e.g., once per property
	 * checked against the same model - and both the legality checks and the (Markov chain)
	 * transition-to-expected-state-reward conversion are otherwise redone from scratch
	 * (an O(number of states/transitions) pass) every time.
	 */
	private static final Map<Rewards<?>, Map<Model<?>, Rewards<?>>> expectedRewardsCacheFF = Collections.synchronizedMap(new WeakHashMap<>());
	private static final Map<Rewards<?>, Map<Model<?>, Rewards<?>>> expectedRewardsCacheFT = Collections.synchronizedMap(new WeakHashMap<>());
	private static final Map<Rewards<?>, Map<Model<?>, Rewards<?>>> expectedRewardsCacheTF = Collections.synchronizedMap(new WeakHashMap<>());
	private static final Map<Rewards<?>, Map<Model<?>, Rewards<?>>> expectedRewardsCacheTT = Collections.synchronizedMap(new WeakHashMap<>());

	/**
	 * Get a version of {@code rewards} that is safe to pass to the (explicit engine)
	 * solution methods, i.e., with all state/transition rewards checked for legality
	 * and, if {@code expectedRewards} is true, with any (Markov chain) transition
	 * rewards converted to expected state rewards, and any transition successor rewards
	 * converted to expected transition rewards for choices (since solution methods do not
	 * read these directly).
	 * <br>
	 * Use this (rather than constructing rewards afresh) for any {@link Rewards} object
	 * that was not just built by this class, e.g., one obtained directly from a model
	 * (see {@link Model#getRewards}) or from a {@link RewardGenerator} that supplies
	 * rewards objects directly (see {@link RewardGenerator.RewardLookup#BY_REWARD_OBJECT}).
	 * The result is cached against the identity of {@code rewards} and {@code model}.
	 * @param rewards The rewards to check/convert
	 * @param model The model that the rewards are for
	 * @param eval Evaluator matching the type {@code Value} of the reward value
	 * @param expectedRewards Whether to convert (Markov chain) transition rewards to expected state rewards
	 * @param allowNegative Whether negative rewards (i.e., weights) are allowed
	 */
	@SuppressWarnings("unchecked")
	public static <Value> Rewards<Value> getExpectedRewards(Rewards<Value> rewards, Model<Value> model, Evaluator<Value> eval, boolean expectedRewards, boolean allowNegative) throws PrismException
	{
		Map<Rewards<?>, Map<Model<?>, Rewards<?>>> cache = expectedRewards
				? (allowNegative ? expectedRewardsCacheTT : expectedRewardsCacheTF)
				: (allowNegative ? expectedRewardsCacheFT : expectedRewardsCacheFF);
		Map<Model<?>, Rewards<?>> modelCache = cache.computeIfAbsent(rewards, k -> Collections.synchronizedMap(new WeakHashMap<>()));
		Rewards<Value> cached = (Rewards<Value>) modelCache.get(model);
		if (cached != null) {
			return cached;
		}
		Rewards<Value> result = checkRewardObject(rewards, model, eval, expectedRewards, allowNegative);
		modelCache.put(model, result);
		return result;
	}

	/**
	 * Can transition successor rewards for a (nondeterministic) model be converted to expected transition rewards for choices?
	 * This needs a probability distribution for each choice, so not, e.g., rates (CTMDPs) or intervals (IMDPs).
	 */
	private static boolean supportsExpectedTransitionSuccRewards(Model<?> model)
	{
		ModelType modelType = model.getModelType();
		return model instanceof MDP && modelType.isProbabilistic() && modelType.choicesSumToOne() && !modelType.uncertain();
	}

	/**
	 * Get the expected transition reward for choice {@code i} of state {@code s}, i.e., the sum over successors,
	 * weighted by probability, of the transition reward for the choice plus the transition successor reward.
	 * These are added up for each successor before weighting them so that, if all totals
	 * are non-negative (or all zero), round-off cannot make the result negative (or non-zero).
	 * See {@link #supportsExpectedTransitionSuccRewards(Model)} for when this is possible.
	 */
	private static <Value> Value getExpectedTransitionReward(Rewards<Value> rewards, MDP<Value> model, int s, int i)
	{
		Evaluator<Value> eval = rewards.getEvaluator();
		Value rewChoice = rewards.getTransitionReward(s, i);
		Value sum = eval.zero();
		boolean allZero = true;
		// Rewards are stored in the same order as the transitions of the model
		Iterator<Map.Entry<Integer, Value>> iter = model.getTransitionsIterator(s, i);
		for (int j = 0; iter.hasNext(); j++) {
			Value prob = iter.next().getValue();
			Value rew = rewards.getTransitionSuccReward(s, i, j);
			allZero = allZero && eval.isZero(rew);
			sum = eval.add(sum, eval.multiply(prob, eval.add(rewChoice, rew)));
		}
		return allZero ? rewChoice : sum;
	}

	/**
	 * Check that all state/transition rewards in a Rewards object are legal. Throw an exception if not.
	 * If {@code expectedRewards} is true, also convert any (Markov chain) transition rewards to
	 * expected state rewards, and any transition successor rewards to expected transition rewards for choices.
	 * @param rewards The rewards
	 * @param model The model for the rewards
	 * @param eval Evaluator matching the type {@code Value} of the reward value
	 * @param expectedRewards Whether to convert (Markov chain) transition rewards to expected state rewards
	 * @param allowNegative Whether negative rewards (i.e., weights) are allowed
	 */
	private static <Value> Rewards<Value> checkRewardObject(Rewards<Value> rewards, Model<Value> model, Evaluator<Value> eval, boolean expectedRewards, boolean allowNegative) throws PrismException
	{
		int numStates = model.getNumStates();
		// In some cases, we need to create a new Rewards object
		// in which (Markov chain) transition rewards, or (MDP) transition successor rewards,
		// are converted to expected rewards
		RewardsExplicit<Value> rewardsRet = null;
		ModelType modelType = model.getModelType();
		boolean nondet = modelType.nondeterministic();
		boolean hasMCTransRewards = !nondet && rewards.hasTransitionRewards();
		boolean hasMDPSuccRewards = nondet && rewards.hasTransitionSuccRewards();
		// Markov chain transition rewards are weighted by the transition's probability, or,
		// for CTMCs, its rate (giving a reward rate); interval/uncertain models are ruled out.
		if (expectedRewards && hasMCTransRewards && !(model instanceof DTMC && !modelType.uncertain())) {
			throw new PrismNotSupportedException("Can't construct expected rewards for " + modelType + "s");
		}
		if (expectedRewards && hasMDPSuccRewards && !supportsExpectedTransitionSuccRewards(model)) {
			throw new PrismNotSupportedException("State-action-state rewards not supported for " + modelType + "s");
		}
		boolean convertMCTransToExpected = hasMCTransRewards && expectedRewards;
		boolean convertMDPSuccToExpected = hasMDPSuccRewards && expectedRewards;
		boolean convertToExpected = convertMCTransToExpected || convertMDPSuccToExpected;
		if (convertToExpected) {
			rewardsRet = new RewardsSimple<>(numStates);
			rewardsRet.setEvaluator(rewards.getEvaluator());
		}
		// State rewards
		for (int s = 0; s < numStates; s++) {
			Value rew = rewards.getStateReward(s);
			checkStateReward(rew, eval, s, null, allowNegative);
			if (convertToExpected) {
				rewardsRet.setStateReward(s, rew);
			}
		}
		// Transition rewards (nondet models)
		if (nondet) {
			NondetModel<?> nondetModel = (NondetModel<?>) model;
			for (int s = 0; s < numStates; s++) {
				int numChoices = nondetModel.getNumChoices(s);
				for (int i = 0; i < numChoices; i++) {
					Value rewChoice = rewards.getTransitionReward(s, i);
					// (if there are transition successor rewards too, only the total needs to be non-negative)
					checkTransitionReward(rewChoice, eval, s, null, allowNegative || hasMDPSuccRewards);
					if (hasMDPSuccRewards) {
						int numTrans = nondetModel.getNumTransitions(s, i);
						for (int j = 0; j < numTrans; j++) {
							Value rewSucc = rewards.getTransitionSuccReward(s, i, j);
							checkTransitionReward(rewSucc, eval, s, null, true);
							checkTransitionReward(eval.add(rewChoice, rewSucc), eval, s, null, allowNegative);
						}
						if (convertMDPSuccToExpected) {
							rewardsRet.setTransitionReward(s, i, getExpectedTransitionReward(rewards, (MDP<Value>) model, s, i));
						}
					}
				}
			}
		}
		// Transition rewards (Markov chain like models)
		else {
			for (int s = 0; s < numStates; s++) {
				if (!convertToExpected) {
					int numTrans = model.getNumTransitions(s);
					for (int i = 0; i < numTrans; i++) {
						checkTransitionReward(rewards.getTransitionReward(s, i), eval, s, null, allowNegative);
					}
				} else {
					DTMC<Value> mcModel = (DTMC<Value>) model;
					Iterator<Map.Entry<Integer, Value>> iter = mcModel.getTransitionsIterator(s);
					int i = 0;
					while (iter.hasNext()) {
						Map.Entry<Integer, Value> e = iter.next();
						Value rew = rewards.getTransitionReward(s, i);
						checkTransitionReward(rew, eval, s, null, allowNegative);
						if (rewards.getEvaluator().isZero(rew)) {
							i++;
							continue;
						}
						Value rewWeighted = rewards.getEvaluator().multiply(e.getValue(), rew);
						rewardsRet.addToStateReward(s, rewWeighted);
						i++;
					}
				}
			}
		}
		return convertToExpected ? rewardsRet : rewards;
	}

	/**
	 * Check that a (double-valued) state reward is legal. Throw an exception if not.
	 * Optionally, provide a state where the error occurs (as an Object),
	 * and/or a pointer to where the error occurs syntactically (as an ASTElement) 
	 * @param rew The reward value
	 * @param stateIndex The index of the state, for error reporting (optional)
	 * @param ast Where the error occurred, for error reporting (optional)
	 */
	private <Value> void checkStateReward(double rew, Object stateIndex, ASTElement ast) throws PrismException
	{
		checkStateReward(rew, Evaluator.forDouble(), stateIndex, ast);
	}

	/**
	 * Check that a (double-valued) transition reward is legal. Throw an exception if not.
	 * Optionally, provide a state where the error occurs (as an Object),
	 * and/or a pointer to where the error occurs syntactically (as an ASTElement) 
	 * @param rew The reward value
	 * @param stateIndex The index of the state, for error reporting (optional)
	 * @param ast Where the error occurred, for error reporting (optional)
	 */
	private <Value> void checkTransitionReward(double rew, Object stateIndex, ASTElement ast) throws PrismException
	{
		checkTransitionReward(rew, Evaluator.forDouble(), stateIndex, ast);
	}
}

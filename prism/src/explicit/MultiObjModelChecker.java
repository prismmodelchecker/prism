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
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;

import acceptance.AcceptanceRabin;
import automata.DA;
import common.IterableStateSet;
import explicit.rewards.Rewards;
import explicit.rewards.RewardsSimple;
import parser.ast.Expression;
import parser.ast.ExpressionFunc;
import parser.ast.ExpressionQuant;
import parser.ast.ExpressionReward;
import prism.MultiObjModelCheckerUtils;
import prism.MultiObjQuery;
import prism.MultiObjQueryInstance;
import prism.Operator;
import prism.Point;
import prism.Prism;
import prism.PrismComponent;
import prism.PrismException;
import prism.PrismNotSupportedException;
import prism.PrismSettings;
import prism.TileList;
import solver.LPSolver;
import solver.LpSolveSolver;
import strat.FMStrategySwitching;
import strat.MDStrategyArray;
import strat.MRStrategy;
import strat.StrategyInfo.UndefinedReason;
import strat.StrategyMemory;

/**
 * Multi-objective model checking for the explicit engine.
 *
 * <p>Currently supports {@link MDP}s and R[C] (unbounded cumulative reward) objectives only;
 * P objectives and step-bounded R[C&lt;=k] are not yet supported.
 */
public class MultiObjModelChecker extends prism.MultiObjModelChecker
{
	/** The parent model checker providing access to settings, log, and single-objective solvers. */
	private final ProbModelChecker mc;

	/**
	 * In strategies extracted from an LP solution, choice probabilities below this fraction
	 * of a state's total flow are taken to be LP solver noise, and dropped.
	 */
	private static final double LP_STRAT_THRESHOLD = 1e-10;

	/** In value iteration, the weighted values of two choices are tied if they differ by
	 * at most this fraction of the convergence threshold */
	private static final double TIE_TOLERANCE_FACTOR = 1e-6;

	public MultiObjModelChecker(PrismComponent parent, ProbModelChecker mc) throws PrismException
	{
		super(parent);
		this.mc = mc;
	}

	/**
	 * Top-level entry point for multi-objective model checking.
	 * Parses the query, validates it, and dispatches to Pareto or achievability computation.
	 *
	 * @param model          The explicit-state MDP
	 * @param expr           The multi(...) expression
	 * @param statesOfInterest States of interest (a single state, e.g. the initial state)
	 * @return TileList for Pareto queries; Double for numerical queries; Boolean for achievability queries
	 */
	@SuppressWarnings("unchecked")
	public Object checkMultiObjective(explicit.NondetModel<?> model, ExpressionFunc expr, BitSet statesOfInterest) throws PrismException
	{
		NondetModel<Double> ndModel = (NondetModel<Double>) model;
		int n = expr.getNumOperands();

		// Check for unsupported cases
		if (statesOfInterest == null || statesOfInterest.cardinality() != 1) {
			throw new PrismException("Multi-objective model checking can only compute values from a single state");
		}
		if (mc.getDoIntervalIteration()) {
			throw new PrismNotSupportedException("Interval iteration is not supported for multi-objective model checking");
		}

		// Parse query
		MultiObjQuery moQuery = new MultiObjQuery(n);
		for (int i = 0; i < n; i++) {
			ExpressionQuant exprQuant = (ExpressionQuant) expr.getOperand(i);
			MultiObjModelCheckerUtils.extractOperatorAndStepBound(exprQuant, moQuery, mc.getConstantValues(), i);
		}
		MultiObjModelCheckerUtils.validateQueryStructure(moQuery);

		// P objectives require product MDP construction (not yet implemented)
		if (moQuery.numProbObjectives() > 0) {
			throw new PrismNotSupportedException("P objectives are not yet supported for multi-objective model checking with the explicit engine");
		}

		// Retrieve one reward structure per objective
		List<Rewards<Double>> rewardsList = new ArrayList<>(n);
		for (int i = 0; i < n; i++) {
			ExpressionReward exprReward = (ExpressionReward) expr.getOperand(i);
			int r = exprReward.getRewardStructIndexByIndexObject(mc.getRewardGenerator(ndModel), mc.getConstantValues());
			rewardsList.add((Rewards<Double>) mc.constructRewards(ndModel, r));
		}

		// Bundle into an instance (no DRA, no probability targets for reward-only queries)
		DA<BitSet, AcceptanceRabin>[] dra = new DA[n];
		MultiObjQueryInstance<Rewards<Double>, BitSet> instance = new MultiObjQueryInstance<>(moQuery, dra, rewardsList);

		// Negate minimising rewards in-place, then canonicalise all to R_MAX / R_GE
		for (int i = 0; i < moQuery.numRewardObjectives(); i++) {
			if (moQuery.getRewardOperator(i) == Operator.R_LE || moQuery.getRewardOperator(i) == Operator.R_MIN) {
				instance.rewards.set(i, negateRewards(ndModel, instance.rewards.get(i)));
			}
		}
		moQuery.makeAllRewardUp();

		int initState = statesOfInterest.nextSetBit(0);
		int numNumerical = moQuery.numberOfNumerical();

		// Remove choices from which some minimising reward objective would be infinite:
		// first for the upper-bounded ones (R_LE) alone, which must be finite for the query
		// to be satisfiable, then also for a minimised one (R_MIN)
		// (skipped for step-bounded objectives, which are not supported below)
		BitSet[] removed = new BitSet[ndModel.getNumStates()];
		if (hasUnboundedMinReward(moQuery) && moQuery.numberOfStepBounded() == 0) {
			boolean constraintsInfinite = removeInfiniteRewardChoicesForMin(ndModel, initState, instance.rewards, moQuery, removed, true);
			boolean startInfinite = constraintsInfinite || removeInfiniteRewardChoicesForMin(ndModel, initState, instance.rewards, moQuery, removed, false);
			if (startInfinite) {
				return resultForInfiniteMinRewards(moQuery, constraintsInfinite);
			}
		}

		// LP path: solve the entire query as a single occupancy-measure LP
		if (settings.getChoice(PrismSettings.PRISM_MDP_MULTI_SOLN_METHOD) == Prism.MDP_MULTI_LP) {
			if (numNumerical >= 2) {
				throw new PrismNotSupportedException("Pareto curve computation is not supported with linear programming for the explicit engine; use -valiter");
			}
			return checkMultiObjectiveLP((MDP<Double>) ndModel, initState, instance, removed);
		}

		// Value iteration path (no strategy generation)
		if (mc.getGenStrat()) {
			throw new PrismNotSupportedException("Currently, explicit engine supports strategy generation for multi-objective queries only with linear programming (-lp)");
		}
		Object result = checkMultiObjectiveValIter(ndModel, initState, instance, removed);
		if (result instanceof TileList) {
			List<Expression> exprs = new ArrayList<>(expr.getNumOperands());
			for (int i = 0; i < expr.getNumOperands(); i++) exprs.add(expr.getOperand(i));
			((TileList) result).setFormulas(exprs);
		}
		return result;
	}

	/**
	 * Perform multi-objective model checking using value iteration (weighted-sum sweeps).
	 * Handles both Pareto curve generation (numNumerical >= 2) and achievability/numerical
	 * queries (numNumerical <= 1).
	 *
	 * @param removed Choices to leave out, per state (null entries for none), as found by
	 *                {@link #removeInfiniteRewardChoicesForMin}
	 */
	private Object checkMultiObjectiveValIter(NondetModel<Double> model, int initState,
	                                           MultiObjQueryInstance<Rewards<Double>, BitSet> instance, BitSet[] removed)
	        throws PrismException
	{
		MultiObjQuery moQuery = instance.moQuery;
		int numNumerical = moQuery.numberOfNumerical();
		WeightedObjectiveSolver solver;
		if (model instanceof MDP) {
			solver = buildExplicitWeightedSolver((MDP<Double>) model, initState, instance, removed);
		} else {
			throw new PrismNotSupportedException("Multi-objective model checking is not supported for " + model.getModelType() + "s with the explicit engine");
		}

		if (numNumerical >= 2) {
			// Pareto curve: seed with one extreme point per objective, then iterate
			List<Point> axisPoints = buildAxisInitialPoints(solver, 0, moQuery.numRewardObjectives());
			double tolerance = settings.getDouble(PrismSettings.PRISM_PARETO_EPSILON);
			int maxIters = settings.getInteger(PrismSettings.PRISM_MULTI_MAX_POINTS);
			return runParetoCurveIteration(solver, moQuery, axisPoints, tolerance, maxIters);
		} else {
			int maxIters = settings.getInteger(PrismSettings.PRISM_MULTI_MAX_POINTS);
			double result = runAchievabilityIteration(solver, moQuery, maxIters);
			if (numNumerical == 0) {
				// Achievability query: runAchievabilityIteration returns 1.0 (feasible) or 0.0 (infeasible)
				return result >= 0.5;
			}
			// Single-numerical query: convert solver-space back for originally-minimising objectives
			if (moQuery.numRewardObjectives() > 0 && moQuery.isRewardNegated(0)) {
				result = -result;
			}
			return result;
		}
	}

	/**
	 * Solve a multi-objective R[C] achievability or single-numerical query as a single
	 * occupancy-measure LP. Variables y(s,ch) represent the expected number of times
	 * action ch is taken at state s under the optimal policy.
	 *
	 * <p>Strategies may also stay forever in an end component where all objectives have zero
	 * reward: each state s in one gets an extra "stay" variable y_stay(s) (coefficient 0 in
	 * objective/constraints), which absorbs the flow reaching s. For each state s:
	 * sum_ch y(s,ch) + y_stay(s) = [s = initState] + sum_{s',ch'} y(s',ch') * P(s',ch',s).
	 *
	 * <p>Only choices that are still available are used: those not removed by
	 * {@link #removeInfiniteRewardChoicesForMin} and not inside a MEC that is positive under
	 * an originally-maximising objective (such MECs must be unreachable, as for value
	 * iteration). This means that, in any remaining end component, looping forever is
	 * never better than staying in a zero-reward one, so the LP is bounded.
	 *
	 * @param removed Choices to leave out, per state (null entries for none), as found by
	 *                {@link #removeInfiniteRewardChoicesForMin}
	 */
	@SuppressWarnings("unchecked")
	private Object checkMultiObjectiveLP(MDP<Double> mdp, int initState,
	                                      MultiObjQueryInstance<Rewards<Double>, BitSet> instance, BitSet[] removed)
	        throws PrismException
	{
		MultiObjQuery moQuery = instance.moQuery;
		List<Rewards<Double>> rewards = instance.rewards;
		int n = mdp.getNumStates();
		int dim = moQuery.numRewardObjectives();
		int numNumerical = moQuery.numberOfNumerical();

		for (int i = 0; i < dim; i++) {
			if (moQuery.getRewardStepBound(i) != -1) {
				throw new PrismNotSupportedException("Step-bounded R[C<=k] objectives are not yet supported for multi-objective LP model checking with the explicit engine");
			}
		}

		// Find index of the numerical objective (R_MAX after makeAllRewardUp); -1 for achievability
		int numObjIdx = -1;
		for (int i = 0; i < dim; i++) {
			if (moQuery.getRewardOperator(i) == Operator.R_MAX) { numObjIdx = i; break; }
		}

		// Available choices, and the end components where all objectives have zero reward
		BitSet[] positiveMecForState = findUnreachablePositiveMecsForMax(mdp, initState, rewards, moQuery, dim);
		BiPredicate<Integer, Integer> available = availableChoices(mdp, positiveMecForState, removed);
		BitSet[] zeroEcForState = zeroRewardEcForState(mdp, rewards, i -> true, available);

		// Assign LP variable indices: one per available choice, plus one extra "stay"
		// variable for each state in a zero-reward end component.
		// actionVar[s][ch] = LP variable index for (s,ch), or -1 if (s,ch) is not available.
		// extraVar[s] = LP variable index for the extra "stay" var of a zero-reward EC state, or -1.
		int[][] actionVar = new int[n][];
		int[] extraVar = new int[n]; Arrays.fill(extraVar, -1);
		int numVars = 0;
		for (int s = 0; s < n; s++) {
			int numChoices = mdp.getNumChoices(s);
			actionVar[s] = new int[numChoices];
			for (int ch = 0; ch < numChoices; ch++) {
				actionVar[s][ch] = available.test(s, ch) ? numVars++ : -1;
			}
			if (zeroEcForState[s] != null) {
				extraVar[s] = numVars++;
			}
		}

		LPSolver lp = new LpSolveSolver(numVars);
		mainLog.println("Starting LP for multi-objective model checking ("
				+ numVars + " vars, " + (numNumerical == 0 ? "achievability" : "numerical") + ")...");
		try {
			// Add LP variables in index order with their objective coefficients.
			// Extra variables (for zero-reward EC "stay" actions) have zero coefficient.
			double[] objCoeffs = new double[numVars];
			if (numObjIdx >= 0) {
				for (int s = 0; s < n; s++) {
					for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
						int vi = actionVar[s][ch];
						if (vi >= 0) {
							objCoeffs[vi] = rewards.get(numObjIdx).getStateReward(s)
							              + rewards.get(numObjIdx).getTransitionReward(s, ch);
						}
					}
				}
			}
			// The "stay" variables are probabilities (of staying forever from s, together summing to 1),
			// so are bounded by 1. The bound is redundant, but without it lpsolve sometimes wrongly
			// reports the LP as unbounded (seen for a grid model with a few thousand variables).
			double[] upper = new double[numVars];
			Arrays.fill(upper, Double.POSITIVE_INFINITY);
			for (int s = 0; s < n; s++) {
				if (extraVar[s] >= 0) upper[extraVar[s]] = 1.0;
			}
			for (int v = 0; v < numVars; v++) {
				lp.addVar(0.0, upper[v], objCoeffs[v]);
			}

			// Build flow conservation constraints using a sparse accumulator per state.
			// flowRow[s] maps LP variable index → net coefficient for state s's constraint.
			// Memory is O(transitions), not O(states × vars) as a dense matrix would be.
			//
			// Outflow from s: +1 per LP variable at s (put, since each vi is distinct here).
			// Inflow to t from (s,ch): merge -p for vi = actionVar[s][ch], using Double::sum
			// to correctly accumulate when the same vi contributes multiple times (e.g.
			// a state s with a self-loop uses merge for both outflow and inflow).
			@SuppressWarnings("unchecked")
			HashMap<Integer, Double>[] flowRow = new HashMap[n];
			for (int s = 0; s < n; s++) {
				flowRow[s] = new HashMap<>();
				for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
					int vi = actionVar[s][ch];
					if (vi >= 0) flowRow[s].put(vi, 1.0); // outflow; vi distinct per state
				}
				if (extraVar[s] >= 0) flowRow[s].put(extraVar[s], 1.0);
			}
			for (int s = 0; s < n; s++) {
				for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
					int vi = actionVar[s][ch];
					if (vi < 0) continue; // not available, no LP variable
					Iterator<Map.Entry<Integer, Double>> it = mdp.getTransitionsIterator(s, ch);
					while (it.hasNext()) {
						Map.Entry<Integer, Double> e = it.next();
						flowRow[e.getKey()].merge(vi, -e.getValue(), Double::sum);
					}
				}
			}

			// Submit flow conservation equality constraints
			double[] cBuf = new double[numVars]; int[] vBuf = new int[numVars];
			for (int s = 0; s < n; s++) {
				int count = 0;
				for (Map.Entry<Integer, Double> e : flowRow[s].entrySet()) {
					if (e.getValue() != 0.0) { vBuf[count] = e.getKey(); cBuf[count++] = e.getValue(); }
				}
				if (count == 0 && s != initState) continue; // no flow in or out
				lp.addConstraint(count, cBuf, vBuf, '=', (s == initState) ? 1.0 : 0.0);
			}

			// Submit reward lower-bound constraints for each bounded (R_GE) objective.
			// Only regular action variables (not extra "stay" variables) contribute reward.
			for (int i = 0; i < dim; i++) {
				if (moQuery.getRewardOperator(i) == Operator.R_MAX) continue; // numerical, not a constraint
				double bound = moQuery.getRewardBound(i);
				int count = 0;
				for (int s = 0; s < n; s++) {
					for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
						int vi = actionVar[s][ch];
						if (vi < 0) continue;
						double r = rewards.get(i).getStateReward(s) + rewards.get(i).getTransitionReward(s, ch);
						if (r != 0.0) { cBuf[count] = r; vBuf[count] = vi; count++; }
					}
				}
				lp.addConstraint(count, cBuf, vBuf, '>', bound);
			}

			// Solve (always maximise: objective=0 for achievability, numerical reward for numerical)
			double[] soln;
			try {
				soln = lp.solve(true);
			} catch (PrismException e) {
				String msg = e.getMessage();
				if (numNumerical == 0 && msg != null && msg.toLowerCase().contains("infeasible")) {
					mainLog.println("LP infeasible; result is false.");
					return false;
				}
				throw e;
			}

			// Extract and store a strategy from the LP solution if requested.
			// For each state s with LP variables, the randomised choice probability for
			// choice ch is y(s,ch) / total(s), where total(s) is the total flow through s
			// (occupancy measure normalised). For zero-reward EC states, the extra "stay"
			// variable z(s) also contributes to the total: it is the flow that stays in the
			// EC forever from s. Staying forever with a probability below 1 needs memory:
			// with probability z(s) / total(s), the strategy takes a "commit" choice (one that
			// has zero reward and stays in the EC), after which it stays in the EC forever
			// (see StayCommitMemory). Without such flow, the strategy is memoryless.
			// Probabilities below a small fraction of the total flow (LP solver noise)
			// are dropped and the rest renormalised.
			if (mc.getGenStrat()) {
				MRStrategy<Double> mrStrat = new MRStrategy<>(mdp);
				// Choices after committing (none: unreachable), and commit choices
				int[] stayChoices = new int[n];
				Arrays.fill(stayChoices, UndefinedReason.UNREACHABLE.getCode());
				Map<Integer, Integer> commitChoices = new HashMap<>();
				for (int s = 0; s < n; s++) {
					int numChoices = mdp.getNumChoices(s);
					// Stay choices (taken after committing), picked as MDPModelChecker.addZeroRewardStayChoices
					// does for single objectives: the first zero-reward choice (here, for all objectives,
					// and among those still available) staying in the EC
					if (zeroEcForState[s] != null) {
						for (int ch = 0; ch < numChoices; ch++) {
							if (isStayChoice(mdp, rewards, available, zeroEcForState, s, ch)) {
								stayChoices[s] = ch;
								break;
							}
						}
					}
					double total = 0.0;
					for (int ch = 0; ch < numChoices; ch++) {
						int vi = actionVar[s][ch];
						if (vi >= 0) total += soln[vi];
					}
					double stayFlow = extraVar[s] >= 0 ? soln[extraVar[s]] : 0.0;
					total += stayFlow;
					if (total <= 0.0) {
						// Zero expected visits: unreachable under the strategy
						mrStrat.setUndefinedReason(s, UndefinedReason.UNREACHABLE);
						continue;
					}
					double[] flow = new double[numChoices];
					for (int ch = 0; ch < numChoices; ch++) {
						int vi = actionVar[s][ch];
						flow[ch] = vi >= 0 ? soln[vi] : 0.0;
					}
					// Commit choice: preferably a stay choice not otherwise used here
					// (so that the strategy's memory can tell when it has been taken)
					if (stayFlow > LP_STRAT_THRESHOLD * total) {
						int commitChoice = -1;
						for (int ch = 0; ch < numChoices; ch++) {
							if (isStayChoice(mdp, rewards, available, zeroEcForState, s, ch)) {
								if (commitChoice == -1 || !(flow[ch] > LP_STRAT_THRESHOLD * total)) {
									commitChoice = ch;
								}
								if (!(flow[ch] > LP_STRAT_THRESHOLD * total)) {
									break;
								}
							}
						}
						if (commitChoice == -1) {
							throw new PrismException("Internal error: no choice to stay in end component in LP strategy extraction");
						}
						flow[commitChoice] += stayFlow;
						commitChoices.put(s, commitChoice);
					}
					double kept = 0.0;
					for (int ch = 0; ch < numChoices; ch++) {
						if (flow[ch] > LP_STRAT_THRESHOLD * total) {
							kept += flow[ch];
						}
					}
					for (int ch = 0; ch < numChoices; ch++) {
						if (flow[ch] > LP_STRAT_THRESHOLD * total) {
							mrStrat.setChoiceProbability(s, ch, flow[ch] / kept);
						}
					}
				}
				StayCommitMemory memory = commitChoices.isEmpty() ? null : new StayCommitMemory(mdp, commitChoices);
				if (memory == null) {
					mc.result.setStrategy(mrStrat);
				} else if (memory.isAmbiguous(mdp, mrStrat, stayChoices)) {
					throw new PrismNotSupportedException("Currently, explicit engine cannot generate a strategy for this multi-objective query "
							+ "(it needs to stay in an end component with some probability, but the choices to do so are also used to leave it)");
				} else {
					mc.result.setStrategy(new FMStrategySwitching<>(mdp, memory, Arrays.asList(mrStrat, new MDStrategyArray<>(mdp, stayChoices))));
				}
			}

			if (numNumerical == 0) {
				mainLog.println("LP feasible; result is true.");
				return true;
			}

			// Compute objective value from LP solution
			double objVal = 0.0;
			for (int s = 0; s < n; s++) {
				for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
					int vi = actionVar[s][ch];
					if (vi < 0) continue;
					double r = rewards.get(numObjIdx).getStateReward(s)
					         + rewards.get(numObjIdx).getTransitionReward(s, ch);
					if (r != 0.0) objVal += r * soln[vi];
				}
			}
			// Undo negation if the objective was originally a minimisation
			if (moQuery.isRewardNegated(numObjIdx)) objVal = -objVal;
			mainLog.println("LP solved; result is " + objVal + ".");
			return objVal;

		} finally {
			lp.dispose();
		}
	}

	/**
	 * Build a negated copy of a reward structure (all values multiplied by -1).
	 * Used to convert minimising objectives to maximising before running the solver.
	 */
	private Rewards<Double> negateRewards(NondetModel<Double> mdp, Rewards<Double> rew)
	{
		int numStates = mdp.getNumStates();
		RewardsSimple<Double> neg = new RewardsSimple<>(numStates);
		for (int s = 0; s < numStates; s++) {
			double sr = rew.getStateReward(s);
			if (sr != 0) neg.setStateReward(s, -sr);
			for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
				double tr = rew.getTransitionReward(s, ch);
				if (tr != 0) neg.setTransitionReward(s, ch, -tr);
			}
		}
		return neg;
	}

	/**
	 * Classify a model's maximal end components (MECs) by whether any objective that was
	 * <em>originally</em> maximising (R_MAX/R_GE, before {@link MultiObjQuery#makeAllRewardUp()}
	 * canonicalised every objective to maximising form) has positive reward (state or
	 * MEC-internal transition reward) reachable while staying inside.
	 *
	 * <p>Objectives that were originally minimising ({@code moQuery.isRewardNegated(i)}) are
	 * excluded entirely, not sign-flipped: looping forever in a MEC where their true reward is
	 * positive is never better, and whether they can be kept finite at all is dealt with
	 * separately, by {@link #removeInfiniteRewardChoicesForMin}. This mirrors the symbolic
	 * engine's {@code hasMaxReward}/{@code removeNonZeroMecsForMax}, which is scoped the same
	 * way, via the pre-canonicalisation reward operator.
	 *
	 * <p>As in the symbolic engine, such MECs must not be reachable from the initial state
	 * (see {@link #findUnreachablePositiveMecsForMax}), and their MEC-internal actions are then
	 * removed from those available to value iteration and the LP. This has to be done by
	 * removing the actions outright, not by penalising them in the weighted-sum reward: for
	 * memoryless policies, a single (state, choice) pair cannot distinguish "used once,
	 * necessarily, while passing through" from "used to loop forever", so a reward penalty on
	 * that pair would suppress legitimate one-off transits through the MEC along with genuine
	 * infinite loops.
	 *
	 * @return For each state in a MEC positive under some originally-maximising objective, that
	 *         MEC's BitSet; {@code null} otherwise.
	 */
	private BitSet[] classifyPositiveMecsForPruning(NondetModel<Double> model, List<Rewards<Double>> rewards, MultiObjQuery moQuery, int dim) throws PrismException
	{
		int n = model.getNumStates();
		BitSet[] positiveMecForState = new BitSet[n];
		ECComputer ecs = ECComputer.createECComputer(this, model);
		ecs.computeMECStatesStreaming(ec -> {
			boolean isPositive = false;
			outer:
			for (int state : new IterableStateSet(ec, n)) {
				for (int i = 0; i < dim; i++) {
					if (moQuery.isRewardNegated(i)) continue;
					if (rewards.get(i).getStateReward(state) > 0) { isPositive = true; break outer; }
				}
				for (int ch = 0, nc = model.getNumChoices(state); ch < nc; ch++) {
					if (!model.allSuccessorsInSet(state, ch, ec)) continue; // not a MEC action
					for (int i = 0; i < dim; i++) {
						if (moQuery.isRewardNegated(i)) continue;
						if (rewards.get(i).getTransitionReward(state, ch) > 0) { isPositive = true; break outer; }
					}
				}
			}
			if (isPositive) {
				BitSet ecCopy = (BitSet) ec.clone();
				for (int state : new IterableStateSet(ec, n)) {
					positiveMecForState[state] = ecCopy;
				}
			}
		});
		return positiveMecForState;
	}

	/**
	 * Find the MECs that are positive under some originally-maximising objective (see
	 * {@link #classifyPositiveMecsForPruning}), checking that none can be reached from
	 * the initial state, since this is not supported (as for the symbolic engine).
	 *
	 * @return For each state in such a MEC, that MEC's BitSet; {@code null} otherwise.
	 */
	private BitSet[] findUnreachablePositiveMecsForMax(NondetModel<Double> model, int initState, List<Rewards<Double>> rewards,
	                                                   MultiObjQuery moQuery, int dim) throws PrismException
	{
		int n = model.getNumStates();
		BitSet[] positiveMecForState = classifyPositiveMecsForPruning(model, rewards, moQuery, dim);
		BitSet positiveMecStates = new BitSet();
		for (int s = 0; s < n; s++) {
			if (positiveMecForState[s] != null) positiveMecStates.set(s);
		}
		BitSet reachable = getMDPModelChecker().prob0(model, null, positiveMecStates, false, null);
		reachable.flip(0, n);
		if (reachable.get(initState)) {
			throw new PrismNotSupportedException("Cannot use multi-objective model checking with maximising objectives and non-zero reward end components");
		}
		return positiveMecForState;
	}

	/**
	 * Is there a minimising reward objective that is not step-bounded, i.e., could be infinite?
	 */
	private static boolean hasUnboundedMinReward(MultiObjQuery moQuery)
	{
		for (int i = 0; i < moQuery.numRewardObjectives(); i++) {
			if (moQuery.isUnboundedMinReward(i)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Remove all choices that can lead to a state from which some (unbounded) minimising reward
	 * objective is infinite under every strategy: the reward is finite from a state only if some
	 * strategy almost surely reaches an end component in which it can stay forever with zero
	 * reward, as for single-objective minimum total rewards. This is repeated until nothing
	 * changes, since removing choices for one objective can make more states infinite for
	 * another. Afterwards, from every state that still has choices, all such objectives have
	 * finite values; the states that do not are left with no choices.
	 * (As for the symbolic engine: see symbolic.comp.MultiObjModelChecker.)
	 *
	 * @param rewards Reward structures, one per objective (already negated for minimising ones)
	 * @param removed Choices removed so far, per state ({@code null} entries for none); updated
	 * @param constraintsOnly Only consider upper-bounded (originally R_LE) objectives, not a
	 *                        minimised (originally R_MIN) one
	 * @return True if the initial state has no strategy under which all such objectives are
	 *         finite (in which case all its choices have been removed)
	 */
	private boolean removeInfiniteRewardChoicesForMin(NondetModel<Double> model, int initState, List<Rewards<Double>> rewards,
	                                                  MultiObjQuery moQuery, BitSet[] removed, boolean constraintsOnly) throws PrismException
	{
		int n = model.getNumStates();
		BiPredicate<Integer, Integer> available = (s, ch) -> removed[s] == null || !removed[s].get(ch);
		boolean startInfinite = false;
		boolean changed = true;
		while (changed) {
			changed = false;
			for (int i = 0; i < rewards.size(); i++) {
				// (after makeAllRewardUp(), an originally R_LE objective is R_GE, and R_MIN is R_MAX)
				if (!moQuery.isUnboundedMinReward(i) || (constraintsOnly && moQuery.getRewardOperator(i) != Operator.R_GE)) {
					continue;
				}
				final int obj = i;
				BitSet[] zeroEcForState = zeroRewardEcForState(model, rewards, j -> j == obj, available);
				BitSet zeroEcStates = new BitSet();
				for (int s = 0; s < n; s++) {
					if (zeroEcForState[s] != null) zeroEcStates.set(s);
				}
				BitSet inf = getMDPModelChecker().prob1(restrictedGraph(model, available), null, zeroEcStates, false, null);
				inf.flip(0, n);
				if (inf.get(initState)) {
					startInfinite = true;
				}
				for (int s = 0; s < n; s++) {
					for (int ch = 0, nc = model.getNumChoices(s); ch < nc; ch++) {
						if (available.test(s, ch) && model.someSuccessorsInSet(s, ch, inf)) {
							if (removed[s] == null) removed[s] = new BitSet();
							removed[s].set(ch);
							changed = true;
						}
					}
				}
			}
		}
		return startInfinite;
	}

	/**
	 * Result of a multi-objective query when, from the initial state, no strategy gives finite
	 * values for all minimising reward objectives (as for the symbolic engine).
	 *
	 * @param constraintsInfinite True if this is already the case for the upper-bounded (R_LE) ones alone
	 */
	private Object resultForInfiniteMinRewards(MultiObjQuery moQuery, boolean constraintsInfinite) throws PrismException
	{
		int numNumerical = moQuery.numberOfNumerical();
		if (numNumerical > 1) {
			throw new PrismException("Cannot generate Pareto curve: no strategy gives finite values for all minimising reward objectives");
		}
		// Achievability: some upper-bounded reward cannot be met
		if (numNumerical == 0) {
			return false;
		}
		// Numerical: undefined (as for other unsatisfiable constraints) if the upper-bounded
		// rewards cannot be met; otherwise, the minimised reward (objective 0, R_MAX after
		// makeAllRewardUp()) is what is infinite
		boolean minimised = moQuery.getRewardOperator(0) == Operator.R_MAX && moQuery.isRewardNegated(0);
		return !constraintsInfinite && minimised ? Double.POSITIVE_INFINITY : Double.NaN;
	}

	/**
	 * The choices that may be used: those not inside a MEC that is positive under a maximising
	 * objective (staying in it would give an infinite reward; {@code positiveMecForState} gives the MEC
	 * of each state in one, or null), and not removed by {@link #removeInfiniteRewardChoicesForMin}.
	 */
	private static BiPredicate<Integer, Integer> availableChoices(NondetModel<Double> model, BitSet[] positiveMecForState, BitSet[] removed)
	{
		return (s, ch) -> !(positiveMecForState[s] != null && model.allSuccessorsInSet(s, ch, positiveMecForState[s]))
				&& (removed[s] == null || !removed[s].get(ch));
	}

	/**
	 * For each state in an end component, of {@code model} restricted to the choices that are
	 * {@code available} and have zero reward for all objectives in {@code objectives}, that
	 * (maximal) end component; {@code null} for other states.
	 */
	private BitSet[] zeroRewardEcForState(NondetModel<Double> model, List<Rewards<Double>> rewards, IntPredicate objectives,
	                                      BiPredicate<Integer, Integer> available) throws PrismException
	{
		int n = model.getNumStates();
		BiPredicate<Integer, Integer> zeroChoice = (s, ch) -> available.test(s, ch) && hasZeroRewards(rewards, objectives, s, ch);
		BitSet[] ecForState = new BitSet[n];
		ECComputer ecs = ECComputer.createECComputer(this, restrictedGraph(model, zeroChoice));
		ecs.computeMECStatesStreaming(ec -> {
			BitSet ecCopy = (BitSet) ec.clone();
			for (int state : new IterableStateSet(ec, n)) {
				ecForState[state] = ecCopy;
			}
		});
		return ecForState;
	}

	/**
	 * Is choice {@code ch} of state {@code s} (in a zero-reward end component) one that stays
	 * in that end component: available, with zero reward for all objectives, and all successors in it?
	 */
	private static boolean isStayChoice(MDP<Double> mdp, List<Rewards<Double>> rewards, BiPredicate<Integer, Integer> available, BitSet[] zeroEcForState, int s, int ch)
	{
		return available.test(s, ch) && mdp.allSuccessorsInSet(s, ch, zeroEcForState[s]) && hasZeroRewards(rewards, s, ch);
	}

	/**
	 * Do all objectives have zero reward (state and transition) for choice {@code ch} of state {@code s}?
	 */
	private static boolean hasZeroRewards(List<Rewards<Double>> rewards, int s, int ch)
	{
		return hasZeroRewards(rewards, i -> true, s, ch);
	}

	/**
	 * Do all objectives in {@code objectives} have zero reward (state and transition)
	 * for choice {@code ch} of state {@code s}?
	 */
	private static boolean hasZeroRewards(List<Rewards<Double>> rewards, IntPredicate objectives, int s, int ch)
	{
		for (int i = 0; i < rewards.size(); i++) {
			if (objectives.test(i) && (rewards.get(i).getStateReward(s) != 0 || rewards.get(i).getTransitionReward(s, ch) != 0)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * A graph-only copy of {@code model}: the same states, but only the choices satisfying
	 * {@code allowed}, each giving its successors equal probability. Only the support of each
	 * choice is kept, so this is only for graph-based computations (end components, probability
	 * 0/1 precomputation); its choice indices do not match those of {@code model}.
	 */
	private static MDPSimple<Double> restrictedGraph(NondetModel<Double> model, BiPredicate<Integer, Integer> allowed)
	{
		int n = model.getNumStates();
		MDPSimple<Double> graph = new MDPSimple<>(n);
		List<Integer> succs = new ArrayList<>();
		for (int s = 0; s < n; s++) {
			for (int ch = 0, nc = model.getNumChoices(s); ch < nc; ch++) {
				if (!allowed.test(s, ch)) continue;
				succs.clear();
				model.getSuccessorsIterator(s, ch).forEachRemaining(succs::add);
				Distribution<Double> distr = Distribution.ofDouble();
				for (int t : succs) {
					distr.add(t, 1.0 / succs.size());
				}
				graph.addChoice(s, distr);
			}
		}
		return graph;
	}

	/**
	 * The (explicit) MDP model checker to use for graph-based precomputation.
	 */
	private MDPModelChecker getMDPModelChecker()
	{
		return (MDPModelChecker) mc;
	}

	/**
	 * Computes the value of a single choice for {@link #runWeightedMultiObjectiveVI}, given the
	 * current per-objective value estimates and the weight vector: fills {@code pd2} (pre-sized
	 * to the number of objectives, zeroed by the caller) with each objective's own value for
	 * this choice, and returns the combined value used to select the best action.
	 *
	 * <p>The returned combined value must be exactly the weighted sum of {@code pd2}. The VI
	 * loop selects an action by the combined value but propagates {@code pd2}, so anything else
	 * makes the greedy selection optimise a different quantity from the one being iterated, and
	 * the iteration then has no fixed point.
	 *
	 * <p>Does not include state reward — {@link #runWeightedMultiObjectiveVI} adds that
	 * uniformly, since it doesn't depend on how a transition's uncertainty resolves.
	 */
	@FunctionalInterface
	private interface ChoiceValueComputer
	{
		double compute(int s, int ch, double[][] psoln, double[] weights, double[] pd2);
	}

	/**
	 * Build a {@link WeightedObjectiveSolver} for the explicit engine.
	 *
	 * <p>Mirrors the symbolic engine's approach (see {@code symbolic.comp.MultiObjModelChecker
	 * #removeNonZeroMecsForMax} and {@code PS_NondetMultiObj[GS].cc}): a single precomputation
	 * pass, done once for the whole query (not per weight vector), permanently prunes MEC-internal
	 * actions that carry positive reward under any objective; then each weight vector is solved by
	 * {@link #runWeightedMultiObjectiveVI} — one VI/GS pass that picks the weighted-value-maximising
	 * action per state and accumulates every individual objective's value along that same action, in
	 * lock-step, rather than solving the weighted sum and separately re-evaluating objectives on a
	 * post-hoc extracted policy.
	 *
	 * <p>Callers must have already negated minimising reward structures and canonicalised
	 * {@code instance.moQuery} to R_MAX/R_GE via {@link MultiObjQuery#makeAllRewardUp()}.
	 */
	private WeightedObjectiveSolver buildExplicitWeightedSolver(MDP<Double> mdp, int initState,
	                                                             MultiObjQueryInstance<Rewards<Double>, BitSet> instance, BitSet[] removed)
	        throws PrismException
	{
		int dim = instance.moQuery.numRewardObjectives();
		List<Rewards<Double>> rewards = instance.rewards;

		// Step-bounded R[C<=k] requires a different VI loop — deferred
		for (int i = 0; i < dim; i++) {
			if (instance.moQuery.getRewardStepBound(i) != -1) {
				throw new PrismNotSupportedException("Step-bounded R[C<=k] objectives are not yet supported for multi-objective model checking with the explicit engine");
			}
		}

		// Upfront precomputation, once per query: find MECs with positive reward under any
		// objective that was *originally* maximising (R_MAX/R_GE before makeAllRewardUp()
		// canonicalised everything to maximising form); see classifyPositiveMecsForPruning.
		//
		// If a MEC positive under an originally-maximising objective is reachable from the
		// initial state, no weight vector can give a finite answer for that objective, so fail
		// fast (matching the symbolic engine's restriction). Otherwise permanently prune those
		// MEC-internal actions, so that no later weighted-sum solve — even one where that
		// objective's weight happens to be near zero — can be tricked into treating looping in
		// the MEC as free.
		BitSet[] positiveMecForState = findUnreachablePositiveMecsForMax(mdp, initState, rewards, instance.moQuery, dim);
		// (as a predicate over the model's own choice indices, which the rewards use too)
		BiPredicate<Integer, Integer> choiceAvailable = availableChoices(mdp, positiveMecForState, removed);

		boolean useGS = settings.getChoice(PrismSettings.PRISM_MDP_MULTI_SOLN_METHOD) == Prism.MDP_MULTI_GAUSSSEIDEL;

		// Fixed transition probabilities: no uncertainty to resolve, so the combined value is
		// just the weighted sum of the (single) per-objective values.
		ChoiceValueComputer choiceValue = (s, ch, psoln, w, pd2) -> {
			Iterator<Map.Entry<Integer, Double>> it = mdp.getTransitionsIterator(s, ch);
			while (it.hasNext()) {
				Map.Entry<Integer, Double> e = it.next();
				int t = e.getKey();
				double p = e.getValue();
				for (int i = 0; i < dim; i++) {
					pd2[i] += p * psoln[i][t];
				}
			}
			double d2 = 0.0;
			for (int i = 0; i < dim; i++) {
				pd2[i] += rewards.get(i).getTransitionReward(s, ch);
				d2 += w[i] * pd2[i];
			}
			return d2;
		};

		return weights -> runWeightedMultiObjectiveVI(mdp, rewards, weights, initState, useGS, choiceAvailable, choiceValue);
	}

	/**
	 * Solve a single weighted-sum query, computing the combined (weighted) value and every
	 * individual objective's value simultaneously in one VI/GS pass — mirroring the symbolic
	 * engine's {@code PS_NondetMultiObj[GS].cc} kernels. At each state and iteration, the action
	 * maximising the combined value ({@link ChoiceValueComputer}) is chosen; ties are broken in
	 * favour of whichever action is better for some individual objective (first-improving in
	 * objective index order). Because the same action is used both to determine the combined
	 * optimum and to accumulate each individual objective's value, there is no separate "extract
	 * a policy, then re-evaluate objectives on it" step — and so no risk of the extraction step
	 * picking a policy that is arbitrarily (or divergently) bad for an objective the combined
	 * value doesn't see.
	 *
	 * <p>The model-specific part of how a choice's value is computed (e.g., using fixed
	 * transition probabilities for an MDP) is supplied via {@code choiceValue}.
	 *
	 * <p>The caller prunes choices (MEC-internal actions of positive-reward MECs for maximising
	 * objectives, and choices leading to infinite minimising rewards) via {@code choiceAvailable},
	 * a predicate over the model's own choice indices, so every value computed here is finite.
	 *
	 * @param model           The model to solve on
	 * @param rewards         One reward structure per objective, already canonicalised to maximising
	 * @param weights         Weight vector, one entry per objective
	 * @param initState       The initial state, whose values are returned
	 * @param useGS           Whether to use Gauss-Seidel (in-place) rather than value iteration (double-buffered)
	 * @param choiceAvailable Optional predicate for choices to skip (pruning); {@code null} means all available
	 * @param choiceValue     Computes a choice's combined value and fills its per-objective values
	 */
	private double[] runWeightedMultiObjectiveVI(NondetModel<Double> model, List<Rewards<Double>> rewards,
	                                              double[] weights, int initState, boolean useGS,
	                                              BiPredicate<Integer, Integer> choiceAvailable,
	                                              ChoiceValueComputer choiceValue)
	        throws PrismException
	{
		int n = model.getNumStates();
		int dim = rewards.size();

		double[] soln = new double[n];
		double[] soln2 = useGS ? soln : new double[n];
		double[][] psoln = new double[dim][n];
		double[][] psoln2 = new double[dim][];
		for (int i = 0; i < dim; i++) {
			psoln2[i] = useGS ? psoln[i] : new double[n];
		}

		double[] pd1 = new double[dim];
		double[] pd2 = new double[dim];
		double[] oldIndiv = new double[dim];
		double[] maxDiffIndiv = new double[dim];

		// Once the combined value has converged (weightedDone), the greedy per-iteration
		// tie-break is frozen into a fixed policy (strat[s] = the winning choice index at each
		// state, or NO_CHOICES if none were available) rather than kept re-deciding every
		// iteration. Two choices that are *exactly* tied on the combined value, but each better
		// than the other on a different individual objective, can otherwise make the tie-break's
		// pick permanently oscillate: feeding back choice A's values makes B look better next
		// sweep, and vice versa, forming a stable 2-cycle that never converges (found via random
		// stress-testing — the combined value settles in a handful of iterations while the
		// individual values cycle forever). Freezing is safe here — unlike the old decompose-then-
		// extract-then-separately-evaluate design this kernel replaced — because the frozen policy
		// was chosen *with* individual-objective-aware tie-breaking throughout the search, not via
		// a blind scalar-only solve; freezing only removes the (by-definition-tied, hence
		// value-neutral) re-litigation of ties once the combined optimum is already known.
		final int NO_CHOICES = -2;
		int[] strat = new int[n];
		Arrays.fill(strat, -1);
		boolean locked = false;

		boolean absolute = mc.termCrit == ProbModelChecker.TermCrit.ABSOLUTE;
		int iters = 0;
		boolean weightedDone = false;
		boolean done = false;
		while (!done && iters < mc.maxIters) {
			iters++;
			double maxDiffCombined = 0.0;
			Arrays.fill(maxDiffIndiv, 0.0);

			for (int s = 0; s < n; s++) {
				double oldCombined = soln[s];
				for (int i = 0; i < dim; i++) oldIndiv[i] = psoln[i][s];

				double d1 = Double.NEGATIVE_INFINITY;
				Arrays.fill(pd1, 0.0);
				boolean first = true;
				int bestCh = NO_CHOICES;
				int numChoices = locked ? (strat[s] == NO_CHOICES ? 0 : 1) : model.getNumChoices(s);
				for (int chIdx = 0; chIdx < numChoices; chIdx++) {
					int ch = locked ? strat[s] : chIdx;
					if (!locked && choiceAvailable != null && !choiceAvailable.test(s, ch)) continue;
					Arrays.fill(pd2, 0.0);
					double d2 = choiceValue.compute(s, ch, psoln, weights, pd2);
					// Treat d2/d1 as tied within a small relative tolerance, not exact equality:
					// two choices that are mathematically tied on the combined value can still
					// compute to slightly different floating-point results (different summation
					// order, accumulated rounding over many iterations, ...), especially once a
					// choice's own value is itself still converging. An exact-equality tie-break
					// would then let one choice "win" outright on a floating-point artifact,
					// permanently locking out the individual-objective comparison that's supposed
					// to arbitrate between genuinely-tied choices.
					// The tolerance must be far below the convergence threshold, though: picking a
					// choice that is worse by up to the tolerance changes the state's value by about
					// that much, and with a self-loop that can make the two choices alternate
					// forever, moving the value by more than the threshold each time.
					double tol = TIE_TOLERANCE_FACTOR * mc.termCritParam * (absolute ? 1.0 : Math.max(Math.abs(d1), Math.abs(d2)));
					boolean pickThis;
					if (first || d2 > d1 + tol) {
						pickThis = true;
					} else if (d2 < d1 - tol) {
						pickThis = false;
					} else {
						pickThis = false;
						for (int i = 0; i < dim; i++) {
							if (pd2[i] > pd1[i]) { pickThis = true; break; }
						}
					}
					if (pickThis) {
						d1 = d2;
						System.arraycopy(pd2, 0, pd1, 0, dim);
						bestCh = ch;
					}
					first = false;
				}
				if (first) {
					// No choices (e.g. all pruned as MEC-internal): treat as a zero-reward sink.
					d1 = 0.0;
					Arrays.fill(pd1, 0.0);
				}
				// State reward is earned once, regardless of choice
				for (int i = 0; i < dim; i++) {
					double sr = rewards.get(i).getStateReward(s);
					pd1[i] += sr;
					d1 += weights[i] * sr;
				}
				soln2[s] = d1;
				for (int i = 0; i < dim; i++) psoln2[i][s] = pd1[i];

				double diffC = absolute ? Math.abs(d1 - oldCombined) : Math.abs(d1 - oldCombined) / Math.abs(d1);
				if (!Double.isNaN(diffC)) maxDiffCombined = Math.max(maxDiffCombined, diffC);
				for (int i = 0; i < dim; i++) {
					double diffI = absolute ? Math.abs(pd1[i] - oldIndiv[i]) : Math.abs(pd1[i] - oldIndiv[i]) / Math.abs(pd1[i]);
					if (!Double.isNaN(diffI)) maxDiffIndiv[i] = Math.max(maxDiffIndiv[i], diffI);
				}

				if (weightedDone && !locked) {
					strat[s] = bestCh;
				}
			}

			// Two-phase convergence, mirroring the symbolic kernel: only start requiring the
			// individual objective values to stabilise once the combined (weighted) value already
			// has, since the greedy policy itself is still liable to change until then. Once that
			// phase begins, the policy computed in the sweep that just ran (populated into strat[]
			// above) is frozen for all subsequent sweeps — see the comment on strat[] above.
			if (!weightedDone) {
				weightedDone = maxDiffCombined <= mc.termCritParam;
			} else {
				locked = true;
				double maxDiffAll = 0.0;
				for (int i = 0; i < dim; i++) maxDiffAll = Math.max(maxDiffAll, maxDiffIndiv[i]);
				done = maxDiffAll <= mc.termCritParam;
			}

			if (!useGS) {
				double[] tmp = soln; soln = soln2; soln2 = tmp;
				for (int i = 0; i < dim; i++) {
					double[] t = psoln[i]; psoln[i] = psoln2[i]; psoln2[i] = t;
				}
			}
		}

		if (!done) {
			throw new PrismException("Iterative method did not converge within " + mc.maxIters + " iterations.\n"
					+ "Consider using a different numerical method or increasing the maximum number of iterations.");
		}

		double[] result = new double[dim];
		for (int i = 0; i < dim; i++) result[i] = psoln[i][initState];
		return result;
	}

	/**
	 * Memory for a strategy that commits to staying in an end component forever:
	 * the memory is 0 until a "commit" choice is taken, then 1 ("stay") forever.
	 * Memory updates are based only on the action taken and the successor state:
	 * the memory changes to 1 if they match those of a commit choice.
	 * So, no other choice taken before committing should match them (see {@link #isAmbiguous}).
	 * This is needed, e.g., for multi-objective total rewards, where an optimal strategy
	 * may need to stay forever in a zero-reward end component with some probability
	 * (strictly between 0 and 1).
	 */
	private static class StayCommitMemory implements StrategyMemory
	{
		// Commit choices, as (state, choice) pairs
		private Map<Integer, Integer> commitChoices;
		// For each action, the successor states of commit choices with that action
		private Map<Object, BitSet> commitTargets = new HashMap<>();

		public StayCommitMemory(MDP<Double> mdp, Map<Integer, Integer> commitChoices)
		{
			this.commitChoices = commitChoices;
			for (Map.Entry<Integer, Integer> e : commitChoices.entrySet()) {
				int s = e.getKey(), ch = e.getValue();
				BitSet targets = commitTargets.computeIfAbsent(mdp.getAction(s, ch), a -> new BitSet());
				mdp.getSuccessors(s, ch).forEachRemaining((int t) -> targets.set(t));
			}
		}

		/**
		 * Could a choice taken before committing (by strategy {@code before}), other than a commit choice,
		 * be mistaken for a commit choice (i.e., have the same action as one, and a successor of one
		 * with that action), in a way that matters? It does not matter if the successor is one from which
		 * the strategy behaves the same before and after committing (e.g., an absorbing state).
		 * {@code stayChoices} gives the choices after committing (negative if none).
		 */
		public boolean isAmbiguous(MDP<Double> mdp, MRStrategy<Double> before, int[] stayChoices)
		{
			int n = mdp.getNumStates();
			// States from which the strategy is the same before and after committing:
			// before committing, it picks the stay choice with probability 1, and its
			// successors are such states too (computed as a greatest fixpoint)
			BitSet same = new BitSet(n);
			for (int s = 0; s < n; s++) {
				int ch = stayChoices[s];
				if (ch >= 0 && before.getChoiceProbability(s, ch) == 1.0) {
					same.set(s);
				}
			}
			boolean changed = true;
			while (changed) {
				changed = false;
				for (int s = same.nextSetBit(0); s >= 0; s = same.nextSetBit(s + 1)) {
					if (!mdp.allSuccessorsInSet(s, stayChoices[s], same)) {
						same.clear(s);
						changed = true;
					}
				}
			}
			for (int s = 0; s < n; s++) {
				Integer commitChoice = commitChoices.get(s);
				int numChoices = mdp.getNumChoices(s);
				for (int ch = 0; ch < numChoices; ch++) {
					if ((commitChoice != null && commitChoice == ch) || !(before.getChoiceProbability(s, ch) > 0.0)) {
						continue;
					}
					BitSet targets = commitTargets.get(mdp.getAction(s, ch));
					if (targets != null) {
						BitSet targetsThatMatter = (BitSet) targets.clone();
						targetsThatMatter.andNot(same);
						if (mdp.someSuccessorsInSet(s, ch, targetsThatMatter)) {
							return true;
						}
					}
				}
			}
			return false;
		}

		@Override
		public int size()
		{
			return 2;
		}

		@Override
		public int initial(int sInit)
		{
			return 0;
		}

		@Override
		public int update(int m, Object action, int sNext)
		{
			if (m == 1) {
				return 1;
			}
			BitSet targets = commitTargets.get(action);
			return targets != null && targets.get(sNext) ? 1 : 0;
		}

		@Override
		public String toString(int m)
		{
			return m == 1 ? "stay" : "0";
		}
	}
}

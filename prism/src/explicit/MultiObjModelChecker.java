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
import java.util.Vector;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;

import acceptance.AcceptanceBuchi;
import acceptance.AcceptanceGenRabin;
import acceptance.AcceptanceOmega;
import acceptance.AcceptanceRabin;
import acceptance.AcceptanceType;
import automata.DA;
import common.IterableStateSet;
import explicit.rewards.Rewards;
import explicit.rewards.RewardsSimple;
import parser.ast.Expression;
import parser.ast.ExpressionFunc;
import parser.ast.ExpressionQuant;
import parser.ast.ExpressionReward;
import parser.ast.RelOp;
import prism.MultiObjModelCheckerUtils;
import prism.MultiObjQuery;
import prism.MultiObjQueryInstance;
import prism.OpRelOpBound;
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
import strat.FMStrategyProduct;
import strat.FMStrategySwitching;
import strat.MDStrategyArray;
import strat.MRStrategy;
import strat.StrategyExplicit;
import strat.StrategyInfo.UndefinedReason;
import strat.StrategyMemory;

/**
 * Multi-objective model checking for the explicit engine.
 *
 * <p>Currently supports {@link MDP}s, with R[C] (unbounded cumulative reward) objectives and
 * P objectives for LTL formulas; step-bounded R[C&lt;=k] and P[F&lt;=k] are not yet supported.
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
			// (the type checker also allows Boolean/Double operands that are not P or R operators)
			if (!(expr.getOperand(i) instanceof ExpressionQuant)) {
				throw new PrismException("Multi-objective properties can only contain P and R operators");
			}
			MultiObjModelCheckerUtils.extractOperatorAndStepBound((ExpressionQuant) expr.getOperand(i), moQuery, mc.getConstantValues(), i);
		}
		MultiObjModelCheckerUtils.validateQueryStructure(moQuery);

		// P objectives: checked on the product of the model with a DA for each
		int numProb = moQuery.numProbObjectives();
		List<LTLModelChecker.LTLProduct<MDP<Double>>> products = new ArrayList<>();
		AcceptanceOmega[] acceptance = new AcceptanceOmega[numProb];
		if (numProb > 0) {
			if (!(ndModel instanceof MDP)) {
				throw new PrismNotSupportedException("P objectives are not supported for multi-objective model checking of " + model.getModelType() + "s");
			}
			for (int j = 0; j < numProb; j++) {
				if (moQuery.getProbStepBound(j) != -1) {
					throw new PrismNotSupportedException("Step-bounded P objectives are not yet supported for multi-objective model checking with the explicit engine");
				}
			}
			ndModel = constructProductForProbObjectives((MDP<Double>) ndModel, statesOfInterest, moQuery, products, acceptance);
		} else if (mc.getExportProductTrans() || mc.getExportProductStates()) {
			mainLog.printWarning("No product to export, since the multi-objective query has no P objectives.");
		}

		// Retrieve one reward structure per reward objective (lifted to the product, if any)
		List<Rewards<Double>> rewardsList = new ArrayList<>(n);
		for (int i = 0; i < n; i++) {
			if (moQuery.isProbabilityObjective(i)) continue;
			ExpressionReward exprReward = (ExpressionReward) expr.getOperand(i);
			int r = exprReward.getRewardStructIndexByIndexObject(mc.getRewardGenerator(model), mc.getConstantValues());
			// (expected rewards, so that any transition successor rewards are included)
			Rewards<Double> rewards = (Rewards<Double>) mc.constructExpectedRewards(model, r);
			for (LTLModelChecker.LTLProduct<MDP<Double>> product : products) {
				rewards = rewards.liftFromModel(product);
			}
			rewardsList.add(rewards);
		}

		// Bundle into an instance (DA acceptance is kept separately, in acceptance[])
		DA<BitSet, AcceptanceRabin>[] dra = new DA[n];
		MultiObjQueryInstance<Rewards<Double>, BitSet> instance = new MultiObjQueryInstance<>(moQuery, dra, rewardsList);

		// Negate minimising rewards in-place, then canonicalise all to R_MAX / R_GE
		for (int i = 0; i < moQuery.numRewardObjectives(); i++) {
			if (moQuery.getRewardOperator(i) == Operator.R_LE || moQuery.getRewardOperator(i) == Operator.R_MIN) {
				instance.rewards.set(i, negateRewards(ndModel, instance.rewards.get(i)));
			}
		}
		moQuery.makeAllRewardUp();
		// (the DAs for P_MIN/P_LE objectives were built for the negated formula)
		moQuery.makeAllProbUp();

		int initState = products.isEmpty() ? statesOfInterest.nextSetBit(0) : ndModel.getFirstInitialState();
		int numNumerical = moQuery.numberOfNumerical();

		// Remove choices from which some minimising reward objective would be infinite:
		// first for the upper-bounded ones (R_LE) alone, which must be finite for the query
		// to be satisfiable, then also for a minimised one (R_MIN)
		// (skipped for step-bounded objectives, which are not supported below)
		BitSet[] removed = new BitSet[ndModel.getNumStates()];
		if (hasUnboundedMinReward(moQuery) && moQuery.numberOfStepBounded() == 0) {
			if (removeInfiniteRewardChoicesForMin(ndModel, initState, instance.rewards, moQuery, removed, true)) {
				return resultForInfiniteMinRewards(moQuery, true);
			}
			BitSet[] removedForConstraints = new BitSet[removed.length];
			for (int s = 0; s < removed.length; s++) {
				removedForConstraints[s] = removed[s] == null ? null : (BitSet) removed[s].clone();
			}
			if (removeInfiniteRewardChoicesForMin(ndModel, initState, instance.rewards, moQuery, removed, false)) {
				Object result = resultForInfiniteMinRewards(moQuery, false);
				// The minimised reward is infinite only if the query's other constraints can be met
				if (result instanceof Double && ((Double) result).isInfinite()
						&& !otherConstraintsFeasible(ndModel, initState, instance, removedForConstraints, acceptance)) {
					result = Double.NaN;
				}
				return result;
			}
		}

		// LP path: solve the entire query as a single occupancy-measure LP
		if (settings.getChoice(PrismSettings.PRISM_MDP_MULTI_SOLN_METHOD) == Prism.MDP_MULTI_LP) {
			if (numNumerical >= 2) {
				throw new PrismNotSupportedException("Pareto curve computation is not supported with linear programming for the explicit engine; use -valiter");
			}
			Object result = checkMultiObjectiveLP((MDP<Double>) ndModel, initState, instance, removed, acceptance);
			// A strategy for the product is one for the model, with the automata states as memory
			if (mc.getGenStrat() && mc.result.getStrategy() != null) {
				for (int k = products.size() - 1; k >= 0; k--) {
					mc.result.setStrategy(new FMStrategyProduct<>(products.get(k), (StrategyExplicit<Double>) mc.result.getStrategy()));
				}
			}
			return result;
		}

		// Value iteration path (no strategy generation)
		if (mc.getGenStrat()) {
			throw new PrismNotSupportedException("Currently, explicit engine supports strategy generation for multi-objective queries only with linear programming (-lp)");
		}
		Object result = checkMultiObjectiveValIter(ndModel, initState, instance, removed, acceptance);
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
	 * @param acceptance Acceptance condition of each P objective, over the states of {@code model}
	 */
	private Object checkMultiObjectiveValIter(NondetModel<Double> model, int initState,
	                                           MultiObjQueryInstance<Rewards<Double>, BitSet> instance, BitSet[] removed,
	                                           AcceptanceOmega[] acceptance)
	        throws PrismException
	{
		MultiObjQuery moQuery = instance.moQuery;
		int numNumerical = moQuery.numberOfNumerical();
		WeightedObjectiveSolver solver;
		if (model instanceof MDP) {
			solver = buildExplicitWeightedSolver((MDP<Double>) model, initState, instance, removed, acceptance);
		} else {
			throw new PrismNotSupportedException("Multi-objective model checking is not supported for " + model.getModelType() + "s with the explicit engine");
		}

		if (numNumerical >= 2) {
			// Pareto curve: seed with one extreme point per objective, then iterate
			List<Point> axisPoints = buildAxisInitialPoints(solver, moQuery.numProbObjectives(), moQuery.numRewardObjectives());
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
			// (the numerical objective comes first: P objective 0 if it is a P_MAX, else reward
			// objective 0; for P_MIN, the DA was built for the negated formula)
			if (moQuery.numProbObjectives() > 0 && moQuery.getProbOperator(0) == Operator.P_MAX) {
				if (moQuery.isProbNegated(0)) {
					result = 1.0 - result;
				}
			} else if (moQuery.numRewardObjectives() > 0 && moQuery.isRewardNegated(0)) {
				// (not -result, which would give -0.0 for 0.0)
				result = 0.0 - result;
			}
			return result;
		}
	}

	/**
	 * Solve a multi-objective achievability or single-numerical query as a single
	 * occupancy-measure LP. Variables y(s,ch) represent the expected number of times
	 * action ch is taken at state s under the optimal policy.
	 *
	 * <p>Strategies may also stay forever in an end component where all objectives have zero
	 * reward: each state s in one gets an extra "stay" variable y_stay(s) (coefficient 0 in
	 * objective/constraints), which absorbs the flow reaching s. For each state s:
	 * sum_ch y(s,ch) + y_stay(s) + sum_psi y_psi(s) = [s = initState] + sum_{s',ch'} y(s',ch') * P(s',ch',s).
	 * For P objectives, there is also a variable y_psi(s) for each way of staying there that
	 * satisfies a set psi of P objectives (see {@link #computeStayOptions}), and the probability
	 * of P objective j is the sum of y_psi(s) over all s and psi containing j.
	 *
	 * <p>Only choices that are still available are used: those not removed by
	 * {@link #removeInfiniteRewardChoicesForMin} and not inside a MEC that is positive under
	 * an originally-maximising objective (such MECs must be unreachable, as for value
	 * iteration). This means that, in any remaining end component, looping forever is
	 * never better than staying in a zero-reward one, so the LP is bounded.
	 *
	 * @param removed Choices to leave out, per state (null entries for none), as found by
	 *                {@link #removeInfiniteRewardChoicesForMin}
	 * @param acceptance Acceptance condition of each P objective, over the states of {@code mdp}
	 */
	@SuppressWarnings("unchecked")
	private Object checkMultiObjectiveLP(MDP<Double> mdp, int initState,
	                                      MultiObjQueryInstance<Rewards<Double>, BitSet> instance, BitSet[] removed,
	                                      AcceptanceOmega[] acceptance)
	        throws PrismException
	{
		MultiObjQuery moQuery = instance.moQuery;
		List<Rewards<Double>> rewards = instance.rewards;
		int n = mdp.getNumStates();
		int dim = moQuery.numRewardObjectives();
		int numProb = moQuery.numProbObjectives();
		int numNumerical = moQuery.numberOfNumerical();
		// Is the numerical objective (if any) a P objective? (if so, it comes first, as P_MAX)
		boolean probNumerical = numProb > 0 && moQuery.getProbOperator(0) == Operator.P_MAX;

		for (int i = 0; i < dim; i++) {
			if (moQuery.getRewardStepBound(i) != -1) {
				throw new PrismNotSupportedException("Step-bounded R[C<=k] objectives are not yet supported for multi-objective LP model checking with the explicit engine");
			}
		}

		// Find index of the numerical reward objective (R_MAX after makeAllRewardUp); -1 for none
		int numObjIdx = -1;
		for (int i = 0; i < dim && !probNumerical; i++) {
			if (moQuery.getRewardOperator(i) == Operator.R_MAX) { numObjIdx = i; break; }
		}

		// Available choices, and the end components where all objectives have zero reward
		BitSet[] positiveMecForState = numProb > 0
				? findAvoidablePositiveMecsForMax(mdp, initState, rewards, moQuery, removed, acceptance)
				: findUnreachablePositiveMecsForMax(mdp, initState, rewards, moQuery, dim);
		BiPredicate<Integer, Integer> available = availableChoices(mdp, positiveMecForState, removed);
		// For P objectives: the sets of them satisfiable by staying forever, per state
		// (and, for strategies, the end components to stay in for each set)
		BitSet[][] staySubECs = new BitSet[n][];
		BitSet[] stayMECs = new BitSet[n];
		int[][] stayOptions = numProb > 0 ? computeStayOptions(mdp, rewards, available, acceptance, staySubECs, stayMECs) : new int[n][];
		// (the zero-reward end components are those found for the P objectives, if any)
		BitSet[] zeroEcForState = numProb > 0 ? stayMECs : zeroRewardEcForState(mdp, rewards, i -> true, available);

		// Assign LP variable indices: one per available choice, plus one extra "stay"
		// variable for each state in a zero-reward end component.
		// actionVar[s][ch] = LP variable index for (s,ch), or -1 if (s,ch) is not available.
		// extraVar[s] = LP variable index for the extra "stay" var of a zero-reward EC state, or -1.
		// stayVar[s][k] = LP variable index for staying at s satisfying the P objectives in stayOptions[s][k].
		int[][] actionVar = new int[n][];
		int[] extraVar = new int[n]; Arrays.fill(extraVar, -1);
		int[][] stayVar = new int[n][];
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
			if (stayOptions[s] != null) {
				stayVar[s] = new int[stayOptions[s].length];
				for (int k = 0; k < stayOptions[s].length; k++) {
					stayVar[s][k] = numVars++;
				}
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
			if (probNumerical) {
				for (int s = 0; s < n; s++) {
					for (int k = 0; stayVar[s] != null && k < stayVar[s].length; k++) {
						if ((stayOptions[s][k] & 1) != 0) objCoeffs[stayVar[s][k]] = 1.0;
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
				for (int k = 0; stayVar[s] != null && k < stayVar[s].length; k++) {
					upper[stayVar[s][k]] = 1.0;
				}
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
				for (int k = 0; stayVar[s] != null && k < stayVar[s].length; k++) {
					flowRow[s].put(stayVar[s][k], 1.0);
				}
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

			// Submit probability lower-bound constraints for each bounded (P_GE) objective
			for (int j = 0; j < numProb; j++) {
				if (moQuery.getProbOperator(j) == Operator.P_MAX) continue; // numerical, not a constraint
				int count = 0;
				for (int s = 0; s < n; s++) {
					for (int k = 0; stayVar[s] != null && k < stayVar[s].length; k++) {
						if ((stayOptions[s][k] >> j & 1) != 0) { cBuf[count] = 1.0; vBuf[count] = stayVar[s][k]; count++; }
					}
				}
				lp.addConstraint(count, cBuf, vBuf, '>', moQuery.getProbBound(j));
			}

			// Solve (always maximise: objective=0 for achievability, numerical reward for numerical)
			double[] soln;
			try {
				soln = lp.solve(true);
			} catch (PrismException e) {
				String msg = e.getMessage();
				// Infeasible: the constraints cannot be met (so a numerical query is undefined, as for value iteration)
				if (msg != null && msg.toLowerCase().contains("infeasible")) {
					mainLog.println("LP infeasible; result is " + (numNumerical == 0 ? "false" : "NaN") + ".");
					return numNumerical == 0 ? (Object) false : (Object) Double.NaN;
				}
				throw e;
			}

			// Extract and store a strategy from the LP solution if requested.
			// For each state s with LP variables, the randomised choice probability for
			// choice ch is y(s,ch) / total(s), where total(s) is the total flow through s
			// (occupancy measure normalised). For zero-reward EC states, the "stay" variables
			// (the extra one z(s), and one y_psi(s) per set psi of P objectives) also contribute
			// to the total: they are the flow that stays in the EC forever from s (satisfying psi).
			// Staying forever with a probability below 1 needs memory: with probability
			// z(s) / total(s), the strategy takes a "commit" choice (one that has zero reward and
			// stays in the EC), after which it stays in the EC forever, and likewise for each psi,
			// with a different commit choice and memory value for each (see StayCommitMemory).
			// Without such flow, the strategy is memoryless.
			// Probabilities below a small fraction of the total flow (LP solver noise)
			// are dropped and the rest renormalised.
			if (mc.getGenStrat()) {
				MRStrategy<Double> mrStrat = new MRStrategy<>(mdp);
				// Choices after committing to stay with no P objectives (none: unreachable)
				int[] stayChoices = new int[n];
				Arrays.fill(stayChoices, UndefinedReason.UNREACHABLE.getCode());
				// Memory values after committing (from 1), as used: -1 for no P objectives, else the set psi;
				// and the strategy for each
				List<Integer> stayKinds = new ArrayList<>();
				List<StrategyExplicit<Double>> stayStrats = new ArrayList<>();
				// Commit choices, as {state, choice, memory value}, and those also used before committing
				List<int[]> commits = new ArrayList<>();
				BitSet[] commitAlsoUsed = new BitSet[n];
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
					double[] flow = new double[numChoices];
					for (int ch = 0; ch < numChoices; ch++) {
						int vi = actionVar[s][ch];
						flow[ch] = vi >= 0 ? soln[vi] : 0.0;
						total += flow[ch];
					}
					// Flows staying forever: kinds (as for stayKinds) and amounts.
					// Staying while satisfying some P objectives is at least as good as staying
					// with none, so the latter is added to the former, if possible, to need fewer
					// commit choices.
					List<Integer> kinds = new ArrayList<>();
					List<Double> stayFlows = new ArrayList<>();
					for (int k = 0; stayVar[s] != null && k < stayVar[s].length; k++) {
						kinds.add(stayOptions[s][k]);
						stayFlows.add(soln[stayVar[s][k]]);
					}
					if (extraVar[s] >= 0) {
						if (kinds.isEmpty()) {
							kinds.add(-1);
							stayFlows.add(soln[extraVar[s]]);
						} else {
							int kMax = 0;
							for (int k = 1; k < stayFlows.size(); k++) {
								if (stayFlows.get(k) > stayFlows.get(kMax)) {
									kMax = k;
								}
							}
							stayFlows.set(kMax, stayFlows.get(kMax) + soln[extraVar[s]]);
						}
					}
					for (double f : stayFlows) {
						total += f;
					}
					if (total <= 0.0) {
						// Zero expected visits: unreachable under the strategy
						mrStrat.setUndefinedReason(s, UndefinedReason.UNREACHABLE);
						continue;
					}
					// Commit choices: preferably stay choices not otherwise used here
					// (so that the strategy's memory can tell when one has been taken),
					// and a different one for each kind of staying
					double[] flowBefore = flow.clone();
					BitSet usedForCommit = new BitSet();
					for (int k = 0; k < kinds.size(); k++) {
						double stayFlow = stayFlows.get(k);
						if (!(stayFlow > LP_STRAT_THRESHOLD * total)) {
							continue;
						}
						int commitChoice = -1;
						for (int ch = 0; ch < numChoices; ch++) {
							if (!usedForCommit.get(ch) && isStayChoice(mdp, rewards, available, zeroEcForState, s, ch)) {
								if (commitChoice == -1 || !(flowBefore[ch] > LP_STRAT_THRESHOLD * total)) {
									commitChoice = ch;
								}
								if (!(flowBefore[ch] > LP_STRAT_THRESHOLD * total)) {
									break;
								}
							}
						}
						if (commitChoice == -1) {
							if (usedForCommit.isEmpty()) {
								throw new PrismException("Internal error: no choice to stay in end component in LP strategy extraction");
							}
							throw new PrismNotSupportedException("Currently, explicit engine cannot generate a strategy for this multi-objective query "
									+ "(it needs to stay in an end component in several ways, but there are not enough choices to tell them apart)");
						}
						usedForCommit.set(commitChoice);
						if (flowBefore[commitChoice] > LP_STRAT_THRESHOLD * total) {
							if (commitAlsoUsed[s] == null) {
								commitAlsoUsed[s] = new BitSet();
							}
							commitAlsoUsed[s].set(commitChoice);
						}
						flow[commitChoice] += stayFlow;
						// Memory value for this kind of staying (and its strategy, the first time)
						int kind = kinds.get(k);
						int m = stayKinds.indexOf(kind);
						if (m == -1) {
							stayKinds.add(kind);
							stayStrats.add(kind == -1 ? new MDStrategyArray<>(mdp, stayChoices) : buildStayStrategy(mdp, rewards, available, kind, stayOptions, staySubECs, stayMECs));
							m = stayKinds.size() - 1;
						}
						commits.add(new int[] { s, commitChoice, m + 1 });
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
				if (commits.isEmpty()) {
					mc.result.setStrategy(mrStrat);
				} else {
					List<String> names = new ArrayList<>();
					for (int kind : stayKinds) {
						names.add(stayMemoryName(moQuery, kind));
					}
					StayCommitMemory memory = new StayCommitMemory(mdp, commits, names);
					if (memory.isAmbiguous(mdp, mrStrat, stayStrats, commitAlsoUsed)) {
						throw new PrismNotSupportedException("Currently, explicit engine cannot generate a strategy for this multi-objective query "
								+ "(it needs to stay in an end component with some probability, but the choices to do so are also used to leave it)");
					}
					List<StrategyExplicit<Double>> strats = new ArrayList<>();
					strats.add(mrStrat);
					strats.addAll(stayStrats);
					mc.result.setStrategy(new FMStrategySwitching<>(mdp, memory, strats));
				}
			}

			if (numNumerical == 0) {
				mainLog.println("LP feasible; result is true.");
				return true;
			}

			// Compute objective value from LP solution
			if (probNumerical) {
				double prob = 0.0;
				for (int s = 0; s < n; s++) {
					for (int k = 0; stayVar[s] != null && k < stayVar[s].length; k++) {
						if ((stayOptions[s][k] & 1) != 0) prob += soln[stayVar[s][k]];
					}
				}
				// Undo negation if the objective was originally a minimisation (DA for the negated formula)
				if (moQuery.isProbNegated(0)) prob = 1.0 - prob;
				mainLog.println("LP solved; result is " + prob + ".");
				return prob;
			}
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
			// (not -objVal, which would give -0.0 for 0.0)
			if (moQuery.isRewardNegated(numObjIdx)) objVal = 0.0 - objVal;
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
	 * Check whether the constraints of a numerical query whose objective (objective 0, a minimised
	 * reward) is infinite can be met, by solving the query with that objective's reward replaced
	 * by zero, using the selected method (but generating no strategy).
	 *
	 * @param removed Choices to leave out, per state, before pruning for the minimised objective
	 */
	private boolean otherConstraintsFeasible(NondetModel<Double> model, int initState,
	                                         MultiObjQueryInstance<Rewards<Double>, BitSet> instance, BitSet[] removed,
	                                         AcceptanceOmega[] acceptance) throws PrismException
	{
		List<Rewards<Double>> rewards = new ArrayList<>(instance.rewards);
		rewards.set(0, new RewardsSimple<>(model.getNumStates()));
		MultiObjQueryInstance<Rewards<Double>, BitSet> zeroInstance = new MultiObjQueryInstance<>(instance.moQuery, instance.dra, rewards);
		mainLog.println("\nChecking whether the other constraints can be met...");
		Object result;
		if (settings.getChoice(PrismSettings.PRISM_MDP_MULTI_SOLN_METHOD) == Prism.MDP_MULTI_LP) {
			boolean genStrat = mc.getGenStrat();
			mc.setGenStrat(false);
			try {
				result = checkMultiObjectiveLP((MDP<Double>) model, initState, zeroInstance, removed, acceptance);
			} finally {
				mc.setGenStrat(genStrat);
			}
		} else {
			result = checkMultiObjectiveValIter(model, initState, zeroInstance, removed, acceptance);
		}
		return !(result instanceof Double && ((Double) result).isNaN());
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
	 * Construct the product of an MDP with a deterministic automaton (DA) for each P objective's
	 * LTL formula (negated for P_MIN/P_LE ones), one after the other, from the initial state only.
	 *
	 * @param mdp The MDP
	 * @param statesOfInterest The initial state (a single state)
	 * @param moQuery The query (not yet canonicalised by {@link MultiObjQuery#makeAllProbUp()})
	 * @param products Filled with the products, in order: each one's original model is the previous one's product
	 * @param acceptance Filled with the acceptance condition of each P objective, over the states of the final product
	 * @return The final product MDP
	 */
	private MDP<Double> constructProductForProbObjectives(MDP<Double> mdp, BitSet statesOfInterest, MultiObjQuery moQuery,
	                                                       List<LTLModelChecker.LTLProduct<MDP<Double>>> products, AcceptanceOmega[] acceptance)
	        throws PrismException
	{
		LTLModelChecker mcLtl = new LTLModelChecker(this);
		AcceptanceType[] allowedAcceptance = { AcceptanceType.BUCHI, AcceptanceType.RABIN, AcceptanceType.GENERALIZED_RABIN };
		MDP<Double> current = mdp;
		BitSet currentInit = statesOfInterest;
		for (int j = 0; j < moQuery.numProbObjectives(); j++) {
			Expression ltl = moQuery.getPathFormula(moQuery.getOrigPositionProb(j));
			Operator op = moQuery.getProbOperator(j);
			if (op == Operator.P_MIN || op == Operator.P_LE) {
				ltl = Expression.Not(Expression.Parenth(ltl.deepCopy()));
			}
			// Build the DA, with labels for the original model, then lift them to the current product
			Vector<BitSet> labelBS = new Vector<>();
			DA<BitSet, ? extends AcceptanceOmega> da = mcLtl.constructDAForLTLFormula(mc, mdp, ltl, labelBS, allowedAcceptance);
			for (int k = 0; k < labelBS.size(); k++) {
				BitSet label = labelBS.get(k);
				for (LTLModelChecker.LTLProduct<MDP<Double>> product : products) {
					label = product.liftFromModel(label);
				}
				labelBS.set(k, label);
			}
			mainLog.println("\nConstructing MDP-" + da.getAutomataType() + " product...");
			LTLModelChecker.LTLProduct<MDP<Double>> product = mcLtl.constructProductModel(da, current, labelBS, currentInit);
			// Lift the acceptance conditions of earlier objectives to the new product
			AcceptanceOmega.LiftBitSet lifter = new AcceptanceOmega.LiftBitSet()
			{
				@Override
				public BitSet lift(BitSet states)
				{
					return product.liftFromModel(states);
				}
			};
			// (in place, so this also changes the acceptance of the earlier products, which is not used again)
			for (int k = 0; k < j; k++) {
				acceptance[k].lift(lifter);
			}
			acceptance[j] = product.getAcceptance();
			products.add(product);
			current = product.getProductModel();
			currentInit = new BitSet();
			currentInit.set(current.getFirstInitialState());
			mainLog.println("Product has " + current.infoString());
		}
		// Exports, if requested: the product's states start with the automata states, last one first,
		// named after the P objectives' positions in the query if there are several
		List<String> daVars = new ArrayList<>();
		for (int j = moQuery.numProbObjectives() - 1; j >= 0; j--) {
			daVars.add(moQuery.numProbObjectives() == 1 ? "_da" : "_da" + (moQuery.getOrigPositionProb(j) + 1));
		}
		mc.doProductExports(current, mdp, daVars);
		return current;
	}

	/**
	 * For P objectives: find, for each state, the ways the strategy can stay there forever,
	 * which are the options that P objectives are satisfied by (as in the standard reduction
	 * of multi-objective LTL to reachability, Etessami et al., LMCS 2008).
	 * These are the (maximal) end components of {@code model} restricted to the choices that are
	 * {@code available} and have zero reward for all reward objectives (staying forever
	 * anywhere else gives an infinite reward). From any state of such an end component, the strategy
	 * can reach and then stay in any end component inside it, so for each set of P objectives that
	 * one of those satisfies together, every state of it gets that option. Only the maximal such
	 * sets are kept, and the empty one is left out.
	 *
	 * <p>Several P objectives may each be satisfiable in an end component, but not together
	 * (e.g. {@code FG a} and {@code GF b} where no {@code b} state is an {@code a} state), so the
	 * sets are found for each combination of objectives, not one objective at a time.
	 *
	 * @param rewards Reward structures, one per reward objective
	 * @param available Choices that may be used
	 * @param acceptance Acceptance condition of each P objective, over the states of {@code model}
	 * @return For each state, the sets of P objectives (bitmasks over their indices), or {@code null} if none
	 */
	private int[][] computeStayOptions(NondetModel<Double> model, List<Rewards<Double>> rewards,
	                                   BiPredicate<Integer, Integer> available, AcceptanceOmega[] acceptance) throws PrismException
	{
		return computeStayOptions(model, rewards, available, acceptance, null, null);
	}

	/**
	 * As {@link #computeStayOptions(NondetModel, List, BiPredicate, AcceptanceOmega[])},
	 * but also find, for strategies, where to stay for each set.
	 *
	 * @param subECs If non-null, filled with, for each state and each of its sets (in the same order
	 *               as in the result), an end component that satisfies that set, inside {@code mecs[s]}
	 * @param mecs If non-null, filled with, for each state in one, the (maximal) zero-reward end component containing it
	 */
	private int[][] computeStayOptions(NondetModel<Double> model, List<Rewards<Double>> rewards,
	                                   BiPredicate<Integer, Integer> available, AcceptanceOmega[] acceptance,
	                                   BitSet[][] subECs, BitSet[] mecs) throws PrismException
	{
		int n = model.getNumStates();
		int numProb = acceptance.length;
		if (numProb > MAX_PROB_OBJECTIVES) {
			throw new PrismNotSupportedException("At most " + MAX_PROB_OBJECTIVES + " P objectives are supported for multi-objective model checking with the explicit engine");
		}
		// Each acceptance condition as generalised Rabin pairs
		List<List<BitSet[]>> pairs = new ArrayList<>(numProb);
		for (AcceptanceOmega acc : acceptance) {
			pairs.add(toGenRabinPairs(acc));
		}
		// Sets of P objectives, largest first
		List<Integer> masks = new ArrayList<>();
		for (int mask = 1; mask < (1 << numProb); mask++) {
			masks.add(mask);
		}
		masks.sort((m1, m2) -> Integer.bitCount(m2) - Integer.bitCount(m1));

		BiPredicate<Integer, Integer> zeroChoice = (s, ch) -> available.test(s, ch) && hasZeroRewards(rewards, s, ch);
		MDPSimple<Double> graph = restrictedGraph(model, zeroChoice);
		ECComputer ecs = ECComputer.createECComputer(this, graph);
		ecs.computeMECStates();
		int[][] stayOptions = new int[n][];
		int numStayStates = 0;
		for (BitSet mec : ecs.getMECStates()) {
			List<Integer> maximal = new ArrayList<>();
			List<BitSet> maximalSubECs = new ArrayList<>();
			for (int mask : masks) {
				boolean dominated = false;
				for (int m : maximal) {
					if ((mask & ~m) == 0) {
						dominated = true;
						break;
					}
				}
				BitSet sub = dominated ? null : findSatisfyingSubEC(graph, mec, mask, pairs, 0, new BitSet(), new ArrayList<>());
				if (sub != null) {
					maximal.add(mask);
					maximalSubECs.add(sub);
				}
			}
			if (mecs != null) {
				for (int s = mec.nextSetBit(0); s >= 0; s = mec.nextSetBit(s + 1)) {
					mecs[s] = mec;
				}
			}
			if (!maximal.isEmpty()) {
				int[] options = maximal.stream().mapToInt(Integer::intValue).toArray();
				BitSet[] optionSubECs = maximalSubECs.toArray(new BitSet[0]);
				for (int s = mec.nextSetBit(0); s >= 0; s = mec.nextSetBit(s + 1)) {
					stayOptions[s] = options;
					if (subECs != null) {
						subECs[s] = optionSubECs;
					}
					numStayStates++;
				}
			}
		}
		mainLog.println("States from which P objectives can be satisfied by staying forever: " + numStayStates);
		return stayOptions;
	}

	/** Maximum number of P objectives in a multi-objective query (they are handled as bitmasks). */
	private static final int MAX_PROB_OBJECTIVES = 16;

	/**
	 * Find an end component of {@code graph} inside {@code ec} that satisfies all the P objectives
	 * in {@code mask} (from {@code obj} onwards), using one generalised Rabin pair of each, given the
	 * states to avoid ({@code avoid}, the union of the chosen pairs' L sets so far) and the states
	 * to visit infinitely often ({@code visit}, the chosen pairs' K sets so far).
	 * @return The states of such an end component (a maximal one, given the pairs chosen), or {@code null} if there is none
	 */
	private BitSet findSatisfyingSubEC(MDPSimple<Double> graph, BitSet ec, int mask, List<List<BitSet[]>> pairs,
	                                  int obj, BitSet avoid, List<BitSet> visit) throws PrismException
	{
		// Skip objectives not in the set
		while (obj < pairs.size() && (mask >> obj & 1) == 0) {
			obj++;
		}
		if (obj == pairs.size()) {
			// All pairs chosen: look for an end component avoiding L, and visiting each K
			BitSet restrict = (BitSet) ec.clone();
			restrict.andNot(avoid);
			if (restrict.isEmpty()) {
				return null;
			}
			ECComputer ecs = ECComputer.createECComputer(this, graph);
			ecs.computeMECStates(restrict);
			for (BitSet sub : ecs.getMECStates()) {
				boolean ok = true;
				for (BitSet k : visit) {
					if (!sub.intersects(k)) {
						ok = false;
						break;
					}
				}
				if (ok) {
					return sub;
				}
			}
			return null;
		}
		for (BitSet[] pair : pairs.get(obj)) {
			BitSet avoid2 = (BitSet) avoid.clone();
			avoid2.or(pair[0]);
			if (ec.equals(intersection(ec, avoid2))) {
				continue;
			}
			List<BitSet> visit2 = new ArrayList<>(visit);
			for (int k = 1; k < pair.length; k++) {
				visit2.add(pair[k]);
			}
			BitSet sub = findSatisfyingSubEC(graph, ec, mask, pairs, obj + 1, avoid2, visit2);
			if (sub != null) {
				return sub;
			}
		}
		return null;
	}

	private static BitSet intersection(BitSet a, BitSet b)
	{
		BitSet c = (BitSet) a.clone();
		c.and(b);
		return c;
	}

	/**
	 * An acceptance condition as a list of generalised Rabin pairs, each given as an array
	 * {L, K_1, ..., K_m}: a path is accepting if, for some pair, it visits L finitely often
	 * and each K_j infinitely often.
	 */
	private static List<BitSet[]> toGenRabinPairs(AcceptanceOmega acceptance) throws PrismException
	{
		List<BitSet[]> pairs = new ArrayList<>();
		if (acceptance instanceof AcceptanceBuchi) {
			pairs.add(new BitSet[] { new BitSet(), ((AcceptanceBuchi) acceptance).getAcceptingStates() });
		} else if (acceptance instanceof AcceptanceRabin) {
			for (AcceptanceRabin.RabinPair pair : (AcceptanceRabin) acceptance) {
				pairs.add(new BitSet[] { pair.getL(), pair.getK() });
			}
		} else if (acceptance instanceof AcceptanceGenRabin) {
			for (AcceptanceGenRabin.GenRabinPair pair : (AcceptanceGenRabin) acceptance) {
				BitSet[] p = new BitSet[pair.getNumK() + 1];
				p[0] = pair.getL();
				for (int k = 0; k < pair.getNumK(); k++) {
					p[k + 1] = pair.getK(k);
				}
				pairs.add(p);
			}
		} else {
			throw new PrismNotSupportedException("Acceptance type " + acceptance.getType() + " is not supported for multi-objective model checking");
		}
		return pairs;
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
	 * <p>P objectives are dealt with as in {@link #computeStayOptions}: each state where the
	 * strategy can stay forever satisfying some set of them gets an extra "stop" option,
	 * worth 1 for each of those objectives (and 0 for all rewards). Their values come first in
	 * the weight and result vectors, then those of the reward objectives.
	 *
	 * <p>Callers must have already negated minimising reward structures and canonicalised
	 * {@code instance.moQuery} to R_MAX/R_GE via {@link MultiObjQuery#makeAllRewardUp()}
	 * (and to P_MAX/P_GE via {@link MultiObjQuery#makeAllProbUp()}).
	 *
	 * @param acceptance Acceptance condition of each P objective, over the states of {@code mdp}
	 */
	private WeightedObjectiveSolver buildExplicitWeightedSolver(MDP<Double> mdp, int initState,
	                                                             MultiObjQueryInstance<Rewards<Double>, BitSet> instance, BitSet[] removed,
	                                                             AcceptanceOmega[] acceptance)
	        throws PrismException
	{
		int dimReward = instance.moQuery.numRewardObjectives();
		int numProb = instance.moQuery.numProbObjectives();
		List<Rewards<Double>> rewards = instance.rewards;
		int dim = numProb + dimReward;

		// Step-bounded R[C<=k] requires a different VI loop — deferred
		for (int i = 0; i < dimReward; i++) {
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
		// (with P constraints, it is enough that no strategy meeting them reaches such a MEC)
		BitSet[] positiveMecForState = numProb > 0
				? findAvoidablePositiveMecsForMax(mdp, initState, rewards, instance.moQuery, removed, acceptance)
				: findUnreachablePositiveMecsForMax(mdp, initState, rewards, instance.moQuery, dimReward);
		// (as a predicate over the model's own choice indices, which the rewards use too)
		BiPredicate<Integer, Integer> choiceAvailable = availableChoices(mdp, positiveMecForState, removed);

		// For P objectives: the sets of them that can be satisfied by staying forever in each state's
		// end component, and a (zero) reward structure for each, so that all objectives are alike below
		int[][] stayOptions = numProb > 0 ? computeStayOptions(mdp, rewards, choiceAvailable, acceptance) : null;
		List<Rewards<Double>> allRewards = new ArrayList<>(dim);
		for (int j = 0; j < numProb; j++) {
			allRewards.add(new RewardsSimple<>(mdp.getNumStates()));
		}
		allRewards.addAll(rewards);

		boolean useGS = settings.getChoice(PrismSettings.PRISM_MDP_MULTI_SOLN_METHOD) == Prism.MDP_MULTI_GAUSSSEIDEL;
		ChoiceValueComputer choiceValue = mdpChoiceValue(mdp, allRewards);
		return weights -> runWeightedMultiObjectiveVI(mdp, allRewards, weights, initState, useGS, choiceAvailable, choiceValue, stayOptions);
	}

	/**
	 * The {@link ChoiceValueComputer} for an MDP: fixed transition probabilities, so no uncertainty
	 * to resolve, and the combined value is just the weighted sum of the (single) per-objective values.
	 *
	 * @param rewards One reward structure per objective
	 */
	private static ChoiceValueComputer mdpChoiceValue(MDP<Double> mdp, List<Rewards<Double>> rewards)
	{
		int dim = rewards.size();
		return (s, ch, psoln, w, pd2) -> {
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
	}

	/**
	 * As {@link #findUnreachablePositiveMecsForMax}, but for queries with P objectives: a MEC
	 * positive under some originally-maximising objective may be reachable from the initial state,
	 * as long as no strategy that meets the P constraints (P_GE) reaches one with positive
	 * probability (as for the symbolic engine, see its {@code removeNonZeroMecsForMax}). This is
	 * checked with another multi-objective query: maximise the probability of reaching one
	 * (as the expected reward of entering one), subject to those constraints, in the model with all
	 * its choices, including those inside such MECs (a strategy may meet the constraints there, or
	 * after leaving one). If this is 0 (or the constraints cannot be met), all strategies meeting the
	 * query's constraints avoid such MECs, so their choices can be removed. (Since they are maximal,
	 * no end component contains a choice entering one, so the expected reward is finite.)
	 *
	 * @param removed Choices to leave out, per state (null entries for none)
	 * @param acceptance Acceptance condition of each P objective, over the states of {@code mdp}
	 */
	private BitSet[] findAvoidablePositiveMecsForMax(MDP<Double> mdp, int initState, List<Rewards<Double>> rewards,
	                                                 MultiObjQuery moQuery, BitSet[] removed, AcceptanceOmega[] acceptance) throws PrismException
	{
		int n = mdp.getNumStates();
		BitSet[] positiveMecForState = classifyPositiveMecsForPruning(mdp, rewards, moQuery, moQuery.numRewardObjectives());
		BitSet positiveMecStates = new BitSet();
		for (int s = 0; s < n; s++) {
			if (positiveMecForState[s] != null) positiveMecStates.set(s);
		}
		BitSet reachable = getMDPModelChecker().prob0(mdp, null, positiveMecStates, false, null);
		reachable.flip(0, n);
		if (!reachable.get(initState)) {
			return positiveMecForState;
		}
		String errorMsg = "Cannot use multi-objective model checking with maximising objectives and non-zero reward end components";
		// The P constraints, and the probability of reaching a positive MEC, as an R_MAX objective
		MultiObjQuery reachQuery = new MultiObjQuery();
		List<AcceptanceOmega> reachAcceptance = new ArrayList<>();
		for (int j = 0; j < moQuery.numProbObjectives(); j++) {
			if (moQuery.getProbOperator(j) == Operator.P_GE) {
				reachQuery.add(moQuery.getProbOpRelOpBound(j), Operator.P_GE, moQuery.getProbBound(j), -1, reachAcceptance.size(), null);
				reachAcceptance.add(acceptance[j]);
			}
		}
		int numConstraints = reachAcceptance.size();
		if (numConstraints == 0) {
			throw new PrismNotSupportedException(errorMsg);
		}
		reachQuery.add(new OpRelOpBound("R", RelOp.MAX, null), Operator.R_MAX, -1.0, -1, numConstraints, null);
		// Reward: the probability of entering a positive MEC (from outside it)
		RewardsSimple<Double> enter = new RewardsSimple<>(n);
		for (int s = 0; s < n; s++) {
			if (positiveMecStates.get(s)) continue;
			for (int ch = 0, nc = mdp.getNumChoices(s); ch < nc; ch++) {
				double p = 0.0;
				Iterator<Map.Entry<Integer, Double>> it = mdp.getTransitionsIterator(s, ch);
				while (it.hasNext()) {
					Map.Entry<Integer, Double> e = it.next();
					if (positiveMecStates.get(e.getKey())) p += e.getValue();
				}
				if (p > 0) enter.setTransitionReward(s, ch, p);
			}
		}
		BiPredicate<Integer, Integer> available = (s, ch) -> removed[s] == null || !removed[s].get(ch);
		List<Rewards<Double>> enterOnly = new ArrayList<>();
		enterOnly.add(enter);
		int[][] stayOptions = computeStayOptions(mdp, enterOnly, available, reachAcceptance.toArray(new AcceptanceOmega[0]));
		List<Rewards<Double>> allRewards = new ArrayList<>();
		for (int j = 0; j < numConstraints; j++) {
			allRewards.add(new RewardsSimple<>(n));
		}
		allRewards.add(enter);
		boolean useGS = settings.getChoice(PrismSettings.PRISM_MDP_MULTI_SOLN_METHOD) == Prism.MDP_MULTI_GAUSSSEIDEL;
		ChoiceValueComputer choiceValue = mdpChoiceValue(mdp, allRewards);
		WeightedObjectiveSolver solver = weights -> runWeightedMultiObjectiveVI(mdp, allRewards, weights, initState, useGS, available, choiceValue, stayOptions);
		mainLog.println("\nChecking whether end components with positive reward for maximising objectives can be avoided...");
		double prob = runAchievabilityIteration(solver, reachQuery, settings.getInteger(PrismSettings.PRISM_MULTI_MAX_POINTS));
		// (NaN if the constraints cannot be met at all, in which case nothing needs avoiding;
		// and allowing for the accuracy of value iteration; starting in a positive MEC is not
		// counted as entering one, so is checked separately)
		if (prob > mc.termCritParam || (!Double.isNaN(prob) && positiveMecStates.get(initState))) {
			throw new PrismNotSupportedException(errorMsg);
		}
		return positiveMecForState;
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
	 * @param stayOptions     Optional: for each state, the sets of objectives (as bitmasks over the
	 *                        first objectives, i.e., the P ones) that can be satisfied by stopping
	 *                        there, i.e., staying forever, with no further reward (null entries for none);
	 *                        each is an extra option, after the state's choices, with value 1 for
	 *                        those objectives and 0 for the others; {@code null} means none at all
	 */
	private double[] runWeightedMultiObjectiveVI(NondetModel<Double> model, List<Rewards<Double>> rewards,
	                                              double[] weights, int initState, boolean useGS,
	                                              BiPredicate<Integer, Integer> choiceAvailable,
	                                              ChoiceValueComputer choiceValue, int[][] stayOptions)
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

		// Once the combined value has converged (weightedDone), if the greedy per-iteration
		// tie-break is seen to cycle, it is frozen into a fixed policy (strat[s] = the winning
		// choice index at each state, or NO_CHOICES if none were available) rather than kept
		// re-deciding every iteration. Two choices that are *exactly* tied on the combined value, but each better
		// than the other on a different individual objective, can otherwise make the tie-break's
		// pick permanently oscillate: feeding back choice A's values makes B look better next
		// sweep, and vice versa, forming a stable 2-cycle that never converges (found via random
		// stress-testing — the combined value settles in a handful of iterations while the
		// individual values cycle forever). Freezing is safe here — unlike the old decompose-then-
		// extract-then-separately-evaluate design this kernel replaced — because the frozen policy
		// was chosen *with* individual-objective-aware tie-breaking throughout the search, not via
		// a blind scalar-only solve; freezing only removes the (by-definition-tied, hence
		// value-neutral) re-litigation of ties once the combined optimum is already known.
		// It is only frozen once a cycle is seen (the policy is the same as two sweeps earlier,
		// but not the previous one), though: freezing the first policy after the combined value
		// converges can lock in a choice whose value for an objective with weight 0 is still
		// moving, e.g., a self-loop with infinite cost when exiting gives a finite one.
		final int NO_CHOICES = -2;
		int[] strat = new int[n];
		Arrays.fill(strat, -1);
		int[] prevStrat = new int[n];
		int[] prevPrevStrat = new int[n];
		int sweepsSinceWeightedDone = 0;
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
				// (choices, then stay options, which are numbered after the choices)
				int numModelChoices = model.getNumChoices(s);
				int[] stays = stayOptions == null ? null : stayOptions[s];
				int numOptions = numModelChoices + (stays == null ? 0 : stays.length);
				int numChoices = locked ? (strat[s] == NO_CHOICES ? 0 : 1) : numOptions;
				for (int chIdx = 0; chIdx < numChoices; chIdx++) {
					int ch = locked ? strat[s] : chIdx;
					Arrays.fill(pd2, 0.0);
					double d2;
					if (ch < numModelChoices) {
						if (!locked && choiceAvailable != null && !choiceAvailable.test(s, ch)) continue;
						d2 = choiceValue.compute(s, ch, psoln, weights, pd2);
					} else {
						int mask = stays[ch - numModelChoices];
						d2 = 0.0;
						for (int m = mask; m != 0; m &= m - 1) {
							int i = Integer.numberOfTrailingZeros(m);
							pd2[i] = 1.0;
							d2 += weights[i];
						}
					}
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
					double diffI = Math.abs(pd1[i] - oldIndiv[i]);
					// Ignore changes below the smallest normal double: a value converging to 0 can end up alternating
					// between 0 and the smallest (subnormal) double, for which the relative error is always infinite
					if (diffI < Double.MIN_NORMAL) continue;
					if (!absolute) diffI /= Math.abs(pd1[i]);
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
				if (!locked) {
					sweepsSinceWeightedDone++;
					if (sweepsSinceWeightedDone >= 3 && Arrays.equals(strat, prevPrevStrat) && !Arrays.equals(strat, prevStrat)) {
						locked = true;
					} else {
						int[] tmp = prevPrevStrat; prevPrevStrat = prevStrat; prevStrat = tmp;
						System.arraycopy(strat, 0, prevStrat, 0, n);
					}
				}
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
	 * For LP strategies with P objectives: a strategy that stays forever in end components,
	 * satisfying the set of P objectives {@code mask}, from each state of each end component
	 * where that is an option (see {@link #computeStayOptions}). In the end component
	 * found for {@code mask} inside the (maximal) one, it picks uniformly at random between the
	 * zero-reward choices that stay in it, so it visits all its states infinitely often,
	 * which satisfies each objective in {@code mask}; from the rest of the maximal end component,
	 * it reaches that one with probability 1, using zero-reward choices that stay inside.
	 */
	private static MRStrategy<Double> buildStayStrategy(MDP<Double> mdp, List<Rewards<Double>> rewards, BiPredicate<Integer, Integer> available,
	                                                     int mask, int[][] stayOptions, BitSet[][] subECs, BitSet[] mecs) throws PrismException
	{
		int n = mdp.getNumStates();
		MRStrategy<Double> strat = new MRStrategy<>(mdp);
		BitSet done = new BitSet(n);
		for (int s0 = 0; s0 < n; s0++) {
			if (done.get(s0) || stayOptions[s0] == null) {
				continue;
			}
			int k0 = -1;
			for (int k = 0; k < stayOptions[s0].length; k++) {
				if (stayOptions[s0][k] == mask) {
					k0 = k;
				}
			}
			if (k0 == -1) {
				continue;
			}
			BitSet mec = mecs[s0];
			BitSet sub = subECs[s0][k0];
			done.or(mec);
			// In the end component: uniform over the zero-reward choices staying in it
			for (int s = sub.nextSetBit(0); s >= 0; s = sub.nextSetBit(s + 1)) {
				List<Integer> chs = new ArrayList<>();
				for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
					if (available.test(s, ch) && hasZeroRewards(rewards, s, ch) && mdp.allSuccessorsInSet(s, ch, sub)) {
						chs.add(ch);
					}
				}
				for (int ch : chs) {
					strat.setChoiceProbability(s, ch, 1.0 / chs.size());
				}
			}
			// Elsewhere in the maximal end component: reach it (an attractor)
			BitSet reached = (BitSet) sub.clone();
			boolean changed = true;
			while (changed) {
				changed = false;
				for (int s = mec.nextSetBit(0); s >= 0; s = mec.nextSetBit(s + 1)) {
					if (reached.get(s)) {
						continue;
					}
					for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
						if (available.test(s, ch) && hasZeroRewards(rewards, s, ch) && mdp.allSuccessorsInSet(s, ch, mec) && mdp.someSuccessorsInSet(s, ch, reached)) {
							strat.setChoiceProbability(s, ch, 1.0);
							reached.set(s);
							changed = true;
							break;
						}
					}
				}
			}
			if (!reached.equals(mec)) {
				throw new PrismException("Internal error: cannot reach end component in LP strategy extraction");
			}
		}
		for (int s = 0; s < n; s++) {
			if (!done.get(s)) {
				strat.setUndefinedReason(s, UndefinedReason.UNREACHABLE);
			}
		}
		return strat;
	}

	/**
	 * Name of the memory value of an LP strategy after committing to stay in an end component
	 * forever, satisfying the P objectives in {@code mask} (-1 for none): "stay", or, e.g., "stay_1_3"
	 * if it satisfies the 1st and 3rd objectives of the query.
	 */
	private static String stayMemoryName(MultiObjQuery moQuery, int mask)
	{
		StringBuilder name = new StringBuilder("stay");
		for (int j = 0; mask != -1 && j < moQuery.numProbObjectives(); j++) {
			if ((mask >> j & 1) != 0) {
				name.append("_").append(moQuery.getOrigPositionProb(j) + 1);
			}
		}
		return name.toString();
	}

	/**
	 * Memory for a strategy that commits to staying in an end component forever:
	 * the memory is 0 until a "commit" choice is taken, then the memory value for that choice
	 * (from 1, one for each way of staying, e.g., satisfying different sets of P objectives) forever.
	 * Memory updates are based only on the action taken and the successor state:
	 * the memory changes if they match those of a commit choice.
	 * So, no other choice taken before committing should match them, and commit choices
	 * for different memory values should not match each other (see {@link #isAmbiguous}).
	 * This is needed, e.g., for multi-objective total rewards, where an optimal strategy
	 * may need to stay forever in a zero-reward end component with some probability
	 * (strictly between 0 and 1).
	 */
	private static class StayCommitMemory implements StrategyMemory
	{
		// Commit choices, as {state, choice, memory value}
		private List<int[]> commits;
		// Names of the memory values after committing (from 1)
		private List<String> names;
		// For each action, the successor states of commit choices with that action, and their memory values
		private Map<Object, Map<Integer, Integer>> commitTargets = new HashMap<>();
		// Do commit choices for different memory values match?
		private boolean clash = false;

		public StayCommitMemory(MDP<Double> mdp, List<int[]> commits, List<String> names)
		{
			this.commits = commits;
			this.names = names;
			for (int[] c : commits) {
				int s = c[0], ch = c[1], m = c[2];
				Map<Integer, Integer> targets = commitTargets.computeIfAbsent(mdp.getAction(s, ch), a -> new HashMap<>());
				mdp.getSuccessors(s, ch).forEachRemaining((int t) -> {
					Integer mOld = targets.put(t, m);
					if (mOld != null && mOld != m) {
						clash = true;
					}
				});
			}
		}

		/**
		 * Could a choice taken before committing (by strategy {@code before}), other than a commit choice,
		 * be mistaken for a commit choice (i.e., have the same action as one, and a successor of one
		 * with that action), in a way that matters? Or could a commit choice be mistaken for one
		 * for another memory value, or also be taken (by {@code before}) without committing?
		 * It does not matter if the successor is one from which the strategy behaves the same
		 * before and after committing (e.g., an absorbing state).
		 * {@code after} gives the (memoryless) strategy for each memory value after committing (from 1),
		 * and {@code alsoUsed}, for each state (or null), the commit choices also taken without committing.
		 */
		public boolean isAmbiguous(MDP<Double> mdp, MRStrategy<Double> before, List<StrategyExplicit<Double>> after, BitSet[] alsoUsed)
		{
			if (clash) {
				return true;
			}
			int n = mdp.getNumStates();
			// For each memory value after committing, the states from which the strategy is
			// the same before and after committing: it picks the same choices with the same
			// probabilities, and their successors are such states too (a greatest fixpoint)
			List<BitSet> same = new ArrayList<>();
			for (StrategyExplicit<Double> strat : after) {
				BitSet sameM = new BitSet(n);
				for (int s = 0; s < n; s++) {
					if (!strat.isChoiceDefined(s, -1)) {
						continue;
					}
					boolean eq = true;
					for (int ch = 0; ch < mdp.getNumChoices(s) && eq; ch++) {
						eq = Math.abs(before.getChoiceProbability(s, ch) - choiceProbability(strat, s, ch)) <= 1e-12;
					}
					if (eq) {
						sameM.set(s);
					}
				}
				boolean changed = true;
				while (changed) {
					changed = false;
					for (int s = sameM.nextSetBit(0); s >= 0; s = sameM.nextSetBit(s + 1)) {
						for (int ch = 0; ch < mdp.getNumChoices(s); ch++) {
							if (choiceProbability(strat, s, ch) > 0.0 && !mdp.allSuccessorsInSet(s, ch, sameM)) {
								sameM.clear(s);
								changed = true;
								break;
							}
						}
					}
				}
				same.add(sameM);
			}
			// Commit choices for each state
			Map<Integer, BitSet> commitChoices = new HashMap<>();
			for (int[] c : commits) {
				commitChoices.computeIfAbsent(c[0], s -> new BitSet()).set(c[1]);
			}
			for (int s = 0; s < n; s++) {
				BitSet commitsHere = commitChoices.get(s);
				int numChoices = mdp.getNumChoices(s);
				for (int ch = 0; ch < numChoices; ch++) {
					boolean isCommit = commitsHere != null && commitsHere.get(ch);
					boolean usedWithout = alsoUsed[s] != null && alsoUsed[s].get(ch);
					if ((isCommit && !usedWithout) || !(before.getChoiceProbability(s, ch) > 0.0)) {
						continue;
					}
					Map<Integer, Integer> targets = commitTargets.get(mdp.getAction(s, ch));
					if (targets != null) {
						for (Iterator<Integer> it = mdp.getSuccessorsIterator(s, ch); it.hasNext(); ) {
							int t = it.next();
							Integer m = targets.get(t);
							if (m != null && !same.get(m - 1).get(t)) {
								return true;
							}
						}
					}
				}
			}
			return false;
		}

		/**
		 * Probability of choice {@code ch} in state {@code s} for a memoryless strategy.
		 */
		private static double choiceProbability(StrategyExplicit<Double> strat, int s, int ch)
		{
			if (strat instanceof MRStrategy) {
				return ((MRStrategy<Double>) strat).getChoiceProbability(s, ch);
			}
			return strat.getChoiceIndex(s, -1) == ch ? 1.0 : 0.0;
		}

		@Override
		public int size()
		{
			return names.size() + 1;
		}

		@Override
		public int initial(int sInit)
		{
			return 0;
		}

		@Override
		public int update(int m, Object action, int sNext)
		{
			if (m != 0) {
				return m;
			}
			Map<Integer, Integer> targets = commitTargets.get(action);
			Integer mNext = targets == null ? null : targets.get(sNext);
			return mNext == null ? 0 : mNext;
		}

		@Override
		public String toString(int m)
		{
			return m == 0 ? "0" : names.get(m - 1);
		}
	}
}

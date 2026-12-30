//==============================================================================
//	
//	Copyright (c) 2020-
//	Authors:
//	* Dave Parker <d.a.parker@cs.bham.ac.uk> (University of Birmingham)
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

import java.util.Arrays;
import java.util.BitSet;
import java.util.PrimitiveIterator;

import io.StateExportOptions;

import acceptance.AcceptanceReach;
import acceptance.AcceptanceType;
import common.IntSet;
import common.Interval;
import common.IterableStateSet;
import explicit.rewards.MDPRewards;
import explicit.rewards.Rewards;
import parser.ast.Expression;
import parser.type.TypeDouble;
import prism.AccuracyFactory;
import prism.Evaluator;
import prism.PrismComponent;
import prism.PrismException;
import strat.FMDStrategyStep;
import prism.PrismFileLog;
import strat.FMDStrategyProduct;
import strat.MDStrategy;
import strat.MDStrategyArray;
import strat.Strategy;
import strat.StrategyInfo.UndefinedReason;

/**
 * Explicit-state model checker for uncertain Markov decision prcoesses (UMDPs).
 */
public class UMDPModelChecker extends ProbModelChecker
{
	// MDPModelChecker in order to use e.g. precomputation algorithms
	protected MDPModelChecker mcMDP = null; 
	
	/**
	 * Create a new UMDPModelChecker, inherit basic state from parent (unless null).
	 */
	public UMDPModelChecker(PrismComponent parent) throws PrismException
	{
		super(parent);
		mcMDP = new MDPModelChecker(this);
		mcMDP.inheritSettings(this);
	}

	// Model checking functions

	@Override
	@SuppressWarnings("unchecked")
	protected StateValues checkProbPathFormulaLTL(Model<?> model, Expression expr, boolean qual, MinMax minMax, BitSet statesOfInterest) throws PrismException
	{
		// For min probabilities, need to negate the formula
		// (add parentheses to allow re-parsing if required)
		if (minMax.isMin()) {
			expr = Expression.Not(Expression.Parenth(expr.deepCopy()));
		}

		// Build product of UMDP and DA for the LTL formula, and do any required exports
		LTLModelChecker mcLtl = new LTLModelChecker(this);
		AcceptanceType[] allowedAcceptance = {
				AcceptanceType.BUCHI,
				AcceptanceType.RABIN,
				AcceptanceType.GENERALIZED_RABIN,
				AcceptanceType.REACH
		};
		// Strategy generation is not supported for all acceptance types
		if (getGenStrat()) {
			allowedAcceptance = mcLtl.restrictAcceptanceForStrategyGeneration(allowedAcceptance);
		}
		LTLModelChecker.LTLProduct<UMDP<Double>> product = mcLtl.constructDAProductForLTLFormula(this, (UMDP<Double>) model, expr, statesOfInterest, allowedAcceptance);
		doProductExports(product);

		// Find accepting states + compute reachability probabilities
		BitSet acc;
		int accStrat[] = null;
		if (product.getAcceptance() instanceof AcceptanceReach) {
			mainLog.println("\nSkipping accepting MEC computation since acceptance is defined via goal states...");
			acc = ((AcceptanceReach)product.getAcceptance()).getGoalStates();
		} else {
			mainLog.println("\nFinding accepting MECs...");
			// If required, generate strategy choices for accepting MECs: these need
			// to stay there, visiting accepting states, rather than being arbitrary
			if (getGenStrat()) {
				accStrat = new int[product.getProductModel().getNumStates()];
				Arrays.fill(accStrat, -1);
			}
			acc = mcLtl.findAcceptingECStates(product.getProductModel(), product.getAcceptance(), accStrat);
		}
		mainLog.println("\nComputing reachability probabilities...");
		UMDPModelChecker mcProduct = new UMDPModelChecker(this);
		mcProduct.inheritSettings(this);
		ModelCheckerResult res = mcProduct.computeReachProbs((UMDP<Double>) product.getProductModel(), acc, minMax.isMax() ? minMax : minMax.negate());
		StateValues probsProduct = StateValues.createFromArrayResult(res, product.getProductModel());

		// Subtract from 1 if we're model checking a negated formula for regular Pmin
		if (minMax.isMin()) {
			probsProduct.applyFunction(TypeDouble.getInstance(), v -> 1.0 - (double) v);
			probsProduct.setAccuracy(AccuracyFactory.complementOfProbs(probsProduct.getAccuracy()));
		}

		// Output vector over product, if required
		if (getExportProductVector()) {
			mainLog.println("\nExporting product solution vector matrix to file \"" + getExportProductVectorFilename() + "\"...");
			PrismFileLog out = new PrismFileLog(getExportProductVectorFilename());
			probsProduct.print(out, new StateExportOptions().setShowStates(false).setShowIndices(false));
			out.close();
		}

		// If a strategy was generated, lift it to the product and store
		// (using the choices for accepting MECs, if generated)
		if (res.strat != null) {
			MDStrategy<Double> stratProd = (MDStrategy<Double>) res.strat;
			if (accStrat != null) {
				stratProd = LTLModelChecker.combineStrategyChoices((UMDP<Double>) product.getProductModel(), stratProd, acc, accStrat);
			}
			Strategy<Double> stratProduct = new FMDStrategyProduct<>(product, stratProd);
			result.setStrategy(stratProduct);
		}

		// Mapping probabilities in the original model
		StateValues probs = product.projectToOriginalModel(probsProduct);
		probsProduct.clear();

		return probs;
	}

	@Override
	@SuppressWarnings("unchecked")
	protected StateValues checkProbPathFormulaCosafeLTL(Model<?> model, Expression expr, boolean qual, MinMax minMax, BitSet statesOfInterest) throws PrismException
	{
		// Build product of UMDP and DFA for the LTL formula, and do any required exports
		LTLModelChecker mcLtl = new LTLModelChecker(this);
		LTLModelChecker.LTLProduct<UMDP<Double>> product = mcLtl.constructDFAProductForCosafetyProbLTL(this, (UMDP<Double>) model, expr, statesOfInterest);
		doProductExports(product);
		
		// Find accepting states + compute reachability probabilities
		BitSet acc = ((AcceptanceReach)product.getAcceptance()).getGoalStates();
		mainLog.println("\nComputing reachability probabilities...");
		UMDPModelChecker mcProduct = new UMDPModelChecker(this);
		mcProduct.inheritSettings(this);
		ModelCheckerResult res = mcProduct.computeReachProbs(product.getProductModel(), acc, minMax);
		StateValues probsProduct = StateValues.createFromArrayResult(res, product.getProductModel());

		// Output vector over product, if required
		if (getExportProductVector()) {
				mainLog.println("\nExporting product solution vector matrix to file \"" + getExportProductVectorFilename() + "\"...");
				PrismFileLog out = new PrismFileLog(getExportProductVectorFilename());
				probsProduct.print(out, new StateExportOptions().setShowStates(false).setShowIndices(false));
				out.close();
		}

		// If a strategy was generated, lift it to the product and store
		if (res.strat != null) {
			Strategy<Double> stratProduct = new FMDStrategyProduct<>(product, (MDStrategy<Double>) res.strat);
			result.setStrategy(stratProduct);
		}
		
		// Mapping probabilities in the original model
		StateValues probs = product.projectToOriginalModel(probsProduct);
		probsProduct.clear();

		return probs;
	}
	
	@Override
	@SuppressWarnings("unchecked")
	protected StateValues checkRewardCoSafeLTL(Model<?> model, Rewards<?> modelRewards, Expression expr, MinMax minMax, BitSet statesOfInterest) throws PrismException
	{
		// Build product of UMDP and DFA for the LTL formula, convert rewards and do any required exports
		LTLModelChecker mcLtl = new LTLModelChecker(this);
		LTLModelChecker.LTLProduct<UMDP<Double>> product = mcLtl.constructDFAProductForCosafetyReward(this, (UMDP<Double>) model, expr, statesOfInterest);
		MDPRewards<Double> productRewards = ((MDPRewards<Double>) modelRewards).liftFromModel(product);
		doProductExports(product);

		// Find accepting states + compute reachability rewards
		BitSet acc = ((AcceptanceReach)product.getAcceptance()).getGoalStates();
		mainLog.println("\nComputing reachability rewards...");
		UMDPModelChecker mcProduct = new UMDPModelChecker(this);
		mcProduct.inheritSettings(this);
		ModelCheckerResult res = mcProduct.computeReachRewards(product.getProductModel(), productRewards, acc, minMax);
		StateValues rewardsProduct = StateValues.createFromArrayResult(res, product.getProductModel());
		
		// Output vector over product, if required
		if (getExportProductVector()) {
				mainLog.println("\nExporting product solution vector matrix to file \"" + getExportProductVectorFilename() + "\"...");
				PrismFileLog out = new PrismFileLog(getExportProductVectorFilename());
				rewardsProduct.print(out, new StateExportOptions().setShowStates(false).setShowIndices(false));
				out.close();
		}

		// If a strategy was generated, lift it to the product and store
		if (res.strat != null) {
			Strategy<Double> stratProduct = new FMDStrategyProduct<>(product, (MDStrategy<Double>) res.strat);
			result.setStrategy(stratProduct);
		}
		
		// Mapping rewards in the original model
		StateValues rewards = product.projectToOriginalModel(rewardsProduct);
		rewardsProduct.clear();
		
		return rewards;
	}
	
	// Numerical computation functions

	/**
	 * Compute next-state probabilities.
	 * i.e. compute the probability of being in a state in {@code target} in the next step.
	 * @param umdp The UMDP
	 * @param target Target states
	 * @param minMax Min/max info
	 */
	public ModelCheckerResult computeNextProbs(UMDP<Double> umdp, BitSet target, MinMax minMax) throws PrismException
	{
		long timer = System.currentTimeMillis();

		// Check for any zero lower probability bounds (not supported
		// since this approach assumes the graph structure remains static)
		umdp.checkLowerBoundsArePositive();
		
		// Store num states
		int n = umdp.getNumStates();
		PrimitiveIterator.OfInt statesAll = new IterableStateSet(n).iterator();

		// Create/initialise solution vector(s)
		double[] soln = Utils.bitsetToDoubleArray(target, n);
		double[] soln2 = new double[n];

		// Next-step probabilities
		umdp.mvMultUnc(soln, minMax, soln2, statesAll, null);

		// Return results
		ModelCheckerResult res = new ModelCheckerResult();
		res.accuracy = AccuracyFactory.boundedNumericalIterations();
		res.soln = soln2;
		res.numIters = 1;
		timer = System.currentTimeMillis() - timer;
		res.timeTaken = timer / 1000.0;
		return res;
	}

	/**
	 * Compute bounded reachability probabilities.
	 * i.e. compute the probability of reaching a state in {@code target} within k steps.
	 * @param umdp The UMDP
	 * @param target Target states
	 * @param k Bound
	 * @param minMax Min/max info
	 */
	public ModelCheckerResult computeBoundedReachProbs(UMDP<Double> umdp, BitSet target, int k, MinMax minMax) throws PrismException
	{
		return computeBoundedUntilProbs(umdp, null, target, k, minMax);
	}

	/**
	 * Compute bounded until probabilities.
	 * i.e. compute the probability of reaching a state in {@code target},
	 * within k steps, and while remaining in states in {@code remain}.
	 * @param umdp The UMDP
	 * @param remain Remain in these states (optional: null means "all")
	 * @param target Target states
	 * @param k Bound
	 * @param minMax Min/max info
	 */
	public ModelCheckerResult computeBoundedUntilProbs(UMDP<Double> umdp, BitSet remain, BitSet target, int k, MinMax minMax) throws PrismException
	{
		ModelCheckerResult res = null;
		BitSet unknown;
		int i, n, iters;
		double soln[], soln2[], tmpsoln[];
		long timer;
		int strat[] = null;
		FMDStrategyStep<Double> fmdStrat = null;

		// Start bounded probabilistic reachability
		timer = System.currentTimeMillis();
		mainLog.println("\nStarting bounded probabilistic reachability...");

		// Check for any zero lower probability bounds (not supported
		// since this approach assumes the graph structure remains static)
		umdp.checkLowerBoundsArePositive();
		
		// Store num states
		n = umdp.getNumStates();

		// Create solution vector(s)
		soln = new double[n];
		soln2 = new double[n];

		// If required, create/initialise strategy storage
		// Set choices to unknown, except for target states (objective satisfied)
		// and those outside target/remain (objective unsatisfiable)
		if (genStrat) {
			strat = new int[n];
			for (i = 0; i < n; i++) {
				strat[i] = target.get(i) ? UndefinedReason.SATISFIED.getCode() : (remain != null && !remain.get(i)) ? UndefinedReason.UNSATISFIABLE.getCode() : UndefinedReason.UNKNOWN.getCode();
			}
			fmdStrat = new FMDStrategyStep<>(umdp, k);
		}

		// Initialise solution vectors.
		for (i = 0; i < n; i++)
			soln[i] = soln2[i] = target.get(i) ? 1.0 : 0.0;

		// Determine set of states actually need to perform computation for
		unknown = new BitSet();
		unknown.set(0, n);
		unknown.andNot(target);
		if (remain != null)
			unknown.and(remain);
		IntSet unknownStates = IntSet.asIntSet(unknown);

		// Start iterations
		iters = 0;
		while (iters < k) {
			iters++;
			// Matrix-vector multiply and min/max ops
			umdp.mvMultUnc(soln, minMax, soln2, unknownStates.iterator(), strat);
			if (genStrat) {
				fmdStrat.setStepChoices(k - iters, strat);
			}
			// Swap vectors for next iter
			tmpsoln = soln;
			soln = soln2;
			soln2 = tmpsoln;
		}

		// Finished bounded probabilistic reachability
		timer = System.currentTimeMillis() - timer;
		mainLog.print("Bounded probabilistic reachability");
		mainLog.println(" took " + iters + " iterations and " + timer / 1000.0 + " seconds.");

		// Return results
		res = new ModelCheckerResult();
		res.soln = soln;
		res.lastSoln = soln2;
		res.accuracy = AccuracyFactory.boundedNumericalIterations();
		res.numIters = iters;
		res.timeTaken = timer / 1000.0;
		res.timePre = 0.0;
		if (genStrat) {
			res.strat = fmdStrat;
		}
		return res;
	}
	
	/**
	 * Compute reachability probabilities.
	 * i.e. compute the probability of reaching a state in {@code target}.
	 * @param umdp The UMDP
	 * @param target Target states
	 * @param minMax Min/max info
	 */
	public ModelCheckerResult computeReachProbs(UMDP<Double> umdp, BitSet target, MinMax minMax) throws PrismException
	{
		return computeReachProbs(umdp, null, target, minMax);
	}

	/**
	 * Compute until probabilities.
	 * i.e. compute the probability of reaching a state in {@code target}.
	 * @param umdp The UMDP
	 * @param remain Remain in these states (optional: null means "all")
	 * @param target Target states
	 * @param minMax Min/max info
	 */
	public ModelCheckerResult computeUntilProbs(UMDP<Double> umdp, BitSet remain, BitSet target, MinMax minMax) throws PrismException
	{
		return computeReachProbs(umdp, remain, target, minMax);
	}

	/**
	 * Compute reachability/until probabilities.
	 * i.e. compute the probability of reaching a state in {@code target},
	 * while remaining in those in {@code remain}.
	 * @param umdp The UMDP
	 * @param remain Remain in these states (optional: null means "all")
	 * @param target Target states
	 * @param minMax Min/max info
	 */
	public ModelCheckerResult computeReachProbs(UMDP<Double> umdp, BitSet remain, BitSet target, MinMax minMax) throws PrismException
	{
		int strat[] = null;
		// Switch to a supported method, if necessary
		IMDPSolnMethod imdpSolnMethod = this.imdpSolnMethod;
		switch (imdpSolnMethod)
		{
		case VALUE_ITERATION:
		case GAUSS_SEIDEL:
			break; // supported
		default:
			imdpSolnMethod = IMDPSolnMethod.GAUSS_SEIDEL;
			mainLog.printWarning("Switching to solution method \"" + imdpSolnMethod.fullName() + "\"");
		}

		// Start probabilistic reachability
		long timer = System.currentTimeMillis();
		mainLog.println("\nStarting probabilistic reachability...");

		// Check for any zero lower probability bounds (not supported
		// since this approach assumes the graph structure remains static)
		umdp.checkLowerBoundsArePositive();
		
		// Check for deadlocks in non-target state (because breaks e.g. prob1)
		umdp.checkForDeadlocks(target);

		// Store num states
		int n = umdp.getNumStates();

		// If required, create/initialise strategy storage
		// Set choices to unknown, except for target states (objective satisfied)
		// and those outside target/remain (objective unsatisfiable)
		if (genStrat) {
			strat = new int[n];
			for (int i = 0; i < n; i++) {
				strat[i] = target.get(i) ? UndefinedReason.SATISFIED.getCode() : (remain != null && !remain.get(i)) ? UndefinedReason.UNSATISFIABLE.getCode() : UndefinedReason.UNKNOWN.getCode();
			}
		}

		// Precomputation
		BitSet no, yes;
		if (precomp && prob0) {
			no = mcMDP.prob0(umdp, remain, target, minMax.isMin(), strat);
		} else {
			no = new BitSet();
			if (remain != null) {
				no.or(remain);
				no.or(target);
				no.flip(0, n);
			}
		}
		if (precomp && prob1) {
			yes = mcMDP.prob1(umdp, remain, target, minMax.isMin(), strat);
		} else {
			yes = (BitSet) target.clone();
		}

		// Print results of precomputation
		int numYes = yes.cardinality();
		int numNo = no.cardinality();
		mainLog.println("target=" + target.cardinality() + ", yes=" + numYes + ", no=" + numNo + ", maybe=" + (n - (numYes + numNo)));

		// If still required, store strategy for no/yes (0/1) states.
		// This is just for the cases max=0 and min=1, where any choice suffices:
		// for min=1, all choices are equally good (arbitrary), for max=0
		// the target can no longer be reached (unsatisfiable)
		// (also, states outside target/remain are unsatisfiable, whatever precomputation did)
		if (genStrat) {
			if (minMax.isMin()) {
				for (int i = yes.nextSetBit(0); i >= 0; i = yes.nextSetBit(i + 1)) {
					if (!target.get(i))
						strat[i] = UndefinedReason.ARBITRARY.getCode();
				}
			} else {
				for (int i = no.nextSetBit(0); i >= 0; i = no.nextSetBit(i + 1)) {
					strat[i] = UndefinedReason.UNSATISFIABLE.getCode();
				}
			}
			if (remain != null) {
				for (int i = remain.nextClearBit(0); i < n; i = remain.nextClearBit(i + 1)) {
					if (!target.get(i))
						strat[i] = UndefinedReason.UNSATISFIABLE.getCode();
				}
			}
		}

		// Start value iteration
		timer = System.currentTimeMillis();
		String sMinMax = minMax.isMin() ? "min" : "max";
		sMinMax += minMax.isMinUnc() ? "min" : "max";
		mainLog.println("Starting value iteration (" + sMinMax + ")...");

		// Store num states
		n = umdp.getNumStates();

		// Initialise solution vectors
		double[] init = new double[n];
		for (int i = 0; i < n; i++)
			init[i] = yes.get(i) ? 1.0 : no.get(i) ? 0.0 : 0.0;

		// Determine set of states actually need to compute values for
		BitSet unknown = new BitSet();
		unknown.set(0, n);
		unknown.andNot(yes);
		unknown.andNot(no);

		// Compute probabilities (if needed)
		ModelCheckerResult res;
		if (numYes + numNo < n) {
			IterationMethod iterationMethod = null;
			switch (imdpSolnMethod) {
			case VALUE_ITERATION:
				iterationMethod = new IterationMethodPower(termCrit == TermCrit.ABSOLUTE, termCritParam);
				break;
			case GAUSS_SEIDEL:
				iterationMethod = new IterationMethodGS(termCrit == TermCrit.ABSOLUTE, termCritParam, false);
				break;
			default:
				throw new PrismException("Unknown solution method " + imdpSolnMethod.fullName());
			}
			IterationMethod.IterationValIter iterationReachProbs = iterationMethod.forMvMultMinMaxUnc(umdp, minMax, strat);
			iterationReachProbs.init(init);
			IntSet unknownStates = IntSet.asIntSet(unknown);
			String description = sMinMax + ", with " + iterationMethod.getDescriptionShort();
			res = iterationMethod.doValueIteration(this, description, iterationReachProbs, unknownStates, timer, null);
		} else {
			res = new ModelCheckerResult();
			res.soln = Utils.bitsetToDoubleArray(yes, n);
			res.accuracy = AccuracyFactory.doublesFromQualitative();
		}
		
		// Store strategy
		if (genStrat) {
			res.strat = new MDStrategyArray<>(umdp, strat);
		}
		
		// Finished probabilistic reachability
		timer = System.currentTimeMillis() - timer;
		mainLog.println("Probabilistic reachability took " + timer / 1000.0 + " seconds.");

		// Update time taken
		res.timeTaken = timer / 1000.0;

		return res;
	}

	/**
	 * Compute total expected rewards, i.e., R=?[ C ].
	 * @param umdp The UMDP
	 * @param umdpRewards The rewards
	 * @param minMax Min/max info (strategy and uncertainty)
	 */
	public ModelCheckerResult computeTotalRewards(UMDP<Double> umdp, MDPRewards<Double> umdpRewards, MinMax minMax) throws PrismException
	{
		return computeTotalRewards(umdp, umdpRewards, minMax, 1.0);
	}

	/**
	 * Compute total expected rewards, i.e., R=?[ C ].
	 * @param umdp The UMDP
	 * @param umdpRewards The rewards
	 * @param minMax Min/max info (strategy and uncertainty)
	 * @param disc Discount factor for future rewards (1.0 = no discounting)
	 */
	public ModelCheckerResult computeTotalRewards(UMDP<Double> umdp, MDPRewards<Double> umdpRewards, MinMax minMax, double disc) throws PrismException
	{
		if (disc < 1.0) {
			// Discounting guarantees finite values everywhere, regardless of
			// end-component structure, so we can go directly to (discounted)
			// value iteration.
			return computeTotalRewardsDiscounted(umdp, umdpRewards, minMax, disc);
		} else if (minMax.isMin()) {
			return computeTotalRewardsMin(umdp, umdpRewards, minMax);
		} else {
			return computeTotalRewardsMax(umdp, umdpRewards, minMax);
		}
	}

	/**
	 * Compute total expected rewards, using max strategy choices (isMax()).
	 * <br>
	 * Since interval lower bounds are required to be positive (see
	 * {@link UMDP#checkLowerBoundsArePositive}), the set of possible
	 * successors of a choice is fixed regardless of how uncertainty is
	 * resolved, so end components (and which of them contain a positive
	 * reward) can be identified exactly as for (non-uncertain) MDPs: any
	 * state that can reach such an end component with positive probability
	 * has infinite value, since a strategy can be chosen (favouring
	 * reaching, then cycling within, that end component) that revisits the
	 * positive reward infinitely often.
	 * @param umdp The UMDP
	 * @param umdpRewards The rewards
	 * @param minMax Min/max info (strategy and uncertainty)
	 */
	public ModelCheckerResult computeTotalRewardsMax(UMDP<Double> umdp, MDPRewards<Double> umdpRewards, MinMax minMax) throws PrismException
	{
		ModelCheckerResult res;
		int strat[] = null;
		long timer = System.currentTimeMillis();
		mainLog.println("\nStarting total reward computation (max)...");

		int n = umdp.getNumStates();

		if (genStrat) {
			strat = new int[n];
			for (int i = 0; i < n; i++) {
				strat[i] = -1;
			}
		}

		// Find end components containing a positive reward
		// (and, for strategy generation, store a choice that gains positive reward and stays in it)
		BitSet positiveECs = mcMDP.findPositiveECStates(umdp, umdpRewards, strat);
		mainLog.print("States in positive end components: " + positiveECs.cardinality() + "\n");

		// Find states with infinite reward (those reach a positive end component with prob > 0).
		// This is purely structural (independent of how uncertainty is resolved).
		BitSet inf = mcMDP.prob0(umdp, null, positiveECs, false, strat);
		inf.flip(0, n);
		mainLog.println("inf=" + inf.cardinality() + ", maybe=" + (n - inf.cardinality()));

		// For strategy generation, the choices for states in positive ECs were generated above;
		// for other "inf" states, move towards these (with positive probability)
		if (genStrat) {
			MDPModelChecker.addAttractorChoices(umdp, (BitSet) positiveECs.clone(), inf, null, strat, preRel ? umdp.getPredecessorRelation(this, true) : null);
		}

		res = computeTotalRewardsNumeric(umdp, umdpRewards, minMax, inf, strat, 1.0);

		if (genStrat) {
			res.strat = new MDStrategyArray<>(umdp, strat);
		}

		// Finished total reward computation
		timer = System.currentTimeMillis() - timer;
		mainLog.println("Total reward computation took " + timer / 1000.0 + " seconds.");
		res.timeTaken = timer / 1000.0;

		return res;
	}

	/**
	 * Compute discounted total expected rewards.
	 * Discounting guarantees finite values everywhere, regardless of
	 * end-component structure, so no precomputation is needed.
	 * @param umdp The UMDP
	 * @param umdpRewards The rewards
	 * @param minMax Min/max info (strategy and uncertainty)
	 * @param disc Discount factor applied to future rewards
	 */
	protected ModelCheckerResult computeTotalRewardsDiscounted(UMDP<Double> umdp, MDPRewards<Double> umdpRewards, MinMax minMax, double disc) throws PrismException
	{
		ModelCheckerResult res;
		int strat[] = null;
		long timer = System.currentTimeMillis();
		mainLog.println("\nStarting total reward computation (discount=" + disc + ")...");

		int n = umdp.getNumStates();
		if (genStrat) {
			strat = new int[n];
			for (int i = 0; i < n; i++) {
				strat[i] = -1;
			}
		}

		res = computeTotalRewardsNumeric(umdp, umdpRewards, minMax, new BitSet(), strat, disc);

		if (genStrat) {
			res.strat = new MDStrategyArray<>(umdp, strat);
		}

		// Finished total reward computation
		timer = System.currentTimeMillis() - timer;
		mainLog.println("Total reward computation took " + timer / 1000.0 + " seconds.");
		res.timeTaken = timer / 1000.0;

		return res;
	}

	/**
	 * Numerical part of a total expected reward computation, once states
	 * with infinite value {@code inf} are known, using value iteration or Gauss-Seidel.
	 * @param umdp The UMDP
	 * @param umdpRewards The rewards
	 * @param minMax Min/max info (strategy and uncertainty)
	 * @param inf States with infinite value
	 * @param strat Storage for (memoryless) strategy choice indices (ignored if null)
	 * @param disc Discount factor for future rewards (1.0 = no discounting)
	 */
	protected ModelCheckerResult computeTotalRewardsNumeric(UMDP<Double> umdp, MDPRewards<Double> umdpRewards, MinMax minMax, BitSet inf, int strat[], double disc) throws PrismException
	{
		ModelCheckerResult res;
		int n = umdp.getNumStates();

		// Start value iteration
		// (separate timer: the overall one reported by the caller also covers any precomputation)
		long timerValIter = System.currentTimeMillis();
		String sMinMax = minMax.isMin() ? "min" : "max";
		sMinMax += minMax.isMinUnc() ? "min" : "max";
		if (disc < 1.0) {
			sMinMax += ", discount=" + disc;
		}
		mainLog.println("Starting value iteration (" + sMinMax + ")...");

		double[] init = new double[n];
		for (int i = 0; i < n; i++)
			init[i] = inf.get(i) ? Double.POSITIVE_INFINITY : 0.0;

		BitSet unknown = new BitSet();
		unknown.set(0, n);
		unknown.andNot(inf);

		if (inf.cardinality() < n) {
			IMDPSolnMethod imdpSolnMethod = this.imdpSolnMethod;
			switch (imdpSolnMethod) {
			case VALUE_ITERATION:
			case GAUSS_SEIDEL:
				break; // supported
			default:
				imdpSolnMethod = IMDPSolnMethod.GAUSS_SEIDEL;
				mainLog.printWarning("Switching to solution method \"" + imdpSolnMethod.fullName() + "\"");
			}
			IterationMethod iterationMethod;
			switch (imdpSolnMethod) {
			case VALUE_ITERATION:
				iterationMethod = new IterationMethodPower(termCrit == TermCrit.ABSOLUTE, termCritParam);
				break;
			case GAUSS_SEIDEL:
				iterationMethod = new IterationMethodGS(termCrit == TermCrit.ABSOLUTE, termCritParam, false);
				break;
			default:
				throw new PrismException("Unknown solution method " + imdpSolnMethod.fullName());
			}
			IterationMethod.IterationValIter iterationReachRewards = iterationMethod.forMvMultRewMinMaxUnc(umdp, umdpRewards, minMax, strat, disc);
			iterationReachRewards.init(init);
			IntSet unknownStates = IntSet.asIntSet(unknown);
			String description = sMinMax + ", with " + iterationMethod.getDescriptionShort();
			res = iterationMethod.doValueIteration(this, description, iterationReachRewards, unknownStates, timerValIter, null);
		} else {
			res = new ModelCheckerResult();
			res.soln = Utils.bitsetToDoubleArray(inf, n, Double.POSITIVE_INFINITY);
			res.accuracy = AccuracyFactory.doublesFromQualitative();
		}
		return res;
	}

	/**
	 * Compute total expected rewards, using min strategy choices (isMin()).
	 * <br>
	 * Reduced to an expected reachability reward computation, with target Z =
	 * the union of "zero-reward" states from which the minimiser can choose
	 * actions that keep the process within Z forever, without ever seeing
	 * another reward. Reaching Z is then equivalent to having value 0 from
	 * then on, so R[C] = R[F Z]; this also gives correct handling of states
	 * with infinite value "for free", via the existing Prob1-based
	 * precomputation already used by {@link #computeReachRewards}.
	 * @param umdp The UMDP
	 * @param umdpRewards The rewards
	 * @param minMax Min/max info (strategy and uncertainty)
	 */
	public ModelCheckerResult computeTotalRewardsMin(UMDP<Double> umdp, MDPRewards<Double> umdpRewards, MinMax minMax) throws PrismException
	{
		mainLog.println("\nStarting total reward computation (min)...");
		BitSet z = computeZeroRewardSafeStates(umdp, umdpRewards);
		mainLog.println("States in zero-reward safe region: " + z.cardinality());
		ModelCheckerResult res = computeReachRewards(umdp, umdpRewards, z, minMax);
		// If a strategy was generated, the states in Z are targets, where any choice
		// is considered fine; but here the strategy needs to stay in Z, without gaining reward
		if (res.strat != null) {
			res.strat = MDPModelChecker.addZeroRewardStayChoices(umdp, umdpRewards, z, (MDStrategy<Double>) res.strat);
		}
		return res;
	}

	/**
	 * Compute the maximal set of states from which the minimiser can choose
	 * (zero-reward) actions that keep the process within the set forever,
	 * without ever seeing a positive reward. As with the end component
	 * computation for the max case, this is purely structural, independent
	 * of how uncertainty is resolved (interval lower bounds are required to
	 * be positive). Used to reduce (min-strategy) total reward to a
	 * reachability reward computation.
	 * @param umdp The UMDP
	 * @param umdpRewards The rewards
	 */
	protected BitSet computeZeroRewardSafeStates(UMDP<Double> umdp, MDPRewards<Double> umdpRewards)
	{
		int n = umdp.getNumStates();
		BitSet z = new BitSet(n);
		for (int s = 0; s < n; s++) {
			if (umdpRewards.getStateReward(s) == 0) {
				z.set(s);
			}
		}
		boolean done = false;
		while (!done) {
			BitSet zNext = new BitSet(n);
			for (int s = z.nextSetBit(0); s >= 0; s = z.nextSetBit(s + 1)) {
				for (int choice = 0, numChoices = umdp.getNumChoices(s); choice < numChoices; choice++) {
					if (umdpRewards.getTransitionReward(s, choice) == 0 && umdp.allSuccessorsInSet(s, choice, z)) {
						zNext.set(s);
						break;
					}
				}
			}
			done = zNext.equals(z);
			z = zNext;
		}
		return z;
	}

	/**
	 * Compute expected reachability rewards.
	 * i.e. compute the min/max reward accumulated to reach a state in {@code target}.
	 * @param umdp The UMDP
	 * @param umdpRewards The rewards
	 * @param target Target states
	 * @param minMax Min/max info
	 */
	public ModelCheckerResult computeReachRewards(UMDP<Double> umdp, MDPRewards<Double> umdpRewards, BitSet target, MinMax minMax) throws PrismException
	{
		int strat[] = null;
		// Switch to a supported method, if necessary
		IMDPSolnMethod imdpSolnMethod = this.imdpSolnMethod;
		switch (imdpSolnMethod)
		{
		case VALUE_ITERATION:
		case GAUSS_SEIDEL:
			break; // supported
		default:
			imdpSolnMethod = IMDPSolnMethod.GAUSS_SEIDEL;
			mainLog.printWarning("Switching to solution method \"" + imdpSolnMethod.fullName() + "\"");
		}

		// Start probabilistic reachability
		long timer = System.currentTimeMillis();
		mainLog.println("\nStarting expected reachability...");

		// Check for any zero lower probability bounds (not supported
		// since this approach assumes the graph structure remains static)
		umdp.checkLowerBoundsArePositive();
		
		// Check for deadlocks in non-target state (because breaks e.g. prob1)
		umdp.checkForDeadlocks(target);

		// Store num states
		int n = umdp.getNumStates();

		// If required, create/initialise strategy storage
		// Set choices to unknown, except for target states (objective satisfied)
		if (genStrat) {
			strat = new int[n];
			for (int i = 0; i < n; i++) {
				strat[i] = target.get(i) ? UndefinedReason.SATISFIED.getCode() : UndefinedReason.UNKNOWN.getCode();
			}
		}
		
		// Precomputation (not optional)
		BitSet inf = mcMDP.prob1(umdp, null, target, !minMax.isMin(), strat);
		inf.flip(0, n);

		// Print results of precomputation
		int numTarget = target.cardinality();
		int numInf = inf.cardinality();
		mainLog.println("target=" + numTarget + ", inf=" + numInf + ", rest=" + (n - (numTarget + numInf)));

		// If required, generate strategy for "inf" states.
		if (genStrat) {
			if (minMax.isMin()) {
				// If min reward is infinite, all choices give infinity
				// So the choice can be arbitrary
				for (int i = inf.nextSetBit(0); i >= 0; i = inf.nextSetBit(i + 1)) {
					strat[i] = UndefinedReason.ARBITRARY.getCode();
				}
			} else {
				// If max reward is infinite, there is at least one choice giving infinity,
				// i.e., avoiding the target with positive probability
				mcMDP.addStrategyChoicesForInfStates(umdp, inf, strat);
			}
		}

		// Start value iteration
		timer = System.currentTimeMillis();
		String sMinMax = minMax.isMin() ? "min" : "max";
		sMinMax += minMax.isMinUnc() ? "min" : "max";
		mainLog.println("Starting value iteration (" + sMinMax + ")...");

		// Store num states
		n = umdp.getNumStates();

		// Initialise solution vectors
		double[] init = new double[n];
		for (int i = 0; i < n; i++)
			init[i] = target.get(i) ? 0.0 : inf.get(i) ? Double.POSITIVE_INFINITY : 0.0;

		// Determine set of states actually need to compute values for
		BitSet unknown = new BitSet();
		unknown.set(0, n);
		unknown.andNot(target);
		unknown.andNot(inf);

		// Compute probabilities (if needed)
		ModelCheckerResult res;
		if (numTarget + numInf < n) {
			IterationMethod iterationMethod = null;
			switch (imdpSolnMethod) {
			case VALUE_ITERATION:
				iterationMethod = new IterationMethodPower(termCrit == TermCrit.ABSOLUTE, termCritParam);
				break;
			case GAUSS_SEIDEL:
				iterationMethod = new IterationMethodGS(termCrit == TermCrit.ABSOLUTE, termCritParam, false);
				break;
			default:
				throw new PrismException("Unknown solution method " + imdpSolnMethod.fullName());
			}
			IterationMethod.IterationValIter iterationReachProbs = iterationMethod.forMvMultRewMinMaxUnc(umdp, umdpRewards, minMax, strat);
			iterationReachProbs.init(init);
			IntSet unknownStates = IntSet.asIntSet(unknown);
			String description = sMinMax + ", with " + iterationMethod.getDescriptionShort();
			res = iterationMethod.doValueIteration(this, description, iterationReachProbs, unknownStates, timer, null);
		} else {
			res = new ModelCheckerResult();
			res.soln = Utils.bitsetToDoubleArray(inf, n, Double.POSITIVE_INFINITY);
			res.accuracy = AccuracyFactory.doublesFromQualitative();
		}
		
		// Store strategy
		if (genStrat) {
			res.strat = new MDStrategyArray<>(umdp, strat);
		}
		
		// Finished probabilistic reachability
		timer = System.currentTimeMillis() - timer;
		mainLog.println("Probabilistic reachability took " + timer / 1000.0 + " seconds.");

		// Update time taken
		res.timeTaken = timer / 1000.0;

		return res;
	}
	
	/**
	 * Simple test program.
	 */
	public static void main(String args[])
	{
		try {
			UMDPModelChecker mc = new UMDPModelChecker(null);
			Evaluator<Interval<Double>> eval = Evaluator.forDoubleInterval();
			IMDPSimple<Double> imdp = new IMDPSimple<>();
			imdp.setIntervalEvaluator(eval);
			imdp.addState();
			imdp.addState();
			imdp.addState();
			imdp.addInitialState(0);
			Distribution<Interval<Double>> distr;
			distr = new Distribution<>(eval);
			distr.add(1, new Interval<Double>(0.2, 0.4));
			distr.add(2, new Interval<Double>(0.6, 0.8));
			imdp.addActionLabelledChoice(0, distr, "a");
			distr = new Distribution<>(eval);
			distr.add(1, new Interval<Double>(0.1, 0.3));
			distr.add(2, new Interval<Double>(0.7, 0.9));
			imdp.addActionLabelledChoice(0, distr, "b");
			imdp.findDeadlocks(true);
			imdp.exportToDotFile("imdp.dot");
			BitSet target = new BitSet();
			target.set(2);
			ModelCheckerResult res;
			res = mc.computeReachProbs(imdp, target, MinMax.min().setMinUnc(true));
			System.out.println("minmin: " + res.soln[0]);
			res = mc.computeReachProbs(imdp, target, MinMax.min().setMinUnc(false));
			System.out.println("minmax: " + res.soln[0]);
			res = mc.computeReachProbs(imdp, target, MinMax.max().setMinUnc(true));
			System.out.println("maxmin: " + res.soln[0]);
			res = mc.computeReachProbs(imdp, target, MinMax.max().setMinUnc(false));
			System.out.println("maxmax: " + res.soln[0]);
		} catch (PrismException e) {
			System.out.println(e);
		}
	}
}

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

package simulator;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import parser.EvaluateContext;
import parser.EvaluateContextState;
import parser.EvaluateContextStateAndNextState;
import parser.FactoredUpdate;
import parser.State;
import parser.VarList;
import parser.ast.Command;
import parser.ast.DeclarationInt;
import parser.ast.Expression;
import parser.ast.Module;
import parser.ast.ModulesFile;
import parser.ast.ExpressionAssignment;
import parser.type.TypeClock;
import prism.Evaluator;
import prism.ModelType;
import prism.PrismComponent;
import prism.PrismException;
import prism.PrismLangException;
import prism.PrismSettings;

public class Updater<Value> extends PrismComponent
{
	// Evaluator for values/states
	public Evaluator<Value> eval;
	
	// Evaluation context for expressions
	protected EvaluateContextState ec;
	
	// Settings:
	// Do we check that probabilities sum to 1?
	protected boolean doProbChecks = true;
	
	// Info on model being explored
	protected ModulesFile modulesFile;
	protected ModelType modelType;
	protected int numModules;
	protected VarList varList;
	// Synchronising action info
	protected List<String> synchs;
	protected int numSynchs;
	protected int synchModuleCounts[];
	// Model info/stats
	protected int numRewardStructs;
	// For real-time models, info about which vars are clocks (bitset over variable indices)
	protected BitSet clockVars;
	// The update of each command (indexed by module, then command), in factored form;
	// computed on first use, then reused
	protected FactoredUpdate[][] commandUpdates;
	// For assignments whose values refer to primed variables (in any command), the variables each refers to primed
	protected Map<ExpressionAssignment, BitSet> primedReads = new IdentityHashMap<>();
	
	// Temporary storage:

	// Number of outcomes (with nonzero probability/rate) added to choices so far
	protected long numOutcomesAdded = 0;
	// Element i,j of updateLists is a list of the updates from module i labelled with action j
	// (where j=0 denotes independent, otherwise 1-indexed action label)
	protected List<List<List<FactoredUpdate>>> updateLists;
	// Bit j of enabledSynchs is set iff action j is currently enabled
	// (where j=0 denotes independent, otherwise 1-indexed action label)
	protected BitSet enabledSynchs;
	// Element j of enabledModules is a BitSet showing modules which enable action j
	// (where j=0 denotes independent, otherwise 1-indexed action label)
	protected BitSet enabledModules[];
	// Global variables
	protected BitSet globalVars;
	// For real-time models, the guards over clock variables attached to (some) updates
	protected Map<FactoredUpdate,Expression> clockGuards;
	
	// Composition of the modules specified by system...endsystem, if present (null if not)
	protected SystemComposition systemComposition;

	public Updater(ModulesFile modulesFile, VarList varList, Evaluator<Value> eval)
	{
		this(modulesFile, varList, eval, null);
	}
	
	public Updater(ModulesFile modulesFile, VarList varList, Evaluator<Value> eval, PrismComponent parent)
	{
		// Store some settings
		doProbChecks = parent.getSettings().getBoolean(PrismSettings.PRISM_DO_PROB_CHECKS);
		
		// Get info from model
		this.modulesFile = modulesFile;
		modelType = modulesFile.getModelType();
		numModules = modulesFile.getNumModules();
		synchs = modulesFile.getSynchs();
		numSynchs = synchs.size();
		numRewardStructs = modulesFile.getNumRewardStructs();
		this.varList = varList;

		// Store info about which vars are global
		globalVars = new BitSet();
		for (int v = 0; v < varList.getNumVars(); v++) {
			if (varList.getModule(v) == -1) {
				globalVars.set(v);
			}
		}

		// Store evaluator
		this.eval = eval;
		
		// Create evaluate context for re-use
		ec = new EvaluateContextState(modulesFile.getConstantValues(), new State(modulesFile.getNumVars()));
		ec.setEvaluationMode(eval.evalMode());
		
		// For real-time models, store info about which vars are clocks
		if (modelType.realTime()) {
			int numVars = varList.getNumVars();
			clockVars = new BitSet();
			for (int v = 0; v < numVars; v++) {
				if (varList.getType(v) instanceof TypeClock) {
					clockVars.set(v);
				}
			}
		}

		// Compute count of number of modules using each synch action
		// First, compute and cache the synch actions for each of the modules
		List<HashSet<String>> synchsPerModule = new ArrayList<HashSet<String>>(numModules);
		for (int i = 0; i < numModules; i++) {
			synchsPerModule.add(new HashSet<String>(modulesFile.getModule(i).getAllSynchs()));
		}
		// Second, do the counting
		synchModuleCounts = new int[numSynchs];
		for (int j = 0; j < numSynchs; j++) {
			synchModuleCounts[j] = 0;
			String s = synchs.get(j);
			for (int i = 0; i < numModules; i++) {
				if (synchsPerModule.get(i).contains(s))
					synchModuleCounts[j]++;
			}
		}

		// Build lists/bitsets for later use
		updateLists = new ArrayList<>(numModules);
		for (int i = 0; i < numModules; i++) {
			updateLists.add(new ArrayList<>(numSynchs + 1));
			for (int j = 0; j < numSynchs + 1; j++) {
				updateLists.get(i).add(new ArrayList<>());
			}
		}
		enabledSynchs = new BitSet(numSynchs + 1);
		enabledModules = new BitSet[numSynchs + 1];
		for (int j = 0; j < numSynchs + 1; j++) {
			enabledModules[j] = new BitSet(numModules);
		}
		clockGuards = new HashMap<>();
		commandUpdates = new FactoredUpdate[numModules][];
		for (int i = 0; i < numModules; i++) {
			commandUpdates[i] = new FactoredUpdate[modulesFile.getModule(i).getNumCommands()];
		}
		if (modulesFile.getSystemDefn() != null) {
			systemComposition = SystemComposition.create(modulesFile.getSystemDefn(), modulesFile);
		}
	}

	/**
	 * Get the update of command i of module m, in factored form (computed once, then reused).
	 */
	protected FactoredUpdate getCommandUpdate(int m, int i) throws PrismLangException
	{
		FactoredUpdate fu = commandUpdates[m][i];
		if (fu == null) {
			fu = commandUpdates[m][i] = new FactoredUpdate(modulesFile.getModule(m).getCommand(i));
			primedReads.putAll(fu.getPrimedReadsOfAssignments());
		}
		return fu;
	}

	/**
	 * Determine the set of outgoing transitions from state 'state' and store in 'transitionList'.
	 * @param state State from which to explore
	 * @param transitionList TransitionList object in which to store result
	 */
	public void calculateTransitions(State state, TransitionList<Value> transitionList) throws PrismException
	{
		List<ChoiceListFlexi<Value>> chs;
		int i, j, k, l, n, count;

		// Clear lists/bitsets
		transitionList.clear();
		for (i = 0; i < numModules; i++) {
			for (j = 0; j < numSynchs + 1; j++) {
				updateLists.get(i).get(j).clear();
			}
		}
		enabledSynchs.clear();
		for (i = 0; i < numSynchs + 1; i++) {
			enabledModules[i].clear();
		}
		clockGuards.clear();

		// Calculate the available updates for each module/action
		// (update information in updateLists, clockGuards, enabledSynchs and enabledModules)
		for (i = 0; i < numModules; i++) {
			calculateUpdatesForModule(i, state);
		}
		//System.out.println("updateLists: " + updateLists);

		// If the composition of modules is specified with system...endsystem, these are combined differently
		if (systemComposition != null) {
			calculateTransitionsSystem(state, transitionList);
			normaliseTransitionsDTMC(transitionList);
			checkTransitionsIDTMC(transitionList, state);
			return;
		}

		// Add independent transitions for each (enabled) module to list
		for (i = enabledModules[0].nextSetBit(0); i >= 0; i = enabledModules[0].nextSetBit(i + 1)) {
			for (FactoredUpdate ups : updateLists.get(i).get(0)) {
				ChoiceListFlexi<Value> ch = processUpdatesAndCreateNewChoice(-(i + 1), ups, state);
				if (ch.size() > 0)
					transitionList.add(ch);
			}
		}
		// Add synchronous transitions to list
		chs = new ArrayList<ChoiceListFlexi<Value>>();
		for (i = enabledSynchs.nextSetBit(1); i >= 0; i = enabledSynchs.nextSetBit(i + 1)) {
			chs.clear();
			// Check counts to see if this action is blocked by some module
			if (enabledModules[i].cardinality() < synchModuleCounts[i - 1])
				continue;
			// If not, check for cyclic dependencies, and that at most one module assigns each global variable
			checkNoCyclesForSynch(i, state);
			checkNoGlobalConflicts(i, state);
			// Then proceed...
			for (j = enabledModules[i].nextSetBit(0); j >= 0; j = enabledModules[i].nextSetBit(j + 1)) {
				count = updateLists.get(j).get(i).size();
				// Case where there is only 1 Updates for this module
				if (count == 1) {
					FactoredUpdate ups = updateLists.get(j).get(i).get(0);
					// Case where this is the first Choice created
					if (chs.size() == 0) {
						ChoiceListFlexi<Value> ch = processUpdatesAndCreateNewChoice(i, ups, state);
						if (ch.size() > 0)
							chs.add(ch);
					}
					// Case where there are existing Choices
					else {
						// Product with all existing choices
						for (ChoiceListFlexi<Value> ch : chs) {
							processUpdatesAndAddToProduct(ups, state, ch);
						}
					}
				}
				// Case where there are multiple Updates (i.e. local nondeterminism)
				else {
					// Case where there are no existing choices
					if (chs.size() == 0) {
						for (FactoredUpdate ups : updateLists.get(j).get(i)) {
							ChoiceListFlexi<Value> ch = processUpdatesAndCreateNewChoice(i, ups, state);
							if (ch.size() > 0)
								chs.add(ch);
						}
					}
					// Case where there are existing Choices
					else {
						// Duplicate (count-1 copies of) current Choice list
						n = chs.size();
						for (k = 0; k < count - 1; k++)
							for (l = 0; l < n; l++)
								chs.add(new ChoiceListFlexi<Value>(chs.get(l)));
						// Products with existing choices
						for (k = 0; k < count; k++) {
							FactoredUpdate ups = updateLists.get(j).get(i).get(k);
							for (l = 0; l < n; l++) {
								processUpdatesAndAddToProduct(ups, state, chs.get(k * n + l));
							}
						}
					}
				}
			}
			// Add all new choices to transition list
			for (ChoiceListFlexi<Value> ch : chs) {
				transitionList.add(ch);
			}
		}
		
		normaliseTransitionsDTMC(transitionList);
		checkTransitionsIDTMC(transitionList, state);
	
		// Check validity of the computed transitions
		// (not needed currently)
		//transitionList.checkValid(modelType);
		
		//System.out.println(transitionList);
	}
	
	// Private helpers
	
	/**
	 * For a DTMC, normalise across all transitions.
	 * This is partly to handle "local nondeterminism"
	 * and also to handle any dubious trickery done by disabling probability checks
	 */
	private void normaliseTransitionsDTMC(TransitionList<Value> transitionList)
	{
		if (modelType == ModelType.DTMC) {
			Value probSum = transitionList.getProbabilitySum();
			transitionList.scaleProbabilitiesBy(eval.divide(eval.one(), probSum));
		}
	}
	
	/**
	 * For an IDTMC, check that there is at most one choice in state {@code state}:
	 * a choice between several commands has no meaning (yet).
	 */
	private void checkTransitionsIDTMC(TransitionList<Value> transitionList, State state) throws PrismException
	{
		if (modelType == ModelType.IDTMC && transitionList.getNumChoices() > 1) {
			throw new PrismException("More than one command is enabled in state " + state.toString(modulesFile) + ", which is not allowed in an IDTMC");
		}
	}
	
	/**
	 * Determine the set of outgoing transitions from state {@code state} and store in {@code transitionList},
	 * for a model with system...endsystem, based on the available updates for each module/action (in updateLists).
	 */
	private void calculateTransitionsSystem(State state, TransitionList<Value> transitionList) throws PrismLangException
	{
		List<List<List<FactoredUpdate>>> available = systemComposition.compose(updateLists);
		for (int j = 0; j < numSynchs + 1; j++) {
			for (List<FactoredUpdate> updates : available.get(j)) {
				// Unlabelled transitions (including hidden ones) are attributed to the (first) module
				Command first = updates.get(0).getCommand();
				int moduleOrActionIndex = j == 0 ? -(modulesFile.getModuleIndex(first.getParent().getName()) + 1) : j;
				transitionList.add(createChoice(moduleOrActionIndex, updates, () -> "when synchronising on " + getSynchNames(updates), state));
			}
		}
	}
	
	/**
	 * Get the action(s) of some commands, as written in them, i.e., before any renaming or hiding.
	 */
	private static String getSynchNames(List<FactoredUpdate> updates)
	{
		return updates.stream().map(ups -> "\"" + ups.getCommand().getSynch() + "\"").distinct().collect(Collectors.joining(", "));
	}
	
	/**
	 * Check that no global variable is assigned by enabled commands of two different modules
	 * that synchronise on the {@code i}th (1-indexed) action. This depends only on the commands,
	 * not on which part of their updates is used, i.e., a command assigns all variables that appear primed
	 * on the left-hand side of an assignment in it.
	 */
	private void checkNoGlobalConflicts(int i, State state) throws PrismLangException
	{
		if (globalVars.isEmpty()) {
			return;
		}
		// Global variables assigned by the modules so far
		BitSet assigned = new BitSet();
		for (int m = enabledModules[i].nextSetBit(0); m >= 0; m = enabledModules[i].nextSetBit(m + 1)) {
			BitSet assignedByModule = new BitSet();
			for (FactoredUpdate ups : updateLists.get(m).get(i)) {
				BitSet assignedByCommand = ups.getRoot().getAssigned();
				if (assignedByCommand.intersects(assigned)) {
					BitSet both = (BitSet) assignedByCommand.clone();
					both.and(assigned);
					int v = both.nextSetBit(0);
					// Find the other module
					int m2 = enabledModules[i].nextSetBit(0);
					while (updateLists.get(m2).get(i).stream().noneMatch(u -> u.getRoot().getAssigned().get(v))) {
						m2 = enabledModules[i].nextSetBit(m2 + 1);
					}
					String s = "Global variable \"" + varList.getName(v) + "\" is modified by both modules \"" + modulesFile.getModuleName(m2) + "\" and \"" + modulesFile.getModuleName(m) + "\"";
					s += " when synchronising on \"" + synchs.get(i - 1) + "\" in state " + state.toString(modulesFile);
					throw new PrismLangException(s, ups.getCommand());
				}
				assignedByModule.or(assignedByCommand);
			}
			assignedByModule.and(globalVars);
			assigned.or(assignedByModule);
		}
	}
	
	/**
	 * Create a choice in which commands of one or more modules (at most one of each) occur together,
	 * checking that there is no cyclic dependency between their updates, through primed variables,
	 * and that no global variable is assigned by two of them.
	 * @param moduleOrActionIndex Module/action for the choice, encoded as an integer (see Choice)
	 * @param updates The (factored) updates of the commands
	 * @param description What the commands are executed for, e.g. "when synchronising on ...", for error messages
	 * @param state Global state
	 */
	private ChoiceListFlexi<Value> createChoice(int moduleOrActionIndex, List<FactoredUpdate> updates, Supplier<String> description, State state) throws PrismLangException
	{
		Expression primedVar = updates.size() > 1 ? FactoredUpdate.findCycle(updates) : null;
		if (primedVar != null) {
			throw new PrismLangException("Cyclic dependency between primed variables in updates " + description.get() + " in state " + state.toString(modulesFile), primedVar);
		}
		for (int v = globalVars.nextSetBit(0); v >= 0; v = globalVars.nextSetBit(v + 1)) {
			FactoredUpdate first = null;
			for (FactoredUpdate ups : updates) {
				if (ups.getRoot().getAssigned().get(v)) {
					if (first != null) {
						String s = "Global variable \"" + varList.getName(v) + "\" is modified by both modules \"" + first.getCommand().getParent().getName() + "\" and \"" + ups.getCommand().getParent().getName() + "\"";
						s += " " + description.get() + " in state " + state.toString(modulesFile);
						throw new PrismLangException(s, ups.getCommand());
					}
					first = ups;
				}
			}
		}
		ChoiceListFlexi<Value> ch = processUpdatesAndCreateNewChoice(moduleOrActionIndex, updates.get(0), state);
		for (int i = 1; i < updates.size(); i++) {
			processUpdatesAndAddToProduct(updates.get(i), state, ch);
		}
		return ch;
	}

	/**
	 * Determine the enabled updates for the 'm'th module from (global) state 'state'.
	 * Update information in updateLists, enabledSynchs and enabledModules.
	 * @param m The module index
	 * @param state State from which to explore
	 */
	protected void calculateUpdatesForModule(int m, State state) throws PrismLangException
	{
		Module module = modulesFile.getModule(m);
		int n = module.getNumCommands();
		for (int i = 0; i < n; i++) {
			Command command = module.getCommand(i);
			// See if the guard is satisfied
			boolean guardSat = false;
			Expression clockGuard = null;
			// For real-time models, we only evaluate in terms of non-clock vars, and store any clock guard
			if (modelType.realTime()) {
				State stateNoClocks = new State(state);
				for (int v = clockVars.nextSetBit(0); v >= 0; v = clockVars.nextSetBit(v + 1)) {
					stateNoClocks.varValues[v] = null;
				}
				clockGuard = command.getGuard().deepCopy();
				clockGuard = (Expression) clockGuard.evaluatePartially(ec.setState(stateNoClocks)).simplify();
				if (!Expression.isFalse(clockGuard)) {
					guardSat = true;
				}
			} else {
				guardSat = command.getGuard().evaluateBoolean(ec.setState(state));
			}
			// If the command is enabled, update stored info
			if (guardSat) {
				int j = command.getSynchIndex();
				FactoredUpdate ups = getCommandUpdate(m, i);
				updateLists.get(m).get(j).add(ups);
				enabledSynchs.set(j);
				enabledModules[j].set(m);
				if (modelType.realTime()) {
					clockGuards.put(ups, clockGuard);
				}
			}
		}
	}

	/**
	 * Check that no combination of the enabled commands synchronising on the {@code i}th action
	 * has a cyclic dependency between their updates, through primed variables.
	 */
	private void checkNoCyclesForSynch(int i, State state) throws PrismLangException
	{
		// Only commands referring to primed variables of other modules matter
		List<List<FactoredUpdate>> updates = new ArrayList<>();
		for (int m = enabledModules[i].nextSetBit(0); m >= 0; m = enabledModules[i].nextSetBit(m + 1)) {
			List<FactoredUpdate> list = null;
			for (FactoredUpdate ups : updateLists.get(m).get(i)) {
				if (ups.readsOthersPrimed()) {
					if (list == null) {
						updates.add(list = new ArrayList<>());
					}
					list.add(ups);
				}
			}
		}
		if (updates.size() > 1) {
			checkNoCycles(updates, new ArrayList<>(), i, state);
		}
	}

	/**
	 * Recursive part of {@link #checkNoCyclesForSynch}: extend the combination {@code chosen}
	 * with one update from each of the remaining lists.
	 */
	private void checkNoCycles(List<List<FactoredUpdate>> updates, List<FactoredUpdate> chosen, int i, State state) throws PrismLangException
	{
		if (chosen.size() == updates.size()) {
			Expression primedVar = FactoredUpdate.findCycle(chosen);
			if (primedVar != null) {
				throw new PrismLangException("Cyclic dependency between primed variables in updates of commands synchronising on \"" + modulesFile.getSynch(i - 1) + "\" in state " + state.toString(modulesFile), primedVar);
			}
			return;
		}
		for (FactoredUpdate ups : updates.get(chosen.size())) {
			chosen.add(ups);
			checkNoCycles(updates, chosen, i, state);
			chosen.remove(chosen.size() - 1);
		}
	}

	/**
	 * Receiver of the outcomes of an update, in some state: a probability/rate (null means 1)
	 * and a (new) list of (deterministic) assignments.
	 */
	private interface OutcomeConsumer<V>
	{
		void accept(V prob, List<ExpressionAssignment> assignments) throws PrismLangException;
	}

	/**
	 * Accumulator for the outcomes of an update: their number and total probability/rate.
	 */
	private class OutcomeTotals
	{
		int count = 0;
		Value sum = eval.zero();
	}

	/**
	 * Multiply two probabilities/rates (null means 1).
	 */
	private Value multiply(Value p1, Value p2)
	{
		return p1 == null ? p2 : p2 == null ? p1 : eval.multiply(p1, p2);
	}

	/**
	 * Enumerate the outcomes of (a node of) a factored update in a state,
	 * each combined with probability/rate {@code prob} (null means 1)
	 * and preceded by assignments {@code prefix}, and pass them to {@code out}.
	 * {@code root} is the root of the whole factored update.
	 * Each outcome passed on has a new list of assignments (which may be modified).
	 */
	private void enumerateOutcomes(FactoredUpdate.Node root, FactoredUpdate.Node node, State state, Value prob, List<ExpressionAssignment> prefix, OutcomeConsumer<Value> out) throws PrismLangException
	{
		if (node.fixedAssignments != null) {
			// Deterministic (the usual case for parts of updates): a single outcome
			List<ExpressionAssignment> list = new ArrayList<>(prefix.size() + node.fixedAssignments.size());
			list.addAll(prefix);
			list.addAll(node.fixedAssignments);
			out.accept(prob, list);
		} else if (node instanceof FactoredUpdate.Sum) {
			FactoredUpdate.Sum sum = (FactoredUpdate.Sum) node;
			int n = sum.terms.size();
			// If weights refer to primed variables, substitute their next values (assigned in prefix) first
			State next = sum.weightsPrimed ? computeNextState(state, prob, prefix, sum.weightReads) : null;
			if (sum.weightsPrimed && next == null) {
				return;
			}
			List<Value> ps = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				Expression w = sum.weights.get(i);
				if (w != null && next != null) {
					w = (Expression) w.deepCopy().evaluatePartially(FactoredUpdate.primedOnlyContext(next));
				}
				Value p = w == null ? null : eval.evaluate(w, state);
				// Check for negative weights here, before they are multiplied by others
				// (so that two cannot cancel out); other checks are on the whole outcome
				if (p != null && !eval.isSymbolic() && eval.isFinite(p) && !eval.geq(p, eval.zero())) {
					throw new PrismLangException(modelType.probabilityOrRate() + " is negative in state " + state.toString(modulesFile), sum.weights.get(i));
				}
				ps.add(p);
			}
			// Check that each distribution (other than the whole update, if checked as such)
			// sums to 1, if required (for rates, just those in the values of assignments), so that one cannot make up for another when multiplied out
			// (as for the whole update, we omit the check in symbolic (parametric) cases)
			if (doProbChecks && !eval.isSymbolic() && sum.needsSumCheck(root, modelType)) {
				Value total = eval.zero();
				for (Value p : ps) {
					total = eval.add(total, p == null ? eval.one() : p);
				}
				if (eval.isFinite(total)) {
					try {
						eval.checkProbabilitySum(total);
					} catch (PrismException e) {
						throw new PrismLangException(e.getMessage() + " in state " + state.toString(modulesFile), sum.source);
					}
				}
			}
			for (int i = 0; i < n; i++) {
				enumerateOutcomes(root, sum.terms.get(i), state, multiply(prob, ps.get(i)), prefix, out);
			}
		} else if (node instanceof FactoredUpdate.Cond) {
			FactoredUpdate.Cond cond = (FactoredUpdate.Cond) node;
			boolean b;
			if (cond.conditionPrimed) {
				State next = computeNextState(state, prob, prefix, cond.condReads);
				if (next == null) {
					return;
				}
				EvaluateContextStateAndNextState ecNext = new EvaluateContextStateAndNextState(modulesFile.getConstantValues(), state, next);
				ecNext.setEvaluationMode(eval.evalMode());
				b = cond.condition.evaluateBoolean(ecNext);
			} else {
				b = cond.condition.evaluateBoolean(ec.setState(state));
			}
			enumerateOutcomes(root, b ? cond.thenNode : cond.elseNode, state, prob, prefix, out);
		} else if (node instanceof FactoredUpdate.Unif) {
			FactoredUpdate.Unif unif = (FactoredUpdate.Unif) node;
			// Evaluate the bounds (if they refer to primed variables, with the next values assigned in prefix)
			EvaluateContext ecBounds;
			if (unif.boundsPrimed) {
				State next = computeNextState(state, prob, prefix, unif.boundReads);
				if (next == null) {
					return;
				}
				EvaluateContextStateAndNextState ecNext = new EvaluateContextStateAndNextState(modulesFile.getConstantValues(), state, next);
				ecNext.setEvaluationMode(eval.evalMode());
				ecBounds = ecNext;
			} else {
				ecBounds = ec.setState(state);
			}
			int low = unif.range.getLow().evaluateInt(ecBounds);
			int high = unif.range.getHigh().evaluateInt(ecBounds);
			if (low > high) {
				throw new PrismLangException("Empty range [" + low + ".." + high + "] in unif in state " + state.toString(modulesFile), unif.distr);
			}
			// Values outside the range of the variable are an error, reported (as for other assignments)
			// when the target of the outcome is computed. There may be very many values,
			// so do not enumerate them: just use one that is outside the range and occurs
			// (later weights may refer to the value and be zero, in which case it is not an error)
			int first = low, last = high;
			int v = unif.assignment.getVarIndex();
			if (varList != null && varList.getDeclarationType(v) instanceof DeclarationInt) {
				int vlow = varList.getLow(v), vhigh = varList.getHigh(v);
				if (low < vlow || high > vhigh) {
					boolean zero = prob != null && eval.isZero(prob);
					long numBefore = numOutcomesAdded;
					for (long k = low; k <= high; k++) {
						if (k >= vlow && k <= vhigh) {
							k = vhigh;
							continue;
						}
						List<ExpressionAssignment> list = new ArrayList<>(prefix.size() + 1);
						list.addAll(prefix);
						list.add(unif.assignmentFor((int) k));
						out.accept(prob, list);
						if (zero || numOutcomesAdded > numBefore) {
							return;
						}
					}
					// None occur, so just the values in the range are needed
					first = Math.max(low, vlow);
					last = Math.min(high, vhigh);
				}
			}
			// (the number of values may not fit in an int)
			long count = (long) high - low + 1;
			if (count > Integer.MAX_VALUE) {
				throw new PrismLangException("Range [" + low + ".." + high + "] in unif is too large in state " + state.toString(modulesFile), unif.distr);
			}
			// Weight 1/(high-low+1), evaluated like other weights (e.g., exactly or as a rational function)
			Value p = multiply(prob, eval.evaluate(Expression.Divide(Expression.Int(1), Expression.Int((int) count)), state));
			// (a long loop counter, since last may be Integer.MAX_VALUE)
			for (long k = first; k <= last; k++) {
				List<ExpressionAssignment> list = new ArrayList<>(prefix.size() + 1);
				list.addAll(prefix);
				list.add(unif.assignmentFor((int) k));
				out.accept(p, list);
			}
		} else if (node instanceof FactoredUpdate.Product) {
			enumerateProductOutcomes(root, (FactoredUpdate.Product) node, 0, state, prob, prefix, out);
		}
	}

	/**
	 * Compute the state resulting from applying some assignments in a state
	 * (to evaluate primed variables in weights and conditions), but only those
	 * needed for the new values of the variables (with indices) in {@code needed}:
	 * the others are not evaluated (so cannot cause errors, e.g., in a term with weight zero).
	 * If this gives an error but the assignments have probability/rate {@code prob} zero
	 * (null means 1), then they do not occur, so it is not an error, and null is returned.
	 */
	private State computeNextState(State state, Value prob, List<ExpressionAssignment> assignments, BitSet needed) throws PrismLangException
	{
		// Find the variables needed, including those referred to primed by their values
		BitSet vars = (BitSet) needed.clone();
		boolean[] used = new boolean[assignments.size()];
		boolean changed = true;
		while (changed) {
			changed = false;
			for (int i = 0; i < assignments.size(); i++) {
				ExpressionAssignment a = assignments.get(i);
				if (!used[i] && vars.get(a.getVarIndex())) {
					used[i] = true;
					changed = true;
					BitSet reads = primedReads.get(a);
					if (reads != null) {
						vars.or(reads);
					}
				}
			}
		}
		List<ExpressionAssignment> usedAssignments = new ArrayList<>();
		for (int i = 0; i < assignments.size(); i++) {
			if (used[i]) {
				usedAssignments.add(assignments.get(i));
			}
		}
		assignments = usedAssignments;
		State next = new State(state);
		EvaluateContextStateAndNextState ecNext = new EvaluateContextStateAndNextState(modulesFile.getConstantValues(), state, next);
		ecNext.setEvaluationMode(eval.evalMode());
		try {
			FactoredUpdate.applyAssignments(assignments, primedReads, state, next, ecNext);
		} catch (PrismLangException e) {
			if (prob != null && eval.isZero(prob)) {
				return null;
			}
			throw e;
		}
		return next;
	}

	/**
	 * Enumerate the outcomes of factors i, i+1, ... of a product (see {@link #enumerateOutcomes}).
	 */
	private void enumerateProductOutcomes(FactoredUpdate.Node root, FactoredUpdate.Product node, int i, State state, Value prob, List<ExpressionAssignment> prefix, OutcomeConsumer<Value> out) throws PrismLangException
	{
		if (i == node.factors.size()) {
			out.accept(prob, new ArrayList<>(prefix));
		} else {
			enumerateOutcomes(root, node.factors.get(i), state, prob, prefix, (p, list) -> enumerateProductOutcomes(root, node, i + 1, state, p, list, out));
		}
	}

	/**
	 * Create a new Choice object (currently ChoiceListFlexi) based on the (factored) update
	 * of a command and a (global) state. Check for negative probabilities/rates and, if appropriate,
	 * check probabilities sum to 1 too.
	 * @param moduleOrActionIndex Module/action for the choice, encoded as an integer (see Choice)
	 * @param ups The (factored) update
	 * @param state Global state
	 */
	private ChoiceListFlexi<Value> processUpdatesAndCreateNewChoice(int moduleOrActionIndex, FactoredUpdate ups, State state) throws PrismLangException
	{
		ChoiceListFlexi<Value> ch;
		Value sum;
		// Position for errors: the update of the command
		Expression errPos = ups.getCommand().getUpdate();

		// Create choice and add all info
		ch = new ChoiceListFlexi<Value>(eval);
		ch.setModuleOrActionIndex(moduleOrActionIndex);
		ch.setCommand(ups.getCommand());
		if (ups.hasPrimedValues()) {
			ch.setPrimedReads(primedReads);
		}
		// Enumerate the outcomes of the update and add them to the choice
		OutcomeTotals totals = new OutcomeTotals();
		enumerateOutcomes(ups.getRoot(), ups.getRoot(), state, null, java.util.Collections.emptyList(), (prob, assignments) -> {
			totals.count++;
			// Get probability/rate
			Value p = prob == null ? eval.one() : prob;
			// Check that probabilities/rates are finite (non-infinite, non-NaN) and non-negative
			// We omit the check in symbolic (parametric) cases - too expensive
			// Note: we indicate errors in whole update because the offending
			// probability expression has probably been simplified from original form.
			if (!eval.isSymbolic()) {
				if (!eval.isFinite(p)) {
					String msg = modelType.probabilityOrRate() + " is not finite in state " + state.toString(modulesFile);
					throw new PrismLangException(msg, errPos);
				}
				if (!eval.geq(p, eval.zero())) {
					String msg = modelType.probabilityOrRate() + " is negative in state " + state.toString(modulesFile);
					throw new PrismLangException(msg, errPos);
				}
			}
			// Skip transitions with zero probability/rate
			if (eval.isZero(p))
				return;
			totals.sum = eval.add(totals.sum, p);
			ch.add(p, assignments);
			numOutcomesAdded++;
		});
		sum = totals.sum;
		// For now, PRISM treats empty (all zero probs/rates) distributions as an error.
		// Later, when errors in symbolic model construction are improved, this might be relaxed.
		if (ch.size() == 0) {
			String msg = modelType.probabilityOrRate();
			msg += (totals.count > 1) ? " values sum to " : " is ";
			msg += "zero for updates in state " + state.toString(modulesFile);
			throw new PrismLangException(msg, errPos);
		}
		// Check distribution sums to 1 (if required, and if is non-empty)
		// As above, we omit the check in symbolic (parametric) cases - too expensive
		if (doProbChecks && ch.size() > 0 && modelType.choicesSumToOne() && !eval.isSymbolic()) {
			try {
				eval.checkProbabilitySum(sum);
			} catch (PrismException e) {
				throw new PrismLangException(e.getMessage() + " in state " + state.toString(modulesFile), errPos);
			}
		}
		if (modelType.realTime() && clockGuards.containsKey(ups)) {
			ch.setClockGuard(clockGuards.get(ups));
		}
		return ch;
	}

	/**
	 * Create a new Choice object (currently ChoiceListFlexi) based on the product
	 * of an existing ChoiceListFlexi and a (factored) update, for some (global) state.
	 * If appropriate, check probabilities sum to 1 too.
	 * @param ups The (factored) update
	 * @param state Global state
	 * @param ch The existing Choices object
	 */
	private void processUpdatesAndAddToProduct(FactoredUpdate ups, State state, ChoiceListFlexi<Value> ch) throws PrismLangException
	{
		// Create new choice (action index is 0 - not needed)
		ChoiceListFlexi<Value> chNew = processUpdatesAndCreateNewChoice(0, ups, state);
		// Build product with existing
		ch.productWith(chNew);
	}
}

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

package symbolic.build;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.HashSet;
import java.util.Iterator;

import jdd.*;
import parser.*;
import parser.ast.*;
import parser.type.TypeBool;
import parser.type.TypeInt;
import prism.*;
import simulator.ModulesFileModelGenerator;
import symbolic.comp.StateModelChecker;
import symbolic.model.ModelSymbolic;
import symbolic.model.ModelVariablesDD;
import symbolic.model.Model;
import symbolic.model.NondetModel;
import symbolic.model.ProbModel;
import symbolic.model.StochModel;

// class to translate a modules description file into an MTBDD model

public class Modules2MTBDD extends PrismNativeComponent
{
	// StateModelChecker for expression -> MTBDD conversion
	private StateModelChecker expr2mtbdd;
	
	// ModulesFile object to store syntax tree from parser
	private ModulesFile modulesFile;
	
	// model info
	
	// type
	private ModelType modelType;				// model type (dtmc/mdp/ctmc)
	// modules
	private int numModules;			// number of modules
	private String[] moduleNames;	// module names
	// vars/constants
	private int numVars;			// total number of module variables
	private VarList varList;		// list of module variables
	private Values constantValues;	// values of constants
	// synch info
	private int numSynchs;			// number of synchronisations
	private List<String> synchs;			// synchronisations
	// rewards
	private int numRewardStructs;		// number of reward structs
	private String[] rewardStructNames;	// reward struct names
	
	// mtbdd stuff
	
	// dds/dd vars - whole system
	private JDDNode trans;				// transition matrix dd
	private JDDNode range;				// dd giving range for system
	private JDDNode start;				// dd for start state
	private JDDNode stateRewards[];		// dds for state rewards
	private JDDNode transRewards[];		// dds for transition rewards
	private JDDNode transActions;	// dd for transition action labels (MDPs)
	private JDDNode transPerAction[];	// dds for transitions for each action (D/CTMCs)
	private JDDNode transInd;	// dds for independent bits of trans
	private JDDNode transSynch[];	// dds for synch action parts of trans
	private JDDVars allDDRowVars;		// all dd vars (rows)
	private JDDVars allDDColVars;		// all dd vars (cols)
	private JDDVars allDDSynchVars;		// all dd vars (synchronising actions)
	private JDDVars allDDSchedVars;		// all dd vars (scheduling)
	private JDDVars allDDChoiceVars;	// all dd vars (internal non-det.)
	private JDDVars allDDNondetVars;	// all dd vars (all non-det.)
	// dds/dd vars - globals
	private JDDVars globalDDRowVars;	// dd vars for all globals (rows)
	// dds/dd vars - modules
	private JDDVars[] moduleDDRowVars;	// dd vars for each module (rows)
	private JDDVars[] moduleDDColVars;	// dd vars for each module (cols)
	private JDDNode[] moduleRangeDDs;	// dd giving range for each module
	private JDDNode[] moduleIdentities;	// identity matrix for each module
	// dds/dd vars - variables
	private JDDVars[] varDDRowVars;		// dd vars (row/col) for each module variable
	private JDDVars[] varDDColVars;
	private JDDNode[] varRangeDDs;		// dd giving range for each module variable
	private JDDNode[] varColRangeDDs;	// dd giving range for each module variable (in col vars)
	private JDDNode[] varIdentities;	// identity matrix for each module variable
	// dds/dd vars - nondeterminism
	private JDDNode[] ddSynchVars;		// individual dd vars for synchronising actions
	private JDDNode[] ddSchedVars;		// individual dd vars for scheduling non-det.
	private JDDNode[] ddChoiceVars;		// individual dd vars for local non-det.

	private ModelVariablesDD modelVariables;
	
	// factored form of the update of each command (for each module)
	private FactoredUpdate[][] factoredUpdates;
	// for each synchronising action, do some of its commands refer to (next values of)
	// other modules' variables? (if so, probability/rate sums are checked after synchronisation)
	private boolean[] synchReadsOtherModulesPrimes;
	// global variables assigned by some synchronising command and, for each module and synchronising action,
	// those assigned by commands of other modules that may synchronise with it
	private BitSet synchGlobals = new BitSet();
	private BitSet[][] otherModulesGlobals;
	// those not assigned by the (synchronising) command being translated, whose next values are left open
	private BitSet openGlobals = new BitSet();
	
	// symmetry info
	private boolean doSymmetry;			// use symmetry reduction
	private JDDNode symm; 				// dd of symmetric states
	private JDDNode nonSymms[];			// dds of non-(i,i+1)-symmetric states (i=0...numSymmModules-1)
	private int numModulesBeforeSymm;	// number of modules in the PRISM file before the symmetric ones
	private int numModulesAfterSymm;	// number of modules in the PRISM file after the symmetric ones
	private int numSymmModules;			// number of symmetric components
	
	// hidden option - do we also store each part of the transition matrix separately? (now defunct)
	private boolean storeTransParts = false; 
	// hidden option - do we also store action info for the transition matrix? (supersedes the above)
	private boolean storeTransActions = true; 
	

	/** Flag, tracking whether the model was already constructed (to know how much cleanup we have to do) */
	private boolean modelWasBuilt = false;

	/** Errors found during translation (e.g. values out of range), and the states they occur in */
	private ErrorStates errorStates;
	/** The (factored) update currently being translated (see {@link #translateUpdates}) */
	private FactoredUpdate.Node updateRoot;
	/** Variables whose new value may be out of range (or depend on one that may be) in the update being checked by
	 * {@link #checkPrimedValues}, and so not represented by column variables (just those that matter, i.e., if any selectors refer to primed variables) */
	private BitSet maybeOutOfRange = new BitSet();
	/** BDD of all states in which some error occurs (checked against the reachable states) */
	private JDDNode errorStatesDD;
	/**
	 * BDD of the states in which evaluating a guard gives an error: these are errors whether or not
	 * the command is enabled, or can synchronise, so are not combined through the parallel composition
	 */
	private JDDNode guardErrorStates;
	/**
	 * While translating a synchronising command whose update refers to the next values of other modules'
	 * variables: the outcomes with errors found so far (see {@link #addPathErrors}), else null
	 */
	private JDDNode deferredErrorOutcomes;
	// Whether to translate values that are out of range (or errors) as any next value, rather than none
	// (used to find where some other error occurs: see addPathErrors)
	private boolean keepOutOfRange = false;
	/** Maximum number of reachable states with possible errors that are checked explicitly */
	private static final int MAX_ERROR_STATES_CHECKED = 10;

	/** Combinations of synchronising commands that have cyclic dependencies through primed variables */
	private List<SynchCycle> synchCycles = new ArrayList<>();
	/** Maximum number of combinations of commands of an action to check for cyclic dependencies */
	private static final int MAX_COMBINATIONS_CHECKED = 10000;

	/** A combination of commands synchronising on an action that has a cyclic dependency through primed variables */
	private static class SynchCycle
	{
		/** Index of the action */
		public final int synchIndex;
		/** Commands (at most one for each module) */
		public final List<FactoredUpdate> updates;
		/** A primed variable in the cycle */
		public final Expression primedVar;

		public SynchCycle(int synchIndex, List<FactoredUpdate> updates, Expression primedVar)
		{
			this.synchIndex = synchIndex;
			this.updates = updates;
			this.primedVar = primedVar;
		}
	}

	/** Data structure to store mtbdds for a command */
	private static class CommandDDs
	{
		/** BDD for the guard of a command */
		public JDDNode guard;
		/** MTBDD for the updates of a command */
		public JDDNode up;
		/** BDD for the states in which the command has errors (when enabled) */
		public JDDNode errors;
		/** BDD (over row and column variables) for outcomes with errors that depend on
		 * the next values of other modules' variables, so are only known after synchronisation */
		public JDDNode errorOutcomes;

		/** Constructor, assigning ZERO to guard, up and errors */
		public CommandDDs()
		{
			guard = JDD.Constant(0.0);
			up = JDD.Constant(0.0);
			errors = JDD.Constant(0.0);
			errorOutcomes = JDD.Constant(0.0);
		}

		/** Constructor */
		public CommandDDs(JDDNode guardDD, JDDNode upDD, JDDNode errorsDD, JDDNode errorOutcomesDD)
		{
			this.guard = guardDD;
			this.up = upDD;
			this.errors = errorsDD;
			this.errorOutcomes = errorOutcomesDD;
		}

		/** Deref the dds (if not null) */
		public void clear()
		{
			JDD.DerefNonNull(guard);
			JDD.DerefNonNull(up);
			JDD.DerefNonNull(errors);
			JDD.DerefNonNull(errorOutcomes);
		}
	}

	/**
	 * Data structure used to store mtbdds and related info
	 * for an update
	 */
	private static class UpdateDDs
	{
		/** MTBDD for the updates */
		public JDDNode up;

		public UpdateDDs(JDDNode up)
		{
			this.up = up;
		}

		public void clear() {
			JDD.DerefNonNull(up);
		}
	}

	/**
	 * Data structure used to store mtbdds and related info
	 * for some component of the whole model
	 */
	private class ComponentDDs
	{
		/** BDD for guards */
		public JDDNode guards;
		/** MTBDD for transitions */
		public JDDNode trans;
		/** BDD for states in which errors occur (if these transitions are taken) */
		public JDDNode errors;
		/** BDD (over row and column variables) for outcomes with errors that depend on
		 * the next values of variables of other components (see {@link CommandDDs#errorOutcomes}) */
		public JDDNode errorOutcomes;
		/** For a synchronising action, BDD for the states in which an enabled command assigns each global variable
		 * (if any do). In other states, {@code trans} leaves the next value of the variable open
		 * if another component may assign it (see {@link #setUnchanged}). */
		public java.util.Map<Integer, JDDNode> assigned = new java.util.TreeMap<>();
		/** For a synchronising action, BDD for the states in which each global variable is assigned
		 * by enabled commands of two modules that synchronise, which is an error (if there are any). */
		public java.util.Map<Integer, JDDNode> conflicts = new java.util.TreeMap<>();
		/** MTBDD for each reward structure */
		public JDDNode rewards[];
		/** minimal index of dd vars used for local nondeterminism */
		public int min;
		/** max index of dd vars used for local nondeterminism */
		public int max;

		public ComponentDDs()
		{
			rewards = new JDDNode[modulesFile.getNumRewardStructs()];
		}

		/** Deref the dds (if not null) */
		public void clear()
		{
			JDD.DerefNonNull(guards);
			JDD.DerefNonNull(trans);
			JDD.DerefNonNull(errors);
			JDD.DerefNonNull(errorOutcomes);
			assigned.values().forEach(JDD::Deref);
			conflicts.values().forEach(JDD::Deref);
			JDD.DerefArrayNonNull(rewards);
		}
	}

	/**
	 * Data structure used to store mtbdds and related info
	 * for some part of the system definition
	 */
	private static class SystemDDs
	{
		/** The information for independent bit (i.e. tau action) */
		public ComponentDDs ind;
		/** The information for each synchronising action */
		public ComponentDDs[] synchs;
		/** MTBDD for identity matrix */
		public JDDNode id;
		/** Set of all synchs used (syntactic) */
		public HashSet<String> allSynchs;

		public SystemDDs(int n)
		{
			synchs = new ComponentDDs[n];
			allSynchs = new HashSet<String>();
		}

		/** Deref the dds (if not null) */
		public void clear()
		{
			if (ind != null)
				ind.clear();
			for (ComponentDDs compDDs : synchs) {
				if (compDDs != null)
					compDDs.clear();
			}
			JDD.DerefNonNull(id);
		}
	}
	
	// constructor
	
	public Modules2MTBDD(Prism prism, ModulesFile mf) throws PrismException
	{
		super(prism);
		modulesFile = mf;
		// get symmetry reduction info
		String s = settings.getString(PrismSettings.PRISM_SYMM_RED_PARAMS);
		doSymmetry = !(s == null || s == "");
	}
	
	@SuppressWarnings("unchecked") // for clone of vector in translate()

	// main method - translate
	public Model translate() throws PrismException
	{
		ModelSymbolic model = null;
		JDDNode tmp, tmp2;
		JDDVars ddv;
		int i;
		
		// get variable info from ModulesFile
		varList = modulesFile.createVarList();
		if (modulesFile.containsUnboundedVariables())
			throw new PrismNotSupportedException("Cannot build a model that contains a variable with unbounded range (try the explicit engine instead)");
		numVars = varList.getNumVars();
		constantValues = modulesFile.getConstantValues();
		
		// get basic system info
		modelType = modulesFile.getModelType();
		moduleNames = modulesFile.getModuleNames();
		numModules = modulesFile.getNumModules();
		synchs = modulesFile.getSynchs();
		numSynchs = synchs.size();
		
		// check model type is supported
		if (!(modelType == ModelType.DTMC || modelType == ModelType.MDP || modelType == ModelType.CTMC)) {
			throw new PrismException("Symbolic construction of " + modelType + "s not supported");
		}
		
		try {
			// allocate dd variables
			allocateDDVars();
			sortDDVars();
			sortIdentities();
			sortRanges();
			
			// create stripped-down StateModelChecker for expression to MTBDD conversions
			expr2mtbdd = new StateModelChecker(prism, varList, allDDRowVars, varDDRowVars, constantValues);
			// primed variables (in updates) are translated to column variables
			expr2mtbdd.setVarDDColVarsForPrimes(varDDColVars);
			
			// build (and check) the factored form of each command's update
			buildFactoredUpdates();
			
			// errors in states (e.g. values out of range) are collected during translation
			// and only reported later if such a state is reachable
			errorStates = new ErrorStates();
			guardErrorStates = JDD.Constant(0);
			
			// translate modules file into dd
			translateModules();
			
			// get rid of any nondet dd variables not needed
			// (choices can also differ just in their action or rewards)
			if (modelType == ModelType.MDP) {
				tmp = JDD.And(JDD.GetSupport(trans), JDD.GetSupport(transActions));
				for (JDDNode rew : transRewards) {
					tmp = JDD.And(tmp, JDD.GetSupport(rew));
				}
				tmp = JDD.ThereExists(tmp, allDDRowVars);
				tmp = JDD.ThereExists(tmp, allDDColVars);
				tmp2 = tmp;
				ddv = new JDDVars();
				while (!tmp2.equals(JDD.ONE)) {
					ddv.addVar(JDD.Var(tmp2.getIndex()));
					tmp2 = tmp2.getThen();
				}
				JDD.Deref(tmp);
				allDDNondetVars.derefAll();
				allDDNondetVars = ddv;
			}

// 		// print dd variables actually used (support of trans)
// 		mainLog.print("\nMTBDD variables used (" + allDDRowVars.n() + "r, " + allDDRowVars.n() + "c");
// 		if (type == ModulesFile.NONDETERMINISTIC) mainLog.print(", " + allDDNondetVars.n() + "nd");
// 		mainLog.print("):");
// 		tmp = JDD.GetSupport(trans);
// 		tmp2 = tmp;
// 		while (!tmp2.isConstant()) {
// 			//mainLog.print(" " + tmp2.getIndex() + ":" + ddVarNames.elementAt(tmp2.getIndex()));
// 			mainLog.print(" " + ddVarNames.elementAt(tmp2.getIndex()));
// 			tmp2 = tmp2.getThen();
// 		}
// 		mainLog.println();
// 		JDD.Deref(tmp);

			// Print some info (if extraddinfo flag on)
			if (prism.getExtraDDInfo()) {
				mainLog.print("Transition matrix (pre-reachability): ");
				mainLog.print(JDD.GetNumNodes(trans) + " nodes (");
				mainLog.print(JDD.GetNumTerminals(trans) + " terminal)\n");
			}

			// build bdd for initial state(s)
			buildInitialStates();

			// store reward struct names
			rewardStructNames = new String[numRewardStructs];
			for (i = 0; i < numRewardStructs; i++) {
				rewardStructNames[i] = modulesFile.getRewardStruct(i).getName();
			}

			// create new Model object to be returned
			if (modelType == ModelType.DTMC) {
				model = new ProbModel(trans, start, allDDRowVars, allDDColVars, modelVariables,
				                      varList, varDDRowVars, varDDColVars);
			}
			else if (modelType == ModelType.MDP) {
				model = new NondetModel(trans, start, allDDRowVars, allDDColVars, allDDNondetVars, modelVariables,
									    varList, varDDRowVars, varDDColVars);
			}
			else if (modelType == ModelType.CTMC) {
				model = new StochModel(trans, start, allDDRowVars, allDDColVars, modelVariables,
				                       varList, varDDRowVars, varDDColVars);
			}
			model.setRewards(stateRewards, transRewards, rewardStructNames);
			model.setConstantValues(constantValues);
			modelWasBuilt = true;

			// We also store a copy of the list of action label names
			model.setSynchs(new ArrayList<>(synchs));
		
			// For MDPs, we also store the DDs used to construct the part
			// of the transition matrix that corresponds to each action
			if (modelType == ModelType.MDP && storeTransParts) {
				((NondetModel)model).setTransInd(transInd);
				((NondetModel)model).setTransSynch(transSynch);
			}

			// If required, we also store info about action labels
			if (storeTransActions) {
				// Note: one of these will be null, depending on model type
				// but this is fine: null = none stored.
				if (modelType != ModelType.MDP) {
					((ProbModel) model).setTransPerAction(transPerAction);
				} else {
					((NondetModel) model).setTransActions(transActions);
				}
			}

			// do reachability (or not)
			if (prism.getDoReach()) {
				mainLog.print("\nComputing reachable states...\n");
				model.doReachability();
				model.filterReachableStates();
			}
			else {
				mainLog.print("\nSkipping reachable state computation.\n");
				model.skipReachability();
				model.filterReachableStates();
			}

			// Print some info (if extraddinfo flag on)
			if (prism.getExtraDDInfo()) {
				mainLog.print("Reach: " + JDD.GetNumNodes(model.getReach()) + " nodes\n");
			}

			// report any errors in reachable states
			checkReachableErrors(model.getReach());

			// symmetrification
			if (doSymmetry) doSymmetry(model);

			// find/fix any deadlocks
			model.findDeadlocks(prism.getFixDeadlocks());

		} catch (Exception e) {
			// if the model was already built when the exception occurred, clear it.
			if (model != null)
				model.clear();
			throw e;
		} finally {
			// always clean up the Modules2MTBDD variables
			cleanup();
		}

		return model;
	}

	/**
	 * Perform dd cleanup after translate call. 
	 */
	private void cleanup()
	{
		if (errorStates != null) {
			errorStates.clear();
			errorStates = null;
		}
		JDD.DerefNonNull(errorStatesDD, guardErrorStates);
		errorStatesDD = null;
		guardErrorStates = null;
		// deref spare dds
		if (globalDDRowVars != null)
			globalDDRowVars.derefAll();
		if (moduleDDRowVars != null)
			JDDVars.derefAllArray(moduleDDRowVars);
		if (moduleDDColVars != null)
			JDDVars.derefAllArray(moduleDDColVars);
		JDD.DerefArrayNonNull(moduleIdentities, numModules);
		JDD.DerefArrayNonNull(moduleRangeDDs, numModules);
		JDD.DerefArrayNonNull(varIdentities, numVars);
		JDD.DerefArrayNonNull(varRangeDDs, numVars);
		JDD.DerefArrayNonNull(varColRangeDDs, numVars);
		JDD.DerefNonNull(range);
		JDD.DerefArrayNonNull(ddSynchVars);
		JDD.DerefArrayNonNull(ddSchedVars);
		JDD.DerefArrayNonNull(ddChoiceVars);
		if (allDDSynchVars != null)
			allDDSynchVars.derefAll();
		if (allDDSchedVars != null)
			allDDSchedVars.derefAll();
		if (allDDChoiceVars != null)
			allDDChoiceVars.derefAll();

		if (doSymmetry) {
			JDD.Deref(symm);
			JDD.DerefArray(nonSymms, numSymmModules - 1);
		}

		if (!modelWasBuilt) {
			// if the Model object was not yet constructed, we have to do more cleanup
			JDD.DerefNonNull(trans);
			JDD.DerefNonNull(start);
			JDD.DerefArrayNonNull(stateRewards, numRewardStructs);
			JDD.DerefArrayNonNull(transRewards, numRewardStructs);
			JDD.DerefNonNull(transActions);
			JDD.DerefArrayNonNull(transPerAction);
			JDD.DerefNonNull(transInd);
			JDD.DerefArrayNonNull(transSynch);

			if (allDDRowVars != null)
				allDDRowVars.derefAll();
			if (allDDColVars != null)
				allDDColVars.derefAll();
			if (allDDNondetVars != null)
				allDDNondetVars.derefAll();

			JDDVars.derefAllArray(varDDRowVars);
			JDDVars.derefAllArray(varDDColVars);

			if (modelVariables != null)
				modelVariables.clear();
		}

		if (expr2mtbdd != null)
			expr2mtbdd.clearDummyModel();
	}

	// allocate DD vars for system
	// i.e. decide on variable ordering and request variables from CUDD
			
	private void allocateDDVars()
	{
		int i, j, m, n, last;
		
		modelVariables = new ModelVariablesDD();
		
		switch (prism.getOrdering()) {
		
		case 1:
		// ordering: (a ... a) (s ... s) (l ... l) (r c ... r c)
		
			modelVariables.preallocateExtraActionVariables(settings.getInteger(PrismSettings.PRISM_DD_EXTRA_ACTION_VARS));

			// create arrays/etc. first
			
			// nondeterministic variables
			if (modelType == ModelType.MDP) {
				// synchronizing action variables
				ddSynchVars = new JDDNode[numSynchs];
				// sched nondet vars
				ddSchedVars = new JDDNode[numModules];
				// local nondet vars
				// max num needed = total num of commands in all modules + num of modules
				// (actually, might need more for complex parallel compositions? hmmm...)
				m = numModules;
				for (i = 0; i < numModules; i++) {
					m += modulesFile.getModule(i).getNumCommands();
				}
				ddChoiceVars = new JDDNode[m];
			}
			// module variable (row/col) vars
			varDDRowVars = new JDDVars[numVars];
			varDDColVars = new JDDVars[numVars];
			for (i = 0; i < numVars; i++) {
				varDDRowVars[i] = new JDDVars();
				varDDColVars[i] = new JDDVars();
			}
			
			// now allocate variables

			// allocate synchronizing action variables
			if (modelType == ModelType.MDP) {
				// allocate vars
				for (i = 0; i < numSynchs; i++) {
					ddSynchVars[i] = modelVariables.allocateVariable(synchs.get(i)+".a");
				}
			}
		
			// allocate scheduling nondet dd variables
			if (modelType == ModelType.MDP) {
				// allocate vars
				for (i = 0; i < numModules; i++) {
					ddSchedVars[i] = modelVariables.allocateVariable(moduleNames[i] + ".s");
				}
			}
			
			// allocate internal nondet choice dd variables
			if (modelType == ModelType.MDP) {
				m = ddChoiceVars.length;
				for (i = 0; i < m; i++) {
					ddChoiceVars[i] = modelVariables.allocateVariable("l" + i);
				}
			}
			
			// create a gap in the dd variables
			// this allows to prepend additional row/col vars, e.g. for constructing
			// a product model when doing LTL model checking
			modelVariables.preallocateExtraStateVariables(settings.getInteger(PrismSettings.PRISM_DD_EXTRA_STATE_VARS));

			
			// allocate dd variables for module variables (i.e. rows/cols)
			// go through all vars in order (incl. global variables)
			// so overall ordering can be specified by ordering in the input file
			for (i = 0; i < numVars; i++) {
				// get number of dd variables needed
				// (ceiling of log2 of range of variable)
				n = varList.getRangeLogTwo(i);
				// add pairs of variables (row/col)
				for (j = 0; j < n; j++) {
					// new dd row variable
					varDDRowVars[i].addVar(modelVariables.allocateVariable(varList.getName(i) + "." + j));
					// new dd col variable
					varDDColVars[i].addVar(modelVariables.allocateVariable(varList.getName(i) + "'." + j));
				}
			}

			break;
			
		case 2:
		// ordering: (a ... a) (l ... l) (s r c ... r c) (s r c ... r c) ...
	
			modelVariables.preallocateExtraActionVariables(settings.getInteger(PrismSettings.PRISM_DD_EXTRA_ACTION_VARS));

			// create arrays/etc. first
			
			// nondeterministic variables
			if (modelType == ModelType.MDP) {
				// synchronizing action variables
				ddSynchVars = new JDDNode[numSynchs];
				// sched nondet vars
				ddSchedVars = new JDDNode[numModules];
				// local nondet vars: num = total num of commands in all modules + num of modules
				m = numModules;
				for (i = 0; i < numModules; i++) {
					m += modulesFile.getModule(i).getNumCommands();
				}
				ddChoiceVars = new JDDNode[m];
			}
			// module variable (row/col) vars
			varDDRowVars = new JDDVars[numVars];
			varDDColVars = new JDDVars[numVars];
			for (i = 0; i < numVars; i++) {
				varDDRowVars[i] = new JDDVars();
				varDDColVars[i] = new JDDVars();
			}
			
			// now allocate variables
			
			// allocate synchronizing action variables
			if (modelType == ModelType.MDP) {
				for (i = 0; i < numSynchs; i++) {
					ddSynchVars[i] = modelVariables.allocateVariable(synchs.get(i)+".a");
				}
			}

			// allocate internal nondet choice dd variables
			if (modelType == ModelType.MDP) {
				m = ddChoiceVars.length;
				for (i = 0; i < m; i++) {
					ddChoiceVars[i] = modelVariables.allocateVariable("l" + i);
				}
			}

			// TODO: For the other variable order (-o1, used for sparse/hybrid by default,
			// see above), we preallocate a certain number of state variables.
			// For consistency, it would make sense to do the same here. However,
			// we should first do some testing to see if this negatively impacts
			// performance.

			// go through all vars in order (incl. global variables)
			// so overall ordering can be specified by ordering in the input file
			// use 'last' to detect when starting a new module
			last = -1; // globals are -1
			for (i = 0; i < numVars; i++) {
				// if at the start of a module's variables
				// and model is an mdp...
				if ((modelType == ModelType.MDP) && (last != varList.getModule(i))) {
					// add scheduling dd var(s) (may do multiple ones here if modules have no vars)
					for (j = last+1; j <= varList.getModule(i); j++) {
						ddSchedVars[j] = modelVariables.allocateVariable(moduleNames[j] + ".s");
					}
					// change 'last'
					last = varList.getModule(i);
				}
				// now add row/col dd vars for the variable
				// get number of dd variables needed
				// (ceiling of log2 of range of variable)
				n = varList.getRangeLogTwo(i);
				// add pairs of variables (row/col)
				for (j = 0; j < n; j++) {
					varDDRowVars[i].addVar(modelVariables.allocateVariable(varList.getName(i) + "." + j));
					varDDColVars[i].addVar(modelVariables.allocateVariable(varList.getName(i) + "'." + j));
				}
			}
			// add any remaining scheduling dd var(s) (happens if some modules have no vars)
			if (modelType == ModelType.MDP) for (j = last+1; j <numModules; j++) {
				ddSchedVars[j] = modelVariables.allocateVariable(moduleNames[j] + ".s");
			}
			break;
			
		default:
			mainLog.printWarning("Invalid MTBDD ordering selected - it's all going to go wrong.");
			break;
		}
		
		// print out all mtbdd variables allocated
//		mainLog.print("\nMTBDD variables:");
//		for (i = 0; i < ddVarNames.size(); i++) {
//			mainLog.print(" (" + i + ")" + ddVarNames.elementAt(i));
//		}
//		mainLog.println();
	}

	// sort out DD variables and the arrays they are stored in
	// (more than one copy of most variables is stored)
			
	private void sortDDVars()
	{
		int i, m;
		
		// put refs for all globals and all vars in each module together
		// create arrays
		globalDDRowVars = new JDDVars();
		moduleDDRowVars = new JDDVars[numModules];
		moduleDDColVars = new JDDVars[numModules];
		for (i = 0; i < numModules; i++) {
			moduleDDRowVars[i] = new JDDVars();
			moduleDDColVars[i] = new JDDVars();
		}
		// go thru all variables
		for (i = 0; i < numVars; i++) {
			// check which module it belongs to
			m = varList.getModule(i);
			// if global...
			if (m == -1) {
				globalDDRowVars.copyVarsFrom(varDDRowVars[i]);
			}
			// otherwise...
			else {
				moduleDDRowVars[m].copyVarsFrom(varDDRowVars[i]);
				moduleDDColVars[m].copyVarsFrom(varDDColVars[i]);
			}
		}
		
		// put refs for all vars in whole system together
		// create arrays
		allDDRowVars = new JDDVars();
		allDDColVars = new JDDVars();
		if (modelType == ModelType.MDP) {
			allDDSynchVars = new JDDVars();
			allDDSchedVars = new JDDVars();
			allDDChoiceVars = new JDDVars();
			allDDNondetVars = new JDDVars();
		}
		// go thru all variables
		for (i = 0; i < numVars; i++) {
			// add to list
			allDDRowVars.copyVarsFrom(varDDRowVars[i]);
			allDDColVars.copyVarsFrom(varDDColVars[i]);
		}
		if (modelType == ModelType.MDP) {
			// go thru all syncronising action vars
			for (i = 0; i < ddSynchVars.length; i++) {
				// add to list
				allDDSynchVars.addVar(ddSynchVars[i].copy());
				allDDNondetVars.addVar(ddSynchVars[i].copy());
			}
			// go thru all scheduler nondet vars
			for (i = 0; i < ddSchedVars.length; i++) {
				// add to list
				allDDSchedVars.addVar(ddSchedVars[i].copy());
				allDDNondetVars.addVar(ddSchedVars[i].copy());
			}
			// go thru all local nondet vars
			for (i = 0; i < ddChoiceVars.length; i++) {
				// add to list
				allDDChoiceVars.addVar(ddChoiceVars[i].copy());
				allDDNondetVars.addVar(ddChoiceVars[i].copy());
			}
		}
	}
	
	// sort DDs for identities
	
	private void sortIdentities()
	{
		int i, j;
		JDDNode id;
		
		// variable identities
		varIdentities = new JDDNode[numVars];
		for (i = 0; i < numVars; i++) {
			// set each element of the identity matrix
			id = JDD.Constant(0);
			for (j = 0; j < varList.getRange(i); j++) {
				id = JDD.SetMatrixElement(id, varDDRowVars[i], varDDColVars[i], j, j, 1);
			}
			varIdentities[i] = id;
		}
		// module identities
		moduleIdentities = new JDDNode[numModules];
		for (i = 0; i < numModules; i++) {
			// product of identities for vars in module
			id = JDD.Constant(1);
			for (j = 0; j < numVars; j++) {
				if (varList.getModule(j) == i) {
					id = JDD.Apply(JDD.TIMES, id, varIdentities[j].copy());
				}
			}
			moduleIdentities[i] = id;
		}
	}

	// Sort DDs for ranges
	
	private void sortRanges()
	{
		int i;
		
		// initialise raneg for whole system
		range = JDD.Constant(1);
		
		// variable ranges		
		varRangeDDs = new JDDNode[numVars];
		varColRangeDDs = new JDDNode[numVars];
		for (i = 0; i < numVars; i++) {
			// obtain range dd by abstracting from identity matrix
			varRangeDDs[i] = JDD.SumAbstract(varIdentities[i].copy(), varDDColVars[i]);
			// obtain range dd by abstracting from identity matrix
			varColRangeDDs[i] = JDD.SumAbstract(varIdentities[i].copy(), varDDRowVars[i]);
			// build up range for whole system as we go
			range = JDD.Apply(JDD.TIMES, range, varRangeDDs[i].copy());
		}
		// module ranges
		moduleRangeDDs = new JDDNode[numModules];
		for (i = 0; i < numModules; i++) {
			// obtain range dd by abstracting from identity matrix
			moduleRangeDDs[i] = JDD.SumAbstract(moduleIdentities[i].copy(), moduleDDColVars[i]);
		}
	}

	/**
	 * Build the factored form of the update of each command, and check that values referring
	 * to primed variables have no cyclic dependencies, within one command (when it is built)
	 * and find those between synchronising commands of different modules, which are errors
	 * if the commands are enabled together (for system...endsystem, always).
	 * (The explicit engine does this just for commands that are enabled instead.)
	 */
	private void buildFactoredUpdates() throws PrismException
	{
		factoredUpdates = new FactoredUpdate[numModules][];
		for (int m = 0; m < numModules; m++) {
			parser.ast.Module module = modulesFile.getModule(m);
			factoredUpdates[m] = new FactoredUpdate[module.getNumCommands()];
			for (int l = 0; l < module.getNumCommands(); l++) {
				factoredUpdates[m][l] = new FactoredUpdate(module.getCommand(l));
			}
		}
		// Commands synchronise on actions that renaming in the system definition may make equal,
		// so group the actions that renaming connects (conservatively, ignoring where it applies)
		java.util.Map<String, String> group = new java.util.HashMap<>();
		for (int i = 0; i < modulesFile.getNumSystemDefns(); i++) {
			modulesFile.getSystemDefn(i).accept(new parser.visitor.ASTTraverse()
			{
				public void visitPost(SystemRename e)
				{
					for (int j = 0; j < e.getNumRenames(); j++) {
						String a = findGroup(group, e.getFrom(j)), b = findGroup(group, e.getTo(j));
						if (!a.equals(b)) {
							group.put(a, b);
						}
					}
				}
			});
		}
		java.util.Map<String, List<String>> groups = new java.util.LinkedHashMap<>();
		for (String synch : synchs) {
			groups.computeIfAbsent(findGroup(group, synch), k -> new ArrayList<>()).add(synch);
		}
		if (modulesFile.getSystemDefn() == null) {
			for (int i = 0; i < numSynchs; i++) {
				findCyclesForSynch(i);
			}
		} else {
			for (List<String> synchGroup : groups.values()) {
				checkNoCyclesForSynchs(synchGroup);
			}
		}
		otherModulesGlobals = new BitSet[numModules][numSynchs];
		for (BitSet[] sets : otherModulesGlobals) {
			Arrays.setAll(sets, i -> new BitSet());
		}
		for (int m = 0; m < numModules; m++) {
			for (FactoredUpdate fu : factoredUpdates[m]) {
				String synch = fu.getCommand().getSynch();
				BitSet globals = (BitSet) fu.getRoot().getAssigned().clone();
				globals.stream().filter(v -> varList.getModule(v) != -1).forEach(globals::clear);
				if ("".equals(synch) || globals.isEmpty()) {
					continue;
				}
				synchGlobals.or(globals);
				for (String other : groups.get(findGroup(group, synch))) {
					for (int m2 = 0; m2 < numModules; m2++) {
						if (m2 != m) {
							otherModulesGlobals[m2][synchs.indexOf(other)].or(globals);
						}
					}
				}
			}
		}
		synchReadsOtherModulesPrimes = new boolean[numSynchs];
		for (int m = 0; m < numModules; m++) {
			for (int l = 0; l < factoredUpdates[m].length; l++) {
				String synch = factoredUpdates[m][l].getCommand().getSynch();
				if (!"".equals(synch) && !otherModulesPrimedReads(m, factoredUpdates[m][l]).isEmpty()) {
					// (for all actions it may be renamed to)
					for (String other : groups.get(findGroup(group, synch))) {
						synchReadsOtherModulesPrimes[synchs.indexOf(other)] = true;
					}
				}
			}
		}
	}

	/**
	 * Find the representative of the group of action {@code a} in the union-find map {@code group}.
	 */
	private static String findGroup(java.util.Map<String, String> group, String a)
	{
		while (group.containsKey(a)) {
			a = group.get(a);
		}
		return a;
	}

	/**
	 * Get the global variables whose next values are left open when translating a command of module {@code m}, because
	 * it does not assign them but one that it synchronises with may do so.
	 */
	private BitSet getOpenGlobals(int m, FactoredUpdate fu)
	{
		BitSet globals = new BitSet();
		String synch = fu.getCommand().getSynch();
		if (!"".equals(synch)) {
			globals.or(otherModulesGlobals[m][synchs.indexOf(synch)]);
			globals.andNot(fu.getRoot().getAssigned());
		}
		return globals;
	}

	/**
	 * Get the variables that an update of module {@code m} refers to primed but that only other modules
	 * can assign: the variables of other modules, and global variables that are left open
	 * (see {@link #getOpenGlobals}).
	 */
	private BitSet otherModulesPrimedReads(int m, FactoredUpdate fu)
	{
		BitSet reads = (BitSet) fu.getRoot().getPrimedReads().clone();
		BitSet globals = getOpenGlobals(m, fu);
		for (int v = reads.nextSetBit(0); v >= 0; v = reads.nextSetBit(v + 1)) {
			if (varList.getModule(v) == m || (varList.getModule(v) == -1 && !globals.get(v))) {
				reads.clear(v);
			}
		}
		return reads;
	}

	/**
	 * For synchronising actions whose commands refer to (next values of) other modules' variables,
	 * the probability/rate sums of commands can only be checked after synchronisation
	 * (see {@link #checkCommandProbRates}): check that the synchronised transitions lose no outcomes,
	 * i.e., that an enabled action has some transitions
	 * and, for DTMCs/MDPs, that the probabilities of each choice sum to a whole number
	 * (1, or more for overlapping commands in DTMCs).
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	private void checkSynchronisedProbRates(SystemDDs sysDDs) throws PrismException
	{
		if (!prism.getDoProbChecks()) {
			return;
		}
		for (int i = 0; i < numSynchs; i++) {
			if (!synchReadsOtherModulesPrimes[i] || sysDDs.synchs[i] == null) {
				continue;
			}
			ComponentDDs comp = sysDDs.synchs[i];
			String s = (modelType == ModelType.CTMC) ? "Rates" : "Probabilities";
			s += " of commands synchronising on \"" + synchs.get(i) + "\"";
			// states where the action is enabled but no transitions remain
			JDDNode some = JDD.GreaterThan(comp.trans.copy(), 0);
			some = JDD.ThereExists(some, allDDColVars);
			if (allDDNondetVars != null) {
				some = JDD.ThereExists(some, allDDNondetVars);
			}
			JDDNode lost = JDD.And(JDD.And(comp.guards.copy(), range.copy()), JDD.Not(some));
			errorStates.add(lost, s + " sum to zero", null);
			if (modelType != ModelType.CTMC) {
				// sums of probabilities (for each state and choice) where nonzero
				JDDNode sum = JDD.SumAbstract(comp.trans.copy(), allDDColVars);
				JDDNode frac = JDD.Apply(JDD.MINUS, sum.copy(), JDD.MonadicApply(JDD.FLOOR, JDD.Apply(JDD.PLUS, sum.copy(), JDD.Constant(0.5))));
				JDD.Deref(sum);
				// states (for some choice) where the fraction is not 0
				JDDNode notWhole = JDD.Not(JDD.Interval(frac, -PrismUtils.epsilonDouble, PrismUtils.epsilonDouble));
				if (allDDNondetVars != null) {
					notWhole = JDD.ThereExists(notWhole, allDDNondetVars);
				}
				errorStates.add(notWhole, s + " sum to less than one", null);
			}
		}
	}

	/**
	 * Check (conservatively) that the updates of commands of different modules synchronising
	 * on any of the actions {@code synchGroup} (which renaming may make equal) have no
	 * cyclic dependencies through primed variables, for all of these commands together.
	 */
	private void checkNoCyclesForSynchs(List<String> synchGroup) throws PrismException
	{
		List<FactoredUpdate> updates = new ArrayList<>();
		for (int m = 0; m < numModules; m++) {
			for (FactoredUpdate fu : factoredUpdates[m]) {
				if (synchGroup.contains(fu.getCommand().getSynch())) {
					updates.add(fu);
				}
			}
		}
		Expression primedVar = FactoredUpdate.findCycle(updates);
		if (primedVar != null) {
			throw new PrismLangException(cycleDescription(synchGroup), primedVar);
		}
	}

	private static String cycleDescription(List<String> synchGroup)
	{
		return "Possible cyclic dependency between primed variables in updates of commands synchronising on \"" + String.join("\", \"", synchGroup) + "\"";
	}

	/**
	 * Find the combinations of commands (of different modules) synchronising on the {@code i}th action
	 * that have cyclic dependencies through primed variables, and add them to {@link #synchCycles}.
	 * These are errors in states where all of the commands are enabled (see {@link #addSynchCycleErrors}).
	 * If there are too many combinations to check, any possible cyclic dependency
	 * between all of the commands is an error.
	 */
	private void findCyclesForSynch(int i) throws PrismException
	{
		// Only commands that refer to primed variables assigned by others can be in a cycle
		List<List<FactoredUpdate>> updates = new ArrayList<>();
		long numCombinations = 1;
		for (int m = 0; m < numModules; m++) {
			List<FactoredUpdate> moduleUpdates = new ArrayList<>();
			for (FactoredUpdate fu : factoredUpdates[m]) {
				if (fu.getCommand().getSynch().equals(synchs.get(i)) && fu.readsOthersPrimed()) {
					moduleUpdates.add(fu);
				}
			}
			if (!moduleUpdates.isEmpty()) {
				updates.add(moduleUpdates);
				numCombinations = Math.min(numCombinations * (moduleUpdates.size() + 1), MAX_COMBINATIONS_CHECKED + 1);
			}
		}
		if (updates.size() < 2) {
			return;
		}
		if (numCombinations > MAX_COMBINATIONS_CHECKED) {
			checkNoCyclesForSynchs(List.of(synchs.get(i)));
			return;
		}
		findCyclesForSynchRec(i, updates, 0, new ArrayList<>());
	}

	/**
	 * Recursive part of {@link #findCyclesForSynch}: extend the combination {@code chosen}
	 * with (at most) one of the commands in each element of {@code updates}, from the {@code k}th one.
	 */
	private void findCyclesForSynchRec(int i, List<List<FactoredUpdate>> updates, int k, List<FactoredUpdate> chosen)
	{
		if (k == updates.size()) {
			return;
		}
		findCyclesForSynchRec(i, updates, k + 1, chosen);
		for (FactoredUpdate fu : updates.get(k)) {
			List<FactoredUpdate> extended = new ArrayList<>(chosen);
			extended.add(fu);
			Expression primedVar = FactoredUpdate.findCycle(extended);
			if (primedVar != null) {
				synchCycles.add(new SynchCycle(i, extended, primedVar));
			} else {
				findCyclesForSynchRec(i, updates, k + 1, extended);
			}
		}
	}

	/**
	 * Record as errors the states where all of the commands of one of the combinations
	 * in {@link #synchCycles} are enabled (and can synchronise).
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	private void addSynchCycleErrors(SystemDDs sysDDs) throws PrismException
	{
		for (SynchCycle cycle : synchCycles) {
			JDDNode enabled = sysDDs.synchs[cycle.synchIndex].guards.copy();
			for (FactoredUpdate fu : cycle.updates) {
				enabled = JDD.And(enabled, translateExpression(fu.getCommand().getGuard()));
			}
			errorStates.add(enabled, cycleDescription(List.of(synchs.get(cycle.synchIndex))), cycle.primedVar);
		}
	}

	/**
	 * Report an error if any of the states in which errors were found during translation
	 * (see {@link ErrorStates}) is reachable. To get the same (precise) error message as the
	 * explicit engine, the transitions and rewards of such a state are computed explicitly,
	 * which throws the error. The states with errors can be an over-approximation
	 * (for updates that refer to primed variables). If this is known to be the case
	 * (see {@link ErrorStates.Source#approximate}) and a state gives no error, then it does not have one.
	 * For others, up to {@link #MAX_ERROR_STATES_CHECKED} states are tried;
	 * if none gives an error, the error recorded during translation is reported
	 * (as it is if explicit exploration is not possible, i.e., for system...endsystem).
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 * @param reach BDD of the reachable states
	 */
	private void checkReachableErrors(JDDNode reach) throws PrismException
	{
		JDDNode candidates = JDD.And(reach.copy(), errorStatesDD.copy());
		if (candidates.equals(JDD.ZERO)) {
			JDD.Deref(candidates);
			return;
		}
		JDDNode first = null;
		try {
			// (explicit exploration does not support system...endsystem: then just report the recorded error)
			ModulesFileModelGenerator<Double> modelGen = null;
			if (modulesFile.getSystemDefn() == null) {
				modelGen = ModulesFileModelGenerator.createForDoubles((ModulesFile) modulesFile.deepCopy(), this);
			}
			if (modelGen == null) {
				first = JDD.RestrictToFirst(candidates.copy(), allDDRowVars);
			}
			int numChecked = 0;
			while (modelGen != null && numChecked < MAX_ERROR_STATES_CHECKED && !candidates.equals(JDD.ZERO)) {
				JDDNode stateDD = JDD.RestrictToFirst(candidates.copy(), allDDRowVars);
				// explore the state explicitly (which throws an exception for an error)
				try {
					State state = Model.convertBddToState(stateDD, allDDRowVars, varList);
					modelGen.exploreState(state);
					int numChoices = modelGen.getNumChoices();
					for (int i = 0; i < numChoices; i++) {
						int numTransitions = modelGen.getNumTransitions(i);
						for (int j = 0; j < numTransitions; j++) {
							modelGen.computeTransitionTarget(i, j);
						}
					}
					// and the rewards (negative values are allowed here, as in symbolic model construction)
					for (int r = 0; r < modelGen.getNumRewardStructs(); r++) {
						modelGen.getStateReward(r, state, true);
						for (int i = 0; i < numChoices; i++) {
							modelGen.getStateActionReward(r, state, modelGen.getChoiceAction(i), true);
						}
					}
					// no error found explicitly: ignore this state if it may not have one
					ErrorStates.Source source = errorStates.findSource(stateDD);
					if (source == null || !source.approximate) {
						numChecked++;
						if (first == null) {
							first = stateDD.copy();
						}
					}
				} finally {
					candidates = JDD.And(candidates, JDD.Not(stateDD));
				}
			}
			if (first == null) {
				return;
			}
			// no error found explicitly: report the one found during translation
			ErrorStates.Source source = errorStates.findSource(first);
			State state = Model.convertBddToState(first, allDDRowVars, varList);
			String msg = (source == null ? "Error" : source.description) + " in state " + state.toString(modulesFile);
			throw new PrismLangException(msg, source == null ? null : source.where);
		} finally {
			JDD.DerefNonNull(candidates, first);
		}
	}

	// translate modules decription to dds
	
	private void translateModules() throws PrismException
	{
		JDDNode tmp;
		int i;
		
		if (modulesFile.getSystemDefn() == null) {
			SystemFullParallel sys = new SystemFullParallel();
			for (i = 0; i < numModules; i++) {
				sys.addOperand(new SystemModule(moduleNames[i]));
			}
			translateSystemDefn(sys);
		}
		else {
			translateSystemDefn(modulesFile.getSystemDefn());
		}
		
//		if (type == ModulesFile.PROBABILISTIC) {
//			// divide each row by number of modules
//			trans = JDD.Apply(JDD.DIVIDE, trans, JDD.Constant(numModules));
//		}
		
		// for dtmcs, need to normalise each row to remove local nondeterminism
		if (modelType == ModelType.DTMC) {
			// divide each row by row sum
			tmp = JDD.SumAbstract(trans.copy(), allDDColVars);
			trans = JDD.Apply(JDD.DIVIDE, trans, tmp.copy());
			// also divide action info if needed
			if (storeTransActions) {
				for (i = 0; i < numSynchs + 1; i++) {
					transPerAction[i] = JDD.Apply(JDD.DIVIDE, transPerAction[i], tmp.copy());
				}
			}
			JDD.Deref(tmp);
		}
	}

	// build system according to composition expression
	
	private void translateSystemDefn(SystemDefn sys) throws PrismException
	{
		SystemDDs sysDDs;
		JDDNode tmp, v;
		int i, j, n, max;
		int[] synchMin;
		
		// initialise some values for synchMin
		// (stores min indices of dd vars to use for local nondet)
		synchMin = new int[numSynchs];
		for (i = 0; i < numSynchs; i++) {
			synchMin[i] = 0;
		}
		
		// build system recursively (descend parse tree)
		sysDDs = translateSystemDefnRec(sys, synchMin);
		for (ComponentDDs compDDs : sysDDs.synchs) {
			setUnchanged(compDDs);
		}
		addGlobalConflictErrors(sysDDs.ind);
		for (ComponentDDs compDDs : sysDDs.synchs) {
			addGlobalConflictErrors(compDDs);
		}
		checkSynchronisedProbRates(sysDDs);
		addSynchCycleErrors(sysDDs);
		
		// collect the states with errors: from each action, and from the checks after synchronisation
		// (including the outcomes with errors that are only known after synchronisation)
		errorStatesDD = JDD.Or(errorStates.takeStates(), sysDDs.ind.errors);
		errorStatesDD = JDD.Or(errorStatesDD, guardErrorStates);
		guardErrorStates = JDD.Constant(0);
		errorStatesDD = JDD.Or(errorStatesDD, JDD.ThereExists(sysDDs.ind.errorOutcomes, allDDColVars));
		for (i = 0; i < numSynchs; i++) {
			errorStatesDD = JDD.Or(errorStatesDD, sysDDs.synchs[i].errors);
			errorStatesDD = JDD.Or(errorStatesDD, JDD.ThereExists(sysDDs.synchs[i].errorOutcomes, allDDColVars));
			sysDDs.synchs[i].errors = sysDDs.synchs[i].errorOutcomes = null;
		}
		sysDDs.ind.errors = sysDDs.ind.errorOutcomes = null;
		errorStatesDD = JDD.And(errorStatesDD, range.copy());
		
		// for the nondeterministic case, add extra mtbdd variables to encode nondeterminism
		if (modelType == ModelType.MDP) {
			// need to make sure all parts have the same number of dd variables for nondeterminism
			// so we don't generate lots of extra nondeterministic choices
			// first compute max number of variables used
			max = sysDDs.ind.max;
			for (i = 0; i < numSynchs; i++) {
				if (sysDDs.synchs[i].max > max) {
					max = sysDDs.synchs[i].max;
				}
			}
			// check independent bit has this many variables
			if (max > sysDDs.ind.max) {
				tmp = JDD.Constant(1);
				for (i = sysDDs.ind.max; i < max; i++) {
					v = ddChoiceVars[ddChoiceVars.length-i-1];
					JDD.Ref(v);
					tmp = JDD.And(tmp, JDD.Not(v));
				}
				sysDDs.ind.trans = JDD.Apply(JDD.TIMES, sysDDs.ind.trans, tmp);
				sysDDs.ind.max = max;
			}
			// check each synchronous bit has this many variables
			for (i = 0; i < numSynchs; i++) {
				if (max > sysDDs.synchs[i].max) {
					tmp = JDD.Constant(1);
					for (j = sysDDs.synchs[i].max; j < max; j++) {
						v = ddChoiceVars[ddChoiceVars.length-j-1];
						JDD.Ref(v);
						tmp = JDD.And(tmp, JDD.Not(v));
					}
					sysDDs.synchs[i].trans = JDD.Apply(JDD.TIMES, sysDDs.synchs[i].trans, tmp);
					sysDDs.synchs[i].max = max;
				}
			}
			// now add in new mtbdd variables to distinguish between actions
			// independent bit
			tmp = JDD.Constant(1);
			for (i = 0; i < numSynchs; i++) {
				tmp = JDD.And(tmp, JDD.Not(ddSynchVars[i].copy()));
			}
			sysDDs.ind.trans = JDD.Apply(JDD.TIMES, tmp, sysDDs.ind.trans);
			// synchronous bits
			for (i = 0; i < numSynchs; i++) {
				tmp = JDD.Constant(1);
				for (j = 0; j < numSynchs; j++) {
					if (j == i) {
						tmp = JDD.And(tmp, ddSynchVars[j].copy());
					}
					else {
						tmp = JDD.And(tmp, JDD.Not(ddSynchVars[j].copy()));
					}
				}
				sysDDs.synchs[i].trans = JDD.Apply(JDD.TIMES, tmp, sysDDs.synchs[i].trans);
			}
		}
		
		// build state and transition rewards
		// (and add any states with errors in rewards to those with errors in updates)
		try {
			computeRewards(sysDDs);
		} catch (PrismException e) {
			sysDDs.clear();
			throw e;
		}
		errorStatesDD = JDD.Or(errorStatesDD, JDD.And(errorStates.takeStates(), range.copy()));
		
		// now, for all model types, transition matrix can be built by summing over all actions
		// also build transition rewards at the same time
		n = modulesFile.getNumRewardStructs();
		trans = sysDDs.ind.trans.copy();
		for (j = 0; j < n; j++) {
			transRewards[j] = sysDDs.ind.rewards[j];
		}
		for (i = 0; i < numSynchs; i++) {
			trans = JDD.Apply(JDD.PLUS, trans, sysDDs.synchs[i].trans.copy());
			for (j = 0; j < n; j++) {
				transRewards[j] = JDD.Apply(JDD.PLUS, transRewards[j], sysDDs.synchs[i].rewards[j]);
			}
		}
		// For D/CTMCs, final rewards are scaled by dividing by total prob/rate for each transition
		// (when individual transition rewards are computed, they are multiplied by individual probs/rates).
		// Need to do this (for D/CTMCs) because transition prob/rate can be the sum of values from
		// several different actions; this gives us the "expected" reward for each transition.
		// (Note, for MDPs, nondeterministic choices are always kept separate so this never occurs.)
		if (modelType != ModelType.MDP) {
			n = modulesFile.getNumRewardStructs();
			for (j = 0; j < n; j++) {
				transRewards[j] = JDD.Apply(JDD.DIVIDE, transRewards[j], trans.copy());
			}
		}
		
		// For MDPs, we take a copy of the DDs used to construct the part
		// of the transition matrix that corresponds to each action
		if (modelType == ModelType.MDP && storeTransParts) {
			transInd = JDD.ThereExists(JDD.GreaterThan(sysDDs.ind.trans.copy(), 0), allDDColVars);
			transSynch = new JDDNode[numSynchs];
			for (i = 0; i < numSynchs; i++) {
				transSynch[i] = JDD.ThereExists(JDD.GreaterThan(sysDDs.synchs[i].trans.copy(), 0), allDDColVars);
			}
		}
		
		// If required, we also build MTBDD(s) to store the action labels for each transition.
		// The indexing of actions is as follows:
		// independent ("tau", non-action-labelled) transitions have index 0;
		// action-labelled transitions are 1-indexed using the ordering from the model file,
		// i.e. adding 1 to the list of actions from modulesFile.getSynchs().
		// What is actually stored differs for each model type.
		// For MDPs, we just store the action (index) for each state and nondet choice
		// (as an MTBDD 'transActions' over allDDRowVars and allDDNondetVars, with terminals giving index).  
		// For D/CTMCs, we have store to store a copy of the transition matrix for each action
		// (as numSynchs+1 MTBDDs 'transPerAction' over allDDRowVars/allDDColVars, with terminals giving prob/rate)  
		// because one global transition can come from several different actions.
		if (storeTransActions) {
			// Initialise storage to null so we know what we have used
			transActions = null;
			transPerAction = null;
			switch (modelType) {
			case MDP:
				transActions = JDD.Constant(0);
				// Don't need to store info for independent (action-less) transitions
				// as they are encoded as 0 anyway
				//JDD.Ref(sysDDs.ind.trans);
				//tmp = JDD.ThereExists(JDD.GreaterThan(sysDDs.ind.trans, 0), allDDColVars);
				//transActions = JDD.Apply(JDD.PLUS, transActions, JDD.Apply(JDD.TIMES, tmp, JDD.Constant(1)));
				for (i = 0; i < numSynchs; i++) {
					tmp = JDD.ThereExists(JDD.GreaterThan(sysDDs.synchs[i].trans.copy(), 0), allDDColVars);
					transActions = JDD.Apply(JDD.PLUS, transActions, JDD.Apply(JDD.TIMES, tmp, JDD.Constant(1+i)));
				}
				break;
			case DTMC:
			case CTMC:
				// Just reference DDs and copy them to new array
				transPerAction = new JDDNode[numSynchs + 1];
				transPerAction[0] = sysDDs.ind.trans.copy();
				for (i = 0; i < numSynchs; i++) {
					transPerAction[i + 1] = sysDDs.synchs[i].trans.copy();
				}
				break;
			}
		}
		
		// deref bits of ComponentDD objects - we don't need them any more
		JDD.Deref(sysDDs.ind.guards);
		JDD.Deref(sysDDs.ind.trans);
		for (i = 0; i < numSynchs; i++) {
			JDD.Deref(sysDDs.synchs[i].guards);
			JDD.Deref(sysDDs.synchs[i].trans);
		}
		JDD.Deref(sysDDs.id);
	}

	// recursive part of system composition (descend parse tree)
	
	private SystemDDs translateSystemDefnRec(SystemDefn sys, int[] synchMin) throws PrismException
	{
		SystemDDs sysDDs;
		
		// determine type of current parse tree node
		// and pass to relevant method
		if (sys instanceof SystemModule) {
			sysDDs = translateSystemModule((SystemModule)sys, synchMin);
		}
		else if (sys instanceof SystemBrackets) {
			sysDDs = translateSystemDefnRec(((SystemBrackets)sys).getOperand(), synchMin);
		}
		else if (sys instanceof SystemFullParallel) {
			sysDDs = translateSystemFullParallel((SystemFullParallel)sys, synchMin);
		}
		else if (sys instanceof SystemInterleaved) {
			sysDDs = translateSystemInterleaved((SystemInterleaved)sys, synchMin);
		}
		else if (sys instanceof SystemParallel) {
			sysDDs = translateSystemParallel((SystemParallel)sys, synchMin);
		}
		else if (sys instanceof SystemHide) {
			sysDDs = translateSystemHide((SystemHide)sys, synchMin);
		}
		else if (sys instanceof SystemRename) {
			sysDDs = translateSystemRename((SystemRename)sys, synchMin);
		}
		else if (sys instanceof SystemReference) {
			String name = ((SystemReference) sys).getName();
			SystemDefn sysRef = modulesFile.getSystemDefnByName(name);
			if (sysRef == null)
				throw new PrismLangException("Reference to system " + sys + " which does not exist", sys);
			sysDDs = translateSystemDefnRec(sysRef, synchMin);
		}
		else {
			throw new PrismLangException("Unknown operator in model construction", sys);
		}
		
		return sysDDs;
	}

	// system composition (module)
	
	private SystemDDs translateSystemModule(SystemModule sys, int[] synchMin) throws PrismException
	{
		SystemDDs sysDDs;
		parser.ast.Module module;
		String synch;
		int i, m;
		
		// create object to store result
		sysDDs = new SystemDDs(numSynchs);
		
		// determine which module it is
		m = modulesFile.getModuleIndex(sys.getName());
		module = modulesFile.getModule(m);
		
		try {
			// build mtbdd for independent bit
			sysDDs.ind = translateModule(m, module, "", 0);
			// build mtbdd for each synchronising action
			for (i = 0; i < numSynchs; i++) {
				synch = synchs.get(i);
				sysDDs.synchs[i] = translateModule(m, module, synch, synchMin[i]);
			}
		} catch (PrismException e) {
			sysDDs.clear();
			throw e;
		}
		// store identity matrix
		sysDDs.id = moduleIdentities[m].copy();
		
		// store synchs used
		sysDDs.allSynchs.addAll(module.getAllSynchs());
		
		return sysDDs;
	}

	// system composition (full parallel)
	
	private SystemDDs translateSystemFullParallel(SystemFullParallel sys, int[] synchMin) throws PrismException
	{
		SystemDDs sysDDs1, sysDDs2, sysDDs;
		int[] newSynchMin;
		int i, j;
		
		// construct mtbdds for first operand
		sysDDs = translateSystemDefnRec(sys.getOperand(0), synchMin);
		
		// loop through all other operands in the parallel operator
		for (i = 1; i < sys.getNumOperands(); i++) {
		
			// change min to max for potentially synchronising actions
			// store this in new array - old one may still be used elsewhere
			newSynchMin = new int[numSynchs];
			for (j = 0; j < numSynchs; j++) {
				if (sysDDs.allSynchs.contains(synchs.get(j))) {
					newSynchMin[j] = sysDDs.synchs[j].max;
				}
				else {
					newSynchMin[j] = synchMin[j];
				}
			}
			
			// construct mtbdds for next operand
			try {
				sysDDs2 = translateSystemDefnRec(sys.getOperand(i), newSynchMin);
			} catch (PrismException e) {
				sysDDs.clear();
				throw e;
			}
			// move sysDDs (operands composed so far) into sysDDs1
			sysDDs1 = sysDDs;
			// we are going to combine sysDDs1 and sysDDs2 and put the result into sysDDs
			sysDDs = new SystemDDs(numSynchs);
			
			// combine mtbdds for independent bit
			sysDDs.ind = translateNonSynchronising(sysDDs1.ind, sysDDs2.ind, sysDDs1.id, sysDDs2.id);
			
			// combine mtbdds for each synchronising action
			for (j = 0; j < numSynchs; j++) {
				// if one operand does not use this action,
				// do asynchronous parallel composition
				if ((sysDDs1.allSynchs.contains(synchs.get(j))?1:0) + (sysDDs2.allSynchs.contains(synchs.get(j))?1:0) == 1) {
					sysDDs.synchs[j] = translateNonSynchronising(sysDDs1.synchs[j], sysDDs2.synchs[j], sysDDs1.id, sysDDs2.id);
				}
				else {
					sysDDs.synchs[j] = translateSynchronising(sysDDs1.synchs[j], sysDDs2.synchs[j]);
				}
			}
			
			// compute identity
			sysDDs.id = JDD.Apply(JDD.TIMES, sysDDs1.id, sysDDs2.id);
			
			// combine lists of synchs
			sysDDs.allSynchs.addAll(sysDDs1.allSynchs);
			sysDDs.allSynchs.addAll(sysDDs2.allSynchs);
		}
		
		return sysDDs;
	}

	// system composition (interleaved)
		
	private SystemDDs translateSystemInterleaved(SystemInterleaved sys, int[] synchMin) throws PrismException
	{
		SystemDDs sysDDs1, sysDDs2, sysDDs;
		int i, j;
	
		// construct mtbdds for first operand
		sysDDs = translateSystemDefnRec(sys.getOperand(0), synchMin);
		
		// loop through all other operands in the parallel operator
		for (i = 1; i < sys.getNumOperands(); i++) {
		
			// construct mtbdds for next operand
			try {
				sysDDs2 = translateSystemDefnRec(sys.getOperand(i), synchMin);
			} catch (PrismException e) {
				sysDDs.clear();
				throw e;
			}
			// move sysDDs (operands composed so far) into sysDDs1
			sysDDs1 = sysDDs;
			// we are going to combine sysDDs1 and sysDDs2 and put the result into sysDDs
			sysDDs = new SystemDDs(numSynchs);
			
			// combine mtbdds for independent bit
			sysDDs.ind = translateNonSynchronising(sysDDs1.ind, sysDDs2.ind, sysDDs1.id, sysDDs2.id);
			
			// combine mtbdds for each synchronising action
			for (j = 0; j < numSynchs; j++) {
				sysDDs.synchs[j] = translateNonSynchronising(sysDDs1.synchs[j], sysDDs2.synchs[j], sysDDs1.id, sysDDs2.id);
			}
			
			// compute identity
			sysDDs.id = JDD.Apply(JDD.TIMES, sysDDs1.id, sysDDs2.id);
			
			// combine lists of synchs
			sysDDs.allSynchs.addAll(sysDDs1.allSynchs);
			sysDDs.allSynchs.addAll(sysDDs2.allSynchs);
		}
		
		return sysDDs;
	}

	// system composition (parallel over actions)
	
	private SystemDDs translateSystemParallel(SystemParallel sys, int[] synchMin) throws PrismException
	{
		SystemDDs sysDDs1, sysDDs2, sysDDs;
		boolean[] synchBool;
		int[] newSynchMin;
		int i;
		
		// go thru all synchronising actions and decide if we will synchronise on each one
		synchBool = new boolean[numSynchs];
		for (i = 0; i < numSynchs; i++) {
			synchBool[i] = sys.containsAction(synchs.get(i));
		}
		
		// construct mtbdds for first operand
		sysDDs1 = translateSystemDefnRec(sys.getOperand1(), synchMin);
		
		// change min to max for synchronising actions
		// store this in new array - old one may still be used elsewhere
		newSynchMin = new int[numSynchs];
		for (i = 0; i < numSynchs; i++) {
			if (synchBool[i]) {
				newSynchMin[i] = sysDDs1.synchs[i].max;
			}
			else {
				newSynchMin[i] = synchMin[i];
			}
		}
		
		// construct mtbdds for second operand
		try {
			sysDDs2 = translateSystemDefnRec(sys.getOperand2(), newSynchMin);
		} catch (PrismException e) {
			sysDDs1.clear();
			throw e;
		}
		
		// create object to store mtbdds
		sysDDs = new SystemDDs(numSynchs);
		
		// combine mtbdds for independent bit
		sysDDs.ind = translateNonSynchronising(sysDDs1.ind, sysDDs2.ind, sysDDs1.id, sysDDs2.id);
		
		// combine mtbdds for each synchronising action
		for (i = 0; i < numSynchs; i++) {
			if (synchBool[i]) {
				sysDDs.synchs[i] = translateSynchronising(sysDDs1.synchs[i], sysDDs2.synchs[i]);
			}
			else {
				sysDDs.synchs[i] = translateNonSynchronising(sysDDs1.synchs[i], sysDDs2.synchs[i], sysDDs1.id, sysDDs2.id);
			}
		}
		
		// combine mtbdds for identity matrices
		sysDDs.id = JDD.Apply(JDD.TIMES, sysDDs1.id, sysDDs2.id);
		
		// combine lists of synchs
		sysDDs.allSynchs.addAll(sysDDs1.allSynchs);
		sysDDs.allSynchs.addAll(sysDDs2.allSynchs);
		
		return sysDDs;
	}
	
	// system composition (hide)
	
	private SystemDDs translateSystemHide(SystemHide sys, int[] synchMin) throws PrismException
	{
		SystemDDs sysDDs1, sysDDs;
		int[] newSynchMin;
		int i;
		
		// reset synchMin to 0 for actions to be hidden
		// store this in new array - old one may still be used elsewhere
		newSynchMin = new int[numSynchs];
		for (i = 0; i < numSynchs; i++) {
			if (sys.containsAction(synchs.get(i))) {
				newSynchMin[i] = 0;
			}
			else {
				newSynchMin[i] = synchMin[i];
			}
		}
		
		// construct mtbdds for operand
		sysDDs1 = translateSystemDefnRec(sys.getOperand(), newSynchMin);
		
		// create object to store mtbdds for result
		sysDDs = new SystemDDs(numSynchs);
		
		// copy across independent bit
		sysDDs.ind = sysDDs1.ind;
		
		// go thru all synchronising actions
		for (i = 0; i < numSynchs; i++) {
			
			// if the action is in the set to be hidden, hide it...
			// note that it doesn't matter if an action is included more than once in the set
			// (although this would be picked up during the syntax check anyway)
			if (sys.containsAction(synchs.get(i))) {
				
				// move these transitions into the independent bit
				setUnchanged(sysDDs1.synchs[i]);
				sysDDs.ind = combineComponentDDs(sysDDs.ind, sysDDs1.synchs[i]);
				
				// create empty mtbdd for action
				sysDDs.synchs[i] = new ComponentDDs();
				sysDDs.synchs[i].guards = JDD.Constant(0);
				sysDDs.synchs[i].trans = JDD.Constant(0);
				sysDDs.synchs[i].errors = JDD.Constant(0);
				sysDDs.synchs[i].errorOutcomes = JDD.Constant(0);
				sysDDs.synchs[i].min = 0;
				sysDDs.synchs[i].max = 0;
			}
			// otherwise just copy it across
			else {
				sysDDs.synchs[i] = sysDDs1.synchs[i];
			}
		}
		
		// copy identity too
		sysDDs.id = sysDDs1.id;
		
		// modify list of synchs
		sysDDs.allSynchs.addAll(sysDDs1.allSynchs);
		for (i = 0; i < sys.getNumActions(); i++) {
			sysDDs.allSynchs.remove(sys.getAction(i));
		}
		
		return sysDDs;
	}

	// system composition (rename)
	
	private SystemDDs translateSystemRename(SystemRename sys, int[] synchMin) throws PrismException
	{
		SystemDDs sysDDs1, sysDDs;
		int[] newSynchMin;
		int i, j;
		String s;
		Iterator<String> iter;
		
		// swap some values in synchMin due to renaming
		// store this in new array - old one may still be used elsewhere
		newSynchMin = new int[numSynchs];
		for (i = 0; i < numSynchs; i++) {
			// find out what this action is renamed to
			// (this may be itself, i.e. it's not renamed)
			s = sys.getNewName(synchs.get(i));
			j = synchs.indexOf(s);
			if (j == -1) {
				throw new PrismLangException("Invalid action name \"" + s + "\" in renaming", sys);
			}
			newSynchMin[i] = synchMin[j];
		}
		
		// construct mtbdds for operand
		sysDDs1 = translateSystemDefnRec(sys.getOperand(), newSynchMin);
		
		// create object to store mtbdds for result
		sysDDs = new SystemDDs(numSynchs);
		
		// copy across independent bit
		sysDDs.ind = sysDDs1.ind;
		
		// initially there are no mtbdds in result
		for (i = 0; i < numSynchs; i++) {
			sysDDs.synchs[i] = new ComponentDDs();
			sysDDs.synchs[i].guards = JDD.Constant(0);
			sysDDs.synchs[i].trans = JDD.Constant(0);
			sysDDs.synchs[i].errors = JDD.Constant(0);
			sysDDs.synchs[i].errorOutcomes = JDD.Constant(0);
			sysDDs.synchs[i].min = 0;
			sysDDs.synchs[i].max = 0;
		}
		
		// go thru all synchronising actions
		for (i = 0; i < numSynchs; i++) {
		
			// find out what this action is renamed to
			// (this may be itself, i.e. it's not renamed)
			// then add it to result
			s = sys.getNewName(synchs.get(i));
			j = synchs.indexOf(s);
			if (j == -1) {
				throw new PrismLangException("Invalid action name \"" + s + "\" in renaming", sys);
			}
			sysDDs.synchs[j] = combineComponentDDs(sysDDs.synchs[j], sysDDs1.synchs[i]);
		}
		
		// copy identity too
		sysDDs.id = sysDDs1.id;
		
		// modify list of synchs
		iter = sysDDs1.allSynchs.iterator();
		while (iter.hasNext()) {
			sysDDs.allSynchs.add(sys.getNewName(iter.next()));
		}
		
		return sysDDs;
	}

	private ComponentDDs translateSynchronising(ComponentDDs compDDs1, ComponentDDs compDDs2) throws PrismException
	{
		ComponentDDs compDDs;
		
		// create object to store result
		compDDs = new ComponentDDs();
		
		// combine parts synchronously
		// first guards
		JDD.Ref(compDDs1.guards);
		JDD.Ref(compDDs2.guards);
		compDDs.guards = JDD.And(compDDs1.guards, compDDs2.guards);
		// then transitions
		JDD.Ref(compDDs1.trans);
		JDD.Ref(compDDs2.trans);
		compDDs.trans = JDD.Apply(JDD.TIMES, compDDs1.trans, compDDs2.trans);
		// then errors: those of either part, where the other part is enabled too
		compDDs.errors = JDD.Or(JDD.And(compDDs1.errors, compDDs2.guards.copy()), JDD.And(compDDs2.errors, compDDs1.guards.copy()));
		// and outcomes with errors of either part, combined with the outcomes of the other part
		// (any of them, including those with errors)
		if (compDDs1.errorOutcomes.equals(JDD.ZERO) && compDDs2.errorOutcomes.equals(JDD.ZERO)) {
			JDD.Deref(compDDs2.errorOutcomes);
			compDDs.errorOutcomes = compDDs1.errorOutcomes;
		} else {
			JDDNode out1 = allOutcomes(compDDs1);
			JDDNode out2 = allOutcomes(compDDs2);
			compDDs.errorOutcomes = JDD.Or(JDD.And(compDDs1.errorOutcomes, out2), JDD.And(compDDs2.errorOutcomes, out1));
		}
		// it is an error if both parts assign the same global variable
		compDDs.conflicts = combineStates(compDDs1.conflicts, compDDs2.conflicts);
		for (int v : compDDs1.assigned.keySet()) {
			if (compDDs2.assigned.containsKey(v)) {
				JDDNode both = JDD.And(compDDs1.assigned.get(v).copy(), compDDs2.assigned.get(v).copy());
				compDDs.conflicts.merge(v, both, JDD::Or);
			}
		}
		compDDs.assigned = combineStates(compDDs1.assigned, compDDs2.assigned);
		// (for both of these too, both parts must be enabled)
		compDDs.conflicts.replaceAll((v, dd) -> JDD.And(dd, compDDs.guards.copy()));
		compDDs.assigned.replaceAll((v, dd) -> JDD.And(dd, compDDs.guards.copy()));
		// compute new min/max
		compDDs.min = (compDDs1.min < compDDs2.min) ? compDDs1.min : compDDs2.min;
		compDDs.max = (compDDs1.max > compDDs2.max) ? compDDs1.max : compDDs2.max;
		
		// deref old stuff
		JDD.Deref(compDDs1.guards);
		JDD.Deref(compDDs2.guards);
		JDD.Deref(compDDs1.trans);
		JDD.Deref(compDDs2.trans);
		
		return compDDs;
	}

	/**
	 * Get all outcomes (transitions, including those with errors) of a component,
	 * for any nondeterministic choice, as a BDD over row and column variables.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode allOutcomes(ComponentDDs compDDs)
	{
		JDDNode out = JDD.GreaterThan(compDDs.trans.copy(), 0);
		if (allDDNondetVars != null) {
			out = JDD.ThereExists(out, allDDNondetVars);
		}
		return JDD.Or(out, compDDs.errorOutcomes.copy());
	}

	private ComponentDDs translateNonSynchronising(ComponentDDs compDDs1, ComponentDDs compDDs2, JDDNode id1, JDDNode id2) throws PrismException
	{
		ComponentDDs compDDs;
		
		// add identities to mtbdds for transitions
		JDD.Ref(id2);
		compDDs1.trans = JDD.Apply(JDD.TIMES, compDDs1.trans, id2);
		JDD.Ref(id1);
		compDDs2.trans = JDD.Apply(JDD.TIMES, compDDs2.trans, id1);
		// and to outcomes with errors
		if (!compDDs1.errorOutcomes.equals(JDD.ZERO)) {
			compDDs1.errorOutcomes = JDD.And(compDDs1.errorOutcomes, id2.copy());
		}
		if (!compDDs2.errorOutcomes.equals(JDD.ZERO)) {
			compDDs2.errorOutcomes = JDD.And(compDDs2.errorOutcomes, id1.copy());
		}
		
		compDDs = combineComponentDDs(compDDs1, compDDs2);
		
		return compDDs;
	}

	private ComponentDDs combineComponentDDs(ComponentDDs compDDs1, ComponentDDs compDDs2) throws PrismException
	{
		ComponentDDs compDDs;
		JDDNode tmp, v;
		int i;
		
		// create object to store result
		compDDs = new ComponentDDs();
		
		// global variables assigned by one part are unchanged by the other
		for (int g : synchGlobals.stream().toArray()) {
			JDDNode assigned1 = compDDs1.assigned.getOrDefault(g, JDD.ZERO);
			JDDNode assigned2 = compDDs2.assigned.getOrDefault(g, JDD.ZERO);
			setUnchanged(compDDs1, g, JDD.And(assigned2.copy(), JDD.Not(assigned1.copy())));
			setUnchanged(compDDs2, g, JDD.And(assigned1.copy(), JDD.Not(assigned2.copy())));
		}
		compDDs.assigned = combineStates(compDDs1.assigned, compDDs2.assigned);
		compDDs.conflicts = combineStates(compDDs1.conflicts, compDDs2.conflicts);
		// errors of either part
		compDDs.errors = JDD.Or(compDDs1.errors, compDDs2.errors);
		compDDs.errorOutcomes = JDD.Or(compDDs1.errorOutcomes, compDDs2.errorOutcomes);
		
		// if no nondeterminism - just add
		if (modelType != ModelType.MDP) {
			compDDs.guards = JDD.Or(compDDs1.guards, compDDs2.guards);
			compDDs.trans = JDD.Apply(JDD.PLUS, compDDs1.trans, compDDs2.trans);
			compDDs.min = 0;
			compDDs.max = 0;
		}
		// if there's nondeterminism, but one part is empty, it's also easy
		// (its guards are still needed, e.g., to find errors in states where commands are enabled)
		else if (compDDs1.trans.equals(JDD.ZERO)) {
			compDDs.guards = JDD.Or(compDDs1.guards, compDDs2.guards);
			JDD.Deref(compDDs1.trans);
			compDDs.trans = compDDs2.trans;
			compDDs.min = compDDs2.min;
			compDDs.max = compDDs2.max;
		}
		else if (compDDs2.trans.equals(JDD.ZERO)) {
			compDDs.guards = JDD.Or(compDDs1.guards, compDDs2.guards);
			JDD.Deref(compDDs2.trans);
			compDDs.trans = compDDs1.trans;
			compDDs.min = compDDs1.min;
			compDDs.max = compDDs1.max;
		}
		// otherwise, it's a bit more complicated...
		else {
			// make sure two bits have the same number of dd variables for nondeterminism
			// (so we don't generate lots of extra nondeterministic choices)
			if (compDDs1.max > compDDs2.max) {
				tmp = JDD.Constant(1);
				for (i = compDDs2.max; i < compDDs1.max; i++) {
					v = ddChoiceVars[ddChoiceVars.length-i-1];
					JDD.Ref(v);
					tmp = JDD.And(tmp, JDD.Not(v));
				}
				compDDs2.trans = JDD.Apply(JDD.TIMES, compDDs2.trans, tmp);
				compDDs2.max = compDDs1.max;
			}
			else if (compDDs2.max > compDDs1.max) {
				tmp = JDD.Constant(1);
				for (i = compDDs1.max; i < compDDs2.max; i++) {
					v = ddChoiceVars[ddChoiceVars.length-i-1];
					JDD.Ref(v);
					tmp = JDD.And(tmp, JDD.Not(v));
				}
				compDDs1.trans = JDD.Apply(JDD.TIMES, compDDs1.trans, tmp);
				compDDs1.max = compDDs2.max;
			}
			// and then combine
			if (ddChoiceVars.length-compDDs1.max-1 < 0)
				throw new PrismException("Insufficient BDD variables allocated for nondeterminism - please report this as a bug. Thank you");
			v = ddChoiceVars[ddChoiceVars.length-compDDs1.max-1];
			compDDs.guards = JDD.Or(compDDs1.guards, compDDs2.guards);
			JDD.Ref(v);
			compDDs.trans = JDD.ITE(v, compDDs2.trans, compDDs1.trans);
			compDDs.min = compDDs1.min;
			compDDs.max = compDDs1.max+1;
		}
		
		return compDDs;
	}
	
	/**
	 * Get the union, for each global variable, of the states stored for two components
	 * (see {@link ComponentDDs#assigned} and {@link ComponentDDs#conflicts}).
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>states1, states2</i> ]
	 */
	private java.util.Map<Integer, JDDNode> combineStates(java.util.Map<Integer, JDDNode> states1, java.util.Map<Integer, JDDNode> states2)
	{
		states2.forEach((v, dd) -> states1.merge(v, dd, JDD::Or));
		return states1;
	}

	/**
	 * Record as errors the states where modules that synchronise assign the same global variable,
	 * once a component has been composed with all others (see {@link ComponentDDs#conflicts}).
	 */
	private void addGlobalConflictErrors(ComponentDDs compDDs)
	{
		compDDs.conflicts.forEach((v, dd) -> errorStates.add(dd, "Global variable \"" + varList.getName(v) + "\" is modified by two modules that synchronise", null));
		compDDs.conflicts.clear();
	}

	/**
	 * Make global variables unchanged by the transitions of a component that leave them open,
	 * i.e., where it assigns them in no enabled command (see {@link ComponentDDs#assigned}),
	 * because it will not be synchronised with any others.
	 */
	private void setUnchanged(ComponentDDs compDDs)
	{
		for (int v : synchGlobals.stream().toArray()) {
			JDDNode assigned = compDDs.assigned.containsKey(v) ? compDDs.assigned.remove(v) : JDD.Constant(0);
			setUnchanged(compDDs, v, JDD.Not(assigned));
		}
	}

	/**
	 * Make global variable {@code v} unchanged by the transitions of a component from the states {@code states}.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>states</i> ]
	 */
	private void setUnchanged(ComponentDDs compDDs, int v, JDDNode states)
	{
		JDDNode unchanged = JDD.Or(JDD.Not(states), varIdentities[v].copy());
		compDDs.trans = JDD.Times(compDDs.trans, unchanged.copy());
		compDDs.errorOutcomes = JDD.And(compDDs.errorOutcomes, unchanged);
	}

	// translate a single module to a dd
	// for a given synchronizing action ("" = none)
	
	private ComponentDDs translateModule(int m, parser.ast.Module module, String synch, int synchMin) throws PrismException
	{
		ComponentDDs compDDs;
		CommandDDs[] commandsDDs;
		Command command;
		int l, numCommands;
		boolean match;
		
		// get number of commands and set up array accordingly
		numCommands = module.getNumCommands();
		commandsDDs = new CommandDDs[numCommands];

		// translate guard/updates for each command of the module
		for (l = 0; l < numCommands; l++) {
			command = module.getCommand(l);
			// check if command matches requested synch
			match = false;
			if (synch == "") {
				if (command.getSynch() == "") match = true;
			}
			else {
				if (command.getSynch().equals(synch)) match = true;
			}
			// if so translate
			if (match) {
				// store in array (on error, deref those for earlier commands)
				try {
					commandsDDs[l] = translateCommand(m, module, l, command);
				} catch (PrismException e) {
					for (int l2 = 0; l2 < l; l2++) {
						commandsDDs[l2].clear();
					}
					throw e;
				}
			}
			// otherwise use 0
			else {
				commandsDDs[l] = new CommandDDs();
			}
		}

		// find the states where some command assigns each global variable:
		// there, commands that do not assign it leave it unchanged
		java.util.Map<Integer, JDDNode> assigned = new java.util.TreeMap<>();
		if (!"".equals(synch)) {
			for (int v : synchGlobals.stream().toArray()) {
				JDDNode states = JDD.Constant(0);
				for (l = 0; l < numCommands; l++) {
					if (factoredUpdates[m][l].getRoot().getAssigned().get(v)) {
						states = JDD.Or(states, commandsDDs[l].guard.copy());
					}
				}
				for (l = 0; l < numCommands; l++) {
					if (!factoredUpdates[m][l].getRoot().getAssigned().get(v)) {
						JDDNode unchanged = JDD.Or(JDD.Not(states.copy()), varIdentities[v].copy());
						commandsDDs[l].up = JDD.Times(commandsDDs[l].up, unchanged.copy());
						commandsDDs[l].errorOutcomes = JDD.And(commandsDDs[l].errorOutcomes, unchanged);
					}
				}
				assigned.put(v, states);
			}
		}

		// combine guard/updates dds for each command
		if (modelType == ModelType.DTMC) {
			compDDs = combineCommandsProb(m, commandsDDs);
		} else if (modelType == ModelType.MDP) {
			compDDs = combineCommandsNondet(m, commandsDDs, synchMin);
		} else if (modelType == ModelType.CTMC) {
			compDDs = combineCommandsStoch(m, commandsDDs);
		} else {
			throw new PrismException("Unknown model type");
		}
		compDDs.assigned = assigned;

		// deref guards/updates
		for (CommandDDs c : commandsDDs) {
			c.clear();
		}

		return compDDs;
	}

	/**
	 * Translate a command to a CommandDDs.
	 * <br>[ REFs: <i>result</i> ]
	 */
	private CommandDDs translateCommand(int m, parser.ast.Module module, int l, Command command) throws PrismException
	{
		JDDNode guardDD, upDD = null, errorsDD = null, errorOutcomesDD = null;
		// translate guard
		guardDD = translateExpression(command.getGuard());
		guardDD = JDD.Times(guardDD, range.copy());
		// errors in the guard (in any state, as the guard of every command is evaluated)
		JDDNode guardErrors;
		try {
			guardErrors = JDD.And(translateErrors(command.getGuard()), range.copy());
		} catch (Exception|StackOverflowError e) {
			JDD.Deref(guardDD);
			throw e;
		}
		errorStates.addSource(guardErrors.copy(), EXPRESSION_ERROR, command.getGuard(), false);
		guardErrorStates = JDD.Or(guardErrorStates, guardErrors);
		// check for false guard
		if (guardDD.equals(JDD.ZERO)) {
			// display a warning (unless guard is "false", in which case was probably intentional
			if (!Expression.isFalse(command.getGuard())) {
				String s = "Guard for command " + (l+1) + " of module \"" + module.getName() + "\" is never satisfied.";
				mainLog.printWarning(s);
			}
			// no point bothering to compute the mtbdds for the update
			// if the guard is never satisfied
			upDD = JDD.Constant(0);
			errorsDD = JDD.Constant(0);
			errorOutcomesDD = JDD.Constant(0);
		}
		else {
			// translate updates and do some checks on probs/rates
			UpdateDDs up = null;
			boolean synch = !"".equals(command.getSynch());
			// next values of other modules' variables: unchanged for an independent command,
			// so use their current values; for a synchronising command, the sums of
			// probabilities/rates are only known after synchronisation (checked there)
			boolean otherModulesPrimes = !otherModulesPrimedReads(m, factoredUpdates[m][l]).isEmpty();
			if (otherModulesPrimes && !synch) {
				JDDVars[] colVars = varDDColVars.clone();
				for (int v = 0; v < numVars; v++) {
					if (varList.getModule(v) != m && varList.getModule(v) != -1) {
						colVars[v] = varDDRowVars[v];
					}
				}
				expr2mtbdd.setVarDDColVarsForPrimes(colVars);
			}
			openGlobals = getOpenGlobals(m, factoredUpdates[m][l]);
			// errors in the update only matter where the guard is true
			errorStates.pushContext(guardDD.copy());
			// (errors in outcomes that depend on the next values of other modules' variables
			// are only known after synchronisation)
			if (otherModulesPrimes && synch) {
				deferredErrorOutcomes = JDD.Constant(0);
			}
			try {
				up = translateUpdates(m, l, command, guardDD);
				up.up = JDD.Times(up.up, guardDD.copy());
				upDD = up.up.copy();
				checkCommandProbRates(m, module, l, command, guardDD, upDD, otherModulesPrimes && synch);
			} catch (Throwable e) {
				JDD.DerefNonNull(guardDD, upDD);
				JDD.DerefNonNull(deferredErrorOutcomes);
				deferredErrorOutcomes = null;
				throw e;
			} finally {
				errorStates.popContext();
				openGlobals = new BitSet();
				expr2mtbdd.setVarDDColVarsForPrimes(varDDColVars);
				if (up != null) {
					up.clear();
				}
			}
			errorsDD = errorStates.takeStates();
			errorOutcomesDD = deferredErrorOutcomes == null ? JDD.Constant(0) : deferredErrorOutcomes;
			deferredErrorOutcomes = null;
		}

		return new CommandDDs(guardDD, upDD, errorsDD, errorOutcomesDD);
	}

	/**
	 * Check the probabilities/rates of a command for errors, recording the states
	 * in which they occur in {@link #errorStates} (in the current context, i.e., the guard).
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 * @param m the module index
	 * @param module the Module AST element
	 * @param l the command index (inside the module)
	 * @param command the Command AST element
	 * @param guardDD the guard dd
	 * @param upDD the update dd
	 * @param sumsAfterSynch whether sums are checked after synchronisation instead (see {@link #checkSynchronisedProbRates}), so are not checked for being too low here
	 */
	private void checkCommandProbRates(int m, parser.ast.Module module, int l, Command command, JDDNode guardDD, JDDNode upDD, boolean sumsAfterSynch) throws PrismLangException
	{
		String s = ((modelType == ModelType.CTMC) ? "Rates" : "Probabilities") + " in command " + (l+1) + " of module \"" + module.getName() + "\"";
		// are all probs/rates non-negative?
		JDDNode negative = JDD.ThereExists(JDD.LessThan(upDD.copy(), 0), allDDColVars);
		errorStates.add(negative, s + " are negative", command);
		// only do remaining checks if 'doprobchecks' flag is set
		if (prism.getDoProbChecks()) {
			// sum probs/rates in updates
			JDDNode sum = JDD.SumAbstract(upDD.copy(), moduleDDColVars[m]);
			for (int v = 0; v < numVars; v++) {
				// (global variables that other modules may assign are not constrained yet)
				if (varList.getModule(v) == -1 && !openGlobals.get(v)) {
					sum = JDD.SumAbstract(sum, varDDColVars[v]);
				}
			}
			sum = JDD.Times(sum, guardDD.copy());
			// check sums for NaNs
			JDDNode nan = JDD.Not(JDD.Interval(sum.copy(), Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY));
			errorStates.add(nan, s + " have errors (NaN). Check for zeros in divide or modulo operations", command);
			if (modelType != ModelType.CTMC) {
				// check sums are 1 (ish) for dtmcs/mdps
				// (sums less than one are not checked if values refer to the next values of other
				// modules' variables, when some combinations of those may not occur: then checked
				// after synchronisation)
				double eps = PrismUtils.epsilonDouble;
				if (!sumsAfterSynch) {
					JDDNode low = JDD.LessThan(sum.copy(), 1.0 - eps);
					errorStates.add(low, s + " sum to less than one", command);
				}
				JDDNode high = JDD.GreaterThan(sum.copy(), 1.0 + eps);
				errorStates.add(high, s + " sum to more than one", command);
			} else {
				// check sums are positive and finite for ctmcs
				// (note can't sum to less than zero - already checked for negative rates above)
				if (!sumsAfterSynch) {
					JDDNode zero = JDD.Equals(sum.copy(), 0.0);
					errorStates.add(zero, s + " sum to zero", command);
				}
				JDDNode inf = JDD.Equals(sum.copy(), Double.POSITIVE_INFINITY);
				errorStates.add(inf, s + " sum to infinity", command);
			}
			JDD.Deref(sum);
		}
	}

	/**
	 * Set the errors of a component to the union of those of an array of commands
	 * (states with errors, and outcomes with errors only known after synchronisation).
	 * <br>[ REFS: <i>errors and errorOutcomes of compDDs</i>, DEREFS: <i>none</i> ]
	 */
	private void setErrors(ComponentDDs compDDs, CommandDDs[] commandsDDs)
	{
		JDDNode errors = JDD.Constant(0);
		JDDNode errorOutcomes = JDD.Constant(0);
		for (CommandDDs c : commandsDDs) {
			errors = JDD.Or(errors, c.errors.copy());
			errorOutcomes = JDD.Or(errorOutcomes, c.errorOutcomes.copy());
		}
		compDDs.errors = errors;
		compDDs.errorOutcomes = errorOutcomes;
	}

	/**
	 * Go thru guard/updates dds for all commands of a prob. module and combine.
	 * Also check for any guard overlaps, etc...
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 * @param m the module index
	 * @param commandsDDs array of command dds (guard and updates)
	 */
	private ComponentDDs combineCommandsProb(int m, CommandDDs[] commandsDDs)
	{
		ComponentDDs compDDs;
		int i;
		JDDNode covered, transDD, tmp;
		
		// create object to return result
		compDDs = new ComponentDDs();
		
		// use 'transDD' to build up MTBDD for transitions
		transDD = JDD.Constant(0);
		// use 'covered' to track states covered by guards
		covered = JDD.Constant(0);
		// loop thru commands...
		int numCommands = commandsDDs.length;
		for (i = 0; i < numCommands; i++) {
			JDDNode guardDD = commandsDDs[i].guard;
			JDDNode upDD = commandsDDs[i].up;

			// do nothing if guard is empty
			if (guardDD.equals(JDD.ZERO)) {
				continue;
			}
			// check if command overlaps with previous ones
			tmp = JDD.And(guardDD.copy(), covered.copy());
			if (!(tmp.equals(JDD.ZERO))) {
				// if so, output a warning (but carry on regardless)
				mainLog.printWarning("Guard for command " + (i+1) + " of module \""
					+ moduleNames[m] + "\" overlaps with previous commands.");
			}
			JDD.Deref(tmp);
			// add this command's guard to 'covered'
			covered = JDD.Or(covered, guardDD.copy());
			// add transitions
			transDD = JDD.Plus(transDD, JDD.Times(guardDD.copy(), upDD.copy()));
		}
		
		// store result
		compDDs.guards = covered;
		compDDs.trans = transDD;
		setErrors(compDDs, commandsDDs);
		compDDs.min = 0;
		compDDs.max = 0;
		
		return compDDs;
	}

	/**
	 * Go thru guard/updates dds for all commands of a stoch. module and combine.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 * @param m the module index
	 * @param commandsDDs array of command dds (guard and updates)
	 */
	private ComponentDDs combineCommandsStoch(int m, CommandDDs[] commandsDDs)
	{
		ComponentDDs compDDs;
		int i;
		JDDNode covered, transDD;
		
		// create object to return result
		compDDs = new ComponentDDs();
		
		// use 'transDD 'to build up MTBDD for transitions
		transDD = JDD.Constant(0);
		// use 'covered' to track states covered by guards
		covered = JDD.Constant(0);
		
		// loop thru commands...
		int numCommands = commandsDDs.length;
		for (i = 0; i < numCommands; i++) {
			JDDNode guardDD = commandsDDs[i].guard;
			JDDNode upDD = commandsDDs[i].up;

			// do nothing if guard is empty
			if (guardDD.equals(JDD.ZERO)) {
				continue;
			}
			// add this command's guard to 'covered'
			covered = JDD.Or(covered, guardDD.copy());
			// add transitions
			transDD = JDD.Plus(transDD, JDD.Times(guardDD.copy(), upDD.copy()));
		}
		
		// store result
		compDDs.guards = covered;
		compDDs.trans = transDD;
		setErrors(compDDs, commandsDDs);
		compDDs.min = 0;
		compDDs.max = 0;
		
		return compDDs;
	}

	/**
	 * Go thru guard/updates dds for all commands of a non-det. module,
	 * work out guard overlaps and sort out non determinism accordingly.
	 * (non recursive version)
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 * @param m the module index
	 * @param commandsDDs array of command dds (guard and updates)
	 * @param synchMin the minimal synch variable that can be used for this module
	 */
	private ComponentDDs combineCommandsNondet(int m, CommandDDs[] commandsDDs, int synchMin) throws PrismException
	{
		ComponentDDs compDDs;
		int i, j, k, maxChoices, numDDChoiceVarsUsed;
		JDDNode covered, transDD, overlaps, equalsi, tmp, tmp2, tmp3;
		JDDNode[] transDDbits, frees;
		JDDVars ddChoiceVarsUsed;
		
		// create object to return result
		compDDs = new ComponentDDs();
		
		// use 'transDD' to build up MTBDD for transitions
		transDD = JDD.Constant(0);
		// use 'covered' to track states covered by guards
		covered = JDD.Constant(0);

		int numCommands = commandsDDs.length;

		// find overlaps in guards by adding them all up
		overlaps = JDD.Constant(0);
		for (i = 0; i < numCommands; i++) {
			JDDNode guardDD = commandsDDs[i].guard;
			overlaps = JDD.Plus(overlaps, guardDD.copy());
			// compute bdd of all guards at same time
			covered = JDD.Or(covered, guardDD.copy());
		}
		
		// find the max number of overlaps
		// (i.e. max number of nondet. choices)
		maxChoices = (int)Math.round(JDD.FindMax(overlaps));
		
		// if all the guards were false, we're done already
		if (maxChoices == 0) {
			compDDs.guards = covered;
			compDDs.trans = transDD;
			setErrors(compDDs, commandsDDs);
			compDDs.min = synchMin;
			compDDs.max = synchMin;
			JDD.Deref(overlaps);
			return compDDs;
		}
		
		// likewise, if there are no overlaps, it's also pretty easy
		if (maxChoices == 1) {
			// add up dds for all commands
			for (i = 0; i < numCommands; i++) {
				JDDNode guardDD = commandsDDs[i].guard;
				JDDNode upDD = commandsDDs[i].up;
				// add up transitions
				transDD = JDD.Plus(transDD, JDD.Times(guardDD.copy(), upDD.copy()));
			}
			compDDs.guards = covered;
			compDDs.trans = transDD;
			setErrors(compDDs, commandsDDs);
			compDDs.min = synchMin;
			compDDs.max = synchMin;
			JDD.Deref(overlaps);	
			return compDDs;
		}
		
		// otherwise, it's a bit more complicated...
		
		// first, calculate how many dd vars will be needed
		numDDChoiceVarsUsed = (int)Math.ceil(PrismUtils.log2(maxChoices));
		
		// select the variables we will use and put them in a JDDVars
		ddChoiceVarsUsed = new JDDVars();
		for (i = 0; i < numDDChoiceVarsUsed; i++) {
			if (ddChoiceVars.length-synchMin-numDDChoiceVarsUsed+i < 0)
				throw new PrismException("Insufficient BDD variables allocated for nondeterminism - please report this as a bug. Thank you.");
			ddChoiceVarsUsed.addVar(ddChoiceVars[ddChoiceVars.length-synchMin-numDDChoiceVarsUsed+i]);
		}
		
		// for each i (i = 1 ... max number of nondet. choices)
		for (i = 1; i <= maxChoices; i++) {
			
			// find sections of state space
			// which have exactly i nondet. choices in this module
			equalsi = JDD.Equals(overlaps.copy(), (double)i);
			// if there aren't any for this i, skip the iteration
			if (equalsi.equals(JDD.ZERO)) {
				JDD.Deref(equalsi);
				continue;
			}
			
			// create arrays of size i to store dds
			transDDbits = new JDDNode[i];
			frees = new JDDNode[i];
			for (j = 0; j < i; j++) {
				transDDbits[j] = JDD.Constant(0);
				frees[j] = equalsi.copy();
			}
			
			// go thru each command of the module...
			for (j = 0; j < numCommands; j++) {
				JDDNode guardDD = commandsDDs[j].guard;
				JDDNode upDD = commandsDDs[j].up;
				
				// see if this command's guard overlaps with 'equalsi'
				tmp = JDD.And(guardDD.copy(), equalsi.copy());
				// if it does...
				if (!tmp.equals(JDD.ZERO)) {
					
					// split it up into nondet. choices as necessary
					
					tmp2 = tmp.copy();
					
					// for each possible nondet. choice (1...i) involved...
					for (k = 0; k < i; k ++) {
						// see how much of the command can go in nondet. choice k
						tmp3 = JDD.And(tmp2.copy(), frees[k].copy());
						// if some will fit in...
						if (!tmp3.equals(JDD.ZERO)) {
							frees[k] = JDD.And(frees[k], JDD.Not(tmp3.copy()));
							transDDbits[k] = JDD.Plus(transDDbits[k], JDD.Times(tmp3.copy(), upDD.copy()));
						}
						// take out the bit just put in this choice
						tmp2 = JDD.And(tmp2, JDD.Not(tmp3));
						if (tmp2.equals(JDD.ZERO)) {
							break;
						}
					}
					JDD.Deref(tmp2);
				}
				JDD.Deref(tmp);
			}
			
			// now add the nondet. choices for this value of i
			for (j = 0; j < i; j++) {
				tmp = JDD.SetVectorElement(JDD.Constant(0), ddChoiceVarsUsed, j, 1);
				transDD = JDD.Plus(transDD, JDD.Times(tmp, transDDbits[j]));
				JDD.Deref(frees[j]);
			}
			
			// take the i bits out of 'overlaps'
			overlaps = JDD.Times(overlaps, JDD.Not(equalsi));
		}
		JDD.Deref(overlaps);
		
		// store result
		compDDs.guards = covered;
		compDDs.trans = transDD;
		setErrors(compDDs, commandsDDs);
		compDDs.min = synchMin;
		compDDs.max = synchMin + numDDChoiceVarsUsed;
		
		return compDDs;
	}

	/**
	 * Translate the update part of a command, via its factored form ({@link FactoredUpdate}).
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 * @param m the module index
	 * @param l the command index inside the module
	 * @param command the command
	 * @param guard the guard
	 */
	private UpdateDDs translateUpdates(int m, int l, Command command, JDDNode guard) throws PrismException
	{
		FactoredUpdate fu = factoredUpdates[m][l];
		FactoredUpdate.Node root = fu.getRoot();
		updateRoot = root;
		JDDNode dd;
		// For a weighted sum of updates (the usual case), warn about terms that do nothing
		if (root instanceof FactoredUpdate.Sum && command.getUpdate() instanceof UpdateWeightedSum) {
			dd = translateSum(m, (FactoredUpdate.Sum) root, guard, l, (UpdateWeightedSum) command.getUpdate());
		} else {
			dd = translateNode(m, root, guard);
			if (dd.equals(JDD.ZERO)) {
				warnUpdateDoesNothing(m, l, 0, command.getUpdate());
			}
		}
		try {
			maybeOutOfRange = new BitSet();
			if (!root.getSelectorPrimedReads().isEmpty()) {
				// (repeat until no more are added, for those that depend on others)
				int n;
				do {
					n = maybeOutOfRange.cardinality();
					findMaybeOutOfRange(root, guard);
				} while (maybeOutOfRange.cardinality() > n);
			}
			checkPrimedValues(m, root, root, false, false, guard);
		} catch (Exception|StackOverflowError e) {
			JDD.Deref(dd);
			throw e;
		}
		// If a variable from this module or a global variable
		// is not assigned in this update, it does not change value,
		// so multiply by its identity matrix
		dd = timesIdentities(m, dd, root.getAssigned());
		return new UpdateDDs(dd);
	}

	/**
	 * Translate a node of the factored form of an update.
	 * The result only constrains the variables that the node assigns.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode translateNode(int m, FactoredUpdate.Node node, JDDNode guard) throws PrismException
	{
		if (node instanceof FactoredUpdate.Leaf) {
			return translateAssignment(m, ((FactoredUpdate.Leaf) node).assignment, guard);
		} else if (node instanceof FactoredUpdate.Unif) {
			return translateUnif(m, (FactoredUpdate.Unif) node, guard);
		} else if (node instanceof FactoredUpdate.Product) {
			// take product of factors
			FactoredUpdate.Product product = (FactoredUpdate.Product) node;
			JDDNode dd = JDD.Constant(1);
			for (FactoredUpdate.Node factor : product.factors) {
				// (if the weight of another factor may be zero, errors in values of this one
				// are not recorded here but by checkPrimedValues)
				boolean otherMayBeZero = otherFactorMayBeZero(product, factor);
				if (otherMayBeZero) {
					errorStates.pushWeightContext(JDD.Constant(0));
				}
				try {
					dd = JDD.Times(dd, translateNode(m, factor, guard));
				} catch (Exception|StackOverflowError e) {
					JDD.Deref(dd);
					throw e;
				} finally {
					if (otherMayBeZero) {
						errorStates.popContext();
					}
				}
			}
			return dd;
		} else if (node instanceof FactoredUpdate.Sum) {
			return translateSum(m, (FactoredUpdate.Sum) node, guard, -1, null);
		} else if (node instanceof FactoredUpdate.Cond) {
			FactoredUpdate.Cond cond = (FactoredUpdate.Cond) node;
			JDDNode condDD = null, thenDD = null, elseDD = null;
			try {
				condDD = translateExpression(cond.condition);
				// errors in each branch only matter where it is taken
				// (unless the condition refers to primed variables: then this depends on the next values,
				// so errors in the branches are not recorded here but by checkPrimedValues)
				boolean rowsOnly = dependsOnRowVarsOnly(condDD);
				// errors in the condition itself (evaluated whatever the weight, like other selectors)
				addExpressionErrors(cond.condition, true);
				errorStates.pushContext(rowsOnly ? condDD.copy() : JDD.Constant(0));
				try {
					thenDD = timesIdentities(m, translateNode(m, cond.thenNode, guard), cond.thenNode.getAssigned(), node.getAssigned());
				} finally {
					errorStates.popContext();
				}
				errorStates.pushContext(rowsOnly ? JDD.Not(condDD.copy()) : JDD.Constant(0));
				try {
					elseDD = timesIdentities(m, translateNode(m, cond.elseNode, guard), cond.elseNode.getAssigned(), node.getAssigned());
				} finally {
					errorStates.popContext();
				}
			} catch (Exception|StackOverflowError e) {
				JDD.DerefNonNull(condDD, thenDD, elseDD);
				throw e;
			}
			return JDD.ITE(condDD, thenDD, elseDD);
		}
		throw new PrismLangException("Unsupported update");
	}

	/**
	 * Might the total weight of one of the factors of {@code product} other than {@code factor} be zero?
	 * If so, the values assigned by {@code factor} may not occur. This is only possible for
	 * weighted sums that are not required to sum to one, e.g., of rates.
	 */
	private boolean otherFactorMayBeZero(FactoredUpdate.Product product, FactoredUpdate.Node factor)
	{
		return product.factors.stream().anyMatch(f -> f != factor && mayBeZero(f));
	}

	/**
	 * Might the total weight of (a part of) an update be zero (see {@link #otherFactorMayBeZero})?
	 */
	private boolean mayBeZero(FactoredUpdate.Node node)
	{
		if (node instanceof FactoredUpdate.Product) {
			return ((FactoredUpdate.Product) node).factors.stream().anyMatch(this::mayBeZero);
		} else if (node instanceof FactoredUpdate.Sum) {
			FactoredUpdate.Sum sum = (FactoredUpdate.Sum) node;
			return !(sum.needsSumCheck(updateRoot, modelType) && prism.getDoProbChecks()) || sum.terms.stream().anyMatch(this::mayBeZero);
		} else if (node instanceof FactoredUpdate.Cond) {
			return mayBeZero(((FactoredUpdate.Cond) node).thenNode) || mayBeZero(((FactoredUpdate.Cond) node).elseNode);
		}
		return false;
	}

	/**
	 * Add to {@link #maybeOutOfRange} the variables assigned in {@code node} whose new value
	 * may be out of range where the guard is true, or refers to a variable already there.
	 */
	private void findMaybeOutOfRange(FactoredUpdate.Node node, JDDNode guard) throws PrismException
	{
		if (node instanceof FactoredUpdate.Leaf || node instanceof FactoredUpdate.Unif) {
			int v = node.getAssigned().nextSetBit(0);
			if (maybeOutOfRange.get(v)) {
				return;
			}
			if (node.getPrimedReads().intersects(maybeOutOfRange)) {
				maybeOutOfRange.set(v);
				return;
			}
			JDDNode outOfRange;
			if (node instanceof FactoredUpdate.Leaf) {
				JDDNode value = translateExpression(((FactoredUpdate.Leaf) node).assignment.getValue());
				outOfRange = JDD.Not(JDD.Interval(value, varList.getLow(v), varList.getHigh(v)));
			} else {
				FactoredUpdate.Unif unif = (FactoredUpdate.Unif) node;
				JDDNode low = translateExpression(unif.range.getLow());
				JDDNode high;
				try {
					high = translateExpression(unif.range.getHigh());
				} catch (Exception|StackOverflowError e) {
					JDD.Deref(low);
					throw e;
				}
				outOfRange = unifOutOfRange(v, low, high);
			}
			if (JDD.AreIntersecting(outOfRange, guard)) {
				maybeOutOfRange.set(v);
			}
			JDD.Deref(outOfRange);
		} else if (node instanceof FactoredUpdate.Product) {
			for (FactoredUpdate.Node factor : ((FactoredUpdate.Product) node).factors) {
				findMaybeOutOfRange(factor, guard);
			}
		} else if (node instanceof FactoredUpdate.Sum) {
			for (FactoredUpdate.Node term : ((FactoredUpdate.Sum) node).terms) {
				findMaybeOutOfRange(term, guard);
			}
		} else if (node instanceof FactoredUpdate.Cond) {
			findMaybeOutOfRange(((FactoredUpdate.Cond) node).thenNode, guard);
			findMaybeOutOfRange(((FactoredUpdate.Cond) node).elseNode, guard);
		}
	}

	/**
	 * Check the parts of the factored update {@code root} whose errors depend on the next values
	 * of variables. These are values (or bounds of uniform choices) and selectors (weights) that refer
	 * to primed variables, and values and selectors in parts of the update that are only used for some
	 * next values: values in branches of conditions or terms of sums whose condition or weight refers to
	 * primed variables, and selectors in branches of such conditions (selectors are evaluated whatever
	 * the weight, as in the explicit engine). Values are also checked here if they are multiplied by a part of
	 * the update whose weight may be zero (see {@link #otherFactorMayBeZero}).
	 * They are checked for the states satisfying the guard and the next values that actually occur
	 * with them (see {@link #translatePathTo}): that assigned values are in range, that the ranges
	 * of uniform choices x'=unif([a..b]) are nonempty, that weights are finite and non-negative (before they are
	 * multiplied by others, so that two cannot cancel out) and that each distribution sums to one
	 * (see {@link FactoredUpdate.Sum#needsSumCheck}). Errors are recorded in {@link #errorStates}
	 * or, if they depend on the next values of other modules' variables, in {@link #deferredErrorOutcomes}.
	 * (Other values and selectors are checked by {@link #translateAssignment}, {@link #translateUnif}
	 * and {@link #translateSum}.)
	 * Otherwise, the outcomes with such values would just be dropped,
	 * which, for CTMCs, may not be detected by the check that the rates sum to something positive.
	 * @param node the node to search for values and selectors to check
	 * @param checkPath whether values in {@code node} are only used for some outcomes: the path from {@code root} to it has conditions or weights that refer to primed variables, or factors whose weight may be zero
	 * @param condPathPrimed whether the path from {@code root} to {@code node} has conditions that refer to primed variables
	 */
	private void checkPrimedValues(int m, FactoredUpdate.Node root, FactoredUpdate.Node node, boolean checkPath, boolean condPathPrimed, JDDNode guard) throws PrismException
	{
		if (node instanceof FactoredUpdate.Leaf) {
			ExpressionAssignment assign = ((FactoredUpdate.Leaf) node).assignment;
			if (!checkPath && FactoredUpdate.getPrimedVars(assign.getValue()).isEmpty()) {
				return;
			}
			// (errors in subexpressions may not be visible in the value itself)
			if (mayHideErrors(assign.getValue())) {
				addPathExpressionErrors(m, root, node, assign.getValue(), checkPath, true, guard);
			}
			int v = varList.getIndex(assign.getVarName());
			JDDNode value = translateExpression(assign.getValue());
			// (primes in the value may just refer to unchanged variables of other modules)
			if (!checkPath && dependsOnRowVarsOnly(value)) {
				JDD.Deref(value);
				return;
			}
			int low = varList.getLow(v), high = varList.getHigh(v);
			JDDNode outOfRange = JDD.Times(JDD.Not(JDD.Interval(value, low, high)), guard.copy());
			addPathErrors(m, root, node, outOfRange, true, guard, "Value of variable " + varList.getName(v) + " is out of range [" + low + ".." + high + "]", assign);
		} else if (node instanceof FactoredUpdate.Unif) {
			FactoredUpdate.Unif unif = (FactoredUpdate.Unif) node;
			if (!checkPath && !unif.boundsPrimed) {
				return;
			}
			int v = varList.getIndex(unif.assignment.getVarName());
			JDDNode low = translateExpression(unif.range.getLow());
			JDDNode high;
			try {
				high = translateExpression(unif.range.getHigh());
			} catch (Exception|StackOverflowError e) {
				JDD.Deref(low);
				throw e;
			}
			// (primes in the bounds may just refer to unchanged variables of other modules)
			boolean rowsOnly = dependsOnRowVarsOnly(low) && dependsOnRowVarsOnly(high);
			// an empty range, or an error in a bound (whatever the weight, as in the explicit engine)
			JDDNode invalid = (condPathPrimed || !rowsOnly) ? JDD.Times(unifInvalidRange(low.copy(), high.copy()), guard.copy()) : JDD.Constant(0);
			// values out of range (only where the weight is nonzero, as for other values)
			JDDNode outOfRange = (checkPath || !rowsOnly) ? JDD.Times(unifOutOfRange(v, low, high), guard.copy()) : JDD.Constant(0);
			if (!(checkPath || !rowsOnly)) {
				JDD.Deref(low, high);
			}
			try {
				addPathErrors(m, root, node, invalid, false, guard, UNIF_RANGE_ERROR, unif.distr);
				// (errors in subexpressions may not be visible in the bounds themselves)
				for (Expression bound : new Expression[] { unif.range.getLow(), unif.range.getHigh() }) {
					if (mayHideErrors(bound)) {
						addPathExpressionErrors(m, root, node, bound, condPathPrimed, false, guard);
					}
				}
			} catch (Exception|StackOverflowError e) {
				JDD.Deref(outOfRange);
				throw e;
			}
			int vlow = varList.getLow(v), vhigh = varList.getHigh(v);
			addPathErrors(m, root, node, outOfRange, true, guard, "Value of variable " + varList.getName(v) + " is out of range [" + vlow + ".." + vhigh + "]", unif.distr);
		} else if (node instanceof FactoredUpdate.Product) {
			FactoredUpdate.Product product = (FactoredUpdate.Product) node;
			for (FactoredUpdate.Node factor : product.factors) {
				checkPrimedValues(m, root, factor, checkPath || otherFactorMayBeZero(product, factor), condPathPrimed, guard);
			}
		} else if (node instanceof FactoredUpdate.Sum) {
			FactoredUpdate.Sum sum = (FactoredUpdate.Sum) node;
			checkPrimedWeights(m, root, sum, condPathPrimed, guard);
			for (int i = 0; i < sum.terms.size(); i++) {
				boolean weightPrimed = sum.weights.get(i) != null && !FactoredUpdate.getPrimedVars(sum.weights.get(i)).isEmpty();
				checkPrimedValues(m, root, sum.terms.get(i), checkPath || weightPrimed, condPathPrimed, guard);
			}
		} else if (node instanceof FactoredUpdate.Cond) {
			FactoredUpdate.Cond cond = (FactoredUpdate.Cond) node;
			boolean condPrimed = !FactoredUpdate.getPrimedVars(cond.condition).isEmpty();
			// errors in the condition itself, if they depend on the next values
			// (as for other selectors, whatever the weight; otherwise recorded by translateNode)
			if (condPathPrimed || condPrimed) {
				addPathExpressionErrors(m, root, node, cond.condition, condPathPrimed, false, guard);
			}
			checkPrimedValues(m, root, cond.thenNode, checkPath || condPrimed, condPathPrimed || condPrimed, guard);
			checkPrimedValues(m, root, cond.elseNode, checkPath || condPrimed, condPathPrimed || condPrimed, guard);
		}
	}

	/**
	 * Check the weights of the weighted sum {@code sum} in the factored update {@code root}
	 * if their errors depend on the next values of variables (see {@link #checkPrimedValues}):
	 * that they are finite and non-negative and, if needed, that they sum to one
	 * (see {@link FactoredUpdate.Sum#needsSumCheck}).
	 * @param condPathPrimed whether the path from {@code root} to {@code sum} has conditions that refer to primed variables
	 */
	private void checkPrimedWeights(int m, FactoredUpdate.Node root, FactoredUpdate.Sum sum, boolean condPathPrimed, JDDNode guard) throws PrismException
	{
		if (!condPathPrimed && !sum.weightsPrimed) {
			return;
		}
		boolean checkSum = sum.needsSumCheck(root, modelType) && prism.getDoProbChecks();
		// (errors in subexpressions may not be visible in the weights themselves)
		for (Expression w : sum.weights) {
			if (w != null && mayHideErrors(w)) {
				addPathExpressionErrors(m, root, sum, w, condPathPrimed, false, guard);
			}
		}
		List<JDDNode> pdds = new ArrayList<>();
		try {
			boolean rowsOnly = true;
			for (Expression w : sum.weights) {
				pdds.add(translateExpression(w));
				rowsOnly &= dependsOnRowVarsOnly(pdds.get(pdds.size() - 1));
			}
			// (primes in the weights may just refer to unchanged variables of other modules)
			if (!condPathPrimed && rowsOnly) {
				return;
			}
			String s = (modelType == ModelType.CTMC) ? "Rates" : "Probabilities";
			JDDNode total = JDD.Constant(0);
			JDDNode negative = JDD.Constant(0);
			JDDNode notFinite = JDD.Constant(0);
			for (JDDNode pdd : pdds) {
				total = JDD.Plus(total, pdd.copy());
				negative = JDD.Or(negative, JDD.LessThan(pdd.copy(), 0));
				notFinite = JDD.Or(notFinite, notFinite(pdd.copy()));
			}
			try {
				try {
					addPathErrors(m, root, sum, JDD.Times(negative, guard.copy()), false, guard, s + " in update are negative", sum.source);
				} catch (Exception|StackOverflowError e) {
					JDD.Deref(notFinite);
					throw e;
				}
				addPathErrors(m, root, sum, JDD.Times(notFinite, guard.copy()), false, guard, s + " in update are not finite", sum.source);
			} catch (Exception|StackOverflowError e) {
				JDD.Deref(total);
				throw e;
			}
			if (checkSum) {
				addPathErrors(m, root, sum, JDD.Times(notOne(total), guard.copy()), false, guard, "Probabilities in distribution do not sum to one", sum.source);
			} else {
				JDD.Deref(total);
			}
		} finally {
			for (JDDNode pdd : pdds) {
				JDD.Deref(pdd);
			}
		}
	}

	/**
	 * The BDD of where x'=unif([low..high]) (for variable index v) gives values outside the range of x,
	 * i.e., where the range is nonempty but not within that of x.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>low, high</i> ]
	 */
	private JDDNode unifOutOfRange(int v, JDDNode low, JDDNode high)
	{
		JDDNode nonEmpty = JDD.Apply(JDD.LESSTHANEQUALS, low.copy(), high.copy());
		JDDNode outside = JDD.Or(JDD.LessThan(low, varList.getLow(v)), JDD.GreaterThan(high, varList.getHigh(v)));
		return JDD.And(nonEmpty, outside);
	}

	/**
	 * The BDD of where unif([low..high]) has no values: the range is empty, or there is an error in a bound (NaN).
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>low, high</i> ]
	 */
	private JDDNode unifInvalidRange(JDDNode low, JDDNode high)
	{
		JDDNode empty = JDD.Apply(JDD.GREATERTHAN, low.copy(), high.copy());
		JDDNode lowError = JDD.Not(JDD.Interval(low, Integer.MIN_VALUE, Integer.MAX_VALUE));
		JDDNode highError = JDD.Not(JDD.Interval(high, Integer.MIN_VALUE, Integer.MAX_VALUE));
		return JDD.Or(empty, JDD.Or(lowError, highError));
	}

	/**
	 * Record in {@link #errorStates} the states in which the node {@code target} of the update {@code root}
	 * is used where {@code atTarget} is nonzero (see {@link #translatePathTo}).
	 * If the outcomes of the update depend on the next values of other modules' variables
	 * (i.e., if {@link #deferredErrorOutcomes} is non-null), those outcomes are added there instead,
	 * so that the states are found after synchronisation.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>atTarget</i> ]
	 */
	private void addPathErrors(int m, FactoredUpdate.Node root, FactoredUpdate.Node target, JDDNode atTarget, boolean nonzeroWeights, JDDNode guard, String description, ASTElement where) throws PrismException
	{
		if (atTarget.equals(JDD.ZERO)) {
			JDD.Deref(atTarget);
			return;
		}
		JDDNode dd;
		// (errors in the other parts of the update are recorded separately, where they matter;
		// but outcomes with values out of range there are kept, or two errors would hide each other)
		errorStates.pushContext(JDD.Constant(0));
		keepOutOfRange = nonzeroWeights;
		try {
			dd = translatePathTo(m, root, target, atTarget, nonzeroWeights, guard);
		} finally {
			keepOutOfRange = false;
			errorStates.popContext();
			JDD.Deref(atTarget);
		}
		// (variables of this module not assigned by the update are unchanged)
		dd = JDD.Not(JDD.Equals(dd, 0.0));
		dd = timesIdentities(m, dd, root.getAssigned());
		// (if weights or conditions refer to values that may be out of range, see translatePathTo,
		// the path may be one that is not used)
		boolean approximate = nonzeroWeights && !root.getSelectorPrimedReads().isEmpty();
		if (deferredErrorOutcomes != null) {
			dd = JDD.And(dd, errorStates.getContext());
			errorStates.addSource(JDD.ThereExists(dd.copy(), allDDColVars), description, where, approximate);
			deferredErrorOutcomes = JDD.Or(deferredErrorOutcomes, dd);
			return;
		}
		dd = JDD.ThereExists(dd, allDDColVars);
		errorStates.add(dd, description, where, approximate);
	}

	/**
	 * Translate {@code node} as for {@link #translateNode}, but keeping only the part that leads to
	 * the node {@code target} (which {@code node} contains), and with {@code target} itself replaced by
	 * {@code atTarget} (over row and column variables). The result is nonzero for the states and next values
	 * in which {@code target} is used and {@code atTarget} is nonzero: branches of ?: are kept only where
	 * they are taken, other factors of products (which assign the primed variables in values) as they are,
	 * and other terms of sums not at all; if {@code nonzeroWeights}, terms of sums are kept only where
	 * their weight is nonzero, and otherwise other factors of products give all of their outcomes,
	 * whatever their weights (see {@link #translateSupport}), as in the explicit engine, which evaluates
	 * selectors for all of them. As in {@link #translateNode}, variables assigned by a sum or ?:
	 * but not by the term or branch taken are unchanged; the variable assigned by {@code target}
	 * is not constrained.
	 * If {@code nonzeroWeights}, conditions and weights that refer to variables whose value may be out of range
	 * ({@link #maybeOutOfRange}) are assumed to allow any outcome, since such values are not represented.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode translatePathTo(int m, FactoredUpdate.Node node, FactoredUpdate.Node target, JDDNode atTarget, boolean nonzeroWeights, JDDNode guard) throws PrismException
	{
		if (node == target) {
			return atTarget.copy();
		} else if (node instanceof FactoredUpdate.Product) {
			JDDNode dd = JDD.Constant(1);
			for (FactoredUpdate.Node factor : ((FactoredUpdate.Product) node).factors) {
				try {
					JDDNode fdd;
					if (containsNode(factor, target)) {
						fdd = translatePathTo(m, factor, target, atTarget, nonzeroWeights, guard);
					} else if (nonzeroWeights && factor.getSelectorPrimedReads().intersects(maybeOutOfRange)) {
						fdd = JDD.Constant(1);
					} else if (nonzeroWeights) {
						fdd = translateNode(m, factor, guard);
					} else {
						fdd = translateSupport(m, factor, guard);
					}
					dd = JDD.Times(dd, fdd);
				} catch (Exception|StackOverflowError e) {
					JDD.Deref(dd);
					throw e;
				}
			}
			return dd;
		} else if (node instanceof FactoredUpdate.Sum) {
			FactoredUpdate.Sum sum = (FactoredUpdate.Sum) node;
			for (int i = 0; i < sum.terms.size(); i++) {
				if (containsNode(sum.terms.get(i), target)) {
					JDDNode dd = translatePathTo(m, sum.terms.get(i), target, atTarget, nonzeroWeights, guard);
					dd = timesIdentities(m, dd, sum.terms.get(i).getAssigned(), sum.getAssigned());
					if (!nonzeroWeights || FactoredUpdate.getPrimedVars(sum.weights.get(i)).intersects(maybeOutOfRange)) {
						return dd;
					}
					JDDNode pdd;
					try {
						pdd = translateExpression(sum.weights.get(i));
					} catch (Exception|StackOverflowError e) {
						JDD.Deref(dd);
						throw e;
					}
					return JDD.Times(dd, JDD.Not(JDD.Equals(pdd, 0.0)));
				}
			}
		} else if (node instanceof FactoredUpdate.Cond) {
			FactoredUpdate.Cond cond = (FactoredUpdate.Cond) node;
			boolean inThen = containsNode(cond.thenNode, target);
			FactoredUpdate.Node branch = inThen ? cond.thenNode : cond.elseNode;
			JDDNode dd = translatePathTo(m, branch, target, atTarget, nonzeroWeights, guard);
			dd = timesIdentities(m, dd, branch.getAssigned(), node.getAssigned());
			if (nonzeroWeights && cond.condReads.intersects(maybeOutOfRange)) {
				return dd;
			}
			JDDNode condDD;
			try {
				condDD = translateExpression(cond.condition);
			} catch (Exception|StackOverflowError e) {
				JDD.Deref(dd);
				throw e;
			}
			return JDD.Times(dd, inThen ? condDD : JDD.Not(condDD));
		}
		throw new PrismLangException("Unsupported update");
	}

	/**
	 * Translate a node of the factored form of an update, as for {@link #translateNode},
	 * but giving only the outcomes that can occur (a 0-1 MTBDD), whatever their weights.
	 * No errors are recorded (they are recorded when the node is translated by {@link #translateNode}).
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode translateSupport(int m, FactoredUpdate.Node node, JDDNode guard) throws PrismException
	{
		errorStates.pushContext(JDD.Constant(0));
		try {
			return translateSupportRec(m, node, guard);
		} finally {
			errorStates.popContext();
		}
	}

	/**
	 * Recursive part of {@link #translateSupport}.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode translateSupportRec(int m, FactoredUpdate.Node node, JDDNode guard) throws PrismException
	{
		if (node instanceof FactoredUpdate.Leaf) {
			return translateAssignment(m, ((FactoredUpdate.Leaf) node).assignment, guard);
		} else if (node instanceof FactoredUpdate.Unif) {
			return JDD.GreaterThan(translateUnif(m, (FactoredUpdate.Unif) node, guard), 0);
		} else if (node instanceof FactoredUpdate.Product) {
			JDDNode dd = JDD.Constant(1);
			for (FactoredUpdate.Node factor : ((FactoredUpdate.Product) node).factors) {
				try {
					dd = JDD.And(dd, translateSupportRec(m, factor, guard));
				} catch (Exception|StackOverflowError e) {
					JDD.Deref(dd);
					throw e;
				}
			}
			return dd;
		} else if (node instanceof FactoredUpdate.Sum) {
			FactoredUpdate.Sum sum = (FactoredUpdate.Sum) node;
			JDDNode dd = JDD.Constant(0);
			for (FactoredUpdate.Node term : sum.terms) {
				try {
					dd = JDD.Or(dd, timesIdentities(m, translateSupportRec(m, term, guard), term.getAssigned(), sum.getAssigned()));
				} catch (Exception|StackOverflowError e) {
					JDD.Deref(dd);
					throw e;
				}
			}
			return dd;
		} else if (node instanceof FactoredUpdate.Cond) {
			FactoredUpdate.Cond cond = (FactoredUpdate.Cond) node;
			JDDNode condDD = null, thenDD = null, elseDD = null;
			try {
				condDD = translateExpression(cond.condition);
				thenDD = timesIdentities(m, translateSupportRec(m, cond.thenNode, guard), cond.thenNode.getAssigned(), node.getAssigned());
				elseDD = timesIdentities(m, translateSupportRec(m, cond.elseNode, guard), cond.elseNode.getAssigned(), node.getAssigned());
			} catch (Exception|StackOverflowError e) {
				JDD.DerefNonNull(condDD, thenDD, elseDD);
				throw e;
			}
			return JDD.ITE(condDD, thenDD, elseDD);
		}
		throw new PrismLangException("Unsupported update");
	}

	/**
	 * Does the factored update {@code node} contain (or is it) {@code target}?
	 */
	private static boolean containsNode(FactoredUpdate.Node node, FactoredUpdate.Node target)
	{
		if (node == target) {
			return true;
		} else if (node instanceof FactoredUpdate.Product) {
			return ((FactoredUpdate.Product) node).factors.stream().anyMatch(n -> containsNode(n, target));
		} else if (node instanceof FactoredUpdate.Sum) {
			return ((FactoredUpdate.Sum) node).terms.stream().anyMatch(n -> containsNode(n, target));
		} else if (node instanceof FactoredUpdate.Cond) {
			return containsNode(((FactoredUpdate.Cond) node).thenNode, target) || containsNode(((FactoredUpdate.Cond) node).elseNode, target);
		}
		return false;
	}

	/**
	 * Translate a weighted sum in the factored form of an update.
	 * If {@code ups} is non-null, it is the (top-level) weighted sum of updates of command {@code l}
	 * that {@code sum} was built from, and terms that do nothing give warnings.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode translateSum(int m, FactoredUpdate.Sum sum, JDDNode guard, int l, UpdateWeightedSum ups) throws PrismException
	{
		JDDNode dd = JDD.Constant(0);
		int n = sum.terms.size();
		// Each distribution must sum to one (other than the whole update, if checked as such, and,
		// for CTMCs, just those in the values of assignments: see FactoredUpdate.Sum.needsSumCheck),
		// so that one cannot make up for another when multiplied out (checked here unless the weights depend
		// on the next values of variables: then this is checked by checkPrimedValues)
		JDDNode total = null;
		boolean rowsOnly = true;
		if (sum.needsSumCheck(updateRoot, modelType) && prism.getDoProbChecks()) {
			total = JDD.Constant(0);
		}
		for (int i = 0; i < n; i++) {
			FactoredUpdate.Node term = sum.terms.get(i);
			JDDNode udd = null, pdd = null;
			try {
				// translate the probability/rate
				pdd = translateExpression(sum.weights.get(i));
				// translate the term (assigning the same variables as the whole sum);
				// errors in its values only matter where its weight is nonzero
				// (unless the weight refers to primed variables: then this depends on the next values,
				// so errors in the term are not recorded here but by checkPrimedValues);
				// errors in its selectors are recorded whatever the weight, as in the explicit engine
				errorStates.pushWeightContext(dependsOnRowVarsOnly(pdd) ? JDD.Not(JDD.Equals(pdd.copy(), 0.0)) : JDD.Constant(0));
				try {
					udd = translateNode(m, term, guard);
				} finally {
					errorStates.popContext();
				}
				boolean warned = false;
				if (ups != null && udd.equals(JDD.ZERO)) {
					warned = true;
					warnUpdateDoesNothing(m, l, i, ups.getUpdate(i));
				}
				udd = timesIdentities(m, udd, term.getAssigned(), sum.getAssigned());
				// negative weights are an error (checked here, before they are multiplied by others,
				// so that two cannot cancel out; weights that depend on the next values of variables
				// are checked where they are used, by checkPrimedValues)
				boolean weightRowsOnly = dependsOnRowVarsOnly(pdd);
				rowsOnly &= weightRowsOnly;
				if (weightRowsOnly) {
					String s = (modelType == ModelType.CTMC) ? "Rates" : "Probabilities";
					errorStates.addSelector(JDD.And(JDD.LessThan(pdd.copy(), 0), guard.copy()), s + " in update are negative", sum.weights.get(i));
					// likewise infinite or NaN weights (which are lost if multiplied by zero)
					errorStates.addSelector(JDD.And(notFinite(pdd.copy()), guard.copy()), s + " in update are not finite", sum.weights.get(i));
				}
				// (errors in subexpressions may not be visible in the weight itself)
				if (sum.weights.get(i) != null && mayHideErrors(sum.weights.get(i))) {
					addExpressionErrors(sum.weights.get(i), true);
				}
				if (total != null) {
					total = JDD.Plus(total, pdd.copy());
				}
				// multiply by probability/rate
				udd = JDD.Times(udd, pdd);
				pdd = null;
				// check (again) for zero update
				if (ups != null && !warned && udd.equals(JDD.ZERO)) {
					warnUpdateDoesNothing(m, l, i, ups.getUpdate(i));
				}
			} catch (Exception|StackOverflowError e) {
				JDD.DerefNonNull(dd, udd, pdd, total);
				throw e;
			}
			dd = JDD.Plus(dd, udd);
		}
		if (total != null && rowsOnly) {
			errorStates.addSelector(JDD.And(notOne(total), guard.copy()), "Probabilities in distribution do not sum to one", sum.source);
		} else if (total != null) {
			JDD.Deref(total);
		}
		return dd;
	}

	/**
	 * The BDD of where a weight is infinite or NaN.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>weight</i> ]
	 */
	private JDDNode notFinite(JDDNode weight)
	{
		// (Interval treats NaN as outside the interval)
		return JDD.Not(JDD.Interval(weight, -Double.MAX_VALUE, Double.MAX_VALUE));
	}

	/**
	 * The BDD of where the probabilities {@code total} are not one (allowing for round-off).
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>total</i> ]
	 */
	private JDDNode notOne(JDDNode total)
	{
		double eps = PrismUtils.epsilonDouble;
		return JDD.Or(JDD.LessThan(total.copy(), 1.0 - eps), JDD.GreaterThan(total, 1.0 + eps));
	}

	private void warnUpdateDoesNothing(int m, int l, int i, ASTElement pos)
	{
		// Use a PrismLangException to get line numbers displayed
		String msg = "Update " + (i+1) + " of command " + (l+1);
		msg += " of module \"" + moduleNames[m] + "\" doesn't do anything";
		mainLog.printWarning(new PrismLangException(msg, pos).getMessage());
	}

	/**
	 * Multiply {@code dd} by the identities for the variables of module {@code m} (or global ones)
	 * not in {@code assigned}, except for those in {@link #openGlobals}.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>dd</i> ]
	 */
	private JDDNode timesIdentities(int m, JDDNode dd, BitSet assigned)
	{
		for (int i = 0; i < numVars; i++) {
			if ((varList.getModule(i) == m || varList.getModule(i) == -1) && !assigned.get(i) && !openGlobals.get(i)) {
				dd = JDD.Times(dd, varIdentities[i].copy());
			}
		}
		return dd;
	}

	/**
	 * Multiply {@code dd} by the identities for the variables in {@code all} but not in {@code assigned}.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>dd</i> ]
	 */
	private JDDNode timesIdentities(int m, JDDNode dd, BitSet assigned, BitSet all)
	{
		for (int i = all.nextSetBit(0); i >= 0; i = all.nextSetBit(i + 1)) {
			if (!assigned.get(i)) {
				dd = JDD.Times(dd, varIdentities[i].copy());
			}
		}
		return dd;
	}

	/**
	 * Translate a single assignment, i.e., (x'=...) in an update.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 * @param m the module index
	 * @param assign the assignment
	 * @param guard the guard for this command
	 */
	private JDDNode translateAssignment(int m, ExpressionAssignment assign, JDDNode guard) throws PrismException
	{
		int v = checkAssignedVariable(m, assign);
		// create dd
		JDDNode tmp1 = colValues(v);
		JDDNode tmp2;
		try {
			tmp2 = translateExpression(assign.getValue());
		} catch (Exception|StackOverflowError e) {
			JDD.Deref(tmp1);
			throw e;
		}
		// values out of range are an error (where the assignment happens; see ErrorStates).
		// If the value refers to primed variables, it is only known for the next values that occur,
		// so this is checked for the whole update instead (see checkPrimedValues)
		if (dependsOnRowVarsOnly(tmp2)) {
			int low = varList.getLow(v), high = varList.getHigh(v);
			errorStates.add(JDD.Not(JDD.Interval(tmp2.copy(), low, high)), "Value of variable " + varList.getName(v) + " is out of range [" + low + ".." + high + "]", assign);
		}
		// (errors in subexpressions may not be visible in the value itself)
		if (mayHideErrors(assign.getValue())) {
			try {
				addExpressionErrors(assign.getValue(), false);
			} catch (Exception|StackOverflowError e) {
				JDD.Deref(tmp1, tmp2);
				throw e;
			}
		}
		JDDNode outOfRange = keepOutOfRange ? JDD.Not(JDD.Interval(tmp2.copy(), varList.getLow(v), varList.getHigh(v))) : JDD.Constant(0);
		tmp2 = JDD.Times(tmp2, guard.copy());
		JDDNode cl = JDD.Or(JDD.Apply(JDD.EQUALS, tmp1, tmp2), outOfRange);
		cl = JDD.Times(cl, guard.copy());
		// filter out bits not in range
		cl = JDD.Times(cl, varColRangeDDs[v].copy());
		cl = JDD.Times(cl, range.copy());

		return cl;
	}

	/**
	 * Translate a uniform choice of the value of a variable, i.e., x'=unif([a..b]) in an update:
	 * each value k of x (column variables) gets weight (a<=k<=b ? 1/(b-a+1) : 0).
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 * @param m the module index
	 * @param unif the node of the factored update
	 * @param guard the guard for this command
	 */
	private JDDNode translateUnif(int m, FactoredUpdate.Unif unif, JDDNode guard) throws PrismException
	{
		int v = checkAssignedVariable(m, unif.assignment);
		JDDNode values = null, low = null, high = null, outOfRange = null;
		try {
			values = colValues(v);
			low = translateExpression(unif.range.getLow());
			high = translateExpression(unif.range.getHigh());
			// An empty range, or values out of the range of the variable, are errors
			// (where the uniform choice happens; see ErrorStates).
			// If the bounds refer to primed variables, they range over next values that may not occur,
			// so this is checked for the whole update instead (see checkPrimedValues)
			if (dependsOnRowVarsOnly(low) && dependsOnRowVarsOnly(high)) {
				// (an empty or invalid range whatever the weight, as in the explicit engine)
				errorStates.addSelector(unifInvalidRange(low.copy(), high.copy()), UNIF_RANGE_ERROR, unif.distr);
				int vlow = varList.getLow(v), vhigh = varList.getHigh(v);
				errorStates.add(unifOutOfRange(v, low.copy(), high.copy()), "Value of variable " + varList.getName(v) + " is out of range [" + vlow + ".." + vhigh + "]", unif.distr);
			}
			// (errors in subexpressions may not be visible in the bounds themselves)
			for (Expression bound : new Expression[] { unif.range.getLow(), unif.range.getHigh() }) {
				if (mayHideErrors(bound)) {
					addExpressionErrors(bound, true);
				}
			}
			if (keepOutOfRange) {
				outOfRange = unifOutOfRange(v, low.copy(), high.copy());
			}
			// Number of values (at least 1, to avoid dividing by zero where the guard is false)
			JDDNode count = JDD.Apply(JDD.MINUS, high.copy(), low.copy());
			count = JDD.Apply(JDD.MAX, JDD.Apply(JDD.PLUS, count, JDD.Constant(1)), JDD.Constant(1));
			// Values in the range, each with weight 1/count
			JDDNode inRange = JDD.Times(JDD.Apply(JDD.LESSTHANEQUALS, low, values.copy()), JDD.Apply(JDD.LESSTHANEQUALS, values, high));
			low = high = values = null;
			JDDNode dd = JDD.Apply(JDD.DIVIDE, inRange, count);
			if (outOfRange != null) {
				dd = JDD.Apply(JDD.MAX, dd, outOfRange);
				outOfRange = null;
			}
			dd = JDD.Times(dd, guard.copy());
			// filter out bits not in range
			dd = JDD.Times(dd, varColRangeDDs[v].copy());
			dd = JDD.Times(dd, range.copy());
			return dd;
		} catch (Exception|StackOverflowError e) {
			JDD.DerefNonNull(values, low, high, outOfRange);
			throw e;
		}
	}

	/**
	 * Check whether an MTBDD depends only on row variables (not, e.g., on column variables
	 * because of primed variables).
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	private boolean dependsOnRowVarsOnly(JDDNode dd)
	{
		JDDNode support = JDD.GetSupport(dd);
		JDDNode rest = JDD.ThereExists(support, allDDRowVars);
		boolean rowsOnly = rest.equals(JDD.ONE);
		JDD.Deref(rest);
		return rowsOnly;
	}

	/**
	 * The MTBDD (over the column variables of variable v) giving the value of v.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode colValues(int v)
	{
		int l = varList.getLow(v);
		int h = varList.getHigh(v);
		JDDNode dd = JDD.Constant(0);
		for (long j = l; j <= h; j++) {
			dd = JDD.SetVectorElement(dd, varDDColVars[v], j - l, j);
		}
		return dd;
	}

	/**
	 * Check that the variable of an assignment can be assigned by a command of module m,
	 * and return its index.
	 */
	private int checkAssignedVariable(int m, ExpressionAssignment assign) throws PrismLangException
	{
		// get variable
		String s = assign.getVarName();
		int v = varList.getIndex(s);
		if (v == -1) {
			throw new PrismLangException("Unknown variable \"" + s + "\" in update", assign.getVar());
		}
		// check if the variable to be modified is valid
		// (i.e. belongs to this module or is global)
		if (varList.getModule(v) != -1 && varList.getModule(v) != m) {
			throw new PrismLangException("Cannot modify variable \"" + s + "\" from module \"" + moduleNames[m] + "\"", assign.getVar());
		}
		return v;
	}

	/** Description of an error found by {@link #translateErrors} (explicit evaluation gives a more precise one) */
	private static final String EXPRESSION_ERROR = "Integer overflow or invalid argument";

	/** Description of an error in the range of a uniform choice */
	private static final String UNIF_RANGE_ERROR = "Empty range or invalid bound in unif";

	/**
	 * Translate the states in which evaluating an expression gives an error (as a 0-1 MTBDD,
	 * over row variables, and column variables if it refers to primed variables).
	 * Errors in integer-valued operators are found as NaN (see {@link StateModelChecker}),
	 * but these are not always visible in the values of expressions containing them, e.g., guards
	 * (see {@link #mayHideErrors}), so they are found here separately. As in the explicit engine, the right operands of
	 * {@code &}, {@code |} and {@code =>}, and the branches of {@code ? :}, are only evaluated where needed.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode translateErrors(Expression e) throws PrismException
	{
		if (!mayHaveErrors(e)) {
			return JDD.Constant(0);
		}
		if (e instanceof ExpressionITE) {
			ExpressionITE ite = (ExpressionITE) e;
			JDDNode cond = translateExpression(ite.getOperand1());
			JDDNode errs = null;
			try {
				errs = translateErrors(ite.getOperand1());
				errs = JDD.Or(errs, JDD.And(cond.copy(), translateErrors(ite.getOperand2())));
				errs = JDD.Or(errs, JDD.And(JDD.Not(cond.copy()), translateErrors(ite.getOperand3())));
			} catch (Exception|StackOverflowError ex) {
				JDD.DerefNonNull(errs);
				throw ex;
			} finally {
				JDD.Deref(cond);
			}
			return errs;
		}
		if (e instanceof ExpressionBinaryOp) {
			ExpressionBinaryOp op = (ExpressionBinaryOp) e;
			int o = op.getOperator();
			if (o == ExpressionBinaryOp.AND || o == ExpressionBinaryOp.OR || o == ExpressionBinaryOp.IMPLIES) {
				// right operand only evaluated where the left one is true (& and =>) or false (|)
				JDDNode left = translateExpression(op.getOperand1());
				if (o == ExpressionBinaryOp.OR) {
					left = JDD.Not(left);
				}
				JDDNode errs = null;
				try {
					errs = translateErrors(op.getOperand1());
					errs = JDD.Or(errs, JDD.And(left.copy(), translateErrors(op.getOperand2())));
				} catch (Exception|StackOverflowError ex) {
					JDD.DerefNonNull(errs);
					throw ex;
				} finally {
					JDD.Deref(left);
				}
				return errs;
			}
		}
		JDDNode errs;
		// errors in an integer-valued expression (including in its operands) are NaN
		if (e.getType() instanceof TypeInt) {
			errs = JDD.Not(JDD.Interval(translateExpression(e), Integer.MIN_VALUE, Integer.MAX_VALUE));
			if (!mayHideErrors(e)) {
				return errs;
			}
		} else {
			errs = JDD.Constant(0);
		}
		for (Expression child : operands(e)) {
			try {
				errs = JDD.Or(errs, translateErrors(child));
			} catch (Exception|StackOverflowError ex) {
				JDD.Deref(errs);
				throw ex;
			}
		}
		return errs;
	}

	/**
	 * Record the errors in evaluating an expression (see {@link #translateErrors}) in the current context
	 * (or selector context, if {@code selector}), if they do not depend on the next values of variables;
	 * otherwise they are recorded by {@link #checkPrimedValues}.
	 * (This is decided from the errors themselves, since an error can make the value
	 * of an expression with primed variables, e.g. a condition, constant.)
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	private void addExpressionErrors(Expression e, boolean selector) throws PrismException
	{
		JDDNode errs = translateErrors(e);
		if (!dependsOnRowVarsOnly(errs)) {
			JDD.Deref(errs);
		} else if (selector) {
			errorStates.addSelector(errs, EXPRESSION_ERROR, e);
		} else {
			errorStates.add(errs, EXPRESSION_ERROR, e);
		}
	}

	/**
	 * Record the errors in evaluating an expression (see {@link #translateErrors}) in a part {@code target}
	 * of the update {@code root}, as for {@link #addPathErrors}, if they depend on the next values of
	 * variables, i.e., if {@code pathPrimed} or the errors themselves do (otherwise, they are recorded
	 * by {@link #addExpressionErrors}).
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	private void addPathExpressionErrors(int m, FactoredUpdate.Node root, FactoredUpdate.Node target, Expression e, boolean pathPrimed, boolean nonzeroWeights, JDDNode guard) throws PrismException
	{
		JDDNode errs = translateErrors(e);
		if (!pathPrimed && dependsOnRowVarsOnly(errs)) {
			JDD.Deref(errs);
			return;
		}
		addPathErrors(m, root, target, JDD.And(errs, guard.copy()), nonzeroWeights, guard, EXPRESSION_ERROR, e);
	}

	/**
	 * The operands of an expression, as used by {@link #translateErrors}
	 * (empty for anything else, e.g., variables and constants).
	 */
	private static List<Expression> operands(Expression e)
	{
		List<Expression> list = new ArrayList<>();
		if (e instanceof ExpressionITE) {
			list.add(((ExpressionITE) e).getOperand1());
			list.add(((ExpressionITE) e).getOperand2());
			list.add(((ExpressionITE) e).getOperand3());
		} else if (e instanceof ExpressionBinaryOp) {
			list.add(((ExpressionBinaryOp) e).getOperand1());
			list.add(((ExpressionBinaryOp) e).getOperand2());
		} else if (e instanceof ExpressionUnaryOp) {
			list.add(((ExpressionUnaryOp) e).getOperand());
		} else if (e instanceof ExpressionFunc) {
			for (int i = 0; i < ((ExpressionFunc) e).getNumOperands(); i++) {
				list.add(((ExpressionFunc) e).getOperand(i));
			}
		}
		return list;
	}

	/**
	 * Might evaluating an expression give an error, i.e., does it contain an integer-valued operator
	 * that can (overflow, modulo by a non-positive number, rounding a value that is not finite, etc.)?
	 */
	private static boolean mayHaveErrors(Expression e)
	{
		if (e.getType() instanceof TypeInt && (e instanceof ExpressionFunc
				|| (e instanceof ExpressionUnaryOp && ((ExpressionUnaryOp) e).getOperator() == ExpressionUnaryOp.MINUS)
				|| (e instanceof ExpressionBinaryOp && ExpressionBinaryOp.isArithmetic(((ExpressionBinaryOp) e).getOperator())))) {
			return true;
		}
		for (Expression child : operands(e)) {
			if (mayHaveErrors(child)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Might evaluating an expression give an error that is not visible (as NaN) in its value
	 * (see {@link #translateErrors})? This is the case for errors in Boolean (sub)expressions
	 * and in the operands of mod, pow and ^ (e.g., pow(NaN,0) is 1).
	 */
	private static boolean mayHideErrors(Expression e)
	{
		if (e.getType() instanceof TypeBool) {
			return mayHaveErrors(e);
		}
		boolean hides = false;
		if (e instanceof ExpressionFunc) {
			int code = ((ExpressionFunc) e).getNameCode();
			hides = code == ExpressionFunc.MOD || code == ExpressionFunc.POW;
		} else if (e instanceof ExpressionBinaryOp) {
			hides = ((ExpressionBinaryOp) e).getOperator() == ExpressionBinaryOp.POW;
		}
		for (Expression child : operands(e)) {
			if (mayHideErrors(child) || (hides && mayHaveErrors(child))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Translate an arbitrary expression.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 * @param e the expression (AST element)
	 */
	private JDDNode translateExpression(Expression e) throws PrismException
	{
		// pass this work onto the Expression2MTBDD object
		// states of interest = JDD.ONE = true = all possible states
		return expr2mtbdd.checkExpressionDD(e, JDD.ONE.copy());
	}

	// build state and transition rewards
	
	private void computeRewards(SystemDDs sysDDs) throws PrismException
	{
		RewardStruct rs;
		int i, j, k, n;
		double d;
		String synch;
		JDDNode rewards, states, item;
		ComponentDDs compDDs;
		
		// how many reward structures?
		numRewardStructs = modulesFile.getNumRewardStructs();
		
		// initially rewards zero
		stateRewards = new JDDNode[numRewardStructs];
		transRewards = new JDDNode[numRewardStructs];
		for (j = 0; j < numRewardStructs; j++) {
			stateRewards[j] = JDD.Constant(0);
			sysDDs.ind.rewards[j] = JDD.Constant(0);
			for (i = 0; i < numSynchs; i++) sysDDs.synchs[i].rewards[j] = JDD.Constant(0);
		}
		
		// for each reward structure...
		for (j = 0; j < numRewardStructs; j++) {
			
			// get reward struct
			rs = modulesFile.getRewardStruct(j);
			
			// work through list of items in reward struct
			n = rs.getNumItems();
			for (i = 0; i < n; i++) {
				
				// translate states predicate and reward expression
				states = translateExpression(rs.getStates(i));
				rewards = translateExpression(rs.getReward(i));
				// errors in the guard, and in subexpressions of the reward (where the guard is true),
				// which may not be visible in their values (see translateErrors)
				JDDNode errs = translateErrors(rs.getStates(i));
				if (mayHideErrors(rs.getReward(i))) {
					errs = JDD.Or(errs, JDD.And(states.copy(), translateErrors(rs.getReward(i))));
				}
				
				// first case: item corresponds to state rewards
				synch = rs.getSynch(i);
				if (synch == null) {
					errorStates.add(errs, EXPRESSION_ERROR, rs.getRewardStructItem(i));
					// restrict rewards to relevant states
					item = JDD.Times(states, rewards);
					// record states with infinite/NaN rewards (an error only if reachable)
					addNonFiniteRewardErrors(item, rs.getReward(i));
					// add to state rewards
					stateRewards[j] = JDD.Plus(stateRewards[j], item);
				}
				
				// second case: item corresponds to transition rewards
				else {
					// work out which (if any) action this is for
					if ("".equals(synch)) {
						compDDs = sysDDs.ind;
					} else if ((k = synchs.indexOf(synch)) != -1) {
						compDDs = sysDDs.synchs[k];
					} else {
						JDD.Deref(errs);
						throw new PrismLangException("Invalid action name \"" + synch + "\" in reward structure item", rs.getRewardStructItem(i));
					}
					// (guards of transition rewards are only evaluated in states with a transition with the action)
					JDDNode hasTrans = JDD.ThereExists(JDD.GreaterThan(compDDs.trans.copy(), 0), allDDColVars);
					if (modelType == ModelType.MDP) {
						hasTrans = JDD.ThereExists(hasTrans, allDDNondetVars);
					}
					errorStates.add(JDD.And(errs, hasTrans), EXPRESSION_ERROR, rs.getRewardStructItem(i));
					// identify corresponding transitions
					// (for dtmcs/ctmcs, keep actual values - need to weight rewards; for mdps just store 0/1)
					if (modelType == ModelType.MDP) {
						item = JDD.GreaterThan(compDDs.trans.copy(), 0);
					} else {
						item = compDDs.trans.copy();
					}
					// restrict to relevant states
					item = JDD.Times(item, states);
					// multiply by reward values
					item = JDD.Times(item, rewards);
					// record states with infinite/NaN rewards (an error only if reachable)
					addNonFiniteRewardErrors(item, rs.getReward(i));
					// add result to rewards
					compDDs.rewards[j] = JDD.Plus(compDDs.rewards[j], item);
				}
			}
		}
	}
	
	/**
	 * Record, as error states (see {@link ErrorStates}), the states in which a reward
	 * structure item (state or transition rewards) has an infinite or NaN value.
	 * These are only reported if reachable (see {@link #checkReachableErrors(JDDNode)}).
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	private void addNonFiniteRewardErrors(JDDNode item, Expression where)
	{
		// (Interval treats NaN as outside the interval)
		JDDNode bad = JDD.Not(JDD.Interval(item.copy(), -Double.MAX_VALUE, Double.MAX_VALUE));
		bad = JDD.ThereExists(bad, allDDColVars);
		if (modelType == ModelType.MDP) {
			bad = JDD.ThereExists(bad, allDDNondetVars);
		}
		errorStates.add(bad, "Reward structure is not finite", where);
	}

	// calculate dd for initial state(s)
	
	private void buildInitialStates() throws PrismException
	{
		int i;
		JDDNode tmp;
		
		// first, handle case where multiple initial states specified with init...endinit
		if (modulesFile.getInitialStates() != null) {
			Expression init = modulesFile.getInitialStates();
			// errors in the expression (evaluated in every state): evaluate it in such a state, which gives the error
			JDDNode errs = JDD.And(translateErrors(init), range.copy());
			if (!errs.equals(JDD.ZERO)) {
				JDDNode stateDD = JDD.RestrictToFirst(errs, allDDRowVars);
				State state;
				try {
					state = Model.convertBddToState(stateDD, allDDRowVars, varList);
				} finally {
					JDD.Deref(stateDD);
				}
				init.evaluateBoolean(constantValues, state);
				throw new PrismLangException(EXPRESSION_ERROR + " in state " + state.toString(modulesFile), init);
			}
			JDD.Deref(errs);
			start = translateExpression(init);
			JDD.Ref(range);
			start = JDD.And(start, range);
			if (start.equals(JDD.ZERO)) throw new PrismLangException("No initial states: \"init\" construct evaluates to false", modulesFile.getInitialStates());
		}
		// second, handle case where initial state determined by init values for variables
		else {
			start = JDD.Constant(1);
			for (i = 0; i < numVars; i++) {
				Object startObj = modulesFile.getVarDeclaration(i).getStartOrDefault().evaluate(constantValues);
				try {
					int startInt = varList.encodeToInt(i, startObj);
					tmp = JDD.SetVectorElement(JDD.Constant(0), varDDRowVars[i], startInt, 1);
					start = JDD.And(start, tmp);
				} catch (PrismLangException e) {
					// attach initial value spec for better error reporting
					e.setASTElement(modulesFile.getVarDeclaration(i).getStart());
					throw e;
				}
			}
		}
	}
	
	// symmetrification
	
	private void doSymmetry(ModelSymbolic model) throws PrismException
	{
		JDDNode tmp, transNew, reach, trans, transRewards[];
		int i, j, k, numSwaps;
		boolean done;
		long clock;
		String ss[];
		
		// parse symmetry reduction parameters
		ss = settings.getString(PrismSettings.PRISM_SYMM_RED_PARAMS).split(" ");
		if (ss.length != 2) throw new PrismException ("Invalid parameters for symmetry reduction");
		try {
			numModulesBeforeSymm = Integer.parseInt(ss[0].trim());
			numModulesAfterSymm = Integer.parseInt(ss[1].trim());
		}
		catch (NumberFormatException e) {
			throw new PrismException("Invalid parameters for symmetry reduction");
		}

		clock = System.currentTimeMillis();
		
		// get a copies of model (MT)BDDs
		reach = model.getReach();
		JDD.Ref(reach);
		trans =  model.getTrans();
		JDD.Ref(trans);
		transRewards = new JDDNode[numRewardStructs];
		for (i = 0; i < numRewardStructs; i++) {
			transRewards[i] =  model.getTransRewards(i);
			JDD.Ref(transRewards[i]);
		}
		
		mainLog.print("\nApplying symmetry reduction...\n");
		
		//identifySymmetricModules();
		numSymmModules = numModules - (numModulesBeforeSymm + numModulesAfterSymm);
		computeSymmetryFilters(reach);
		
		// compute number of local states
// 		JDD.Ref(reach);
// 		tmp = reach;
// 		for (i = 0; i < numModules; i++) {
// 			if (i != numModulesBeforeSymm) tmp = JDD.ThereExists(tmp, moduleDDRowVars[i]);
// 		}
// 		tmp = JDD.ThereExists(tmp, globalDDRowVars);
// 		mainLog.println("Local states: " + (int)JDD.GetNumMinterms(tmp, moduleDDRowVars[numModulesBeforeSymm].n()));
// 		JDD.Deref(tmp);
		
		//ODDNode odd = ODDUtils.BuildODD(reach, allDDRowVars);
		//try {sparse.PrismSparse.NondetExport(trans, allDDRowVars, allDDColVars, allDDNondetVars, odd, Prism.EXPORT_PLAIN, "trans-full.tra"); } catch (FileNotFoundException e) {}
		
		mainLog.println("\nNumber of states before before symmetry reduction: " + model.getNumStatesString());
		mainLog.println("DD sizes before symmetry reduction:");
		
		// trans - rows
		mainLog.print("trans: ");
		mainLog.println(JDD.GetInfoString(trans, (modelType==ModelType.MDP)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
		JDD.Ref(symm);
		trans = JDD.Apply(JDD.TIMES, trans, symm);
		//mainLog.print("trans (symm): ");
		//mainLog.println(JDD.GetInfoString(trans, (type==ModulesFile.NONDETERMINISTIC)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
		
		// trans rewards - rows
		for (k = 0; k < numRewardStructs; k++) {
			mainLog.print("transrew["+k+"]: ");
			mainLog.println(JDD.GetInfoString(transRewards[k], (modelType==ModelType.MDP)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
			JDD.Ref(symm);
			transRewards[k] = JDD.Apply(JDD.TIMES, transRewards[k], symm);
			//mainLog.print("transrew["+k+"] (symm): ");
			//mainLog.println(JDD.GetInfoString(transRewards[k], (type==ModulesFile.NONDETERMINISTIC)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
		}
		
		mainLog.println("Starting quicksort...");
		done = false;
		numSwaps = 0;
		for (i = numSymmModules; i > 1 && !done; i--) {
			// store trans from previous iter
			JDD.Ref(trans);
			transNew = trans;
			for (j = 0; j < i-1; j++) {
				
				// are there any states where j+1>j+2?
				if (nonSymms[j].equals(JDD.ZERO)) continue;
				
				// identify offending block in trans
				JDD.Ref(transNew);
				JDD.Ref(nonSymms[j]);
				tmp = JDD.Apply(JDD.TIMES, transNew, JDD.PermuteVariables(nonSymms[j], allDDRowVars, allDDColVars));
				//mainLog.print("bad block: ");
				//mainLog.println(JDD.GetInfoString(tmp, (type==ModulesFile.NONDETERMINISTIC)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
				
				if (tmp.equals(JDD.ZERO)) { JDD.Deref(tmp); continue; }
				numSwaps++;
				mainLog.println("Iteration "+(numSymmModules-i+1)+"."+(j+1));
				
				// swap
				tmp = JDD.SwapVariables(tmp, moduleDDColVars[numModulesBeforeSymm+j], moduleDDColVars[numModulesBeforeSymm+j+1]);
				//mainLog.print("bad block (swapped): ");
				//mainLog.println(JDD.GetInfoString(tmp, (type==ModulesFile.NONDETERMINISTIC)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
				
				// insert swapped block
				JDD.Ref(nonSymms[j]);
				JDD.Ref(tmp);
				transNew = JDD.ITE(JDD.PermuteVariables(nonSymms[j], allDDRowVars, allDDColVars), JDD.Constant(0), JDD.Apply(JDD.PLUS, transNew, tmp));
				//mainLog.print("trans (symm): ");
				//mainLog.println(JDD.GetInfoString(transNew, (type==ModulesFile.NONDETERMINISTIC)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
				JDD.Deref(tmp);
				
				for (k = 0; k < numRewardStructs; k++) {
					// identify offending block in trans rewards
					JDD.Ref(transRewards[k]);
					JDD.Ref(nonSymms[j]);
					tmp = JDD.Apply(JDD.TIMES, transRewards[k], JDD.PermuteVariables(nonSymms[j], allDDRowVars, allDDColVars));
					//mainLog.print("bad block: ");
					//mainLog.println(JDD.GetInfoString(tmp, (type==ModulesFile.NONDETERMINISTIC)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
					
					// swap
					tmp = JDD.SwapVariables(tmp, moduleDDColVars[numModulesBeforeSymm+j], moduleDDColVars[numModulesBeforeSymm+j+1]);
					//mainLog.print("bad block (swapped): ");
					//mainLog.println(JDD.GetInfoString(tmp, (type==ModulesFile.NONDETERMINISTIC)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
					
					// insert swapped block
					JDD.Ref(nonSymms[j]);
					JDD.Ref(tmp);
					transRewards[k] = JDD.ITE(JDD.PermuteVariables(nonSymms[j], allDDRowVars, allDDColVars), JDD.Constant(0), JDD.Apply(JDD.PLUS, transRewards[k], tmp));
					//mainLog.print("transrew["+k+"] (symm): ");
					//mainLog.println(JDD.GetInfoString(transRewards[k], (type==ModulesFile.NONDETERMINISTIC)?(allDDRowVars.n()*2+allDDNondetVars.n()):(allDDRowVars.n()*2)));
					JDD.Deref(tmp);
				}
			}
			
			if (transNew.equals(trans)) {
				done = true;
			}
			JDD.Deref(trans);
			trans = transNew;
		}
		
		// reset (MT)BDDs in model
		model.resetTrans(trans);
		for (i = 0; i < numRewardStructs; i++) {
			model.resetTransRewards(i, transRewards[i]);
		}
		
		// reset reach bdd, etc.
		JDD.Ref(symm);
		reach = JDD.And(reach, symm);
		
		model.setReach(reach);
		model.filterReachableStates();
		
		clock = System.currentTimeMillis() - clock;
		mainLog.println("Symmetry complete: " + (numSymmModules-i) + " iterations, " + numSwaps + " swaps, " + clock/1000.0 + " seconds");
	}

	private void computeSymmetryFilters(JDDNode reach) throws PrismException
	{
		int i;
		JDDNode tmp;
		
		// array for non-symmetric parts
		nonSymms = new JDDNode[numSymmModules-1];
		// dd for all symmetric states
		JDD.Ref(reach);
		symm = reach;
		// loop through symmetric module pairs
		for (i = 0; i < numSymmModules-1; i++) {
			// (locally) symmetric states, i.e. where i+1 <= i+2
			tmp = JDD.VariablesLessThanEquals(moduleDDRowVars[numModulesBeforeSymm+i], moduleDDRowVars[numModulesBeforeSymm+i+1]);
			// non-(locally)-symmetric states
			JDD.Ref(tmp);
			JDD.Ref(reach);
			nonSymms[i] = JDD.And(JDD.Not(tmp), reach);
			// all symmetric states
			symm = JDD.And(symm, tmp);
		}
	}

	// old version of computeSymmetryFilters()
	/*private void computeSymmetryFilters() throws PrismException
	{
		int i, j, k, n;
		String varNames[][] = null;
		JDDNode tmp;
		Expression expr, exprTmp;
		
		// get var names for each symm module
		n = modulesFile.getModule(numModulesBeforeSymm).getNumDeclarations();
		varNames = new String[numModules][];
		for (i = numModulesBeforeSymm; i < numModulesBeforeSymm+numSymmModules; i++) {
			varNames[i-numModulesBeforeSymm] = new String[n];
			j = 0;
			while (j < numVars && varList.getModule(j) != i) j++;
			for (k = 0; k < n; k++) {
				varNames[i-numModulesBeforeSymm][k] = varList.getName(j+k);
			}
		}
		
		// array for non-symmetric parts
		nonSymms = new JDDNode[numSymmModules-1];
		// dd for all symmetric states
		JDD.Ref(reach);
		symm = reach;
		// loop through symmetric module pairs
		for (i = 0; i < numSymmModules-1; i++) {
			// expression for (locally) symmetric states, i.e. where i+1 <= i+2
			expr = new ExpressionTrue();
			for (j = varNames[0].length-1; j >= 0 ; j--) {
				exprTmp = new ExpressionAnd();
				((ExpressionAnd)exprTmp).addOperand(new ExpressionBrackets(new ExpressionRelOp(new ExpressionVar(varNames[i][j], 0), "=", new ExpressionVar(varNames[i+1][j], 0))));
				((ExpressionAnd)exprTmp).addOperand(new ExpressionBrackets(expr));
				expr = exprTmp;
				exprTmp = new ExpressionOr();
				((ExpressionOr)exprTmp).addOperand(new ExpressionBrackets(new ExpressionRelOp(new ExpressionVar(varNames[i][j], 0), "<", new ExpressionVar(varNames[i+1][j], 0))));
				((ExpressionOr)exprTmp).addOperand(expr);
				expr = exprTmp;
			}
			mainLog.println(expr);
			// bdd for (locally) symmetric states, i.e. where i+1 <= i+2
			tmp = expr2mtbdd.translateExpression(expr);
			// non-(locally)-symmetric states
			JDD.Ref(tmp);
			JDD.Ref(reach);
			nonSymms[i] = JDD.And(JDD.Not(tmp), reach);
			// all symmetric states
			symm = JDD.And(symm, tmp);
		}
	}*/
}

//------------------------------------------------------------------------------

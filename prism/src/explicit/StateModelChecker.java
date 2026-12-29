//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <david.parker@comlab.ox.ac.uk> (University of Oxford)
//	* Joachim Klein <klein@tcs.inf.tu-dresden.de> (TU Dresden)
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

import java.io.File;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.Vector;

import common.Interval;
import explicit.rewards.ConstructRewards;
import explicit.rewards.Rewards;
import io.DotExporter;
import io.DRNExporter;
import io.UMBExporter;
import io.MatlabExporter;
import io.ModelExportFormat;
import io.ModelExportOptions;
import io.ModelExportTask;
import io.ModelExportZipper;
import io.ModelExporter;
import io.PrismExplicitExporter;
import io.PrismExplicitImporter;
import parser.EvaluateContext.EvalMode;
import parser.State;
import parser.Values;
import parser.VarList;
import parser.ast.*;
import parser.ast.ExpressionFilter.FilterOperator;
import parser.type.TypeBool;
import parser.type.TypeDouble;
import parser.visitor.ASTTraverseModify;
import parser.visitor.ReplaceLabels;
import prism.*;
import prism.Filter;

/**
 * Super class for explicit-state model checkers.
 * <br>
 * This model checker class and its subclasses store their settings locally so
 * that they can be configured and used without a PrismSettings object.
 * Pass in null as a parent on creation to bypass the use of PrismSettings.
 */
public class StateModelChecker extends PrismComponent
{
	// Flags/settings that can be extracted from PrismSettings
	// (NB: defaults do not necessarily coincide with PRISM)

	// Verbosity level
	protected int verbosity = 0;

	// Additional flags/settings not included in PrismSettings

	// Export target state info?
	protected boolean exportTarget = false;
	protected String exportTargetFilename = null;
	
	// Export product model info?
	protected boolean exportProductTrans = false;
	protected String exportProductTransFilename = null;
	protected boolean exportProductStates = false;
	protected String exportProductStatesFilename = null;
	protected boolean exportProductVector = false;
	protected String exportProductVectorFilename = null;
	
	// Store the final results vector after model checking?
	protected boolean storeVector = false;

	// Generate/store a strategy during model checking?
	protected boolean genStrat = false;

	// Do bisimulation minimisation before model checking?
	protected boolean doBisim = false;

	// Do topological value iteration?
	protected boolean doTopologicalValueIteration = false;

	// For Pmax computation, collapse MECs to quotient MDP?
	protected boolean doPmaxQuotient = false;

	// Do interval iteration?
	protected boolean doIntervalIteration = false;

	// Model info (for reward structures, etc.)
	protected ModulesFile modulesFile = null;
	protected ModelInfo modelInfo = null;
	protected RewardGenerator<?> rewardGen = null;

	// Properties file (for labels, constants, etc.)
	protected PropertiesFile propertiesFile = null;

	// Constants (extracted from model/properties)
	protected Values constantValues;

	// The filter to be applied to the current property
	protected Filter currentFilter;

	// The result of model checking will be stored here
	// (also created here, in case checkExpression is called directly, rather than via check)
	protected Result result = new Result();

	/**
	 * Create a new StateModelChecker, inherit basic state from parent (unless null).
	 */
	public StateModelChecker(PrismComponent parent) throws PrismException
	{
		super(parent);

		// For explicit.StateModelChecker and its subclasses, we explicitly set 'settings'
		// to null if there is no parent or if the parent has a null 'settings'.
		// This allows us to choose to ignore the default one created by PrismComponent.
		if (parent == null || parent.getSettings() == null)
			setSettings(null);

		// If present, initialise settings from PrismSettings
		if (settings != null) {
			verbosity = settings.getBoolean(PrismSettings.PRISM_VERBOSE) ? 10 : 1;
			setDoIntervalIteration(settings.getBoolean(PrismSettings.PRISM_INTERVAL_ITER));
			setDoTopologicalValueIteration(settings.getBoolean(PrismSettings.PRISM_TOPOLOGICAL_VI));
			setDoPmaxQuotient(settings.getBoolean(PrismSettings.PRISM_PMAX_QUOTIENT));
		}
	}

	/**
	 * Create a model checker (a subclass of this one) for a given model type.
	 */
	public static StateModelChecker createModelChecker(ModelType modelType) throws PrismException
	{
		return createModelChecker(modelType, null);
	}

	/**
	 * Create a model checker (a subclass of this one) for a given model type
	 */
	public static StateModelChecker createModelChecker(ModelType modelType, PrismComponent parent) throws PrismException
	{
		explicit.StateModelChecker mc = null;
		switch (modelType) {
		case DTMC:
			mc = new DTMCModelChecker(parent);
			break;
		case MDP:
			mc = new MDPModelChecker(parent);
			break;
		case CTMC:
			mc = new CTMCModelChecker(parent);
			break;
		case POMDP:
			mc = new POMDPModelChecker(parent);
			break;
		case CTMDP:
			mc = new CTMDPModelChecker(parent);
			break;
		case STPG:
			mc = new STPGModelChecker(parent);
			break;
		case IDTMC:
			mc = new UDTMCModelChecker(parent);
			break;
		case IMDP:
			mc = new UMDPModelChecker(parent);
			break;
		case IPOMDP:
			// For model construction, this suffices
			mc = new UMDPModelChecker(parent);
			break;
		case LTS:
			mc = new NonProbModelChecker(parent);
			break;
		default:
			throw new PrismException("Cannot create model checker for model type " + modelType);
		}
		return mc;
	}

	// Settings methods

	/**
	 * Inherit settings (and the log) from another StateModelChecker object.
	 * For model checker objects that inherit a PrismSettings object, this is superfluous
	 * since this has been done already.
	 */
	public void inheritSettings(StateModelChecker other)
	{
		setModelCheckingInfo(other.modelInfo, other.propertiesFile, other.rewardGen);
		setLog(other.getLog());
		result = other.result;
		setVerbosity(other.getVerbosity());
		setExportTarget(other.getExportTarget());
		setExportTargetFilename(other.getExportTargetFilename());
		setExportProductTrans(other.getExportProductTrans());
		setExportProductTransFilename(other.getExportProductTransFilename());
		setExportProductStates(other.getExportProductStates());
		setExportProductStatesFilename(other.getExportProductStatesFilename());
		setExportProductVector(other.getExportProductVector());
		setExportProductVectorFilename(other.getExportProductVectorFilename());
		setStoreVector(other.getStoreVector());
		setGenStrat(other.getGenStrat());
		setDoBisim(other.getDoBisim());
		setDoIntervalIteration(other.getDoIntervalIteration());
		setDoPmaxQuotient(other.getDoPmaxQuotient());
	}

	/**
	 * Print summary of current settings.
	 */
	public void printSettings()
	{
		mainLog.print("verbosity = " + verbosity + " ");
	}

	// Set methods for flags/settings

	/**
	 * Set verbosity level, i.e. amount of output produced.
	 */
	public void setVerbosity(int verbosity)
	{
		this.verbosity = verbosity;
	}

	public void setExportTarget(boolean b)
	{
		exportTarget = b;
	}

	public void setExportTargetFilename(String s)
	{
		exportTargetFilename = s;
	}

	public void setExportProductTrans(boolean b)
	{
		exportProductTrans = b;
	}

	public void setExportProductTransFilename(String s)
	{
		exportProductTransFilename = s;
	}

	public void setExportProductStates(boolean b)
	{
		exportProductStates = b;
	}

	public void setExportProductStatesFilename(String s)
	{
		exportProductStatesFilename = s;
	}

	public void setExportProductVector(boolean b)
	{
		exportProductVector = b;
	}

	public void setExportProductVectorFilename(String s)
	{
		exportProductVectorFilename = s;
	}

	/**
	 * Specify whether or not to store the final results vector after model checking.
	 */
	public void setStoreVector(boolean storeVector)
	{
		this.storeVector = storeVector;
	}

	/**
	 * Specify whether or not a strategy should be generated during model checking.
	 */
	public void setGenStrat(boolean genStrat)
	{
		this.genStrat = genStrat;
	}

	/**
	 * Specify whether or not to do bisimulation minimisation before model checking.
	 */
	public void setDoBisim(boolean doBisim)
	{
		this.doBisim = doBisim;
	}

	/**
	 * Specify whether or not to do topological value iteration.
	 */
	public void setDoTopologicalValueIteration(boolean doTopologicalValueIteration)
	{
		this.doTopologicalValueIteration = doTopologicalValueIteration;
	}

	/**
	 * Specify whether or not to perform MEC quotienting for Pmax.
	 */
	public void setDoPmaxQuotient(boolean doPmaxQuotient)
	{
		this.doPmaxQuotient = doPmaxQuotient;
	}

	/**
	 * Specify whether or not to use interval iteration.
	 */
	public void setDoIntervalIteration(boolean doIntervalIteration)
	{
		this.doIntervalIteration = doIntervalIteration;
	}

	// Get methods for flags/settings

	public int getVerbosity()
	{
		return verbosity;
	}

	public boolean getExportTarget()
	{
		return exportTarget;
	}

	public String getExportTargetFilename()
	{
		return exportTargetFilename;
	}

	public boolean getExportProductTrans()
	{
		return exportProductTrans;
	}

	public String getExportProductTransFilename()
	{
		return exportProductTransFilename;
	}

	public boolean getExportProductStates()
	{
		return exportProductStates;
	}

	public String getExportProductStatesFilename()
	{
		return exportProductStatesFilename;
	}

	public boolean getExportProductVector()
	{
		return exportProductVector;
	}

	public String getExportProductVectorFilename()
	{
		return exportProductVectorFilename;
	}

	/**
	 * Whether or not to store the final results vector after model checking.
	 */
	public boolean getStoreVector()
	{
		return storeVector;
	}

	/**
	 * Whether or not a strategy should be generated during model checking.
	 */
	public boolean getGenStrat()
	{
		return genStrat;
	}

	/**
	 * Whether or not to do bisimulation minimisation before model checking.
	 */
	public boolean getDoBisim()
	{
		return doBisim;
	}

	/**
	 * Whether or not to do topological value iteration.
	 */
	public boolean getDoTopologicalValueIteration()
	{
		return doTopologicalValueIteration;
	}

	/**
	 * Whether or not to do MEC quotient for Pmax
	 */
	public boolean getDoPmaxQuotient()
	{
		return doPmaxQuotient;
	}

	/**
	 * Whether or not to use interval iteration.
	 */
	public boolean getDoIntervalIteration()
	{
		return doIntervalIteration;
	}

	/** Get the constant values (both from the modules file and the properties file) */
	public Values getConstantValues()
	{
		return constantValues;
	}

	/**
	 * Get the label list (from properties file and modules file, if they are attached).
	 * @return the label list for the properties/modules file, or {@code null} if not available.
	 */
	public LabelList getLabelList()
	{
		if (propertiesFile != null) {
			return propertiesFile.getCombinedLabelList(); // combined list from properties and modules file
		} else if (modulesFile != null) {
			return modulesFile.getLabelList();
		} else {
			return null;
		}
	}

	// Other setters/getters

	/**
	 * Set the attached model file (for e.g. reward structures when model checking)
	 * and the attached properties file (for e.g. constants/labels when model checking)
	 */
	public void setModelCheckingInfo(ModelInfo modelInfo, PropertiesFile propertiesFile, RewardGenerator<?> rewardGen)
	{
		this.modelInfo = modelInfo;
		if (modelInfo instanceof ModulesFile) {
			this.modulesFile = (ModulesFile) modelInfo;
		}
		this.propertiesFile = propertiesFile;
		this.rewardGen = rewardGen;
		// Get combined constant values from model/properties
		constantValues = new Values();
		if (modelInfo != null)
			constantValues.addValues(modelInfo.getConstantValues());
		if (propertiesFile != null)
			constantValues.addValues(propertiesFile.getConstantValues());
	}

	// Model checking functions

	/**
	 * Model check an expression, process and return the result.
	 * Information about states and model constants should be attached to the model.
	 * For other required info (labels, reward structures, etc.), use the method
	 * {@link #setModelCheckingInfo(ModelInfo, PropertiesFile, RewardGenerator)}.
	 * to attach the original model/properties files.
	 */
	public <Value> Result check(Model<Value> model, Expression expr) throws PrismException
	{
		long timer = 0;
		StateValues vals;
		String resultString;

		// Create storage for result
		result = new Result();

		// Remove any existing filter info
		currentFilter = null;

		// Wrap a filter round the property, if needed
		// (in order to extract the final result of model checking)
		// and, if we need to store a copy of the results vector, add a "store" filter to represent this
		expr = ExpressionFilter.addDefaultAndStoreFiltersIfNeeded(expr, model.getNumInitialStates() == 1, storeVector);

		// If required, do bisimulation minimisation
		if (doBisim) {
			mainLog.println("\nPerforming bisimulation minimisation...");
			ArrayList<String> propNames = new ArrayList<String>();
			ArrayList<BitSet> propBSs = new ArrayList<BitSet>();
			Expression exprNew = checkMaximalPropositionalFormulas(model, expr.deepCopy(), propNames, propBSs);
			Bisimulation<Value> bisim = new Bisimulation<>(this);
			model = bisim.minimise(model, propNames, propBSs);
			mainLog.println("Modified property: " + exprNew);
			expr = exprNew;
			//model.exportToPrismExplicitTra("bisim.tra");
			//model.exportStates(modelInfo.createVarList(), new PrismFileLog("bisim.sta"), new ModelExportOptions());
		}

		// Do model checking and store result vector
		timer = System.currentTimeMillis();
		// check expression for all states (null => statesOfInterest=all)
		vals = checkExpression(model, expr, null);
		timer = System.currentTimeMillis() - timer;
		mainLog.println("\nTime for model checking: " + timer / 1000.0 + " seconds.");

		// Print result to log
		resultString = "Result";
		if (!("Result".equals(expr.getResultName())))
			resultString += " (" + expr.getResultName().toLowerCase() + ")";
		resultString += ": " + result.getResultAndAccuracy();
		mainLog.print("\n" + resultString + "\n");

		// Clean up
		//vals.clear();

		// Return result
		return result;
	}

	/**
	 * Model check an expression and return a vector result values over all states.
	 * Information about states and model constants should be attached to the model.
	 * For other required info (labels, reward structures, etc.), use the method
	 * {@link #setModelCheckingInfo(ModelInfo, PropertiesFile, RewardGenerator)}.
	 * @param statesOfInterest a set of states for which results should be calculated (null = all states).
	 *        The calculated values for states not of interest are arbitrary and should to be ignored.
	 */
	public StateValues checkExpression(Model<?> model, Expression expr, BitSet statesOfInterest) throws PrismException
	{
		StateValues res = null;

		// If-then-else
		if (expr instanceof ExpressionITE) {
			res = checkExpressionITE(model, (ExpressionITE) expr, statesOfInterest);
		}
		// Binary ops
		else if (expr instanceof ExpressionBinaryOp) {
			res = checkExpressionBinaryOp(model, (ExpressionBinaryOp) expr, statesOfInterest);
		}
		// Unary ops
		else if (expr instanceof ExpressionUnaryOp) {
			res = checkExpressionUnaryOp(model, (ExpressionUnaryOp) expr, statesOfInterest);
		}
		// Functions
		else if (expr instanceof ExpressionFunc) {
			res = checkExpressionFunc(model, (ExpressionFunc) expr, statesOfInterest);
		}
		// Identifiers
		else if (expr instanceof ExpressionIdent) {
			// Should never happen
			throw new PrismException("Unknown identifier \"" + ((ExpressionIdent) expr).getName() + "\"");
		}
		// Literals
		else if (expr instanceof ExpressionLiteral) {
			res = checkExpressionLiteral(model, (ExpressionLiteral) expr);
		}
		// Constants
		else if (expr instanceof ExpressionConstant) {
			res = checkExpressionConstant(model, (ExpressionConstant) expr);
		}
		// Formulas
		else if (expr instanceof ExpressionFormula) {
			// This should have been defined or expanded by now.
			if (((ExpressionFormula) expr).getDefinition() != null)
				return checkExpression(model, ((ExpressionFormula) expr).getDefinition(), statesOfInterest);
			else
				throw new PrismException("Unexpanded formula \"" + ((ExpressionFormula) expr).getName() + "\"");
		}
		// Variables
		else if (expr instanceof ExpressionVar) {
			res = checkExpressionVar(model, (ExpressionVar) expr, statesOfInterest);
		}
		// Observables
		else if (expr instanceof ExpressionObs) {
			res = checkExpressionObs(model, (ExpressionObs) expr, statesOfInterest);
		}
		// Labels
		else if (expr instanceof ExpressionLabel) {
			res = checkExpressionLabel(model, (ExpressionLabel) expr, statesOfInterest);
		}
		// Property refs
		else if (expr instanceof ExpressionProp) {
			res = checkExpressionProp(model, (ExpressionProp) expr, statesOfInterest);
		}
		// Filter
		else if (expr instanceof ExpressionFilter) {
			res = checkExpressionFilter(model, (ExpressionFilter) expr, statesOfInterest);
		}
		// Anything else - error
		else {
			throw new PrismNotSupportedException("Couldn't check " + expr.getClass());
		}

		return res;
	}

	/**
	 * Model check a binary operator.
	 * @param statesOfInterest the states of interest, see checkExpression()
	 */
	protected StateValues checkExpressionITE(Model<?> model, ExpressionITE expr, BitSet statesOfInterest) throws PrismException
	{
		StateValues res1 = null, res2 = null, res3 = null;

		try {
			// Check operand 1 (condition) recursively
			res1 = checkExpression(model, expr.getOperand1(), statesOfInterest);
			// Compute new statesOfInterest sets to implement short-circuiting
			BitSet statesOfInterestThen = (BitSet) res1.getBitSet().clone();
			BitSet statesOfInterestElse = (BitSet) statesOfInterestThen.clone();
			statesOfInterestElse.flip(0, model.getNumStates());
			if (statesOfInterest != null) {
				statesOfInterestThen.and(statesOfInterest);
				statesOfInterestElse.and(statesOfInterest);
			}
			// Check operands 2 and 3 (then/else) recursively,
			// but only where needed, to implement short-circuiting
			res2 = checkExpression(model, expr.getOperand2(), statesOfInterestThen);
			res3 = checkExpression(model, expr.getOperand3(), statesOfInterestElse);
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			if (res2 != null)
				res2.clear();
			throw e;
		}

		// Apply operation
		res1.applyFunction(expr.getType(), (v1, v2, v3) -> expr.apply(v1, v2, v3, EvalMode.FP), res2, res3, statesOfInterest);
		res2.clear();
		res3.clear();

		return res1;
	}

	/**
	 * Model check a binary operator.
	 * @param statesOfInterest the states of interest, see checkExpression()
	 */
	protected StateValues checkExpressionBinaryOp(Model<?> model, ExpressionBinaryOp expr, BitSet statesOfInterest) throws PrismException
	{
		StateValues res1 = null, res2 = null;

		// Check operands recursively
		try {
			// Check operand 1 recursively
			res1 = checkExpression(model, expr.getOperand1(), statesOfInterest);
			// Where short-circuiting is needed, see which states remain to be considered
			BitSet statesOfInterestRhs = null;
			switch (expr.getOperator()) {
			case ExpressionBinaryOp.IMPLIES:
			case ExpressionBinaryOp.AND:
				statesOfInterestRhs = (BitSet) res1.getBitSet().clone();
				break;
			case ExpressionBinaryOp.OR:
				statesOfInterestRhs = (BitSet) res1.getBitSet().clone();
				statesOfInterestRhs.flip(0, model.getNumStates());
				break;
			default:
				statesOfInterestRhs = statesOfInterest;
			}
			if (statesOfInterestRhs != null && statesOfInterest != null) {
				statesOfInterestRhs.and(statesOfInterest);
			}
			// Check operand 2 recursively, but only where needed, to implement short-circuiting
			res2 = checkExpression(model, expr.getOperand2(), statesOfInterestRhs);
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			throw e;
		}

		// Apply operation
		res1.applyFunction(expr.getType(), (v1, v2) -> expr.apply(v1, v2, EvalMode.FP), res2, statesOfInterest);
		res2.clear();

		return res1;
	}

	/**
	 * Model check a unary operator.
	 * @param statesOfInterest the states of interest, see checkExpression()
	 */
	protected StateValues checkExpressionUnaryOp(Model<?> model, ExpressionUnaryOp expr, BitSet statesOfInterest) throws PrismException
	{
		StateValues res1 = null;
		int op = expr.getOperator();

		// Check operand recursively
		res1 = checkExpression(model, expr.getOperand(), statesOfInterest);

		// Parentheses are easy - nothing to do:
		if (op == ExpressionUnaryOp.PARENTH)
			return res1;

		// Apply operation
		res1.applyFunction(expr.getType(), v -> expr.apply(v, EvalMode.FP), statesOfInterest);

		return res1;
	}

	/**
	 * Model check a function.
	 * @param statesOfInterest the states of interest, see checkExpression()
	 */
	protected StateValues checkExpressionFunc(Model<?> model, ExpressionFunc expr, BitSet statesOfInterest) throws PrismException
	{
		switch (expr.getNameCode()) {
		case ExpressionFunc.MIN:
		case ExpressionFunc.MAX:
			return checkExpressionFuncNary(model, expr, statesOfInterest);
		case ExpressionFunc.FLOOR:
		case ExpressionFunc.CEIL:
		case ExpressionFunc.ROUND:
			return checkExpressionFuncUnary(model, expr, statesOfInterest);
		case ExpressionFunc.POW:
		case ExpressionFunc.MOD:
		case ExpressionFunc.LOG:
			return checkExpressionFuncBinary(model, expr, statesOfInterest);
		case ExpressionFunc.MULTI:
			throw new PrismNotSupportedException("Multi-objective model checking is not supported for " + model.getModelType() + "s with the explicit engine");
		default:
			throw new PrismException("Unrecognised function \"" + expr.getName() + "\"");
		}
	}

	protected StateValues checkExpressionFuncUnary(Model<?> model, ExpressionFunc expr, BitSet statesOfInterest) throws PrismException
	{
		// Check operand recursively
		StateValues res1 = checkExpression(model, expr.getOperand(0), statesOfInterest);

		// Apply operation
		try {
			res1.applyFunction(expr.getType(), v -> expr.applyUnary(v, EvalMode.FP), statesOfInterest);
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			if (e instanceof PrismLangException)
				((PrismLangException) e).setASTElement(expr);
			throw e;
		}

		return res1;
	}

	protected StateValues checkExpressionFuncBinary(Model<?> model, ExpressionFunc expr, BitSet statesOfInterest) throws PrismException
	{
		// Check operands recursively
		StateValues res1 = null, res2 = null;
		try {
			res1 = checkExpression(model, expr.getOperand(0), statesOfInterest);
			res2 = checkExpression(model, expr.getOperand(1), statesOfInterest);
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			throw e;
		}

		// Apply operation
		try {
			res1.applyFunction(expr.getType(), (v1, v2) -> expr.applyBinary(v1, v2, EvalMode.FP), res2, statesOfInterest);
			res2.clear();
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			if (res2 != null)
				res2.clear();
			if (e instanceof PrismLangException)
				((PrismLangException) e).setASTElement(expr);
			throw e;
		}

		return res1;
	}

	protected StateValues checkExpressionFuncNary(Model<?> model, ExpressionFunc expr, BitSet statesOfInterest) throws PrismException
	{
		// Check first operand recursively
		StateValues res1 = null, res2 = null;
		res1 = checkExpression(model, expr.getOperand(0), statesOfInterest);
		// Go through remaining operands
		int n = expr.getNumOperands();
		for (int i = 1; i < n; i++) {
			// Check next operand recursively
			try {
				res2 = checkExpression(model, expr.getOperand(i), statesOfInterest);
			} catch (PrismException e) {
				if (res2 != null)
					res2.clear();
				throw e;
			}
			// Apply operation
			try {
				res1.applyFunction(expr.getType(), (v1, v2) -> expr.applyBinary(v1, v2, EvalMode.FP), res2, statesOfInterest);
				res2.clear();
			} catch (PrismException e) {
				if (res1 != null)
					res1.clear();
				if (res2 != null)
					res2.clear();
				if (e instanceof PrismLangException)
					((PrismLangException) e).setASTElement(expr);
				throw e;
			}
		}

		return res1;
	}

	/**
	 * Model check a literal.
	 */
	protected StateValues checkExpressionLiteral(Model<?> model, ExpressionLiteral expr) throws PrismException
	{
		return StateValues.createFromSingleValue(expr.getType(), expr.evaluate(), model);
	}

	/**
	 * Model check a constant.
	 */
	protected StateValues checkExpressionConstant(Model<?> model, ExpressionConstant expr) throws PrismException
	{
		return StateValues.createFromSingleValue(expr.getType(), expr.evaluate(constantValues), model);
	}

	/**
	 * Model check a variable reference.
	 * @param statesOfInterest the states of interest, see checkExpression()
	 */
	protected StateValues checkExpressionVar(Model<?> model, ExpressionVar expr, BitSet statesOfInterest) throws PrismException
	{
		// TODO (JK): optimize evaluation using statesOfInterest
		List<State> statesList = model.getStatesList();
		return StateValues.create(expr.getType(), i -> expr.evaluate(statesList.get(i)), model);
	}

	/**
	 * Model check an observable reference.
	 * @param statesOfInterest the states of interest, see checkExpression()
	 */
	protected StateValues checkExpressionObs(Model<?> model, ExpressionObs expr, BitSet statesOfInterest) throws PrismException
	{
		PartiallyObservableModel<?> poModel = (PartiallyObservableModel<?>) model;
		if (modelInfo == null) {
			throw new PrismException("No information about observable names is available");
		}
		int iObservable = modelInfo.getObservableIndex(expr.getName());
		return StateValues.create(expr.getType(), i -> poModel.getObservationAsState(i).varValues[iObservable], model);
	}
	
	/**
	 * Model check a label.
	 * @param statesOfInterest the states of interest, see checkExpression()
	 */
	protected StateValues checkExpressionLabel(Model<?> model, ExpressionLabel expr, BitSet statesOfInterest) throws PrismException
	{
		// TODO: optimize evaluation using statesOfInterest

		LabelList ll;
		int i;

		// treat special cases
		if (expr.isDeadlockLabel()) {
			int numStates = model.getNumStates();
			BitSet bs = new BitSet(numStates);
			for (i = 0; i < numStates; i++) {
				bs.set(i, model.isDeadlockState(i));
			}
			return StateValues.createFromBitSet(bs, model);
		} else if (expr.isInitLabel()) {
			int numStates = model.getNumStates();
			BitSet bs = new BitSet(numStates);
			for (i = 0; i < numStates; i++) {
				bs.set(i, model.isInitialState(i));
			}
			return StateValues.createFromBitSet(bs, model);
		} else {
			// First look at labels attached directly to model
			BitSet bs = model.getLabelStates(expr.getName());
			if (bs != null) {
				return StateValues.createFromBitSet((BitSet) bs.clone(), model);
			}
			// Failing that, look in the label list (from properties file / modules file)
			ll = getLabelList();
			if (ll != null) {
				i = ll.getLabelIndex(expr.getName());
				if (i != -1) {
					// check recursively
					return checkExpression(model, ll.getLabel(i), statesOfInterest);
				}
			}
		}
		throw new PrismException("Unknown label \"" + expr.getName() + "\"");
}

	// Check property ref

	protected StateValues checkExpressionProp(Model<?> model, ExpressionProp expr, BitSet statesOfInterest) throws PrismException
	{
		// Look up property and check recursively
		Property prop = propertiesFile.lookUpPropertyObjectByName(expr.getName());
		if (prop != null) {
			mainLog.println("\nModel checking : " + prop);
			return checkExpression(model, prop.getExpression(), statesOfInterest);
		} else {
			throw new PrismException("Unknown property reference " + expr);
		}
	}

	// Check filter

	protected StateValues checkExpressionFilter(Model<?> model, ExpressionFilter expr, BitSet statesOfInterest) throws PrismException
	{
		// Translate filter
		Expression filter = expr.getFilter();
		// Create default filter (true) if none given
		if (filter == null)
			filter = Expression.True();
		// Remember whether filter is "true"
		boolean filterTrue = Expression.isTrue(filter);
		// Store some more info
		String filterStatesString = filterTrue ? "all states" : "states satisfying filter";

		// get the BitSet of states matching the filter, without taking statesOfInterest into account
		BitSet bsFilter = checkExpression(model, filter, null).getBitSet();

		// Check if filter state set is empty; we treat this as an error
		if (bsFilter.isEmpty()) {
			throw new PrismException("Filter satisfies no states");
		}
		// Remember whether filter is for the initial state and, if so, whether there's just one
		boolean filterInit = (filter instanceof ExpressionLabel && ((ExpressionLabel) filter).isInitLabel());
		boolean filterInitSingle = filterInit & model.getNumInitialStates() == 1;
		// Print out number of states satisfying filter
		if (!filterInit && !expr.isInvisible()) {
			mainLog.println("\nStates satisfying filter " + filter + ": " + bsFilter.cardinality());
		}
		// Possibly optimise filter
		FilterOperator op = expr.getOperatorType();
		if (op == FilterOperator.FIRST) {
			bsFilter.clear(bsFilter.nextSetBit(0) + 1, bsFilter.length());
		}

		// For some types of filter, store info that may be used to optimise model checking
		if (op == FilterOperator.STATE) {
			// Check filter satisfied by exactly one state
			if (bsFilter.cardinality() != 1) {
				String s = "Filter should be satisfied in exactly 1 state";
				s += " (but \"" + filter + "\" is true in " + bsFilter.cardinality() + " states)";
				throw new PrismException(s);
			}
			currentFilter = new Filter(Filter.FilterOperator.STATE, bsFilter.nextSetBit(0));
		} else if (op == FilterOperator.FORALL && filterInit && filterInitSingle) {
			currentFilter = new Filter(Filter.FilterOperator.STATE, bsFilter.nextSetBit(0));
		} else if (op == FilterOperator.FIRST && filterInit && filterInitSingle) {
			currentFilter = new Filter(Filter.FilterOperator.STATE, bsFilter.nextSetBit(0));
		} else {
			currentFilter = null;
		}
		// Check operand recursively, using bsFilter as statesOfInterest
		StateValues vals = checkExpression(model, expr.getOperand(), bsFilter);

		// Compute result according to filter type
		StateValues resVals = null;
		BitSet bsMatch = null, bs = null;
		boolean b = false;
		String resultExpl = null;
		Object resObj = null;
		Accuracy resAcc = null; 
		switch (op) {
		case PRINT:
		case PRINTALL:
			// Format of print-out depends on type
			if (expr.getType() instanceof TypeBool) {
				// NB: 'usual' case for filter(print,...) on Booleans is to use no filter
				mainLog.print("\nSatisfying states");
				mainLog.println(filterTrue ? ":" : " that are also in filter " + filter + ":");
				vals.printFiltered(mainLog, bsFilter);
			} else {
				if (op == FilterOperator.PRINT) {
					mainLog.println("\nResults (non-zero only) for filter " + filter + ":");
					vals.printFiltered(mainLog, bsFilter);
				} else {
					mainLog.println("\nResults (including zeros) for filter " + filter + ":");
					vals.printFiltered(mainLog, bsFilter, false, false, true, true);
				}
			}
			// Result vector is unchanged; for PRINT/PRINTALL, don't store a single value (in resObj)
			// Also, don't bother with explanation string
			resVals = vals;
			// Set vals to null to stop it being cleared below
			vals = null;
			break;
		case STORE:
			// Not much to do here - will be handled below when we store in the Result object
			// Result vector is unchanged; like PRINT/PRINTALL, don't store a single value (in resObj)
			// Also, don't bother with explanation string
			resVals = vals;
			// Set vals to null to stop it being cleared below
			vals = null;
			break;
		case MIN:
			// Compute min
			// Store as object/vector
			resObj = expr.apply(vals.filtered(bsFilter));
			resVals = StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = "Minimum value over " + filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			// Also find states that (are close to) selected value for display to log
			bsMatch = vals.getBitSetFromCloseValue(resObj);
			bsMatch.and(bsFilter);
			break;
		case MAX:
			// Compute max
			// Store as object/vector
			resObj = expr.apply(vals.filtered(bsFilter));
			resVals = StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = "Maximum value over " + filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			// Also find states that (are close to) selected value for display to log
			bsMatch = vals.getBitSetFromCloseValue(resObj);
			bsMatch.and(bsFilter);
			break;
		case ARGMIN:
			// Compute/display min
			resObj = ExpressionFilter.applyMin(vals.filtered(bsFilter), vals.getType());
			mainLog.print("\nMinimum value over " + filterStatesString + ": " + resObj);
			// Find states that (are close to) selected value
			bsMatch = vals.getBitSetFromCloseValue(resObj);
			bsMatch.and(bsFilter);
			// Store states in vector; for ARGMIN, don't store a single value (in resObj)
			// Also, don't bother with explanation string
			resVals = StateValues.createFromBitSet(bsMatch, model);
			// Print out number of matching states, but not the actual states
			mainLog.println("\nNumber of states with minimum value: " + bsMatch.cardinality());
			bsMatch = null;
			break;
		case ARGMAX:
			// Compute/display max
			resObj = ExpressionFilter.applyMax(vals.filtered(bsFilter), vals.getType());
			mainLog.print("\nMaximum value over " + filterStatesString + ": " + resObj);
			// Find states that (are close to) selected value
			bsMatch = vals.getBitSetFromCloseValue(resObj);
			bsMatch.and(bsFilter);
			// Store states in vector; for ARGMAX, don't store a single value (in resObj)
			// Also, don't bother with explanation string
			resVals = StateValues.createFromBitSet(bsMatch, model);
			// Print out number of matching states, but not the actual states
			mainLog.println("\nNumber of states with maximum value: " + bsMatch.cardinality());
			bsMatch = null;
			break;
		case COUNT:
			// Compute count
			// Store as object/vector
			resObj = expr.apply(vals.filtered(bsFilter));
			resVals =  StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = filterTrue ? "Count of satisfying states" : "Count of satisfying states also in filter";
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		case SUM:
			// Compute sum
			// Store as object/vector
			resObj = expr.apply(vals.filtered(bsFilter));
			resVals = StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = "Sum over " + filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		case AVG:
			// Compute average
			// Store as object/vector
			resObj = expr.apply(vals.filtered(bsFilter));
			resVals = StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = "Average over " + filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		case FIRST:
			// Find first value
			resObj = vals.firstFromBitSet(bsFilter);
			resVals = StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = "Value in ";
			if (filterInit) {
				resultExpl += filterInitSingle ? "the initial state" : "first initial state";
			} else {
				resultExpl += filterTrue ? "the first state" : "first state satisfying filter";
			}
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		case RANGE:
			// Find range of values
			resObj = expr.apply(vals.filtered(bsFilter));
			// Leave result vector unchanged: for a range, result is only available from Result object
			resVals = vals;
			// Set vals to null to stop it being cleared below
			vals = null;
			// Create explanation of result and print some details to log
			resultExpl = "Range of values over ";
			resultExpl += filterInit ? "initial states" : filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		case FORALL:
			// Get access to BitSet for this
			bs = vals.getBitSet();
			// Check "for all" over filter
			b = (boolean) expr.apply(vals.filtered(bsFilter));
			// Store as object/vector
			resObj = b;
			resVals = StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = "Property " + (b ? "" : "not ") + "satisfied in ";
			mainLog.print("\nProperty satisfied in " + ExpressionFilter.applyCount(vals.filtered(bsFilter), vals.getType()));
			if (filterInit) {
				if (filterInitSingle) {
					resultExpl += "the initial state";
				} else {
					resultExpl += "all initial states";
				}
				mainLog.println(" of " + model.getNumInitialStates() + " initial states.");
			} else {
				if (filterTrue) {
					resultExpl += "all states";
					mainLog.println(" of all " + model.getNumStates() + " states.");
				} else {
					resultExpl += "all filter states";
					mainLog.println(" of " + bsFilter.cardinality() + " filter states.");
				}
			}
			break;
		case EXISTS:
			// Get access to BitSet for this
			bs = vals.getBitSet();
			// Check "there exists" over filter
			b = (boolean) expr.apply(vals.filtered(bsFilter));
			// Store as object/vector
			resObj = b;
			resVals = StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = "Property satisfied in ";
			if (filterTrue) {
				resultExpl += b ? "at least one state" : "no states";
			} else {
				resultExpl += b ? "at least one filter state" : "no filter states";
			}
			mainLog.println("\n" + resultExpl);
			break;
		case STATE:
			// Find first (only) value
			// Store as object/vector
			resObj = vals.firstFromBitSet(bsFilter);
			resAcc = vals.accuracy;
			resVals = StateValues.createFromSingleValue(expr.getType(), resObj, model);
			// Create explanation of result and print some details to log
			resultExpl = "Value in ";
			if (filterInit) {
				resultExpl += "the initial state";
			} else {
				resultExpl += "the filter state";
			}
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		default:
			throw new PrismException("Unrecognised filter type \"" + expr.getOperatorName() + "\"");
		}

		// For some operators, print out some matching states
		if (bsMatch != null) {
			StateValues states = StateValues.createFromBitSet(bsMatch, model);
			mainLog.print("\nThere are " + bsMatch.cardinality() + " states with ");
			mainLog.print((expr.getType() instanceof TypeDouble ? "(approximately) " : "") + "this value");
			boolean verbose = verbosity > 0; // TODO
			if (!verbose && bsMatch.cardinality() > 10) {
				mainLog.print(".\nThe first 10 states are displayed below. To view them all, enable verbose mode or use a print filter.\n");
				states.print(mainLog, 10);
			} else {
				mainLog.print(":\n");
				states.print(mainLog);
			}
		}

		// Store result
		// (except for STORE, which leaves any result from the operand (e.g., a filter) unchanged)
		if (op != FilterOperator.STORE) {
			result.setResult(resObj);
			result.setAccuracy(resAcc);
			// Set result explanation (if none or disabled, clear)
			if (expr.getExplanationEnabled() && resultExpl != null) {
				result.setExplanation(resultExpl.toLowerCase());
			} else {
				result.setExplanation(null);
			}
		}
		// Store vector if requested
		if (op == FilterOperator.STORE) {
			result.setVector(resVals);
		}
		// Clear old vector if present
		// (and if the vector was not stored previously)
		if (vals != null && !(Expression.isFilter(expr.getOperand(), FilterOperator.STORE))) {
			vals.clear();
		}

		return resVals;
	}

	
	/**
	 * Method for handling the recursive part of PCTL* checking, i.e.,
	 * recursively checking maximal state subformulas and replacing them
	 * with labels and the corresponding satisfaction sets.
	 * <br>
	 * Extracts maximal state formula from an LTL path formula,
	 * model checks them (with the current model checker) and
	 * replaces them with ExpressionLabel objects that correspond
	 * to freshly generated labels attached to the model.
	 * <br>
	 * Returns the modified Expression.
	 */
	public Expression handleMaximalStateFormulas(ModelExplicit<?> model, Expression expr) throws PrismException
	{
		Vector<BitSet> labelBS = new Vector<BitSet>();

		LTLModelChecker ltlMC = new LTLModelChecker(this);
		// check the maximal state subformulas and gather
		// the satisfaction sets in labelBS, with index i
		// in the vector corresponding to label Li in the
		// returned formula
		Expression exprNew = ltlMC.checkMaximalStateFormulas(this, model, expr.deepCopy(), labelBS);

		HashMap<String, String> labelReplacements = new HashMap<String, String>();
		for (int i=0; i < labelBS.size(); i++) {
			String currentLabel = "L"+i;
			// Attach satisfaction set for Li to the model, record necessary
			// label renaming
			String newLabel = model.addUniqueLabel("phi", labelBS.get(i), getDefinedLabelNames(model));
			labelReplacements.put(currentLabel, newLabel);
		}
		// rename the labels
		return (Expression) exprNew.accept(new ReplaceLabels(labelReplacements));
	}

	/**
	 * Extract maximal propositional subformulas of an expression, model check them and
	 * replace them with ExpressionLabel objects (L0, L1, etc.) Expression passed in is modified directly, but the result
	 * is also returned. As an optimisation, model checking that results in true/false for all states is converted to an
	 * actual true/false, and duplicate results are given the same proposition. BitSets giving the states which satisfy each proposition
	 * are put into the list {@code propBSs}, which should be empty when this function is called.
	 * The names of the labels (L0, L1, etc. by default) are put into {@code propNames}, which should also be empty. 
	 */
	public Expression checkMaximalPropositionalFormulas(Model<?> model, Expression expr, List<String> propNames, List<BitSet> propBSs) throws PrismException
	{
		Expression exprNew = (Expression) expr.accept(new CheckMaximalPropositionalFormulas(this, model, propNames, propBSs));
		return exprNew;
	}

	/**
	 * Class to replace maximal propositional subformulas of an expression
	 * with labels corresponding to BitSets for the states that satisfy them.
	 */
	class CheckMaximalPropositionalFormulas extends ASTTraverseModify
	{
		private StateModelChecker mc;
		private Model<?> model;
		private List<String> propNames;
		private List<BitSet> propBSs;

		public CheckMaximalPropositionalFormulas(StateModelChecker mc, Model<?> model, List<String> propNames, List<BitSet> propBSs)
		{
			this.mc = mc;
			this.model = model;
			this.propNames = propNames;
			this.propBSs = propBSs;
		}

		public Object visit(ExpressionITE e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionBinaryOp e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionUnaryOp e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionFunc e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionIdent e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionLiteral e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionConstant e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionFormula e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionVar e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionLabel e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		public Object visit(ExpressionProp e) throws PrismLangException
		{
			// Look up property and recurse
			Property prop = propertiesFile.lookUpPropertyObjectByName(e.getName());
			if (prop != null) {
				return prop.getExpression().accept(this);
			} else {
				throw new PrismLangException("Unknown property reference " + e, e);
			}
		}

		public Object visit(ExpressionFilter e) throws PrismLangException
		{
			return (e.getType() instanceof TypeBool && e.isProposition()) ? replaceWithLabel(e) : super.visit(e);
		}

		/**
		 * Evaluate this expression in all states (i.e. model check it),
		 * store the resulting BitSet in the list {@code propBSs},
		 * and return an ExpressionLabel with name Li to replace it
		 * (where i denotes the 0-indexed index into the list propBSs).
		 */
		private Object replaceWithLabel(Expression e) throws PrismLangException
		{
			// Model check
			StateValues sv;
			try {
				sv = mc.checkExpression(model, e, null);
			} catch (PrismException ex) {
				throw new PrismLangException(ex.getMessage());
			}
			BitSet bs = sv.getBitSet();
			// Detect special cases (true, false) for optimisation
			if (bs.isEmpty()) {
				return Expression.False();
			}
			if (bs.cardinality() == model.getNumStates()) {
				return Expression.True();
			}
			// See if we already have an identical result
			// (in which case, reuse it)
			int i = propBSs.indexOf(bs);
			if (i != -1) {
				sv.clear();
				return new ExpressionLabel("L" + i);
			}
			// Otherwise, add result to list, return new label
			String newLabelName = "L" + propBSs.size();
			propNames.add(newLabelName);
			propBSs.add(bs);
			return new ExpressionLabel(newLabelName);
		}
	}

	/**
	 * Get the {@link VarList} object for the provided model,
	 * containing info about variables. If one is attached to
	 * the model, this takes priority. If not, get one from
	 * an attached {@link ModelInfo}. Failing that, an
	 * exception is thrown.
	 */
	protected <Value> VarList getVarList(Model<Value> model) throws PrismException
	{
		if (model.getVarList() != null) {
			return model.getVarList();
		}
		if (modelInfo != null) {
			return modelInfo.createVarList();
		}
		throw new PrismException("No variable information available for model");
	}

	/**
	 * Get a {@link ModelInfo} object for the provided model,
	 * containing info about model type, variables and labels.
	 * If this is already stored locally in {@link #modelInfo}, use that.
	 * If not construct one from data attached to the model.
	 */
	protected <Value> ModelInfo getModelInfo(Model<Value> model) throws PrismException
	{
		if (modelInfo != null) {
			return modelInfo;
		}
		BasicModelInfo modelInfo = new BasicModelInfo(model.getModelType());
		if (model.getVarList() != null) {
			modelInfo.setVarList(model.getVarList());
		}
		model.getLabels().forEach(label -> modelInfo.getLabelNameList().add(label));
		return modelInfo;
	}

	/**
	 * Get the names of all the labels relevant/available for a model: those from the
	 * stored model info, if present, plus any additional labels attached directly
	 * to the model that are not already included.
	 */
	protected List<String> getAllLabelNames(Model<?> model) throws PrismException
	{
		List<String> labelNames = new ArrayList<>();
		if (modelInfo != null) {
			labelNames.addAll(modelInfo.getLabelNames());
		}
		for (String name : model.getLabels()) {
			if (!labelNames.contains(name)) {
				labelNames.add(name);
			}
		}
		return labelNames;
	}

	/**
	 * Return the set of label names that are defined either for a model
	 * (stored either in the model info or directly attached) or in the
	 * properties file (if attached to the model checker).
	 */
	public Set<String> getDefinedLabelNames(Model<?> model) throws PrismException
	{
		TreeSet<String> definedLabelNames = new TreeSet<>(getAllLabelNames(model));
		LabelList labelList = getLabelList();
		if (labelList != null) {
			definedLabelNames.addAll(labelList.getLabelNames());
		}
		return definedLabelNames;
	}

	/**
	 * Get a {@link RewardGenerator} object for the provided model,
	 * containing info about rewards and access to them.
	 * This potentially combines rewards provided by both the (stored) {@link #rewardGen}
	 * and rewards attached directly to the model. If a reward (specified by name/position)
	 * is available from both sources, the directly attached one is given preference.
	 * The full list of rewards available includes those from {@link #rewardGen},
	 * if present, and then any additional attached ones, if any.
	 */
	@SuppressWarnings("unchecked")
	protected <Value> RewardGenerator<Value> getRewardGenerator(Model<Value> model) throws PrismException
	{
		return new CombinedRewardGenerator<>(model, (RewardGenerator<Value>) rewardGen);
	}

	/**
	 * A {@link RewardGenerator} as required for {@link #getRewardGenerator(Model)}.
	 */
	protected static class CombinedRewardGenerator<Value> implements RewardGenerator<Value>
	{
		private final Model<Value> model;
		private final RewardGenerator<Value> rewardGen;

		public CombinedRewardGenerator(Model<Value> model, RewardGenerator<Value> rewardGen)
		{
			this.model = model;
			this.rewardGen = rewardGen;
		}

		// Methods to implement RewardInfo

		@Override
		public List<String> getRewardStructNames()
		{
			List<String> names = new ArrayList<>();
			if (rewardGen != null) {
				names.addAll(rewardGen.getRewardStructNames());
				for (int i : getExtraModelRewardIndices()) {
					names.add(model.getRewardName(i));
				}
			} else {
				int numRewards = model.getNumRewards();
				for (int i = 0; i < numRewards; i++) {
					names.add(model.getRewardName(i));
				}
			}
			return names;
		}

		@Override
		public boolean rewardStructHasStateRewards(int r)
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				return attached.hasStateRewards();
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.rewardStructHasStateRewards(r);
			}
			return true;
		}

		@Override
		public boolean rewardStructHasTransitionRewards(int r)
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				return attached.hasTransitionRewards();
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.rewardStructHasTransitionRewards(r);
			}
			return true;
		}

		@Override
		public boolean rewardStructHasTransitionSuccRewards(int r)
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				return attached.hasTransitionSuccRewards();
			}
			return rewardGen != null && r < rewardGen.getNumRewardStructs() && rewardGen.rewardStructHasTransitionSuccRewards(r);
		}

		// Methods to implement RewardGenerator

		@Override
		public Evaluator<Value> getRewardEvaluator()
		{
			return rewardGen != null ? rewardGen.getRewardEvaluator() : model.getEvaluator();
		}

		@Override
		public boolean isRewardLookupSupported(RewardLookup lookup)
		{
			int numRewards = getNumRewardStructs();
			for (int r = 0; r < numRewards; r++) {
				if (isRewardLookupSupported(r, lookup)) {
					return true;
				}
			}
			return false;
		}

		@Override
		public boolean isRewardLookupSupported(int r, RewardLookup lookup)
		{
			if (getModelAttachedRewards(r) != null) {
				switch (lookup) {
				case BY_REWARD_OBJECT:
				case BY_STATE_INDEX:
					return true;
				case BY_STATE:
					return model.getStatesList() != null;
				default:
					return false;
				}
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.isRewardLookupSupported(r, lookup);
			}
			return false;
		}

		@Override
		public boolean isTransitionRewardLookupSupported(int r, TransitionRewardLookup lookup)
		{
			if (getModelAttachedRewards(r) != null) {
				return lookup == TransitionRewardLookup.BY_INDEX;
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.isTransitionRewardLookupSupported(r, lookup);
			}
			return false;
		}

		@Override
		public Value getStateReward(int r, State state, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				return getStateReward(r, lookUpStateIndex(state), allowNegative);
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getStateReward(r, state, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getStateReward(int r, int s, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				Value rew = attached.getStateReward(s);
				checkNonNegative(rew, allowNegative, s);
				return rew;
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getStateReward(r, s, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getStateActionReward(int r, State state, Object action, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				throw new PrismNotSupportedException("Transition reward lookup by action not supported");
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getStateActionReward(r, state, action, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getStateActionReward(int r, int s, Object action, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				throw new PrismNotSupportedException("Transition reward lookup by action not supported");
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getStateActionReward(r, s, action, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getTransitionReward(int r, State state, int i, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				return getTransitionReward(r, lookUpStateIndex(state), i, allowNegative);
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getTransitionReward(r, state, i, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getTransitionReward(int r, int s, int i, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				Value rew = attached.getTransitionReward(s, i);
				checkNonNegative(rew, allowNegative, s);
				return rew;
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getTransitionReward(r, s, i, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getStateActionStateReward(int r, State state, Object action, State nextState, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				throw new PrismNotSupportedException("State-action-state reward lookup by action not supported");
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getStateActionStateReward(r, state, action, nextState, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getStateActionStateReward(int r, int s, Object action, int s2, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				throw new PrismNotSupportedException("State-action-state reward lookup by action not supported");
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getStateActionStateReward(r, s, action, s2, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getTransitionSuccReward(int r, State state, int i, int offset, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				return getTransitionSuccReward(r, lookUpStateIndex(state), i, offset, allowNegative);
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getTransitionSuccReward(r, state, i, offset, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Value getTransitionSuccReward(int r, int s, int i, int offset, boolean allowNegative) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				Value rew = attached.getTransitionSuccReward(s, i, offset);
				checkNonNegative(rew, allowNegative, s);
				return rew;
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getTransitionSuccReward(r, s, i, offset, allowNegative);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Rewards<Value> getRewardObject(int r) throws PrismException
		{
			Rewards<Value> attached = getModelAttachedRewards(r);
			if (attached != null) {
				return attached;
			}
			if (rewardGen != null && r < rewardGen.getNumRewardStructs()) {
				return rewardGen.getRewardObject(r);
			}
			throw new PrismException("Invalid reward index " + r);
		}

		@Override
		public Model<Value> getRewardObjectModel()
		{
			return model;
		}

		/**
		 * Look up the (0-based) list indices, within {@link Model#getRewards(int)}, of the
		 * reward structures attached to {@link #model} that are not claimed by (i.e., do not
		 * match the position or name of) any of the underlying {@link #rewardGen}'s own reward
		 * structures. These are appended, in list order, after the underlying generator's own
		 * reward structures, whether they are named or not (an unnamed one contributes "" to
		 * {@link #getRewardStructNames()}, as for any other unnamed reward structure).
		 * Only valid to call if {@link #rewardGen} is not {@code null}.
		 */
		private List<Integer> getExtraModelRewardIndices()
		{
			List<Integer> extra = new ArrayList<>();
			int numRewards = model.getNumRewards();
			for (int i = 0; i < numRewards; i++) {
				Integer position = model.getRewardPosition(i);
				String name = model.getRewardName(i);
				boolean claimedByPosition = position != null && position >= 0 && position < rewardGen.getNumRewardStructs();
				boolean claimedByName = name != null && !name.isEmpty() && rewardGen.getRewardStructIndex(name) != -1;
				if (!claimedByPosition && !claimedByName) {
					extra.add(i);
				}
			}
			return extra;
		}

		/**
		 * Look up the reward structure attached directly to {@link #model} that corresponds
		 * to reward structure index {@code r} of this combined generator, if any (else
		 * {@code null}). If there is an underlying {@link #rewardGen}, and {@code r} refers
		 * to one of its reward structures, the model's attached rewards are checked for a
		 * matching position or name (an error if they refer to different reward structures);
		 * for indices beyond the underlying generator's own, the corresponding extra (see
		 * {@link #getExtraModelRewardIndices()}) model-attached reward structure is used. If
		 * there is no underlying generator, the model's attached rewards are used directly, by
		 * (0-based) list position.
		 */
		private Rewards<Value> getModelAttachedRewards(int r)
		{
			if (rewardGen == null) {
				return r >= 0 && r < model.getNumRewards() ? model.getRewards(r) : null;
			}
			int numFromGen = rewardGen.getNumRewardStructs();
			if (r < numFromGen) {
				Rewards<Value> byPosition = model.getRewardsByPosition(r);
				Rewards<Value> byName = model.getRewardsByName(rewardGen.getRewardStructName(r));
				if (byPosition != null && byName != null && byPosition != byName) {
					throw new IllegalArgumentException("Reward structure at position " + r + " and name \"" + rewardGen.getRewardStructName(r) + "\" refer to different reward structures attached to the model");
				}
				return byPosition != null ? byPosition : byName;
			}
			List<Integer> extra = getExtraModelRewardIndices();
			int j = r - numFromGen;
			return j >= 0 && j < extra.size() ? model.getRewards(extra.get(j)) : null;
		}

		/**
		 * Look up the index of a state by its {@link State} object, for use by the
		 * {@code State}-based reward lookup methods. Throws a {@link PrismException} if
		 * the model has no states list, or the state is not found in it.
		 */
		private int lookUpStateIndex(State state) throws PrismException
		{
			List<State> statesList = model.getStatesList();
			if (statesList == null) {
				throw new PrismException("Reward lookup by State not possible since state list is missing");
			}
			int s = statesList.indexOf(state);
			if (s == -1) {
				throw new PrismException("Unknown state " + state);
			}
			return s;
		}

		/**
		 * Check that a reward value looked up from a model-attached {@link Rewards} object is
		 * non-negative, unless {@code allowNegative} is true. Throws a {@link PrismException} if not.
		 */
		private void checkNonNegative(Value rew, boolean allowNegative, int s) throws PrismException
		{
			if (!allowNegative && !getRewardEvaluator().geq(rew, getRewardEvaluator().zero())) {
				throw new PrismException("Reward is negative (" + rew + ") at state " + s);
			}
		}
	}

	/**
	 * Construct rewards for the reward structure with index {@code r}.
	 * This is the (0-indexed) index within the list of available rewards for the model
	 * which may include a combination of those that can be obtained/constructed from the
	 * reward generator or are already attached to the model (see {@link #getRewardGenerator(Model)}).
	 * <br>
	 * Ensures non-negative rewards.
	 */
	protected <Value> Rewards<Value> constructRewards(Model<Value> model, int r) throws PrismException
	{
		return constructRewards(model, r, false, false);
	}

	/**
	 * Construct rewards for the reward structure with index {@code r}.
	 * This is the (0-indexed) index within the list of available rewards for the model
	 * which may include a combination of those that can be obtained/constructed from the
	 * reward generator or are already attached to the model (see {@link #getRewardGenerator(Model)}).
	 * <br>
	 * If {@code allowNegativeRewards} is true, the rewards may be positive and negative;
	 * otherwise, rewards are checked to ensure that they are non-negative, whether
	 * freshly constructed or attached directly to the model.
	 */
	protected <Value> Rewards<Value> constructRewards(Model<Value> model, int r, boolean allowNegativeRewards) throws PrismException
	{
		return constructRewards(model, r, allowNegativeRewards, false);
	}

	/**
	 * Construct rewards for the reward structure with index {@code r}.
	 * This is the (0-indexed) index within the list of available rewards for the model
	 * which may include a combination of those that can be obtained/constructed from the
	 * reward generator or are already attached to the model (see {@link #getRewardGenerator(Model)}).
	 * <br>
	 * Ensures non-negative rewards.
	 */
	protected <Value> Rewards<Value> constructExpectedRewards(Model<Value> model, int r) throws PrismException
	{
		return constructRewards(model, r, false, true);
	}

	/**
	 * Construct rewards for the reward structure with index {@code r}.
	 * This is the (0-indexed) index within the list of available rewards for the model
	 * which may include a combination of those that can be obtained/constructed from the
	 * reward generator or are already attached to the model (see {@link #getRewardGenerator(Model)}).
	 * <br>
	 * If {@code allowNegativeRewards} is true, the rewards may be positive and negative;
	 * otherwise, rewards are checked to ensure that they are non-negative, whether
	 * freshly constructed or attached directly to the model.
	 * <br>
	 * If {@code expected} is true, expected rewards are constructed, i.e., using
	 * probability-weighted sums for any rewards attached to transitions.
	 */
	protected <Value> Rewards<Value> constructRewards(Model<Value> model, int r, boolean allowNegativeRewards, boolean expected) throws PrismException
	{
		RewardGenerator<Value> combinedRewardGen = getRewardGenerator(model);
		if (expected && model.getModelType() == ModelType.IDTMC && (combinedRewardGen.rewardStructHasTransitionRewards(r) || combinedRewardGen.rewardStructHasTransitionSuccRewards(r))) {
			throw new PrismNotSupportedException("Transition rewards not supported for " + model.getModelType() + "s");
		}
		ConstructRewards constructRewards = new ConstructRewards(this).setAllowNegativeRewards(allowNegativeRewards).setExpectedRewards(expected);
		return constructRewards.buildRewardStructure(model, combinedRewardGen, r);
	}

	/**
	 * Get values and names for all the reward structures relevant/available for a model,
	 * which may include a combination of those that can be obtained/constructed from the
	 * reward generator or are already attached to the model (see {@link #getRewardGenerator(Model)}).
	 */
	public <Value> Pair<List<Rewards<Value>>, List<String>> getAllRewards(Model<Value> model) throws PrismException
	{
		RewardGenerator<Value> combinedRewardGen = getRewardGenerator(model);
		List<String> rewardNames = new ArrayList<>(combinedRewardGen.getRewardStructNames());
		List<Rewards<Value>> rewards = new ArrayList<>(rewardNames.size());
		ConstructRewards constructRewards = new ConstructRewards(this).allowNegativeRewards();
		for (int r = 0; r < rewardNames.size(); r++) {
			rewards.add(constructRewards.buildRewardStructure(model, combinedRewardGen, r));
		}
		return new Pair<>(rewards, rewardNames);
	}

	/**
	 * Attach reward structures (from the currently stored reward generator, if any; see
	 * {@link #setModelCheckingInfo}) directly to a model, if not already present, e.g. so
	 * that they are available when constructing/exporting a model induced by a strategy
	 * (see {@link ConstructInducedModel}) or lifted onto a product model built during model
	 * checking (e.g. an LTL automaton product; see {@link LTLModelChecker}).
	 * Does nothing if the model is not mutable ({@link ModelExplicit}), if rewards are
	 * already attached, or if no reward generator is available.
	 * @param model The model
	 */
	public <Value> void attachRewards(Model<Value> model) throws PrismException
	{
		if (!(model instanceof ModelExplicit) || model.getNumRewards() > 0 || rewardGen == null) {
			return;
		}
		Pair<List<Rewards<Value>>, List<String>> allRewards = getAllRewards(model);
		ModelExplicit<Value> modelExplicit = (ModelExplicit<Value>) model;
		List<Rewards<Value>> rewardsList = allRewards.first;
		List<String> rewardNames = allRewards.second;
		// Store positions too (no rewards were attached, so these are all from rewardGen),
		// so that unnamed reward structures can be matched up with rewardGen's later
		for (int r = 0; r < rewardsList.size(); r++) {
			modelExplicit.addRewards(rewardNames.get(r), r, rewardsList.get(r));
		}
	}

	/**
	 * Attach the labels defined by the model (from the currently stored model info, if any;
	 * see {@link #setModelCheckingInfo}) directly to a model, for any that are not already present,
	 * e.g. so that they are computed at model construction time, rather than on demand later.
	 * Labels are computed by checking the corresponding {@link ExpressionLabel}, so must be
	 * resolvable via the model checker's label list (see {@link #getLabelList()}).
	 * Does nothing if the model is not mutable ({@link ModelExplicit}) or if no model info is available.
	 * @param model The model
	 */
	public <Value> void attachLabels(Model<Value> model) throws PrismException
	{
		if (!(model instanceof ModelExplicit) || modelInfo == null) {
			return;
		}
		ModelExplicit<Value> modelExplicit = (ModelExplicit<Value>) model;
		for (String label : modelInfo.getLabelNames()) {
			if (model.getLabelStates(label) == null) {
				modelExplicit.addLabel(label, checkExpression(model, new ExpressionLabel(label), null).getBitSet());
			}
		}
	}

	/**
	 * Load all labels from a PRISM labels (.lab) file and store them in BitSet objects.
	 * Return a map from label name Strings to BitSets.
	 * This is for all labels in the file, including "init", "deadlock".
	 * Note: the size of the BitSet may be smaller than the number of states.
	 */
	public static Map<String, BitSet> loadLabelsFile(String filename) throws PrismException
	{
		PrismExplicitImporter modelImporter = new PrismExplicitImporter(null, null, new File(filename), null, null, null);
		return modelImporter.extractAllLabels();
	}

	/**
	 * Export a model.
	 * @param model The model
	 * @param exportTask Export task (destination, which parts of the model to export, options)
	 */
	public <Value> void exportModel(Model<Value> model, ModelExportTask exportTask) throws PrismException
	{
		ModelExportOptions exportOptions = exportTask.getExportOptions();
		// Build an exporter of the required type
		ModelExporter<Value> exporter;
		switch (exportOptions.getFormat()) {
			case EXPLICIT:
				if (exportOptions.getExplicitRows()) {
					throw new PrismNotSupportedException("Export in rows format not yet supported by explicit engine");
				}
				exporter = new PrismExplicitExporter<>(exportOptions);
				break;
			case DOT:
				exporter = new DotExporter<>(exportOptions);
				break;
			case DRN:
				exporter = new DRNExporter<>(exportOptions);
				break;
			case UMB:
				exporter = new UMBExporter<>(exportOptions);
				break;
			default:
				throw new PrismNotSupportedException("Export " + exportOptions.getFormat().description() + " not supported by explicit engine");
		}
		exporter.setModelInfo(getModelInfo(model));
		File file = exportTask.getFile();
		// Disallow stdout export for binary formats
		if (exportOptions.getFormat().isBinary() && !exportOptions.getBinaryAsText() && file == null) {
			throw new PrismNotSupportedException("Export " + exportOptions.getFormat().description() + " must be to a file");
		}
		// Disallow zipped export to stdout (other than for UMB, which is zipped separately)
		if (exportOptions.getZipped() && exportOptions.getFormat() != ModelExportFormat.UMB && file == null) {
			throw new PrismNotSupportedException("Cannot zip export to standard output");
		}
		// Add rewards to exporter if requested
		if (exportOptions.getShowRewards()) {
			Pair<List<Rewards<Value>>, List<String>> allRewards = getAllRewards(model);
			exporter.setRewardEvaluator(getRewardGenerator(model).getRewardEvaluator());
			exporter.addRewards(allRewards.first, allRewards.second);
		}
		// Add labels to exporter if requested
		if (exportOptions.getShowLabels()) {
			List<String> labelNames = new ArrayList<>();
			if (exportTask.initLabelIncluded()) {
				labelNames.add("init");
			}
			if (exportTask.deadlockLabelIncluded()) {
				labelNames.add("deadlock");
			}
			labelNames.addAll(getAllLabelNames(model));
			// If labels from a properties file were requested (and one is attached), add those too
			if (exportTask.extraLabelsUsed() && propertiesFile != null) {
				for (String name : propertiesFile.getCombinedLabelList().getLabelNames()) {
					if (!labelNames.contains(name)) {
						labelNames.add(name);
					}
				}
			}
			List<BitSet> labelStates = checkLabels(model, labelNames);
			exporter.addLabels(labelStates, labelNames);
		}
		// Export to file/log
		if (exportOptions.getFormat().isBinary() && !exportOptions.getBinaryAsText()) {
			exporter.exportModel(model, file);
		} else {
			try (PrismLog out = getPrismLogForFile(file)) {
				exporter.exportModel(model, out);
			}
		}
		// Zip the exported file, if requested
		ModelExportZipper.zipIfRequested(exportTask);
	}

	/**
	 * Export the transition function/matrix of a model.
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public <Value> void exportTransitions(Model<Value> model, File file, ModelExportOptions exportOptions) throws PrismException
	{
		exportModel(model, ModelExportTask.fromOptions(file, exportOptions));
	}

	/**
	 * Export the state rewards for one reward structure of a model.
	 * @param model The model
	 * @param r Index of reward structure to export (0-indexed)
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public <Value> void exportStateRewards(Model<Value> model, int r, File file, ModelExportOptions exportOptions) throws PrismException
	{
		if (exportOptions.getFormat() != ModelExportFormat.EXPLICIT) {
			throw new PrismNotSupportedException("Exporting state rewards in the requested format is currently not supported by the explicit engine");
		}

		// Construct rewards before opening the output file:
		// the rewards may be read lazily from an import file which could be the same as the export target.
		String rewardStructName = getRewardGenerator(model).getRewardStructName(r);
		Rewards<Value> modelRewards = constructRewards(model, r, true);
		try (PrismLog out = getPrismLogForFile(file)) {
			PrismExplicitExporter<Value> exporter = new PrismExplicitExporter<>(exportOptions);
			exporter.exportStateRewards(model, modelRewards, rewardStructName, out);
		}
		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Export the transition rewards for one reward structure of a model.
	 * @param model The model
	 * @param r Index of reward structure to export (0-indexed)
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public <Value> void exportTransRewards(Model<Value> model, int r, File file, ModelExportOptions exportOptions) throws PrismException
	{
		if (exportOptions.getFormat() != ModelExportFormat.EXPLICIT) {
			throw new PrismNotSupportedException("Exporting transition rewards in the requested format is currently not supported by the explicit engine");
		}

		// Construct rewards before opening the output file:
		// the rewards may be read lazily from an import file which could be the same as the export target.
		String rewardStructName = getRewardGenerator(model).getRewardStructName(r);
		Rewards<Value> modelRewards = constructRewards(model, r, true);
		try (PrismLog out = getPrismLogForFile(file)) {
			PrismExplicitExporter<Value> exporter = new PrismExplicitExporter<>(exportOptions);
			exporter.exportTransRewards(model, modelRewards, rewardStructName, out);
		}
		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Export the set of states for a model.
	 * @param model The model
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public <Value> void exportStates(Model<Value> model, File file, ModelExportOptions exportOptions) throws PrismException
	{
		VarList varList = getVarList(model);
		try (PrismLog out = getPrismLogForFile(file)) {
			switch (exportOptions.getFormat()) {
				case EXPLICIT:
					new PrismExplicitExporter<Value>(exportOptions).exportStates(model, varList, out);
					break;
				case MATLAB:
					new MatlabExporter<Value>(exportOptions).exportStates(model, varList, out);
					break;
			}
		}
		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Export the observations for a (partially observable) model.
	 * @param model The model
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public <Value> void exportObservations(Model<Value> model, File file, ModelExportOptions exportOptions) throws PrismException
	{
		if (modelInfo == null) {
			throw new PrismException("No information about observable names is available");
		}
		try (PrismLog out = getPrismLogForFile(file)) {
			switch (exportOptions.getFormat()) {
				case EXPLICIT:
					new PrismExplicitExporter<Value>(exportOptions).exportObservations((PartiallyObservableModel<Value>) model, modelInfo, out);
					break;
				case MATLAB:
					new MatlabExporter<Value>(exportOptions).exportObservations((PartiallyObservableModel<Value>) model, modelInfo, out);
					break;
			}
		}
		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Export a set of labels and the states that satisfy them.
	 * @param model The model
	 * @param labelNames The names of the labels to export
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public <Value> void exportLabels(Model<Value> model, List<String> labelNames, File file, ModelExportOptions exportOptions) throws PrismException
	{
		List<BitSet> labelStates = checkLabels(model, labelNames);
		exportLabels(model, labelNames, labelStates, file, exportOptions);
	}

	/**
	 * Determine the set of states that satisfy a specified list of labels,
	 * and return the states sets as a corresponding list of BitSets.
	 * @param model The model
	 * @param labelNames The names of the labels to export
	 */
	private List<BitSet> checkLabels(Model<?> model, List<String> labelNames) throws PrismException
	{
		List<BitSet> labelStates = new ArrayList<BitSet>();
		for (String labelName : labelNames) {
			StateValues sv = checkExpression(model, new ExpressionLabel(labelName), null);
			labelStates.add(sv.getBitSet());
		}
		return labelStates;
	}

	/**
	 * Export a set of labels and the states that satisfy them.
	 * @param model The model
	 * @param labelNames The names of the labels to export
	 * @param labelStates The states that satisfy each label, specified as a BitSet
	 * @param file File to export to (if null, print to the log instead)
	 * @param format The format in which to export
	 */
	public <Value> void exportLabels(Model<Value> model, List<String> labelNames, List<BitSet> labelStates, File file, ModelExportFormat format) throws PrismException
	{
		exportLabels(model, labelNames, labelStates, file, new ModelExportOptions(format));
	}

	/**
	 * Export a set of labels and the states that satisfy them.
	 * @param model The model
	 * @param labelNames The names of the labels to export
	 * @param labelStates The states that satisfy each label, specified as a BitSet
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public <Value> void exportLabels(Model<Value> model, List<String> labelNames, List<BitSet> labelStates, File file, ModelExportOptions exportOptions) throws PrismException
	{
		try (PrismLog out = getPrismLogForFile(file)) {
			switch (exportOptions.getFormat()) {
				case EXPLICIT:
					new PrismExplicitExporter<Value>(exportOptions).exportLabels(model, labelNames, labelStates, out);
					break;
				case MATLAB:
					new MatlabExporter<Value>(exportOptions).exportLabels(model, labelNames, labelStates, out);
					break;
			}
		}
		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Do any exports after a model-automaton product construction, if requested
	 */
	public void doProductExports(Product<?> product) throws PrismException
	{
		doProductExports(product.getProductModel(), product.getOriginalModel(), Collections.singletonList("_da"));
	}

	/**
	 * Do any exports after the construction of a product of a model with one or more automata
	 * (e.g., one after another), if requested.
	 * @param productModel The product model
	 * @param originalModel The model (without any automata)
	 * @param daVars Names for the automaton states, in the order they come in product states (before the model's variables)
	 */
	public void doProductExports(Model<?> productModel, Model<?> originalModel, List<String> daVars) throws PrismException
	{
		if (getExportProductTrans()) {
			mainLog.println("\nExporting product transition matrix to file \"" + getExportProductTransFilename() + "\"...");
			int precision = settings.getInteger(PrismSettings.PRISM_EXPORT_MODEL_PRECISION);
			productModel.exportToPrismExplicitTra(getExportProductTransFilename(), precision);
		}
		if (getExportProductStates()) {
			mainLog.println("\nExporting product state space to file \"" + getExportProductStatesFilename() + "\"...");
			PrismFileLog out = new PrismFileLog(getExportProductStatesFilename());
			VarList newVarList = (VarList) getVarList(originalModel).clone();
			for (int i = daVars.size() - 1; i >= 0; i--) {
				String daVar = daVars.get(i);
				while (newVarList.exists(daVar)) {
					daVar = "_" + daVar;
				}
				newVarList.addVarAtStart(new Declaration(daVar, new DeclarationIntUnbounded()), 1);
			}
			productModel.exportStates(newVarList, out, new ModelExportOptions());
			out.close();
		}
	}

	/**
	 * Compute the (bottom) strongly connected components or maximal end components of a model.
	 * @param model The model (which should be nondeterministic for the latter)
	 * @param type Which type of component
	 */
	public List<prism.StateSet> computeComponents(Model<?> model, ModelExportTask.ModelExportEntity type) throws PrismException
	{
		switch (type) {
			case SCCS:
			case BSCCS:
				SCCConsumerStore sccStore = new SCCConsumerStore();
				SCCComputer.createSCCComputer(this, model, sccStore).computeSCCs();
				return StateSet.createList(type == ModelExportTask.ModelExportEntity.SCCS ? sccStore.getSCCs() : sccStore.getBSCCs(), model);
			case MECS:
				ECComputer ecComputer = ECComputer.createECComputer(this, (NondetModel<?>) model);
				ecComputer.computeMECStates();
				return StateSet.createList(ecComputer.getMECStates(), model);
			default:
				throw new PrismException("Cannot compute components of type " + type);
		}
	}

	/**
	 * Compute steady-state probabilities (forwards) for a model.
	 * Only available for DTMCs and CTMCs.
	 * Optionally (if non-null), read in the initial probability distribution from a file.
	 * If null, start from initial state (or uniform distribution over multiple initial states).
	 * @param model The model
	 * @param initDistFile Initial distribution (ignored if null)
	 */
	public StateVector computeSteadyStateProbabilities(Model<?> model, File initDistFile) throws PrismException
	{
		throw new PrismNotSupportedException("Steady-state probabilities only computed for DTMCs/CTMCs");
	}

	/**
	 * Compute transient probabilities (forwards) for a model.
	 * Only available for DTMCs and CTMCs. For a DTMC, {@code time} is cast to an integer.
	 * Optionally (if non-null), read in the initial probability distribution from a file.
	 * If null, start from initial state (or uniform distribution over multiple initial states).
	 * @param model The model
	 * @param time Time instant
	 * @param initDistFile Initial distribution (ignored if null)
	 */
	public StateVector computeTransientProbabilities(Model<?> model, double time, File initDistFile) throws PrismException
	{
		throw new PrismNotSupportedException("Transient probabilities only computed for DTMCs/CTMCs");
	}

	/**
	 * Compute transient probabilities (forwards) for a model, from a given distribution,
	 * which should be one that was computed by the same engine for the same model.
	 * Only available for DTMCs and CTMCs. For a DTMC, {@code time} is cast to an integer.
	 * @param model The model
	 * @param time Time instant (relative to the one of the initial distribution)
	 * @param initDist Initial distribution (this is used up, i.e., should not be used, or cleared, afterwards)
	 */
	public StateVector computeTransientProbabilities(Model<?> model, double time, StateVector initDist) throws PrismException
	{
		throw new PrismNotSupportedException("Transient probabilities only computed for DTMCs/CTMCs");
	}
}

//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <david.parker@comlab.ox.ac.uk> (University of Oxford, formerly University of Birmingham)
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

package symbolic.comp;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.Vector;

import common.Interval;
import explicit.rewards.ConstructRewards;
import io.ModelExportFormat;
import io.ModelExportOptions;
import io.ModelExportTask;
import io.ModelExportZipper;
import io.StateExportOptions;
import mtbdd.PrismMTBDD;
import dv.DoubleVector;
import jdd.*;
import odd.*;
import parser.*;
import parser.ast.*;
import parser.ast.ExpressionFilter.FilterOperator;
import parser.type.*;
import parser.visitor.ReplaceLabels;
import prism.*;
import prism.Filter;
import simulator.ModulesFileModelGenerator;
import symbolic.model.ModelSymbolic;
import symbolic.model.NondetModel;
import symbolic.states.StateListMTBDD;
import symbolic.states.StateValues;
import symbolic.states.StateValuesDV;
import symbolic.states.StateValuesMTBDD;
import symbolic.states.StateValuesVoid;
import symbolic.model.Model;
import symbolic.model.ProbModel;

// Base class for model checkers - does state-based evaluations (no temporal/probabilistic)

public class StateModelChecker extends PrismNativeComponent implements ModelChecker
{
	// Properties file
	protected PropertiesFile propertiesFile;

	// Constant values
	protected Values constantValues;

	// Model info
	protected Model model;
	protected VarList varList;
	protected JDDNode trans;
	protected JDDNode trans01;
	protected JDDNode transActions;
	protected JDDNode start;
	protected JDDNode reach;
	protected ODDNode odd;
	protected JDDVars allDDRowVars;
	protected JDDVars allDDColVars;
	protected JDDVars[] varDDRowVars;
	// If true (when translating expressions during model construction), an error
	// in an integer-valued operator (e.g. overflow) is not reported, but recorded as NaN,
	// since the states where it occurs may not be reachable; otherwise, it is reported
	protected boolean errorsAsNaN = false;
	// DD vars for the next values of variables (primed variables), if they can be translated
	// (when translating updates during model construction); otherwise null
	protected JDDVars[] varDDColVarsForPrimes = null;

	// The filter to be applied to the current property
	protected prism.Filter currentFilter;

	// The result of model checking will be stored here
	protected Result result;

	// Options:

	// Which engine to use
	protected int engine;
	// Parameter for termination criterion
	protected double termCritParam;
	// Use interval iteration?
	protected boolean doIntervalIteration;
	// Verbose mode?
	protected boolean verbose;
	// Store the final results vector after model checking?
	protected boolean storeVector = false; 
	// Generate/store a strategy during model checking?
	protected boolean genStrat = false;

	// Constructor

	public StateModelChecker(Prism prism, Model m, PropertiesFile pf) throws PrismException
	{
		// Initialise
		super(prism);
		model = m;
		propertiesFile = pf;
		constantValues = new Values();
		constantValues.addValues(model.getConstantValues());
		if (pf != null)
			constantValues.addValues(pf.getConstantValues());
		varList = model.getVarList();
		trans = model.getTrans();
		trans01 = model.getTrans01();
		if (m instanceof NondetModel) {
			transActions = ((NondetModel) model).getTransActions();
		}
		start = model.getStart();
		reach = model.getReach();
		odd = model.getODD();
		allDDRowVars = model.getAllDDRowVars();
		allDDColVars = model.getAllDDColVars();
		varDDRowVars = model.getVarDDRowVars();

		// Inherit some options from parent Prism object
		// Store locally and/or pass onto engines
		engine = prism.getEngine();
		termCritParam = prism.getTermCritParam();
		doIntervalIteration = settings.getBoolean(PrismSettings.PRISM_INTERVAL_ITER);
		verbose = prism.getVerbose();
		storeVector = prism.getStoreVector();
		genStrat = prism.getGenStrat();
	}

	/**
	 * Additional constructor for creating stripped down StateModelChecker for
	 * expression to MTBDD conversions (no colum variables, no transition function, ...).
	 * <br>
	 * The dummy model constructed for these purposes has to be cleared by calling
	 * {@code clearDummyModel()} later.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	public StateModelChecker(Prism prism, VarList varList, JDDVars allDDRowVars, JDDVars[] varDDRowVars, Values constantValues) throws PrismException
	{
		// Initialise
		super(prism);
		this.varList = varList;
		this.allDDRowVars = allDDRowVars;
		this.varDDRowVars = varDDRowVars;
		this.constantValues = constantValues;
		// Create dummy model
		reach = null;
		errorsAsNaN = true;
		ProbModel probModel = new ProbModel(JDD.Constant(0),  // trans
		                      JDD.Constant(0),  // start
		                      allDDRowVars.copy(), // allDDRowVars
		                      new JDDVars(),    // allDDColVars
		                      null,             // ddVarNames
		                      varList,          // varList
		                      JDDVars.copyArray(varDDRowVars), // varDDRowVars
		                      null              // varDDColVars
		                     );
		probModel.setConstantValues(constantValues);
		model = probModel;
	}

	/**
	 * Allow primed variables (next values, x') in expressions, translated using
	 * the given (column) DD variables for each variable (e.g., for updates in model construction).
	 * Pass null to disallow them again.
	 */
	public void setVarDDColVarsForPrimes(JDDVars[] varDDColVars)
	{
		this.varDDColVarsForPrimes = varDDColVars;
	}

	/**
	 * Get the DD variables encoding variable reference {@code var} (with index {@code v}):
	 * the row variables, or the column variables if it is primed.
	 */
	private JDDVars ddVarsFor(ExpressionVar var, int v) throws PrismLangException
	{
		if (var.getPrime()) {
			if (varDDColVarsForPrimes == null) {
				throw new PrismLangException("Primed variables are only allowed in updates", var);
			}
			return varDDColVarsForPrimes[v];
		}
		return varDDRowVars[v];
	}

	/**
	 * Create a model checker (a subclass of this one) for a given model type
	 */
	public static StateModelChecker createModelChecker(ModelType modelType, Prism prism, Model model, PropertiesFile propertiesFile) throws PrismException
	{
		StateModelChecker mc = null;
		switch (modelType) {
		case DTMC:
			mc = new ProbModelChecker(prism, model, propertiesFile);
			break;
		case MDP:
			mc = new NondetModelChecker(prism, model, propertiesFile);
			break;
		case CTMC:
			mc = new StochModelChecker(prism, model, propertiesFile);
			break;
		default:
			throw new PrismException("Cannot create model checker for model type " + modelType);
		}
		return mc;
	}

	/**
	 * Create a model checker (a subclass of this one) for a given model,
	 * deducing the model type and reusing the PropertiesFile and Prism objects
	 * of the current model checker.
	 */
	public ModelChecker createModelChecker(Model newModel) throws PrismException
	{
		return createModelChecker(newModel.getModelType(), prism, newModel, propertiesFile);
	}

	/**
	 * Clean up the dummy model created when using the abbreviated constructor
	 */
	public void clearDummyModel()
	{
		model.clear();
	}

	@Override
	public Result check(Expression expr) throws PrismException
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
		
		// Do model checking and store result vector
		timer = System.currentTimeMillis();
		// check expression, statesOfInterest = all reachable states
		vals = checkExpression(expr, model.getReach().copy());
		timer = System.currentTimeMillis() - timer;
		mainLog.println("\nTime for model checking: " + timer / 1000.0 + " seconds.");

		// Print result to log
		resultString = "Result";
		if (!("Result".equals(expr.getResultName())))
			resultString += " (" + expr.getResultName().toLowerCase() + ")";
		resultString += ": " + result.getResultAndAccuracy();
		mainLog.print("\n" + resultString + "\n");

		// Clean up (unless this vector has been stored in the Result object, e.g. for export)
		if (vals != result.getVector()) {
			vals.clear();
		}

		// Return result
		return result;
	}

	@Override
	public StateValues checkExpression(Expression expr, JDDNode statesOfInterest) throws PrismException
	{
		// For integer-valued operators/functions, check for errors (e.g. overflow) in the states of interest
		if (canGiveIntegerError(expr)) {
			JDDNode soi = statesOfInterest.copy();
			StateValues res;
			try {
				res = checkExpressionNoIntegerCheck(expr, statesOfInterest);
			} catch (PrismException e) {
				JDD.Deref(soi);
				throw e;
			}
			return checkIntegerResult(expr, res, soi);
		}
		return checkExpressionNoIntegerCheck(expr, statesOfInterest);
	}

	/**
	 * Is {@code expr} an integer-valued operator or function whose evaluation can give an error
	 * (overflow, negative exponent, modulo by a non-positive number, rounding a value that is not finite)?
	 */
	private static boolean canGiveIntegerError(Expression expr) throws PrismLangException
	{
		if (!(expr.getType() instanceof TypeInt)) {
			return false;
		}
		if (expr instanceof ExpressionBinaryOp) {
			return true;
		}
		if (expr instanceof ExpressionUnaryOp) {
			return ((ExpressionUnaryOp) expr).getOperator() == ExpressionUnaryOp.MINUS;
		}
		if (expr instanceof ExpressionFunc) {
			int f = ((ExpressionFunc) expr).getNameCode();
			return f != ExpressionFunc.MIN && f != ExpressionFunc.MAX;
		}
		return false;
	}

	/**
	 * Check the result {@code res} of evaluating an integer-valued operator/function {@code expr}:
	 * values outside the range of int (including NaN, used to flag errors such as modulo by 0)
	 * are an error if they occur in a (reachable) state of interest.
	 * Errors are reported, or, if {@link #errorsAsNaN} is true, recorded as NaN in the result.
	 * <br>[ REFS: <i>result</i>, DEREFS: res, statesOfInterest ]
	 */
	private StateValues checkIntegerResult(Expression expr, StateValues res, JDDNode statesOfInterest) throws PrismException
	{
		JDDNode inRange;
		if (res instanceof StateValuesMTBDD) {
			inRange = JDD.Interval(((StateValuesMTBDD) res).getJDDNode().copy(), Integer.MIN_VALUE, Integer.MAX_VALUE);
		} else {
			inRange = res.convertToStateValuesDV().getDoubleVector().getBDDFromInterval(Integer.MIN_VALUE, Integer.MAX_VALUE, allDDRowVars, odd);
		}
		if (errorsAsNaN) {
			JDD.Deref(statesOfInterest);
			if (res instanceof StateValuesMTBDD) {
				JDDNode dd = JDD.ITE(inRange, ((StateValuesMTBDD) res).getJDDNode(), JDD.Constant(Double.NaN));
				return new StateValuesMTBDD(res.getType(), dd, model);
			}
			JDD.Deref(inRange);
			return res;
		}
		JDDNode errors = JDD.And(statesOfInterest, JDD.Not(inRange));
		if (reach != null) {
			errors = JDD.And(errors, reach.copy());
		}
		if (errors.equals(JDD.ZERO)) {
			JDD.Deref(errors);
			return res;
		}
		res.clear();
		// Report the error for one of the states
		JDDNode stateDD = JDD.RestrictToFirst(errors, allDDRowVars);
		State state = Model.convertBddToState(stateDD, allDDRowVars, varList);
		JDD.Deref(stateDD);
		List<String> varNames = new ArrayList<>();
		for (int i = 0; i < varList.getNumVars(); i++) {
			varNames.add(varList.getName(i));
		}
		String stateString = state.toString(varNames);
		// Evaluate the expression in that state explicitly, to get the same error as the explicit engine
		// (if it can be evaluated on a state, i.e., contains no labels, P operators, etc.)
		if (expr.isProposition() && expr.getAllLabels().isEmpty()) {
			try {
				expr.evaluate(new EvaluateContextState(constantValues, state));
			} catch (PrismLangException e) {
				ASTElement where = e.getASTElement();
				e.setASTElement(null);
				throw new PrismLangException(e.getMessage() + " in state " + stateString, where == null ? expr : where);
			}
		}
		throw new PrismLangException("Integer overflow or invalid argument in state " + stateString, expr);
	}

	/**
	 * Model check an expression and return a vector result values over all states,
	 * without checking for errors in integer-valued operators.
	 * See {@link #checkExpression(Expression, JDDNode)}.
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	private StateValues checkExpressionNoIntegerCheck(Expression expr, JDDNode statesOfInterest) throws PrismException
	{
		StateValues res;

		// If-then-else
		if (expr instanceof ExpressionITE) {
			res = checkExpressionITE((ExpressionITE) expr, statesOfInterest);
		}
		// Binary ops
		else if (expr instanceof ExpressionBinaryOp) {
			res = checkExpressionBinaryOp((ExpressionBinaryOp) expr, statesOfInterest);
		}
		// Unary ops
		else if (expr instanceof ExpressionUnaryOp) {
			res = checkExpressionUnaryOp((ExpressionUnaryOp) expr, statesOfInterest);
		}
		// Functions
		else if (expr instanceof ExpressionFunc) {
			res = checkExpressionFunc((ExpressionFunc) expr, statesOfInterest);
		}
		// Identifiers
		else if (expr instanceof ExpressionIdent) {
			// Should never happen
			throw new PrismException("Unknown identifier \"" + ((ExpressionIdent) expr).getName() + "\"");
		}
		// Literals
		else if (expr instanceof ExpressionLiteral) {
			res = checkExpressionLiteral((ExpressionLiteral) expr, statesOfInterest);
		}
		// Constants
		else if (expr instanceof ExpressionConstant) {
			res = checkExpressionConstant((ExpressionConstant) expr, statesOfInterest);
		}
		// Formulas
		else if (expr instanceof ExpressionFormula) {
			// This should have been defined or expanded by now.
			if (((ExpressionFormula) expr).getDefinition() != null)
				return checkExpression(((ExpressionFormula) expr).getDefinition(), statesOfInterest);
			else
				throw new PrismException("Unexpanded formula \"" + ((ExpressionFormula) expr).getName() + "\"");
		}
		// Variables
		else if (expr instanceof ExpressionVar) {
			res = checkExpressionVar((ExpressionVar) expr, statesOfInterest);
		}
		// Labels
		else if (expr instanceof ExpressionLabel) {
			res = checkExpressionLabel((ExpressionLabel) expr, statesOfInterest);
		}
		// Property refs
		else if (expr instanceof ExpressionProp) {
			res = checkExpressionProp((ExpressionProp) expr, statesOfInterest);
		}
		// Filter
		else if (expr instanceof ExpressionFilter) {
			res = checkExpressionFilter((ExpressionFilter) expr, statesOfInterest);
		}
		// Anything else - error
		else {
			JDD.Deref(statesOfInterest);
			throw new PrismException("Couldn't check " + expr.getClass());
		}

		// Filter out non-reachable states from solution
		// (only necessary for symbolically stored vectors)
		// (skip if reach is null, e.g. if just being used to convert arbitrary expressions)
		if (res instanceof StateValuesMTBDD && reach != null)
			res.filter(reach);

		return res;
	}

	@Override
	public JDDNode checkExpressionDD(Expression expr, JDDNode statesOfInterest) throws PrismException
	{
		StateValuesMTBDD sv = checkExpression(expr, statesOfInterest).convertToStateValuesMTBDD();
		JDDNode result = sv.getJDDNode().copy();
		sv.clear();
		return result;
	}

	// -----------------------------------------------------------------------------------
	// Check method for each operator
	// -----------------------------------------------------------------------------------

	/*
	 * These check methods (and similar ones in subclasses of this class) return
	 * a StateValues object which is a vector, over all states, of values. This can
	 * be represented either symbolically (as an (MT)BDD, encapsulated in a StateValuesMTBDD
	 * object) or explicitly (as an array of doubles, encapsulated in a StateValuesDV
	 * object, containing a DoubleVector object).
	 * 
	 * It is always possible to convert between these two forms but this will not always be
	 * efficient. In particular, we want to avoid creating: (a) explicit vectors for very large
	 * models where the vector can only be feasibly stored as an MTBDD; (b) and symbolic
	 * vectors for irregular vectors which are small enough to be stored explicitly but would
	 * blow up as an MTBDD.
	 * 
	 * Various schemes (and user preferences/configurations) are possible. Currently:
	 * 
	 * - simple, atomic expressions (constants, variable references, etc.) are
	 *   created symbolically (since this is easy and usually efficient)
	 * - for arithmetic operations, the result is stored explicitly if one or
	 *   more of its operands is explicit and symbolic otherwise
	 * - operators with Boolean results are always stored symbolically
	 * 
	 * So, currently the only time that explicit vectors are created anew is (in subclasses
	 * of this model checker) for e.g. the result of P=?, R=?, S=?, etc. operators. And for
	 * these operators, the result will be symbolic if the MTBDD engine is being used (or
	 * in some cases where the answer is trivial, e.g. 1 for all states). For P>p etc.
	 * properties, the vector will be stored symbolically since values are Booleans. 
	 */

	/**
	 * Check an 'if-then-else' expression.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionITE(ExpressionITE expr, JDDNode statesOfInterest) throws PrismException
	{
		StateValues res1 = null, res2 = null, res3 = null;
		JDDNode dd, dd1, dd2, dd3;
		DoubleVector dv2, dv3;

		// Check operands recursively
		// (each branch is only evaluated in the states where it is chosen,
		// which matters for errors, e.g. in x>0 ? mod(y,x) : 0)
		try {
			res1 = checkExpression(expr.getOperand1(), statesOfInterest.copy());
			res2 = checkExpression(expr.getOperand2(), restrictStatesOfInterest(statesOfInterest, res1, true));
			res3 = checkExpression(expr.getOperand3(), restrictStatesOfInterest(statesOfInterest, res1, false));
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			if (res2 != null)
				res2.clear();
			throw e;
		} finally {
			JDD.Deref(statesOfInterest);
		}

		// Operand 1 is boolean so should be symbolic
		dd1 = res1.convertToStateValuesMTBDD().getJDDNode();

		// If both operands 2/3 are symbolic, result will be symbolic
		if (res2 instanceof StateValuesMTBDD && res3 instanceof StateValuesMTBDD) {
			dd2 = ((StateValuesMTBDD) res2).getJDDNode();
			dd3 = ((StateValuesMTBDD) res3).getJDDNode();
			dd = JDD.ITE(dd1, dd2, dd3);
			return new StateValuesMTBDD(expr.getType(), dd, model);
		}
		// Otherwise result will be explicit
		else {
			dv2 = res2.convertToStateValuesDV().getDoubleVector();
			dv2.filter(dd1, allDDRowVars, odd);
			dv3 = res3.convertToStateValuesDV().getDoubleVector();
			dd1 = JDD.Not(dd1);
			dv3.filter(dd1, allDDRowVars, odd);
			dv2.add(dv3);
			dv3.clear();
			JDD.Deref(dd1);
			return new StateValuesDV(expr.getType(), dv2, model);
		}
	}

	/**
	 * Get the states of interest in which a Boolean expression, already evaluated to {@code cond},
	 * has value {@code value} (or all states of interest, if {@code cond} is not stored symbolically).
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	private JDDNode restrictStatesOfInterest(JDDNode statesOfInterest, StateValues cond, boolean value)
	{
		if (!(cond instanceof StateValuesMTBDD)) {
			return statesOfInterest.copy();
		}
		JDDNode condDD = ((StateValuesMTBDD) cond).getJDDNode().copy();
		return JDD.And(statesOfInterest.copy(), value ? condDD : JDD.Not(condDD));
	}

	/**
	 * Check a binary operator.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionBinaryOp(ExpressionBinaryOp expr, JDDNode statesOfInterest) throws PrismException
	{
		StateValues res1 = null, res2 = null;
		JDDNode dd, dd1, dd2;
		DoubleVector dv1, dv2;
		int i, n, op = expr.getOperator();

		// Optimisations are possible for relational operators
		// (note dubious use of knowledge that op IDs are consecutive)
		if (op >= ExpressionBinaryOp.EQ && op <= ExpressionBinaryOp.LE) {
			return checkExpressionRelOp(op, expr.getOperand1(), expr.getOperand2(), statesOfInterest);
		}

		// Check operands recursively
		// (for =>, | and &, operand 2 is only evaluated in the states where
		// operand 1 does not decide the result, which matters for errors, e.g. in x>0 & mod(y,x)=0)
		try {
			res1 = checkExpression(expr.getOperand1(), statesOfInterest.copy());
			JDDNode statesOfInterest2;
			switch (op) {
			case ExpressionBinaryOp.IMPLIES:
			case ExpressionBinaryOp.AND:
				statesOfInterest2 = restrictStatesOfInterest(statesOfInterest, res1, true);
				break;
			case ExpressionBinaryOp.OR:
				statesOfInterest2 = restrictStatesOfInterest(statesOfInterest, res1, false);
				break;
			default:
				statesOfInterest2 = statesOfInterest.copy();
			}
			res2 = checkExpression(expr.getOperand2(), statesOfInterest2);
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			throw e;
		} finally {
			JDD.Deref(statesOfInterest);
		}

		// If both operands are symbolic, result will be symbolic
		if (res1 instanceof StateValuesMTBDD && res2 instanceof StateValuesMTBDD) {
			dd1 = ((StateValuesMTBDD) res1).getJDDNode();
			dd2 = ((StateValuesMTBDD) res2).getJDDNode();
			// Apply operation
			switch (op) {
			case ExpressionBinaryOp.IMPLIES:
				dd = JDD.Or(JDD.Not(dd1), dd2);
				break;
			case ExpressionBinaryOp.IFF:
				dd = JDD.Not(JDD.Xor(dd1, dd2));
				break;
			case ExpressionBinaryOp.OR:
				dd = JDD.Or(dd1, dd2);
				break;
			case ExpressionBinaryOp.AND:
				dd = JDD.And(dd1, dd2);
				break;
			case ExpressionBinaryOp.PLUS:
				dd = JDD.Apply(JDD.PLUS, dd1, dd2);
				break;
			case ExpressionBinaryOp.MINUS:
				dd = JDD.Apply(JDD.MINUS_IEEE, dd1, dd2);
				break;
			case ExpressionBinaryOp.TIMES:
				dd = JDD.Apply(JDD.TIMES_IEEE, dd1, dd2);
				break;
			case ExpressionBinaryOp.DIVIDE:
				dd = JDD.Apply(JDD.DIVIDE_IEEE, dd1, dd2);
				break;
			case ExpressionBinaryOp.POW:
				// Deref dd1/dd2 because may still need below
				JDD.Ref(dd1);
				JDD.Ref(dd2);
				dd = JDD.Apply(JDD.POW, dd1, dd2);
				// Check for some possible problems in case of integer power
				// (denote error with NaN for states with problems)
				if (expr.getType() instanceof TypeInt) {
					// Negative exponent not allowed for integer power
					JDD.Ref(dd2);
					dd = JDD.ITE(JDD.LessThan(dd2, 0), JDD.Constant(0.0 / 0.0), dd);
					// Check for integer overflow
					JDD.Ref(dd);
					dd = JDD.ITE(JDD.GreaterThan(dd, Integer.MAX_VALUE), JDD.Constant(0.0 / 0.0), dd);
				}
				// Late deref of dd1/dd2 because needed above
				JDD.Deref(dd1);
				JDD.Deref(dd2);
				break;
			default:
				throw new PrismException("Unknown binary operator");
			}
			// (for Boolean operators, don't rely on expr.getType():
			// it is null for expressions created during model checking, and not type checked)
			boolean isBool = op == ExpressionBinaryOp.IMPLIES || op == ExpressionBinaryOp.IFF || op == ExpressionBinaryOp.OR || op == ExpressionBinaryOp.AND;
			return new StateValuesMTBDD(isBool ? TypeBool.getInstance() : expr.getType(), dd, model);
		}
		// Otherwise result will be explicit
		else {
			dv1 = res1.convertToStateValuesDV().getDoubleVector();
			dv2 = res2.convertToStateValuesDV().getDoubleVector();
			n = dv1.getSize();
			// Apply operation
			switch (op) {
			case ExpressionBinaryOp.IMPLIES:
			case ExpressionBinaryOp.OR:
			case ExpressionBinaryOp.AND:
				throw new PrismException("Internal error: Explicit evaluation of Boolean");
				//for (i = 0; i < n; i++) dv1.setElement(i, (!(dv1.getElement(i)>0) || (dv2.getElement(i)>0)) ? 1.0 : 0.0);
				//for (i = 0; i < n; i++) dv1.setElement(i, ((dv1.getElement(i)>0) || (dv2.getElement(i)>0)) ? 1.0 : 0.0);
				//for (i = 0; i < n; i++) dv1.setElement(i, ((dv1.getElement(i)>0) && (dv2.getElement(i)>0)) ? 1.0 : 0.0);
			case ExpressionBinaryOp.PLUS:
				for (i = 0; i < n; i++)
					dv1.setElement(i, dv1.getElement(i) + dv2.getElement(i));
				break;
			case ExpressionBinaryOp.MINUS:
				for (i = 0; i < n; i++)
					dv1.setElement(i, dv1.getElement(i) - dv2.getElement(i));
				break;
			case ExpressionBinaryOp.TIMES:
				for (i = 0; i < n; i++)
					dv1.setElement(i, dv1.getElement(i) * dv2.getElement(i));
				break;
			case ExpressionBinaryOp.DIVIDE:
				for (i = 0; i < n; i++)
					dv1.setElement(i, dv1.getElement(i) / dv2.getElement(i));
				break;
			case ExpressionBinaryOp.POW:
				// For integer power, have to check for errors and flag as NaN
				if (expr.getType() instanceof TypeInt) {
					double base, exp, pow;
					for (i = 0; i < n; i++) {
						base = dv1.getElement(i);
						exp = dv2.getElement(i);
						pow = Math.pow(base, exp);
						dv1.setElement(i, (exp < 0 || pow > Integer.MAX_VALUE) ? 0.0 / 0.0 : pow);
					}
				} else {
					for (i = 0; i < n; i++)
						dv1.setElement(i, Math.pow(dv1.getElement(i), dv2.getElement(i)));
				}
				break;
			default:
				throw new PrismException("Unknown binary operator");
			}
			dv2.clear();
			return new StateValuesDV(expr.getType(), dv1, model);
		}
	}

	/**
	 * Evaluate an integer constant that is an operand of an expression checked in {@code statesOfInterest}.
	 * As when evaluating in each state, an error is only reported if some (reachable) state of interest needs it:
	 * if there is none, null is returned instead.
	 * <br>[ DEREFS: <i>none</i> ]
	 */
	private Integer evaluateIntConstant(Expression expr, JDDNode statesOfInterest) throws PrismLangException
	{
		try {
			return expr.evaluateInt(constantValues);
		} catch (PrismLangException e) {
			if (!errorsAsNaN) {
				JDDNode needed = JDD.And(statesOfInterest.copy(), reach.copy());
				boolean none = needed.equals(JDD.ZERO);
				JDD.Deref(needed);
				if (none) {
					return null;
				}
			}
			throw e;
		}
	}

	/**
	 * Check a relational operator (=, !=, >, >=, < <=).
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionRelOp(int op, Expression expr1, Expression expr2, JDDNode statesOfInterest) throws PrismException
	{
		StateValues res1 = null, res2 = null;
		JDDNode dd, dd1, dd2;
		String s;

		// Check for some easy (and common) special cases before resorting to
		// the general case

		// var relop int
		if (expr1 instanceof ExpressionVar && expr2.isConstant() && expr2.getType() instanceof TypeInt) {

			ExpressionVar e1;
			Expression e2;
			int i, l, h, v;
			long j;
			e1 = (ExpressionVar) expr1;
			e2 = expr2;
			// get var's index
			s = e1.getName();
			v = varList.getIndex(s);
			if (v == -1) {
				throw new PrismLangException("Unknown variable \"" + e1.getName() + "\" (no index information)", e1);
			}
			// get some info on the variable
			l = varList.getLow(v);
			h = varList.getHigh(v);
			// evaluate the constant (it is only needed in the states of interest)
			Integer iObj;
			try {
				iObj = evaluateIntConstant(e2, statesOfInterest);
			} finally {
				JDD.Deref(statesOfInterest);
			}
			if (iObj == null) {
				return new StateValuesMTBDD(TypeBool.getInstance(), JDD.Constant(0), model);
			}
			i = iObj;
			// create dd
			dd = JDD.Constant(0);
			switch (op) {
			case ExpressionBinaryOp.EQ:
				if (i >= l && i <= h)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e1, v), i - l, 1);
				break;
			case ExpressionBinaryOp.NE:
				if (i >= l && i <= h)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e1, v), i - l, 1);
				dd = JDD.Not(dd);
				break;
			case ExpressionBinaryOp.GT:
				for (j = (long) i + 1; j <= h; j++)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e1, v), j - l, 1);
				break;
			case ExpressionBinaryOp.GE:
				for (j = i; j <= h; j++)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e1, v), j - l, 1);
				break;
			case ExpressionBinaryOp.LT:
				for (j = (long) i - 1; j >= l; j--)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e1, v), j - l, 1);
				break;
			case ExpressionBinaryOp.LE:
				for (j = i; j >= l; j--)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e1, v), j - l, 1);
				break;
			default:
				throw new PrismException("Unknown relational operator");
			}
			return new StateValuesMTBDD(TypeBool.getInstance(), dd, model);
		}
		// int relop var
		else if (expr1.isConstant() && expr1.getType() instanceof TypeInt && expr2 instanceof ExpressionVar) {

			Expression e1;
			ExpressionVar e2;
			int i, l, h, v;
			long j;
			e1 = expr1;
			e2 = (ExpressionVar) expr2;
			// get var's index
			s = e2.getName();
			v = varList.getIndex(s);
			if (v == -1) {
				throw new PrismLangException("Unknown variable \"" + e2.getName() + "\" (no index information)", e2);
			}
			// get some info on the variable
			l = varList.getLow(v);
			h = varList.getHigh(v);
			// evaluate the constant (it is only needed in the states of interest)
			Integer iObj;
			try {
				iObj = evaluateIntConstant(e1, statesOfInterest);
			} finally {
				JDD.Deref(statesOfInterest);
			}
			if (iObj == null) {
				return new StateValuesMTBDD(TypeBool.getInstance(), JDD.Constant(0), model);
			}
			i = iObj;
			// create dd
			dd = JDD.Constant(0);
			switch (op) {
			case ExpressionBinaryOp.EQ:
				if (i >= l && i <= h)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e2, v), i - l, 1);
				break;
			case ExpressionBinaryOp.NE:
				if (i >= l && i <= h)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e2, v), i - l, 1);
				dd = JDD.Not(dd);
				break;
			case ExpressionBinaryOp.GT:
				for (j = (long) i - 1; j >= l; j--)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e2, v), j - l, 1);
				break;
			case ExpressionBinaryOp.GE:
				for (j = i; j >= l; j--)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e2, v), j - l, 1);
				break;
			case ExpressionBinaryOp.LT:
				for (j = (long) i + 1; j <= h; j++)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e2, v), j - l, 1);
				break;
			case ExpressionBinaryOp.LE:
				for (j = i; j <= h; j++)
					dd = JDD.SetVectorElement(dd, ddVarsFor(e2, v), j - l, 1);
				break;
			default:
				throw new PrismException("Unknown relational operator");
			}
			return new StateValuesMTBDD(TypeBool.getInstance(), dd, model);
		}

		// General case.
		// Since the result is a Boolean and thus returned as an MTBDD, we
		// just convert both operands to MTBDDs first. Optimisations would be possible here.
		// Check operands recursively
		try {
			res1 = checkExpression(expr1, statesOfInterest.copy());
			res2 = checkExpression(expr2, statesOfInterest.copy());
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			throw e;
		} finally {
			JDD.Deref(statesOfInterest);
		}
		dd1 = res1.convertToStateValuesMTBDD().getJDDNode();
		dd2 = res2.convertToStateValuesMTBDD().getJDDNode();
		switch (op) {
		case ExpressionBinaryOp.EQ:
			dd = JDD.Apply(JDD.EQUALS, dd1, dd2);
			break;
		case ExpressionBinaryOp.NE:
			dd = JDD.Apply(JDD.NOTEQUALS, dd1, dd2);
			break;
		case ExpressionBinaryOp.GT:
			dd = JDD.Apply(JDD.GREATERTHAN, dd1, dd2);
			break;
		case ExpressionBinaryOp.GE:
			dd = JDD.Apply(JDD.GREATERTHANEQUALS, dd1, dd2);
			break;
		case ExpressionBinaryOp.LT:
			dd = JDD.Apply(JDD.LESSTHAN, dd1, dd2);
			break;
		case ExpressionBinaryOp.LE:
			dd = JDD.Apply(JDD.LESSTHANEQUALS, dd1, dd2);
			break;
		default:
			throw new PrismException("Unknown relational operator");
		}
		return new StateValuesMTBDD(TypeBool.getInstance(), dd, model);
	}

	/**
	 * Check a unary operator.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionUnaryOp(ExpressionUnaryOp expr, JDDNode statesOfInterest) throws PrismException
	{
		StateValues res1 = null;
		JDDNode dd, dd1;
		DoubleVector dv1;
		int i, n, op = expr.getOperator();

		// Check operand recursively
		res1 = checkExpression(expr.getOperand(), statesOfInterest);

		// Parentheses are easy - nothing to do:
		if (op == ExpressionUnaryOp.PARENTH)
			return res1;

		// If operand is symbolic, result will be symbolic
		if (res1 instanceof StateValuesMTBDD) {
			dd1 = ((StateValuesMTBDD) res1).getJDDNode();
			// Apply operation
			switch (op) {
			case ExpressionUnaryOp.NOT:
				dd = JDD.Not(dd1);
				break;
			case ExpressionUnaryOp.MINUS:
				dd = JDD.Apply(JDD.MINUS_IEEE, JDD.Constant(0), dd1);
				break;
			default:
				throw new PrismException("Unknown unary operator");
			}
			// (for !, don't rely on expr.getType():
			// it is null for expressions created during model checking, and not type checked)
			return new StateValuesMTBDD(op == ExpressionUnaryOp.NOT ? TypeBool.getInstance() : expr.getType(), dd, model);
		}
		// Otherwise result will be explicit
		else {
			dv1 = res1.convertToStateValuesDV().getDoubleVector();
			n = dv1.getSize();
			// Apply operation
			switch (op) {
			case ExpressionUnaryOp.NOT:
				throw new PrismException("Internal error: Explicit evaluation of Boolean");
				//for (i = 0; i < n; i++) dv1.setElement(i, (dv1.getElement(i)>0) ? 0.0 : 1.0);
			case ExpressionUnaryOp.MINUS:
				for (i = 0; i < n; i++)
					dv1.setElement(i, -dv1.getElement(i));
				break;
			default:
				throw new PrismException("Unknown unary operator");
			}
			return new StateValuesDV(expr.getType(), dv1, model);
		}
	}

	/**
	 * Check a 'function'.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionFunc(ExpressionFunc expr, JDDNode statesOfInterest) throws PrismException
	{
		switch (expr.getNameCode()) {
		case ExpressionFunc.MIN:
		case ExpressionFunc.MAX:
			return checkExpressionFuncNary(expr, statesOfInterest);
		case ExpressionFunc.FLOOR:
		case ExpressionFunc.CEIL:
		case ExpressionFunc.ROUND:
			return checkExpressionFuncUnary(expr, statesOfInterest);
		case ExpressionFunc.POW:
		case ExpressionFunc.MOD:
		case ExpressionFunc.LOG:
			return checkExpressionFuncBinary(expr, statesOfInterest);
		case ExpressionFunc.MULTI:
			JDD.Deref(statesOfInterest);
			throw new PrismException("Multi-objective model checking is not supported for " + model.getModelType() + "s");
		default:
			JDD.Deref(statesOfInterest);
			throw new PrismException("Unrecognised function \"" + expr.getName() + "\"");
		}
	}

	/**
	 * Check a unary 'function'.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionFuncUnary(ExpressionFunc expr, JDDNode statesOfInterest) throws PrismException
	{
		StateValues res1 = null;
		JDDNode dd1;
		DoubleVector dv1;
		int i, n, op = expr.getNameCode();

		// Check operand recursively
		res1 = checkExpression(expr.getOperand(0), statesOfInterest);
		// Symbolic
		if (res1 instanceof StateValuesMTBDD) {
			dd1 = ((StateValuesMTBDD) res1).getJDDNode();
			switch (op) {
			case ExpressionFunc.FLOOR:
				// NB: Floor result kept as double, so don't need to check if operand is NaN
				dd1 = JDD.MonadicApply(JDD.FLOOR, dd1);
				break;
			case ExpressionFunc.CEIL:
				// NB: Ceil result kept as double, so don't need to check if operand is NaN
				dd1 = JDD.MonadicApply(JDD.CEIL, dd1);
				break;
			case ExpressionFunc.ROUND:
				// NB: Round result kept as double, so don't need to check if operand is NaN
				dd1 = JDD.MonadicApply(JDD.ROUND, dd1);
				break;
			}
			return new StateValuesMTBDD(expr.getType(), dd1, model);
		}
		// Explicit
		else {
			dv1 = res1.convertToStateValuesDV().getDoubleVector();
			n = dv1.getSize();
			switch (op) {
			case ExpressionFunc.FLOOR:
				// NB: Floor result kept as double, so don't need to check if operand is NaN
				for (i = 0; i < n; i++)
					dv1.setElement(i, Math.floor(dv1.getElement(i)));
				break;
			case ExpressionFunc.CEIL:
				// NB: Ceil result kept as double, so don't need to check if operand is NaN
				for (i = 0; i < n; i++)
					dv1.setElement(i, Math.ceil(dv1.getElement(i)));
				break;
			case ExpressionFunc.ROUND:
				// NB: Round result kept as double, so don't need to check if operand is NaN
				for (i = 0; i < n; i++)
					dv1.setElement(i, roundHalfUp(dv1.getElement(i)));
				break;
			}
			return new StateValuesDV(expr.getType(), dv1, model);
		}
	}

	/**
	 * Round as {@link Math#round(double)} does (halfway rounds up), but keeping the result
	 * as a double, so that infinity and NaN are kept too.
	 */
	private static double roundHalfUp(double x)
	{
		double r = Math.floor(x);
		return (x - r >= 0.5) ? r + 1.0 : r;
	}

	/**
	 * Check a binary 'function'.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionFuncBinary(ExpressionFunc expr, JDDNode statesOfInterest) throws PrismException
	{
		StateValues res1 = null, res2 = null;
		JDDNode dd = null, dd1, dd2;
		DoubleVector dv1, dv2;
		int i, n, op = expr.getNameCode();
		double d = 0.0;

		// Check operands recursively
		try {
			res1 = checkExpression(expr.getOperand(0), statesOfInterest.copy());
			res2 = checkExpression(expr.getOperand(1), statesOfInterest.copy());
		} catch (PrismException e) {
			if (res1 != null)
				res1.clear();
			throw e;
		} finally {
			JDD.Deref(statesOfInterest);
		}
		// If both operands are symbolic, result will be symbolic
		if (res1 instanceof StateValuesMTBDD && res2 instanceof StateValuesMTBDD) {
			dd1 = ((StateValuesMTBDD) res1).getJDDNode();
			dd2 = ((StateValuesMTBDD) res2).getJDDNode();
			switch (op) {
			case ExpressionFunc.POW:
				// Deref dd1/dd2 because may still need below
				JDD.Ref(dd1);
				JDD.Ref(dd2);
				dd = JDD.Apply(JDD.POW, dd1, dd2);
				// Check for some possible problems in case of integer power
				// (denote error with NaN for states with problems)
				if (expr.getType() instanceof TypeInt) {
					// Negative exponent not allowed for integer power
					JDD.Ref(dd2);
					dd = JDD.ITE(JDD.LessThan(dd2, 0), JDD.Constant(0.0 / 0.0), dd);
					// Check for integer overflow 
					JDD.Ref(dd);
					dd = JDD.ITE(JDD.GreaterThan(dd, Integer.MAX_VALUE), JDD.Constant(0.0 / 0.0), dd);
				}
				// Late deref of dd1/dd2 because needed above
				JDD.Deref(dd1);
				JDD.Deref(dd2);
				break;
			case ExpressionFunc.MOD:
				dd = JDD.Apply(JDD.MOD, dd1, dd2);
				break;
			case ExpressionFunc.LOG:
				dd = JDD.Apply(JDD.LOGXY, dd1, dd2);
				break;
			}
			return new StateValuesMTBDD(expr.getType(), dd, model);
		}
		// Otherwise result will be explicit
		else {
			dv1 = res1.convertToStateValuesDV().getDoubleVector();
			dv2 = res2.convertToStateValuesDV().getDoubleVector();
			n = dv1.getSize();
			switch (op) {
			case ExpressionFunc.POW:
				// For integer power, have to check for errors and flag as NaN
				if (expr.getType() instanceof TypeInt) {
					double base, exp, pow;
					for (i = 0; i < n; i++) {
						base = dv1.getElement(i);
						exp = dv2.getElement(i);
						pow = Math.pow(base, exp);
						dv1.setElement(i, (exp < 0 || pow > Integer.MAX_VALUE) ? 0.0 / 0.0 : pow);
					}
				} else {
					for (i = 0; i < n; i++)
						dv1.setElement(i, Math.pow(dv1.getElement(i), dv2.getElement(i)));
				}
				break;
			case ExpressionFunc.MOD:
				for (i = 0; i < n; i++) {
					double div = (int) dv2.getElement(i);
					// Non-positive divisor not allowed (flag as NaN)
					d = (div <= 0) ? Double.NaN : (int) dv1.getElement(i) % (int) div;
					// Take care of negative case (% is remainder, not modulo)
					dv1.setElement(i, d < 0 ? d + div : d);
				}
				break;
			case ExpressionFunc.LOG:
				for (i = 0; i < n; i++)
					dv1.setElement(i, PrismUtils.log(dv1.getElement(i), dv2.getElement(i)));
				break;
			}
			dv2.clear();
			return new StateValuesDV(expr.getType(), dv1, model);
		}
	}

	/**
	 * Check an n-ary 'function'.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionFuncNary(ExpressionFunc expr, JDDNode statesOfInterest) throws PrismException
	{
		StateValues res1 = null, res2 = null;
		JDDNode dd1, dd2;
		DoubleVector dv1, dv2;
		int i, i2, n, n2, op = expr.getNameCode();
		boolean symbolic;

		// Check first operand recursively
		res1 = checkExpression(expr.getOperand(0), statesOfInterest.copy());
		// Go through remaining operands
		// Switch to explicit as soon as an operand is explicit
		n = expr.getNumOperands();
		symbolic = (res1 instanceof StateValuesMTBDD);
		for (i = 1; i < n; i++) {
			try {
				res2 = checkExpression(expr.getOperand(i), statesOfInterest.copy());
			} catch (PrismException e) {
				if (res2 != null)
					res2.clear();
				JDD.Deref(statesOfInterest);
				throw e;
			}
			// Explicit
			if (!symbolic || !(res2 instanceof StateValuesMTBDD)) {
				symbolic = false;
				dv1 = res1.convertToStateValuesDV().getDoubleVector();
				dv2 = res2.convertToStateValuesDV().getDoubleVector();
				n2 = dv1.getSize();
				switch (op) {
				case ExpressionFunc.MIN:
					for (i2 = 0; i2 < n2; i2++)
						dv1.setElement(i2, Math.min(dv1.getElement(i2), dv2.getElement(i2)));
					break;
				case ExpressionFunc.MAX:
					for (i2 = 0; i2 < n2; i2++)
						dv1.setElement(i2, Math.max(dv1.getElement(i2), dv2.getElement(i2)));
					break;
				}
				dv2.clear();
				res1 = new StateValuesDV(expr.getType(), dv1, model);
			}
			// Symbolic
			else {
				dd1 = ((StateValuesMTBDD) res1).getJDDNode();
				dd2 = ((StateValuesMTBDD) res2).getJDDNode();
				switch (op) {
				case ExpressionFunc.MIN:
					dd1 = JDD.Apply(JDD.MIN, dd1, dd2);
					break;
				case ExpressionFunc.MAX:
					dd1 = JDD.Apply(JDD.MAX, dd1, dd2);
					break;
				}
				res1 = new StateValuesMTBDD(expr.getType(), dd1, model);
			}
		}

		JDD.Deref(statesOfInterest);
		return res1;
	}

	/**
	 * Check a literal.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionLiteral(ExpressionLiteral expr, JDDNode statesOfInterest) throws PrismException
	{
		// it's more efficient to return the constant node
		// instead of a MTBDD function for ITE(statesOfInterest, value, 0),
		// so we ignore statesOfInterest
		JDD.Deref(statesOfInterest);

		double d = encodeToDouble(expr.getType(), expr.evaluate());
		return new StateValuesMTBDD(expr.getType(), JDD.Constant(d), model);
	}

	/**
	 * Check a constant.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionConstant(ExpressionConstant expr, JDDNode statesOfInterest) throws PrismException
	{
		// it's more efficient to return the constant node
		// instead of a MTBDD function for ITE(statesOfInterest, value, 0),
		// so we ignore statesOfInterest
		JDD.Deref(statesOfInterest);

		double d = encodeToDouble(expr.getType(), expr.evaluate(constantValues));
		return new StateValuesMTBDD(expr.getType(), JDD.Constant(d), model);
	}

	/**
	 * Check a variable reference.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionVar(ExpressionVar expr, JDDNode statesOfInterest) throws PrismException
	{
		String s;
		int v, l, h;
		JDDNode dd;

		// it's generally more efficient not to restrict to statesOfInterest here
		// so we ignore statesOfInterest
		JDD.Deref(statesOfInterest);

		s = expr.getName();
		// get the variable's index
		v = varList.getIndex(s);
		if (v == -1) {
			throw new PrismLangException("Unknown variable \"" + expr.getName() + "\"", expr);
		}
		// get some info on the variable
		l = varList.getLow(v);
		h = varList.getHigh(v);
		// create dd
		dd = JDD.Constant(0);
		for (long j = l; j <= h; j++) {
			dd = JDD.SetVectorElement(dd, ddVarsFor(expr, v), j - l, j);
		}

		return new StateValuesMTBDD(expr.getType(), dd, model);
	}

	/**
	 * Check a label.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionLabel(ExpressionLabel expr, JDDNode statesOfInterest) throws PrismException
	{
		LabelList ll;
		JDDNode dd;
		int i;

		// treat special cases
		if (expr.isDeadlockLabel()) {
			JDD.Deref(statesOfInterest);
			dd = model.getDeadlocks();
			JDD.Ref(dd);
			return new StateValuesMTBDD(TypeBool.getInstance(), dd, model);
		} else if (expr.isInitLabel()) {
			JDD.Deref(statesOfInterest);
			dd = start;
			JDD.Ref(dd);
			return new StateValuesMTBDD(TypeBool.getInstance(), dd, model);
		} else if (model.hasLabelDD(expr.getName())) {
			JDD.Deref(statesOfInterest);
			dd = model.getLabelDD(expr.getName());
			return new StateValuesMTBDD(TypeBool.getInstance(), dd.copy(), model);
		} else {
			// get expression associated with label
			ll = getLabelList();
			i = -1;
			if (ll != null)
				i = ll.getLabelIndex(expr.getName());
			if (i == -1)
				throw new PrismException("Unknown label \"" + expr.getName() + "\" in property");
			// check recursively
			return checkExpression(ll.getLabel(i), statesOfInterest);
		}
	}


	/**
	 * Check a property reference.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionProp(ExpressionProp expr, JDDNode statesOfInterest) throws PrismException
	{
		// Look up property and check recursively
		Property prop = propertiesFile.lookUpPropertyObjectByName(expr.getName());
		if (prop != null) {
			mainLog.println("\nModel checking : " + prop);
			return checkExpression(prop.getExpression(), statesOfInterest);
		} else {
			JDD.Deref(statesOfInterest);
			throw new PrismException("Unknown property reference " + expr);
		}
	}

	/**
	 * Check a filter.
	 * The result will have valid results at least for the states of interest (use model.getReach().copy() for all reachable states)
	 * <br>[ REFS: <i>result</i>, DEREFS: statesOfInterest ]
	 */
	protected StateValues checkExpressionFilter(ExpressionFilter expr, JDDNode statesOfInterest) throws PrismException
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
		JDDNode ddFilter;
		try {
			ddFilter = checkExpressionDD(filter,  model.getReach().copy());
		} catch (PrismException e) {
			JDD.Deref(statesOfInterest);
			throw e;
		}
		StateListMTBDD statesFilter = new StateListMTBDD(ddFilter, model);
		// Check if filter state set is empty; we treat this as an error
		if (ddFilter.equals(JDD.ZERO)) {
			JDD.Deref(ddFilter, statesOfInterest);
			throw new PrismException("Filter satisfies no states");
		}
		// Remember whether filter is for the initial state and, if so, whether there's just one
		boolean filterInit = (filter instanceof ExpressionLabel && ((ExpressionLabel) filter).isInitLabel());
		boolean filterInitSingle = filterInit & model.getNumInitialStates() == 1;

		// For some types of filter, store info that may be used to optimise model checking
		FilterOperator op = expr.getOperatorType();
		if (op == FilterOperator.STATE && ODDUtils.hasIntValue(odd)) {
			// Check filter satisfied by exactly one state
			if (statesFilter.size() != 1) {
				String s = "Filter should be satisfied in exactly 1 state";
				s += " (but \"" + filter + "\" is true in " + statesFilter.size() + " states)";
				JDD.Deref(ddFilter, statesOfInterest);
				throw new PrismException(s);
			}
			currentFilter = new prism.Filter(Filter.FilterOperator.STATE, ODDUtils.GetIndexOfFirstFromDD(ddFilter, odd, allDDRowVars));
		} else if (op == FilterOperator.FORALL && filterInit && filterInitSingle && ODDUtils.hasIntValue(odd)) {
			currentFilter = new prism.Filter(Filter.FilterOperator.STATE, ODDUtils.GetIndexOfFirstFromDD(ddFilter, odd, allDDRowVars));
		} else if (op == FilterOperator.FIRST && filterInit && filterInitSingle && ODDUtils.hasIntValue(odd)) {
			currentFilter = new prism.Filter(Filter.FilterOperator.STATE, ODDUtils.GetIndexOfFirstFromDD(ddFilter, odd, allDDRowVars));
		} else {
			currentFilter = null;
		}

		StateValues vals = null;
		try {
			// Check operand recursively, using the filter as the states of interest
			// (for "first", just the first state satisfying the filter, the only one whose value is used)
			JDDNode ddOfInterest = ddFilter.copy();
			if (op == FilterOperator.FIRST) {
				ddOfInterest = JDD.RestrictToFirst(ddOfInterest, allDDRowVars);
			}
			vals = checkExpression(expr.getOperand(), ddOfInterest);
		} catch (PrismException e) {
			JDD.Deref(ddFilter);
			JDD.Deref(statesOfInterest);
			throw e;
		}

		// Print out number of states satisfying filter
		if (!filterInit && !expr.isInvisible()) {
			mainLog.println("\nStates satisfying filter " + filter + ": " + statesFilter.sizeString());
		}

		// Is the operand's vector stored in the result? (if so, it should not be cleared or modified)
		boolean operandStored = Expression.isFilter(expr.getOperand(), FilterOperator.STORE);

		// Compute result according to filter type
		op = expr.getOperatorType();
		StateValues resVals = null;
		JDDNode ddMatch = null, dd = null;
		StateListMTBDD states;
		double d = 0.0, d2 = 0.0;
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
				dd = vals.deepCopy().convertToStateValuesMTBDD().getJDDNode();
				JDD.Ref(ddFilter);
				dd = JDD.And(dd, ddFilter);
				new StateListMTBDD(dd, model).print(mainLog);
				JDD.Deref(dd);
			} else {
				if (op == FilterOperator.PRINT) {
					mainLog.println("\nResults (non-zero only) for filter " + filter + ":");
					vals.printFiltered(mainLog, ddFilter);
				} else {
					mainLog.println("\nResults (including zeros) for filter " + filter + ":");
					vals.printFiltered(mainLog, ddFilter, false, false, true);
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
			d = vals.minOverBDD(ddFilter);
			// Store as object/vector (note crazy Object cast to avoid Integer->int auto conversion)
			resObj = decodeFromDouble(expr.getType(), d);
			resVals = new StateValuesMTBDD(expr.getType(), JDD.Constant(d), model);
			// Create explanation of result and print some details to log
			resultExpl = "Minimum value over " + filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			// Also find states that (are close to) selected value for display to log
			ddMatch = vals.getBDDFromCloseValue(d);
			JDD.Ref(ddFilter);
			ddMatch = JDD.And(ddMatch, ddFilter);
			break;
		case MAX:
			// Compute max
			d = vals.maxOverBDD(ddFilter);
			// Store as object/vector (note crazy Object cast to avoid Integer->int auto conversion)
			resObj = decodeFromDouble(expr.getType(), d);
			resVals = new StateValuesMTBDD(expr.getType(), JDD.Constant(d), model);
			// Create explanation of result and print some details to log
			resultExpl = "Maximum value over " + filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			// Also find states that (are close to) selected value for display to log
			ddMatch = vals.getBDDFromCloseValue(d);
			JDD.Ref(ddFilter);
			ddMatch = JDD.And(ddMatch, ddFilter);
			break;
		case ARGMIN:
			// Compute/display min
			d = vals.minOverBDD(ddFilter);
			mainLog.print("\nMinimum value over " + filterStatesString + ": ");
			mainLog.println(decodeFromDouble(expr.getOperand().getType(), d));
			// Find states that (are close to) selected value
			ddMatch = vals.getBDDFromCloseValue(d);
			JDD.Ref(ddFilter);
			ddMatch = JDD.And(ddMatch, ddFilter);
			// Store states in vector; for ARGMIN, don't store a single value (in resObj)
			// Also, don't bother with explanation string
			resVals = new StateValuesMTBDD(TypeBool.getInstance(), ddMatch, model);
			// Print out number of matching states, but not the actual states
			mainLog.println("\nNumber of states with minimum value: " + resVals.getNNZString());
			ddMatch = null;
			break;
		case ARGMAX:
			// Compute/display max
			d = vals.maxOverBDD(ddFilter);
			mainLog.print("\nMaximum value over " + filterStatesString + ": ");
			mainLog.println(decodeFromDouble(expr.getOperand().getType(), d));
			// Find states that (are close to) selected value
			ddMatch = vals.getBDDFromCloseValue(d);
			JDD.Ref(ddFilter);
			ddMatch = JDD.And(ddMatch, ddFilter);
			// Store states in vector; for ARGMAX, don't store a single value (in resObj)
			// Also, don't bother with explanation string
			resVals = new StateValuesMTBDD(TypeBool.getInstance(), ddMatch, model);
			// Print out number of matching states, but not the actual states
			mainLog.println("\nNumber of states with maximum value: " + resVals.getNNZString());
			ddMatch = null;
			break;
		case COUNT:
			// Compute count
			vals.filter(ddFilter);
			d = vals.getNNZ();
			// (-1 means there are too many to count as an integer)
			if (d == -1) {
				String count = vals.getNNZString();
				vals.clear();
				JDD.Deref(ddFilter, statesOfInterest);
				throw new PrismException("Integer overflow: count of states is " + count);
			}
			// Store as object/vector
			resObj = Integer.valueOf((int) d);
			resVals = new StateValuesMTBDD(TypeInt.getInstance(), JDD.Constant(d), model);
			// Create explanation of result and print some details to log
			resultExpl = filterTrue ? "Count of satisfying states" : "Count of satisfying states also in filter";
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		case SUM:
			// Compute sum
			d = vals.sumOverBDD(ddFilter);
			if (expr.getType() instanceof TypeInt && (d < Integer.MIN_VALUE || d > Integer.MAX_VALUE)) {
				vals.clear();
				JDD.Deref(ddFilter, statesOfInterest);
				throw new PrismException("Integer overflow: sum over states is " + PrismUtils.formatDouble(d));
			}
			// Store as object/vector (note crazy Object cast to avoid Integer->int auto conversion)
			resObj = decodeFromDouble(expr.getType(), d);
			resVals = new StateValuesMTBDD(expr.getType(), JDD.Constant(d), model);
			// Create explanation of result and print some details to log
			resultExpl = "Sum over " + filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		case AVG:
			// Compute average
			d = vals.sumOverBDD(ddFilter) / JDD.GetNumMinterms(ddFilter, allDDRowVars.n());
			// Store as object/vector
			resObj = Double.valueOf(d);
			resVals = new StateValuesMTBDD(TypeDouble.getInstance(), JDD.Constant(d), model);
			// Create explanation of result and print some details to log
			resultExpl = "Average over " + filterStatesString;
			mainLog.println("\n" + resultExpl + ": " + resObj);
			break;
		case FIRST:
			// Find first value
			d = vals.firstFromBDD(ddFilter);
			// Store as object/vector
			resObj = decodeFromDouble(expr.getType(), d);
			resVals = new StateValuesMTBDD(expr.getType(), JDD.Constant(d), model);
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
			d = vals.minOverBDD(ddFilter);
			d2 = vals.maxOverBDD(ddFilter);
			// Store as object
			if (expr.getOperand().getType() instanceof TypeInt) {
				resObj = new Interval<>((int) d, (int) d2);
			} else {
				resObj = new Interval<>(d, d2);
			}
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
			// Get access to BDD for this (which is dereferenced below, so use a copy if the vector is stored in the result)
			dd = (operandStored ? vals.deepCopy() : vals).convertToStateValuesMTBDD().getJDDNode();
			// Check "for all" over filter, store result
			JDD.Ref(ddFilter);
			dd = JDD.And(dd, ddFilter);
			states = new StateListMTBDD(dd, model);
			b = dd.equals(ddFilter);
			// Store as object/vector
			resObj = Boolean.valueOf(b);
			resVals = new StateValuesMTBDD(TypeBool.getInstance(), JDD.Constant(b ? 1.0 : 0.0), model);
			// Set vals to null so that is not clear()-ed twice
			vals = null;
			// Create explanation of result and print some details to log
			resultExpl = "Property " + (b ? "" : "not ") + "satisfied in ";
			mainLog.print("\nProperty satisfied in " + states.sizeString());
			if (filterInit) {
				if (filterInitSingle) {
					resultExpl += "the initial state";
				} else {
					resultExpl += "all initial states";
				}
				mainLog.println(" of " + model.getNumInitialStatesString() + " initial states.");
			} else {
				if (filterTrue) {
					resultExpl += "all states";
					mainLog.println(" of all " + model.getNumStatesString() + " states.");
				} else {
					resultExpl += "all filter states";
					mainLog.println(" of " + statesFilter.sizeString() + " filter states.");
				}
			}
			// Derefs
			JDD.Deref(dd);
			break;
		case EXISTS:
			// Get access to BDD for this (which is dereferenced below, so use a copy if the vector is stored in the result)
			dd = (operandStored ? vals.deepCopy() : vals).convertToStateValuesMTBDD().getJDDNode();
			// Check "there exists" over filter
			JDD.Ref(ddFilter);
			dd = JDD.And(dd, ddFilter);
			b = !dd.equals(JDD.ZERO);
			// Store as object/vector
			resObj = Boolean.valueOf(b);
			resVals = new StateValuesMTBDD(TypeBool.getInstance(), JDD.Constant(b ? 1.0 : 0.0), model);
			// Set vals to null so that is not clear()-ed twice
			vals = null;
			// Create explanation of result and print some details to log
			resultExpl = "Property satisfied in ";
			if (filterTrue) {
				resultExpl += b ? "at least one state" : "no states";
			} else {
				resultExpl += b ? "at least one filter state" : "no filter states";
			}
			mainLog.println("\n" + resultExpl);
			// Derefs
			JDD.Deref(dd);
			break;
		case STATE:
			// Results of type void are handled differently
			if (expr.getType() instanceof TypeVoid) {
				// Extract result from StateValuesVoid object 
				resObj = ((StateValuesVoid) vals).getValue();
				// Leave result vector unchanged: for a range, result is only available from Result object
				resVals = vals;
				// Set vals to null to stop it being cleared below
				vals = null;
			} else {
				// Find first (only) value
				d = vals.firstFromBDD(ddFilter);
				// Store as object/vector
				resObj = decodeFromDouble(expr.getType(), d);
				resAcc = vals.getAccuracy();
				resVals = new StateValuesMTBDD(expr.getType(), JDD.Constant(d), model);
			}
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
			JDD.Deref(ddFilter);
			throw new PrismException("Unrecognised filter type \"" + expr.getOperatorName() + "\"");
		}

		// For some operators, print out some matching states
		if (ddMatch != null) {
			states = new StateListMTBDD(ddMatch, model);
			mainLog.print("\nThere are " + states.sizeString() + " states with ");
			mainLog.print((expr.getType() instanceof TypeDouble ? "(approximately) " : "") + "this value");
			if (!verbose && (states.size() == -1 || states.size() > 10)) {
				mainLog.print(".\nThe first 10 states are displayed below. To view them all, enable verbose mode or use a print filter.\n");
				states.print(mainLog, new StateExportOptions().setLimit(10));
			} else {
				mainLog.print(":\n");
				states.print(mainLog);
			}
			JDD.Deref(ddMatch);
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
		if (vals != null && !operandStored) {
			vals.clear();
		}
		// Other derefs
		JDD.Deref(ddFilter);
		JDD.Deref(statesOfInterest);

		return resVals;
	}

	// Utility functions for symbolic model checkers 
	
	/**
	 * Convert a value stored as an Object to its encoding as a double (for the MTBDD). 
	 */
	public static double encodeToDouble(Type type, Object val) throws PrismException {
		// Integer type
		if (type instanceof TypeInt) {
			return ((TypeInt) type).castValueTo(val).intValue();
		}
		// Double type
		else if (type instanceof TypeDouble) {
			return ((TypeDouble) type).castValueTo(val).doubleValue();
		}
		// Boolean type
		else if (type instanceof TypeBool) {
			return ((TypeBool) type).castValueTo(val).booleanValue() ? 1.0 : 0.0;
		}
		// Anything else
		throw new PrismException("Could not encode type " + type + " into an MTBDD");
	}
	
	/**
	 * Get a value as an Object, from its encoding as a double (for the MTBDD). 
	 */
	public static Object decodeFromDouble(Type type, double val) {
		// Integer type
		if (type instanceof TypeInt) {
			return (int) val;
		}
		// Double type
		else if (type instanceof TypeDouble) {
			return val;
		}
		// Boolean type
		else if (type instanceof TypeBool) {
			return val > 0;
		}
		// Anything else
		return null;
	}
	
	/**
	 * Method for handling the recursive part of PCTL* checking, i.e.,
	 * recursively checking maximal state subformulas and replacing them
	 * with labels and the corresponding satisfaction sets.
	 * <br>
	 * Extracts maximal state formula from an LTL path formula,
	 * model checks them (with the current model checker and the current model)
	 * and replaces them with ExpressionLabel objects that correspond
	 * to freshly generated labels attached to the model.
	 * <br>
	 * Returns the modified Expression.
	 *
	 * @param expr the expression (a path formula)
	 */
	public Expression handleMaximalStateFormulas(Expression expr) throws PrismException
	{
		if (!(model instanceof ModelSymbolic)) {
			// needs a ModelSymbolic to allow attaching labels in the handleMaximalStateFormulas step
			throw new PrismNotSupportedException("Need ModelSymbolic for LTL checking in this instance");
		}

		Vector<JDDNode> labelDD = new Vector<JDDNode>();

		// construct LTL model checker, using this model checker instance
		// (which is specialised for the model type) for the recursive
		// model checking computation
		LTLModelChecker ltlMC = new LTLModelChecker(this);

		// check the maximal state subformulas and gather
		// the satisfaction sets in labelBS, with index i
		// in the vector corresponding to label Li in the
		// returned formula
		Expression exprNew = ltlMC.checkMaximalStateFormulas(this, model, expr.deepCopy(), labelDD);

		HashMap<String, String> labelReplacements = new HashMap<String, String>();
		for (int i=0; i < labelDD.size(); i++) {
			String currentLabel = "L"+i;
			// Attach satisfaction set for Li to the model, record necessary
			// label renaming
			String newLabel = ((ModelSymbolic) model).addUniqueLabelDD("phi", labelDD.get(i), getDefinedLabelNames());
			labelReplacements.put(currentLabel, newLabel);
		}
		// rename the labels
		return (Expression) exprNew.accept(new ReplaceLabels(labelReplacements));
	}

	// Utility functions for symbolic model checkers 
	
	/**
	 * Get the state rewards (from a model) corresponding to the index of this R operator.
	 * Throws an exception (with explanatory message) if it cannot be found, or if rewards are not finite.
	 */
	public JDDNode getStateRewardsByIndexObject(Object rs, Model model, Values constantValues) throws PrismException
	{
		JDDNode stateRewards = null;
		if (model.getNumRewardStructs() == 0)
			throw new PrismException("Model has no rewards specified");
		if (rs == null) {
			stateRewards = model.getStateRewards(0);
		} else if (rs instanceof Expression) {
			int i = ((Expression) rs).evaluateInt(constantValues);
			rs = Integer.valueOf(i); // for better error reporting below
			stateRewards = model.getStateRewards(i - 1);
		} else if (rs instanceof String) {
			stateRewards = model.getStateRewards((String) rs);
		}
		if (stateRewards == null)
			throw new PrismException("Invalid reward structure index \"" + rs + "\"");
		checkFiniteRewards(stateRewards, "State");
		return stateRewards; 
	}
	
	/**
	 * Get the discount factor for a reward operator, i.e. the value of its {@code {discount=...}}
	 * option, or 1.0 if it has none (meaning: no discounting).
	 * <br>
	 * Only DTMCs and MDPs are supported, matching the explicit engine; anything else with a
	 * discount is rejected here rather than having the factor silently ignored further down.
	 * @param expr The path formula inside the R operator
	 */
	protected double getRewardDiscount(Expression expr) throws PrismException
	{
		if (!(expr instanceof ExpressionTemporal)) {
			return 1.0;
		}
		Expression discExpr = ((ExpressionTemporal) expr).getDiscount();
		if (discExpr == null) {
			return 1.0;
		}
		ModelType modelType = model.getModelType();
		if (modelType != ModelType.DTMC && modelType != ModelType.MDP) {
			throw new PrismNotSupportedException("Discounting is not currently supported for " + modelType + "s");
		}
		double disc = discExpr.evaluateDouble(constantValues);
		if (Double.isNaN(disc) || disc < 0.0 || disc > 1.0) {
			throw new PrismException("Discount factor " + disc + " is out of range, should be in [0,1]");
		}
		return disc;
	}

	/**
	 * Scale a transition matrix by a discount factor, for a discounted reward computation.
	 * <br>
	 * The native solution routines all compute a step of the form
	 * {@code V'(s) = rew(s) + sum_j P(s,j)*V(j)}; multiplying the matrix through by
	 * {@code disc} beforehand turns that into the discounted step
	 * {@code V'(s) = rew(s) + disc * sum_j P(s,j)*V(j)}, with no change to the native code.
	 * The result is sub-stochastic, which those routines are happy with - it is exactly the
	 * standard reduction that sends the missing {@code 1-disc} of each row to an absorbing,
	 * zero-reward sink.
	 * <br>
	 * Transition rewards need {@link #discountTransRewards} to go with this, since the native
	 * routines read them by multiplying against the same (now scaled) matrix.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	protected static JDDNode discountTrans(JDDNode tr, double disc)
	{
		JDD.Ref(tr);
		return JDD.Apply(JDD.TIMES, tr, JDD.Constant(disc));
	}

	/**
	 * Scale transition rewards to compensate for the matrix scaling done by
	 * {@link #discountTrans}.
	 * <br>
	 * The native routines pick up a transition reward as {@code sum_j rew(s,j)*P(s,j)}, i.e.
	 * weighted by the very matrix that has just been scaled by {@code disc}. Pre-dividing by
	 * {@code disc} cancels that, leaving the immediate reward undiscounted (as it should be -
	 * only future value is discounted).
	 * <br>
	 * Requires {@code disc > 0}; callers handle {@code disc == 0} separately, since there the
	 * value is just the immediate reward and no iteration is needed at all.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	protected static JDDNode discountTransRewards(JDDNode trr, double disc)
	{
		JDD.Ref(trr);
		return JDD.Apply(JDD.TIMES, trr, JDD.Constant(1.0 / disc));
	}

	/**
	 * Get the transition rewards (from a model) corresponding to the index of this R operator.
	 * Throws an exception (with explanatory message) if it cannot be found, or if rewards are not finite.
	 */
	public JDDNode getTransitionRewardsByIndexObject(Object rs, Model model, Values constantValues) throws PrismException
	{
		JDDNode transRewards = null;
		if (model.getNumRewardStructs() == 0)
			throw new PrismException("Model has no rewards specified");
		// Any transition successor rewards (MDPs only) are included, as expected values
		NondetModel nondetModel = (model instanceof NondetModel) ? (NondetModel) model : null;
		if (rs == null) {
			transRewards = (nondetModel != null) ? nondetModel.getExpectedTransRewards(0) : model.getTransRewards(0);
		} else if (rs instanceof Expression) {
			int i = ((Expression) rs).evaluateInt(constantValues);
			rs = Integer.valueOf(i); // for better error reporting below
			transRewards = (nondetModel != null) ? nondetModel.getExpectedTransRewards(i - 1) : model.getTransRewards(i - 1);
		} else if (rs instanceof String) {
			transRewards = (nondetModel != null) ? nondetModel.getExpectedTransRewards((String) rs) : model.getTransRewards((String) rs);
		}
		if (transRewards == null)
			throw new PrismException("Invalid reward structure index \"" + rs + "\"");
		checkFiniteRewards(transRewards, "Transition");
		return transRewards;
	}

	/**
	 * Check that rewards contained in an MTBDD are finite (e.g., for an imported model).
	 * Throws an exception (with explanatory message) if infinite or NaN rewards are found.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 * @param rewards The rewards MTBDD to check
	 * @param rewardType A string describing the type of rewards: "State" or "Transition"
	 */
	private void checkFiniteRewards(JDDNode rewards, String rewardType) throws PrismException
	{
		// (Interval treats NaN as outside the interval)
		JDDNode finite = JDD.Interval(rewards.copy(), -Double.MAX_VALUE, Double.MAX_VALUE);
		boolean allFinite = finite.equals(JDD.ONE);
		JDD.Deref(finite);
		if (!allFinite) {
			throw new PrismException(rewardType + " rewards are not finite for some states");
		}
	}

	/**
	 * Check that rewards contained in an MTBDD are non-negative.
	 * Throws an exception (with explanatory message) if negative rewards are found.
	 * Where possible, the message is the same as the explicit engine's, giving a state,
	 * the value and the reward item (see {@link #explainNegativeRewards(Object, JDDNode, boolean)}).
	 * @param rs The reward struct index object (as for {@link #getStateRewardsByIndexObject(Object, Model, Values)})
	 * @param rewards The rewards MTBDD to check
	 * @param trans Whether these are transition (rather than state) rewards
	 */
	public void checkNegativeRewards(Object rs, JDDNode rewards, boolean trans) throws PrismException
	{
		double rmin = JDD.FindMin(rewards);
		if (rmin < 0) {
			explainNegativeRewards(rs, rewards, trans);
			throw new PrismException((trans ? "Transition" : "State") + " rewards are negative (" + rmin + ") for some states");
		}
	}

	/**
	 * For rewards that are negative in some state, throw the same error as the explicit engine
	 * (naming a state, the value and the reward item), by evaluating the rewards of one such state
	 * using the PRISM model. This is only done when the model being checked is the one built from
	 * the currently loaded PRISM model (e.g., not a product); otherwise, it does nothing.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	private void explainNegativeRewards(Object rs, JDDNode rewards, boolean trans) throws PrismException
	{
		if (prism.getModelSource() != Prism.ModelSource.PRISM_MODEL || prism.getPRISMModel() == null) {
			return;
		}
		ModulesFile modulesFile = prism.getPRISMModel();
		if (varList.getNumVars() != modulesFile.getNumVars()) {
			return;
		}
		// Get the (0-indexed) reward structure index
		int r;
		if (rs == null) {
			r = 0;
		} else if (rs instanceof Expression) {
			r = ((Expression) rs).evaluateInt(constantValues) - 1;
		} else if (rs instanceof String) {
			r = modulesFile.getRewardStructIndex((String) rs);
		} else {
			return;
		}
		if (r < 0 || r >= modulesFile.getNumRewardStructs()) {
			return;
		}
		// Find a (reachable) state with a negative reward
		JDDNode neg = JDD.LessThan(rewards.copy(), 0);
		if (trans) {
			neg = JDD.ThereExists(neg, allDDColVars);
			if (model instanceof NondetModel) {
				neg = JDD.ThereExists(neg, ((NondetModel) model).getAllDDNondetVars());
			}
		}
		if (reach != null) {
			neg = JDD.And(neg, reach.copy());
		}
		if (neg.equals(JDD.ZERO)) {
			JDD.Deref(neg);
			return;
		}
		JDDNode stateDD = JDD.RestrictToFirst(neg, allDDRowVars);
		State state;
		try {
			state = Model.convertBddToState(stateDD, allDDRowVars, varList);
		} finally {
			JDD.Deref(stateDD);
		}
		// Evaluate its rewards explicitly, with negative values disallowed (which throws the error)
		ModulesFileModelGenerator<Double> modelGen = ModulesFileModelGenerator.createForDoubles((ModulesFile) modulesFile.deepCopy(), this);
		if (!trans) {
			modelGen.getStateReward(r, state, false);
		} else {
			modelGen.exploreState(state);
			boolean hasSucc = modelGen.rewardStructHasTransitionSuccRewards(r);
			for (int i = 0; i < modelGen.getNumChoices(); i++) {
				Object action = modelGen.getChoiceAction(i);
				// (if there are state-action-state rewards too, only the total needs to be non-negative)
				double rewSA = modelGen.getStateActionReward(r, state, action, hasSucc);
				for (int j = 0; hasSucc && j < modelGen.getNumTransitions(i); j++) {
					State nextState = modelGen.computeTransitionTarget(i, j);
					double rewSAS = modelGen.getStateActionStateReward(r, state, action, nextState, true);
					ConstructRewards.checkTotalTransitionReward(rewSA, rewSAS, modelGen, r, state, action, nextState);
				}
			}
		}
	}

	@Override
	public Values getConstantValues()
	{
		return constantValues;
	}

	/**
	 * Get the label list (combined list from properties file, if attached).
	 * @return the label list for the properties/modules file, or {@code null} if not available.
	 */
	public LabelList getLabelList()
	{
		if (propertiesFile != null) {
			return propertiesFile.getCombinedLabelList(); // combined list from properties and modules file
		} else {
			return null;
		}
	}

	/**
	 * Attach the labels defined by the currently loaded model (see {@link Prism#getModelInfo()})
	 * directly to the model, for any that are not already present, e.g. so that they are
	 * computed at model construction time, rather than on demand later.
	 * Labels are computed by checking the corresponding {@link ExpressionLabel}, so must be
	 * resolvable via the model checker's label list (see {@link #getLabelList()}).
	 * Does nothing if the model is not mutable ({@link ModelSymbolic}).
	 */
	public void attachLabels() throws PrismException
	{
		if (!(model instanceof ModelSymbolic)) {
			return;
		}
		ModelSymbolic modelSymb = (ModelSymbolic) model;
		for (String label : prism.getModelInfo().getLabelNames()) {
			if (!modelSymb.hasLabelDD(label)) {
				modelSymb.addLabelDD(label, checkExpressionDD(new ExpressionLabel(label), reach.copy()));
			}
		}
	}

	/**
	 * Return the set of label names that are defined
	 * either by the model (from the modules file)
	 * or properties file (if attached to the model checker).
	 */
	public Set<String> getDefinedLabelNames()
	{
		TreeSet<String> definedLabelNames = new TreeSet<String>();

		// labels from the label list
		LabelList labelList = getLabelList();
		if (labelList != null) {
			definedLabelNames.addAll(labelList.getLabelNames());
		}

		return definedLabelNames;
	}

	/**
	 * Export the model.
	 * @param exportTask Export task (destination, which parts of the model to export, options)
	 */
	public void exportModel(ModelExportTask exportTask) throws PrismException
	{
		ModelExportOptions exportOptions = exportTask.getExportOptions();
		File file = exportTask.getFile();
		if (exportOptions.getFormat() == ModelExportFormat.DD_DOT) {
			JDD.ExportDDToDotFileLabelled(model.getTrans(), file.getPath(), model.getDDVarNames());
			return;
		}
		if (exportOptions.getFormat() == ModelExportFormat.DRN || exportOptions.getFormat() == ModelExportFormat.UMB) {
			throw new PrismException("Export " + exportOptions.getFormat().description() + " not yet supported by the symbolic engine");
		}
		if (exportOptions.getFormat() == ModelExportFormat.EXPLICIT && exportOptions.includesModelAnnotations()
				&& !exportOptions.getPrintHeaders()) {
			throw new PrismException("Headers cannot be disabled for combined explicit export");
		}
		if (exportOptions.getZipped() && file == null) {
			throw new PrismNotSupportedException("Cannot zip export to standard output");
		}

		try {
			model.exportToFile(file, exportOptions);
		} catch (FileNotFoundException e) {
			throw new PrismException("Could not open file \"" + file.getName() + "\" for output");
		}

		// Append extra sections after the main export
		if (exportOptions.getFormat() == ModelExportFormat.DOT) {
			// For DOT with states, append state labels and close the graph
			try (PrismLog out = getPrismLogForFile(file, true)) {
				model.getReachableStates().printDot(out);
				out.println("}");
			}
		} else if (exportOptions.getFormat() == ModelExportFormat.EXPLICIT && exportOptions.includesModelAnnotations()) {
			// For multi-entity EXPLICIT (.pexp), append states, labels and rewards
			ModelExportOptions appendOptions = exportOptions.clone();
			appendOptions.setAppendToFile(true);
			if (exportOptions.getShowStates()) {
				try (PrismLog sep = getPrismLogForFile(file, true)) { sep.println(); }
				exportStates(file, appendOptions);
			}
			if (exportOptions.getShowLabels()) {
				// Note: "explicit" format always includes init/deadlock
				List<String> labelNames = new ArrayList<>();
				labelNames.add("init");
				labelNames.add("deadlock");
				labelNames.addAll(prism.getModelInfo().getLabelNames());
				// If labels from a properties file were requested, add those too
				if (exportTask.extraLabelsUsed()) {
					for (String name : propertiesFile.getCombinedLabelList().getLabelNames()) {
						if (!labelNames.contains(name)) {
							labelNames.add(name);
						}
					}
				}
				try (PrismLog sep = getPrismLogForFile(file, true)) { sep.println(); }
				exportLabels(labelNames, file, appendOptions);
			}
			if (exportOptions.getShowRewards()) {
				for (int r = 0; r < model.getNumRewardStructs(); r++) {
					try {
						try (PrismLog sep = getPrismLogForFile(file, true)) { sep.println(); }
						model.exportStateRewardsToFile(r, file, appendOptions);
						try (PrismLog sep = getPrismLogForFile(file, true)) { sep.println(); }
						model.exportTransRewardsToFile(r, file, appendOptions);
					} catch (FileNotFoundException e) {
						throw new PrismException("Could not open file \"" + file.getName() + "\" for output");
					}
				}
			}
		}

		// Zip the exported file, if requested
		ModelExportZipper.zipIfRequested(exportTask);
	}

	/**
	 * Export the transition function/matrix.
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public void exportTransitions(File file, ModelExportOptions exportOptions) throws PrismException
	{
		exportModel(ModelExportTask.fromOptions(file, exportOptions));
	}

	/**
	 * Export the state rewards for one reward structure.
	 * @param r Index of reward structure to export (0-indexed)
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public void exportStateRewards(int r, File file, ModelExportOptions exportOptions) throws PrismException
	{
		try {
			model.exportStateRewardsToFile(r, file, exportOptions);
		} catch (FileNotFoundException e) {
			throw new PrismException("Could not open file \"" + file.getName() + "\" for output");
		}
		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Export the transition rewards for one reward structure.
	 * @param r Index of reward structure to export (0-indexed)
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public void exportTransRewards(int r, File file, ModelExportOptions exportOptions) throws PrismException
	{
		try {
			model.exportTransRewardsToFile(r, file, exportOptions);
		} catch (FileNotFoundException e) {
			throw new PrismException("Could not open file \"" + file.getName() + "\" for output");
		}
		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Export the set of states.
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public void exportStates(File file, ModelExportOptions exportOptions) throws PrismException
	{
		try (PrismLog out = getPrismLogForFile(file, exportOptions.getAppendToFile())) {
			model.exportStates(out, exportOptions);
		}
		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Export a set of labels and the states that satisfy them.
	 * @param labelNames The name of each label
	 * @param file File to export to (if null, print to the log instead)
	 * @param exportOptions The options for export
	 */
	public void exportLabels(List<String> labelNames, File file, ModelExportOptions exportOptions) throws PrismException
	{
		// Convert labels to BDDs
		int numLabels = labelNames.size();
		JDDNode labels[] = new JDDNode[numLabels];
		for (int i = 0; i < numLabels; i++) {
			labels[i] = checkExpressionDD(new ExpressionLabel(labelNames.get(i)), model.getReach().copy());
		}

		// Export them using the MTBDD engine
		String matlabVarName = "l";
		String labelNamesArr[] = labelNames.toArray(new String[labelNames.size()]);
		try {
			PrismMTBDD.ExportLabels(labels, labelNamesArr, matlabVarName, allDDRowVars, odd, PrismNative.getExportType(exportOptions), (file != null) ? file.getPath() : null, exportOptions.getAppendToFile(), exportOptions.getPrintHeaders() ? "# Labels\n" : null);
		} catch (FileNotFoundException e) {
			throw new PrismException("Could not open file \"" + file.getName() + "\" for output");
		}

		// Derefs
		for (int i = 0; i < numLabels; i++) {
			JDD.Deref(labels[i]);
		}

		ModelExportZipper.zipIfRequested(file, exportOptions);
	}

	/**
	 * Export the transition matrix to a Spy file.
	 * @param file File to export to
	 */
	public void exportTransitionsToSpyFile(File file) throws PrismException
	{
		// choose depth
		int depth = model.getAllDDRowVars().n();
		if (depth > 9)
			depth = 9;

		// get rid of non det vars if necessary
		JDDNode tmp = model.getTrans();
		JDD.Ref(tmp);
		if (model.getModelType() == ModelType.MDP) {
			tmp = JDD.MaxAbstract(tmp, ((NondetModel) model).getAllDDNondetVars());
		}

		// export to spy file
		JDD.ExportMatrixToSpyFile(tmp, model.getAllDDRowVars(), model.getAllDDColVars(), depth, file.getPath());
		JDD.Deref(tmp);
	}

	/**
	 * Compute the (bottom) strongly connected components or maximal end components of the model.
	 * @param type Which type of component (the model should be nondeterministic for the latter)
	 */
	public List<StateSet> computeComponents(ModelExportTask.ModelExportEntity type) throws PrismException
	{
		List<JDDNode> components;
		switch (type) {
			case SCCS:
			case BSCCS:
				SCCComputer sccComputer = SCCComputer.createSCCComputer(this, model);
				if (type == ModelExportTask.ModelExportEntity.SCCS) {
					sccComputer.computeSCCs();
					components = sccComputer.getSCCs();
					JDD.Deref(sccComputer.getNotInSCCs());
				} else {
					sccComputer.computeBSCCs();
					components = sccComputer.getBSCCs();
					JDD.Deref(sccComputer.getNotInBSCCs());
				}
				break;
			case MECS:
				ECComputer ecComputer = ECComputer.createECComputer(this, (NondetModel) model);
				ecComputer.computeMECStates();
				components = ecComputer.getMECStates();
				break;
			default:
				throw new PrismException("Cannot compute components of type " + type);
		}
		List<StateSet> sets = new ArrayList<>(components.size());
		for (JDDNode states : components) {
			sets.add(new StateListMTBDD(states, model));
		}
		return sets;
	}

	/**
	 * Compute steady-state probabilities (forwards) for the model.
	 * Only available for DTMCs and CTMCs.
	 * Optionally (if non-null), read in the initial probability distribution from a file.
	 * If null, start from initial state (or uniform distribution over multiple initial states).
	 * @param initDistFile Initial distribution (ignored if null)
	 */
	public StateVector computeSteadyStateProbabilities(File initDistFile) throws PrismException
	{
		throw new PrismNotSupportedException("Steady-state probabilities only computed for DTMCs/CTMCs");
	}

	/**
	 * Compute transient probabilities (forwards) for the model.
	 * Only available for DTMCs and CTMCs. For a DTMC, {@code time} is cast to an integer.
	 * Optionally (if non-null), read in the initial probability distribution from a file.
	 * If null, start from initial state (or uniform distribution over multiple initial states).
	 * @param time Time instant
	 * @param initDistFile Initial distribution (ignored if null)
	 */
	public StateVector computeTransientProbabilities(double time, File initDistFile) throws PrismException
	{
		throw new PrismNotSupportedException("Transient probabilities only computed for DTMCs/CTMCs");
	}

	/**
	 * Compute transient probabilities (forwards) for the model, from a given distribution,
	 * which should be one that was computed by the same engine for the same model.
	 * Only available for DTMCs and CTMCs. For a DTMC, {@code time} is cast to an integer.
	 * @param time Time instant (relative to the one of the initial distribution)
	 * @param initDist Initial distribution (this is used up, i.e., should not be used, or cleared, afterwards)
	 */
	public StateVector computeTransientProbabilities(double time, StateVector initDist) throws PrismException
	{
		throw new PrismNotSupportedException("Transient probabilities only computed for DTMCs/CTMCs");
	}
}

// ------------------------------------------------------------------------------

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

package pta;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import parser.ParserUtils;
import parser.Values;
import parser.VarList;
import parser.ast.ASTElement;
import parser.ast.Command;
import parser.ast.Declaration;
import parser.ast.DeclarationClock;
import parser.ast.DeclarationInt;
import parser.ast.DeclarationType;
import parser.ast.Expression;
import parser.ast.ExpressionAssignment;
import parser.ast.ExpressionBinaryOp;
import parser.ast.ExpressionConstant;
import parser.ast.ExpressionExists;
import parser.ast.ExpressionFilter;
import parser.ast.ExpressionFilter.FilterOperator;
import parser.ast.ExpressionForAll;
import parser.ast.ExpressionFormula;
import parser.ast.ExpressionFunc;
import parser.ast.ExpressionITE;
import parser.ast.ExpressionIdent;
import parser.ast.ExpressionLabel;
import parser.ast.ExpressionObs;
import parser.ast.ExpressionProb;
import parser.ast.ExpressionProp;
import parser.ast.ExpressionQuant;
import parser.ast.ExpressionReward;
import parser.ast.ExpressionSS;
import parser.ast.ExpressionStrategy;
import parser.ast.ExpressionTemporal;
import parser.ast.ExpressionUnaryOp;
import parser.ast.ExpressionVar;
import parser.ast.LabelList;
import parser.ast.Module;
import parser.ast.ModulesFile;
import parser.ast.Observable;
import parser.ast.PropertiesFile;
import parser.ast.Property;
import parser.ast.RewardStruct;
import parser.ast.RewardStructItem;
import parser.ast.SystemBrackets;
import parser.ast.SystemDefn;
import parser.ast.SystemInterleaved;
import parser.ast.SystemParallel;
import parser.ast.UpdateAnd;
import parser.ast.UpdateWeightedSum;
import parser.type.TypeBool;
import parser.type.TypeClock;
import parser.type.TypeInt;
import parser.visitor.ASTTraverse;
import parser.visitor.ASTTraverseModify;
import prism.ModelType;
import prism.PrismComponent;
import prism.PrismException;
import prism.PrismLangException;

/**
 * Class that converts a PRISM modelling language description
 * of a PTA into a PRISM model of a PTA, through digital clocks
 */
public class DigitalClocks extends PrismComponent
{
	// Constants from model
	private Values constantValues;
	// Variable list for model
	private VarList varList;
	// Maximum time bound from property (-1 if there are none)
	private int maxTimeBound = -1;

	// Flags + settings
	private boolean doScaling = true;

	// Object for computing max clock constraints
	private ComputeClockInformation cci;
	// String to be used for time action 
	private String timeAction;
	// Some invariant info
	private Expression allInVariants = null;

	// Translated model file
	private ModulesFile mf;
	// Translated properties file
	private PropertiesFile pf;
	// Translated property to check
	private Expression prop;

	/**
	 * Create a new DigitalClocks, inherit basic state from parent (unless null).
	 */
	public DigitalClocks(PrismComponent parent) throws PrismException
	{
		super(parent);
		mf = null;
		pf = null;
		prop = null;
	}

	/**
	 * Get translated model file.
	 */
	public ModulesFile getNewModulesFile()
	{
		return mf;
	}

	/**
	 * Get translated properties file.
	 */
	public PropertiesFile getNewPropertiesFile()
	{
		return pf;
	}

	/**
	 * Get translated property to check.
	 */
	public Expression getNewPropertyToCheck()
	{
		return prop;
	}

	/**
	 * Main method - translate.
	 */
	public void translate(ModulesFile modulesFile, PropertiesFile propertiesFile, Expression propertyToCheck) throws PrismException
	{
		mainLog.println("\nPerforming digital clocks translation...");

		// Store some info for global access
		constantValues = modulesFile.getConstantValues();
		if (propertiesFile != null ) {
			constantValues = new Values(constantValues, propertiesFile.getConstantValues());
		}
		varList = modulesFile.createVarList();

		// Expand any property references, so that their contents are also checked and translated
		propertyToCheck = (Expression) propertyToCheck.deepCopy().expandPropRefsAndLabels(propertiesFile, null);
		propertyToCheck.checkValid(modulesFile.getModelType());

		// Check that clocks are only used in the model in simple comparisons
		ASTElement ast = null;
		for (int i = 0; i < modulesFile.getNumModules() && ast == null; i++) {
			ast = findAnUnsupportedClockUse(modulesFile.getModule(i), null);
		}
		if (ast != null) {
			throw new PrismLangException("Clocks can only be compared directly to integers when using the digital clocks method", ast);
		}
		// For POPTAs, observables can be clocks but not otherwise refer to them,
		// since we would not see the clock constraints when the observables are used
		for (int i = 0; i < modulesFile.getNumObservables(); i++) {
			Expression def = modulesFile.getObservable(i).getDefinition();
			if (getClock(def) == null && findAClock(def, null) != null) {
				throw new PrismLangException("Definitions of observables cannot refer to clocks when using the digital clocks method", def);
			}
		}
		// Check that model does not contain any strict clock constraints
		ast = findAStrictClockConstraint(modulesFile, null);
		if (ast != null) {
			throw new PrismLangException("Strict clock constraints are not allowed when using the digital clocks method", ast);
		}
		// Check that model does not contain any diagonal clock constraints
		// (for now; should be able to relax this later)
		ast = findADiagonalClockConstraint(modulesFile, null);
		if (ast != null) {
			throw new PrismLangException("Diagonal clock constraints are not allowed when using the digital clocks method", ast);
		}
		// Check that invariants, which have to hold as time passes, cannot be false only between integer time points
		for (int i = 0; i < modulesFile.getNumModules(); i++) {
			Expression invar = modulesFile.getModule(i).getInvariant();
			if (invar != null && new ClockGaps(null).hasGaps(invar)) {
				throw new PrismLangException("Invariants that can change value between integer time points are not allowed when using the digital clocks method", invar);
			}
		}
		// Check for any references to clocks in rewards structures - not allowed.
		for (RewardStruct rs : modulesFile.getRewardStructs()) {
			rs.accept(new ASTTraverseModify()
			{
				public Object visit(ExpressionVar e) throws PrismLangException
				{
					if (e.getType() instanceof TypeClock) {
						throw new PrismLangException("Reward structures cannot contain references to clocks", e);
					} else {
						return e;
					}
				}
			});
		}
		// For POPTAs, clocks can only be reset to 0 (otherwise, observing their values at non-integer times can give more information)
		if (modulesFile.getModelType().partiallyObservable()) {
			modulesFile.accept(new ASTTraverse()
			{
				public void visitPost(ExpressionAssignment e) throws PrismLangException
				{
					if (e.getVarType() instanceof TypeClock && ParserUtils.findMaxForIntExpression(e.getValue(), varList, constantValues) != 0) {
						throw new PrismLangException("Clocks can only be reset to 0 when using the digital clocks method for POPTAs", e.getValue());
					}
				}
			});
		}
		// Check for any global clocks
		for (int v = 0; v < modulesFile.getNumGlobals(); v++) {
			modulesFile.getGlobal(v).accept(new ASTTraverse()
			{
				public void visitPost(Declaration e) throws PrismLangException
				{
					if (e.getDeclType() instanceof DeclarationClock) {
						throw new PrismLangException("Global clock variables are not allowed when using the digital clocks method", e);
					}
				}
			});
		}
		// Check that the property is suitable for checking with digital clocks
		if (propertyToCheck != null) {
			checkProperty(propertyToCheck, propertiesFile);
		}
		
		// Choose a new action label to represent time
		timeAction = "time";
		while (modulesFile.getSynchs().contains(timeAction)) {
			timeAction += "_";
		}

		// Extract information about clocks from the model
		cci = new ComputeClockInformation(modulesFile, propertiesFile, propertyToCheck);
		mainLog.println("Computed clock maximums: " + cci.getClockMaxs());
		if (doScaling) {
			mainLog.println("Computed GCD: " + cci.getScaleFactor());
		}
		
		// Take a copy of the whole model/properties file before translation
		mf = (ModulesFile) modulesFile.deepCopy();
		pf = (propertiesFile == null) ? null : (PropertiesFile) propertiesFile.deepCopy();
		prop = (Expression) propertyToCheck.deepCopy();

		// Change the model type
		mf.setModelTypeInFile(modulesFile.getModelType() == ModelType.PTA ? ModelType.MDP : ModelType.POMDP);

		// Change all clock variable declarations to bounded integers
		mf = (ModulesFile) mf.accept(new ASTTraverseModify()
		{
			public Object visit(Declaration e) throws PrismLangException
			{
				if (e.getDeclType() instanceof DeclarationClock) {
					int cMax = cci.getScaledClockMax(e.getName());
					if (cMax < 0) {
						throw new PrismLangException("Clock " + e.getName() + " is unbounded since there are no references to it in the model");
					}
					DeclarationType declType = new DeclarationInt(Expression.Int(0), Expression.Int(cMax + 1));
					Declaration decl = new Declaration(e.getName(), declType);
					return decl;
				} else {
					return e;
				}
			}
		});

		// Add time command based on invariant for each module
		// Also build an "invariants" label, as we go
		allInVariants = null;
		mf = (ModulesFile) mf.accept(new ASTTraverseModify()
		{
			public Object visit(parser.ast.Module e) throws PrismLangException
			{
				// Get (clock) invariant for module; create default if none
				Expression invar = e.getInvariant();
				invar = (invar == null) ? Expression.True() : invar.deepCopy();
				// Collect invariant for "invariants" label
				if (!Expression.isTrue(invar)) {
					allInVariants = (allInVariants == null) ? invar.deepCopy() : Expression.And(allInVariants, invar.deepCopy());
				}
				// Replace all clocks x with x+1 in invariant
				invar = (Expression) invar.accept(new ASTTraverseModify()
				{
					public Object visit(ExpressionVar e) throws PrismLangException
					{
						if (e.getType() instanceof TypeClock) {
							return Expression.Plus(e, Expression.Int(1));
						} else {
							return e;
						}
					}
				});
				// Construct command representing progression of time
				Command timeCommand = new Command();
				timeCommand.setSynch(timeAction);
				// Guard comes from invariant
				timeCommand.setGuard(invar);
				// Update is constructed from clocks
				UpdateAnd up = new UpdateAnd();
				for (String x : cci.getClocksForModule(e.getName())) {
					// Get clock max value
					int cMax = cci.getScaledClockMax(x);
					// Build expression min(x+1,cMax)
					ExpressionFunc expr = new ExpressionFunc("min");
					expr.addOperand(Expression.Plus(new ExpressionVar(x, TypeInt.getInstance()), Expression.Int(1)));
					expr.addOperand(Expression.Int(cMax + 1));
					// Add to update
					up.addOperand(new ExpressionAssignment(new ExpressionIdent(x), expr));
				}
				UpdateWeightedSum ups = new UpdateWeightedSum();
				ups.addTerm(Expression.Double(1.0), up.getNumOperands() == 1 ? up.getOperand(0) : up);
				timeCommand.setUpdate(ups);
				e.addCommand(timeCommand);
				// Finally, remove invariant info
				e.setInvariant(null);
				// Return modified module
				return e;
			}
		});
		// If there are system...endsystem constructs, make sure that all modules synchronise on time
		// (for alphabetised parallel composition, this is already the case)
		mf = (ModulesFile) mf.accept(new ASTTraverseModify()
		{
			public Object visit(SystemInterleaved e) throws PrismLangException
			{
				super.visit(e);
				SystemDefn sys = e.getOperand(0);
				for (int i = 1; i < e.getNumOperands(); i++) {
					// (brackets are needed since the new operator binds more tightly)
					SystemParallel par = new SystemParallel(new SystemBrackets(sys), new SystemBrackets(e.getOperand(i)));
					par.addAction(timeAction);
					sys = par;
				}
				return sys;
			}

			public Object visit(SystemParallel e) throws PrismLangException
			{
				super.visit(e);
				e.addAction(timeAction);
				return e;
			}
		});
		// If there is an init...endinit construct, add that all clocks are initially 0, since they are now just integers
		if (mf.getInitialStates() != null) {
			Expression init = Expression.Parenth(mf.getInitialStates());
			for (int i = 0; i < modulesFile.getNumModules(); i++) {
				for (String x : cci.getClocksForModule(modulesFile.getModule(i).getName())) {
					init = Expression.And(init, new ExpressionBinaryOp(ExpressionBinaryOp.EQ, new ExpressionVar(x, TypeInt.getInstance()), Expression.Int(0)));
				}
			}
			mf.setInitialStates(init);
		}
		// Add "invariants" label
		mf.getLabelList().addLabel(new ExpressionIdent("invariants"), allInVariants == null ? Expression.True() : allInVariants);

		// Change the type of any clock variable references to int
		// and scale the variable appropriately, if required
		// (in both model and properties list)
		ASTTraverseModify asttm = new ASTTraverseModify()
		{
			// Resets
			// (as before, the values assigned are not visited)
			public Object visit(ExpressionAssignment e) throws PrismLangException
			{
				ExpressionFunc exprFunc;
				if (e.getVarType() instanceof TypeClock) {
					// Don't actually need to set the type here since
					// will be done in subsequent call to tidyUp() but do it anyway.
					e.setVarType(TypeInt.getInstance());
					// Scaling is done with division here, rather than multiplying clock like elsewhere
					if (cci.getScaleFactor() > 1) {
						exprFunc = new ExpressionFunc("floor");
						exprFunc.addOperand(Expression.Divide(e.getValue(), Expression.Int(cci.getScaleFactor())));
						e.setValue((Expression) exprFunc.simplify());
					}
				}
				return e;
			}

			// Variable accesses
			public Object visit(ExpressionVar e) throws PrismLangException
			{
				if (e.getType() instanceof TypeClock) {
					e.setType(TypeInt.getInstance());
					if (!doScaling || cci.getScaleFactor() == 1)
						return e;
					return Expression.Times(e, Expression.Int(cci.getScaleFactor()));
				}
				return e;
			}
		};
		mf = (ModulesFile) mf.accept(asttm);
		if (pf != null) {
			pf = (PropertiesFile) pf.accept(asttm);
		}
		prop = (Expression) prop.accept(asttm);

		// Change state rewards in reward structures to use time action)
		// (transition rewards can be left unchanged)
		// Note: only cumulative (F) properties supported currently.
		for (RewardStruct rs : mf.getRewardStructs()) {
			int n = rs.getNumItems();
			for (int i = 0; i < n; i++) {
				RewardStructItem rsi = rs.getRewardStructItem(i);
				// Convert state rewards
				if (!rsi.isTransitionReward()) {
					// Scale reward by clock GCD
					Expression rew = rsi.getReward().deepCopy();
					if (cci.getScaleFactor() > 1) {
						rew = Expression.Times(rew, Expression.Int(cci.getScaleFactor()));
					}
					rsi = new RewardStructItem(timeAction, rsi.getStates().deepCopy(), rew);
					rs.setRewardStructItem(i, rsi);
				}
			}
		}

		// If we are checking a time bounded property... 
		if (maxTimeBound != -1) {
			
			int scaledTimeBound = maxTimeBound / cci.getScaleFactor();
			
			// First add a timer to the model
			
			// Create names for module/variable for timer
			String timerModuleName = "timer";
			while (mf.getModuleIndex(timerModuleName) != -1) {
				timerModuleName = "_" + timerModuleName;
			}
			String timerVarName = "timer";
			while (mf.isIdentUsed(timerVarName) || (pf != null && pf.isIdentUsed(timerVarName))) {
				timerVarName = "_" + timerVarName;
			}
			// Store (maximum) time bound as a constant
			String timeboundName = "T";
			while (mf.isIdentUsed(timeboundName) || (pf != null && pf.isIdentUsed(timeboundName))) {
				timeboundName = "_" + timeboundName;
			}
			mf.getConstantList().addConstant(new ExpressionIdent(timeboundName), Expression.Int(scaledTimeBound), TypeInt.getInstance());
			// Create module/variable
			Module timerModule = new Module(timerModuleName);
			DeclarationType timerDeclType = new DeclarationInt(Expression.Int(0),
					Expression.Plus(new ExpressionConstant(timeboundName, TypeInt.getInstance()), Expression.Int(1)));
			Declaration timerDecl = new Declaration(timerVarName, timerDeclType);
			timerModule.addDeclaration(timerDecl);
			// Construct command representing progression of time
			Command timeCommand = new Command();
			timeCommand.setSynch(timeAction);
			timeCommand.setGuard(Expression.True());
			// Construct update
			// Build expression min(timer+1,timerMax)
			ExpressionFunc exprMin = new ExpressionFunc("min");
			exprMin.addOperand(Expression.Plus(new ExpressionVar(timerVarName, TypeInt.getInstance()), Expression.Int(1)));
			exprMin.addOperand(Expression.Plus(new ExpressionConstant(timeboundName, TypeInt.getInstance()), Expression.Literal(1)));
			// Add to update
			UpdateWeightedSum ups = new UpdateWeightedSum();
			ups.addTerm(Expression.Double(1.0), new ExpressionAssignment(new ExpressionIdent(timerVarName), exprMin));
			timeCommand.setUpdate(ups);
			timerModule.addCommand(timeCommand);
			// Finally add module to model
			mf.addModule(timerModule);
			// The timer is initially 0 (only needed for an init...endinit construct)
			if (mf.getInitialStates() != null) {
				Expression timerInit = new ExpressionBinaryOp(ExpressionBinaryOp.EQ, new ExpressionVar(timerVarName, TypeInt.getInstance()), Expression.Int(0));
				mf.setInitialStates(Expression.And(mf.getInitialStates(), timerInit));
			}
			// For POPTAs, the variable needs to be observable
			if (modulesFile.getModelType().partiallyObservable()) {
				mf.addObservableDefinition(new Observable(timerVarName, new ExpressionVar(timerVarName, TypeInt.getInstance())));
			}
			
			// Then modify the property
			
			// Push each time bound (timer <= bound) into the target of its operator
			String timerVarNameFinal = timerVarName;
			prop.accept(new ASTTraverseModify()
			{
				public Object visit(ExpressionTemporal e) throws PrismLangException
				{
					super.visit(e);
					if (e.getUpperBound() != null) {
						int bound = e.getUpperBound().evaluateInt(constantValues) / cci.getScaleFactor();
						Expression timerRef = new ExpressionVar(timerVarNameFinal, TypeInt.getInstance());
						Expression boundNew = new ExpressionBinaryOp(ExpressionBinaryOp.LE, timerRef, Expression.Int(bound));
						e.setUpperBound(null);
						e.setOperand2(Expression.And(Expression.Parenth(e.getOperand2()), boundNew));
					}
					return e;
				}
			});
		}

		// Re-do type checking, indexing, etc. on the model/properties
		mf.tidyUp();
		if (pf != null) {
			pf.setModelInfo(mf);
			pf.tidyUp();
		}
		prop.findAllVars(mf.getVarNames(), mf.getVarTypes());
		// Copy across undefined constants since these get lost in the call to tidyUp()
		mf.setSomeUndefinedConstants(modulesFile.getUndefinedEvaluateContext());
		pf.setSomeUndefinedConstants(propertiesFile.getUndefinedEvaluateContext());
	}

	/**
	 * Check that a property is checkable with the digital clocks method.
	 * Throw an explanatory exception if not.
	 * Optionally, an enclosing PropertiesFile is provided, to look up
	 * property/label references. Can be null.
	 */
	public void checkProperty(Expression propertyToCheck, PropertiesFile propertiesFile) throws PrismLangException
	{
		// Labels can be from either the model or the properties file
		LabelList labelList = (propertiesFile == null) ? null : propertiesFile.getCombinedLabelList();

		// LTL not handled (look in any P operators)
		try {
			propertyToCheck.accept(new ASTTraverse()
			{
				public void visitPost(ExpressionProb e) throws PrismLangException
				{
					if (!e.getExpression().isSimplePathFormula()) {
						throw new PrismLangException("The digital clocks method does not support LTL properties");
					}
				}
			});
		} catch (PrismLangException e) {
			e.setASTElement(propertyToCheck);
			throw e;
		}

		// Check for unsupported path operators (next-step has no clear meaning when time passes)
		propertyToCheck.accept(new ASTTraverse()
		{
			public void visitPost(ExpressionTemporal e) throws PrismLangException
			{
				if (e.getOperator() == ExpressionTemporal.P_X) {
					throw new PrismLangException("The digital clocks method does not support the X operator", e);
				}
				if (e.hasDiscount()) {
					throw new PrismLangException("The digital clocks method does not support discounting", e);
				}
			}
		});

		// Bounded properties: check allowable, and store the maximum time bound
		maxTimeBound = -1;
		try {
			propertyToCheck.accept(new TimeBoundAndFilterCheck(labelList));
		} catch (PrismLangException e) {
			e.setASTElement(propertyToCheck);
			throw e;
		}

		// Check that there are no nested probabilistic operators
		if (propertyToCheck.computeProbNesting(propertiesFile) > 1) {
			throw new PrismLangException("Nested P/R operators are not allowed when using the digital clocks method", propertyToCheck);
		}

		// Check that clocks are only used in simple comparisons
		ASTElement ast = findAnUnsupportedClockUse(propertyToCheck, labelList);
		if (ast != null) {
			throw new PrismLangException("Clocks can only be compared directly to integers when using the digital clocks method", ast);
		}

		// Check for nested A/E operators (P/R are checked above) and use of the "init" label in path formulas. This means that all clocks are 0
		// (as is the extra timer, for time bounds), so it is a clock constraint, but not a useful one
		propertyToCheck.accept(new PathFormulaTraverse()
		{
			public void visitPathFormula(Expression e, Expression formula, boolean negated) throws PrismLangException
			{
				if (containsOperator(formula)) {
					throw new PrismLangException("Nested operators are not allowed when using the digital clocks method", e);
				}
				formula.accept(new ASTTraverse()
				{
					public void visitPost(ExpressionLabel e) throws PrismLangException
					{
						if (e.getName().equals("init")) {
							throw new PrismLangException("The \"init\" label is not allowed in path formulas when using the digital clocks method", e);
						}
						int i = (labelList == null) ? -1 : labelList.getLabelIndex(e.getName());
						if (i != -1) labelList.getLabel(i).accept(this);
					}
				});
			}
		});

		// Check for presence of strict clock constraints
		ast = findAStrictClockConstraint(propertyToCheck, labelList);
		if (ast instanceof ExpressionQuant || ast instanceof ExpressionForAll) {
			throw new PrismLangException("Clock constraints whose negation is strict are not allowed for minimum probabilities or maximum rewards when using the digital clocks method", ast);
		} else if (ast != null) {
			throw new PrismLangException("Strict clock constraints are not allowed when using the digital clocks method", ast);
		}
		// Check for presence of clock constraints that need to be checked between integer time points
		ast = findAClockConstraintWithGaps(propertyToCheck, labelList);
		if (ast != null) {
			throw new PrismLangException("Clock constraints that can change value between integer time points are not allowed here when using the digital clocks method", ast);
		}
		// Check for presence of diagonal clock constraints
		// (for now; should be able to relax this later)
		ast = findADiagonalClockConstraint(propertyToCheck, labelList);
		if (ast != null) {
			throw new PrismLangException("Diagonal clock constraints are not allowed when using the digital clocks method", ast);
		}
	}

	/**
	 * Get the clock variable that an expression comprises, ignoring any parentheses. Return null if it is not a clock.
	 */
	private static ExpressionVar getClock(Expression e)
	{
		if (Expression.isParenth(e)) {
			return getClock(((ExpressionUnaryOp) e).getOperand());
		}
		if (e instanceof ExpressionFormula && ((ExpressionFormula) e).getDefinition() != null) {
			return getClock(((ExpressionFormula) e).getDefinition());
		}
		return e instanceof ExpressionVar && e.getType() instanceof TypeClock ? (ExpressionVar) e : null;
	}

	/**
	 * Look for a use of a clock other than as an operand of a comparison, e.g., max(x,1)<=2 or (b?x:0)>=1.
	 * If found return the offending element. Else, return null.
	 * The meaning of all other clock constraints (when they are strict, etc.) and their constants are known.
	 * Optionally, pass in a LabelList to look up labels (can be null).
	 */
	public ASTElement findAnUnsupportedClockUse(ASTElement ast, LabelList labelList) throws PrismLangException
	{
		try {
			ast.accept(new ASTTraverse()
			{
				public Object visit(ExpressionBinaryOp e) throws PrismLangException
				{
					boolean relOp = ExpressionBinaryOp.isRelOp(e.getOperator());
					if (!relOp || getClock(e.getOperand1()) == null) e.getOperand1().accept(this);
					if (!relOp || getClock(e.getOperand2()) == null) e.getOperand2().accept(this);
					return null;
				}

				public void visitPost(ExpressionVar e) throws PrismLangException
				{
					if (e.getType() instanceof TypeClock) {
						throw new PrismLangException("Found one", e);
					}
				}

				public void visitPost(ExpressionObs e) throws PrismLangException
				{
					if (e.getType() instanceof TypeClock) {
						throw new PrismLangException("Found one", e);
					}
				}

				// Recurse on labels
				public void visitPost(ExpressionLabel e) throws PrismLangException
				{
					int i = (labelList == null) ? -1 : labelList.getLabelIndex(e.getName());
					if (i != -1) labelList.getLabel(i).accept(this);
				}
			});
		} catch (PrismLangException e) {
			return e.getASTElement();
		}
		return null;
	}

	/**
	 * Look for a strict clock constraint. If found return the offending element. Else, return null.
	 * Optionally, pass in a LabelList to look up labels (can be null).
	 * In guards, invariants and path formulas, this includes constraints that are only strict
	 * because of where they appear, e.g., !(x>=2) or x>=2 => s=1, and those that are not closed, e.g., x!=2.
	 * For path formulas whose negation matters (see {@link PathFormulaTraverse}), constraints are treated as negated.
	 * If this is why a constraint is strict, the offending element returned is the enclosing operator (P, R or A).
	 * Elsewhere (e.g., in filters), just the operators < and > are looked for.
	 */
	public ASTElement findAStrictClockConstraint(ASTElement ast, LabelList labelList) throws PrismLangException
	{
		try {
			ASTTraverse astt = new PathFormulaTraverse()
			{
				// Are we tracking whether subexpressions are negated?
				private boolean tracking = false;
				// Is the current subexpression in a positive and/or a negated position?
				private boolean pos = true;
				private boolean neg = false;
				// The innermost expression that changed the position
				private Expression changer = null;
				// What to report if a clock is found (null if the current comparison is not strict)
				private Expression strict = null;

				// Visit an operand of e whose position differs from that of e
				private void visitOperand(Expression e, Expression operand, boolean posNew, boolean negNew) throws PrismLangException
				{
					boolean posOld = pos, negOld = neg;
					Expression changerOld = changer;
					if (tracking) {
						pos = posNew;
						neg = negNew;
						changer = e;
					}
					operand.accept(this);
					pos = posOld;
					neg = negOld;
					changer = changerOld;
				}

				// Skip labels in models: what is allowed depends on the property where they are used
				public Object visit(LabelList e) throws PrismLangException
				{
					return null;
				}

				// Guards and invariants
				public void visitPre(Module e) throws PrismLangException
				{
					tracking = true;
				}

				public void visitPost(Module e) throws PrismLangException
				{
					tracking = false;
				}

				// Path formulas
				public void visitPathFormula(Expression e, Expression formula, boolean negated) throws PrismLangException
				{
					boolean trackingOld = tracking;
					tracking = true;
					visitOperand(e, formula, !negated, negated);
					tracking = trackingOld;
				}

				public Object visit(ExpressionUnaryOp e) throws PrismLangException
				{
					if (e.getOperator() == ExpressionUnaryOp.NOT) {
						visitOperand(e, e.getOperand(), neg, pos);
						return null;
					}
					return super.visit(e);
				}

				public Object visit(ExpressionITE e) throws PrismLangException
				{
					visitOperand(e, e.getOperand1(), true, true);
					e.getOperand2().accept(this);
					e.getOperand3().accept(this);
					return null;
				}

				public Object visit(ExpressionBinaryOp e) throws PrismLangException
				{
					int op = e.getOperator();
					if (op == ExpressionBinaryOp.IMPLIES) {
						visitOperand(e, e.getOperand1(), neg, pos);
						e.getOperand2().accept(this);
						return null;
					}
					if (op == ExpressionBinaryOp.IFF) {
						visitOperand(e, e.getOperand1(), true, true);
						visitOperand(e, e.getOperand2(), true, true);
						return null;
					}
					if (!ExpressionBinaryOp.isRelOp(op)) {
						return super.visit(e);
					}
					// Comparison: any clock in the operands (except within a nested comparison) is an error if this is strict
					Expression strictOld = strict;
					strict = null;
					if (pos && (op == ExpressionBinaryOp.LT || op == ExpressionBinaryOp.GT || (tracking && op == ExpressionBinaryOp.NE))) {
						strict = e;
					} else if (neg && (op == ExpressionBinaryOp.LE || op == ExpressionBinaryOp.GE || op == ExpressionBinaryOp.EQ)) {
						strict = changer;
					}
					// For equality of Booleans, operands can be in either position
					visitOperand(e, e.getOperand1(), true, true);
					visitOperand(e, e.getOperand2(), true, true);
					strict = strictOld;
					return null;
				}

				public void visitPost(ExpressionVar e) throws PrismLangException
				{
					if (strict != null && e.getType() instanceof TypeClock) {
						throw new PrismLangException("Found one", strict);
					}
				}

				// Recurse on labels
				public void visitPost(ExpressionLabel e) throws PrismLangException
				{
					if (labelList != null) {
						int i = labelList.getLabelIndex(e.getName());
						if (i != -1) {
							labelList.getLabel(i).accept(this);
						}
					}
				}
			};
			ast.accept(astt);
		} catch (PrismLangException e) {
			return e.getASTElement();
		}
		return null;
	}

	/**
	 * Look for a clock constraint in a path formula that has to hold for a period of time, but could be false
	 * between two consecutive integer time points and true at both, e.g., x<=0|x>=1 in G (x<=0|x>=1).
	 * If found return the offending element. Else, return null.
	 * This assumes that there are no strict clock constraints (see {@link #findAStrictClockConstraint}).
	 * Optionally, pass in a LabelList to look up labels (can be null).
	 */
	public ASTElement findAClockConstraintWithGaps(ASTElement ast, LabelList labelList) throws PrismLangException
	{
		try {
			ast.accept(new PathFormulaTraverse()
			{
				public void visitPathFormula(Expression e, Expression formula, boolean negated) throws PrismLangException
				{
					new ClockGaps(labelList).check(formula, negated);
				}
			});
		} catch (PrismLangException e) {
			return e.getASTElement();
		}
		return null;
	}

	/**
	 * Look for a diagonal clock constraint. If found return the offending element. Else, return null.
	 * Optionally, pass in a LabelList to look up labels (can be null).
	 */
	public ASTElement findADiagonalClockConstraint(ASTElement ast, LabelList labelList) throws PrismLangException
	{
		try {
			ASTTraverse astt = new ASTTraverse()
			{
				// Skip labels in models: what is allowed depends on the property where they are used
				public Object visit(LabelList e) throws PrismLangException
				{
					return null;
				}

				// Clock constraints
				public void visitPost(ExpressionBinaryOp e) throws PrismLangException
				{
					if (e.getOperand1().getType() instanceof TypeClock) {
						if (e.getOperand2().getType() instanceof TypeClock) {
							throw new PrismLangException("Found one", e);
						}
					}
				}
				
				// Recurse on labels
				public void visitPost(ExpressionLabel e) throws PrismLangException
				{
					if (labelList != null) {
						int i = labelList.getLabelIndex(e.getName());
						if (i != -1) {
							labelList.getLabel(i).accept(this);
						}
					}
				}
			};
			ast.accept(astt);
		} catch (PrismLangException e) {
			return e.getASTElement();
		}
		return null;
	}

	/**
	 * Traversal that finds the path formulas in P, R, E and A operators, and whether it is them or their negation that matters.
	 * Digital clocks is correct if rounding the times in a path to integers preserves what an optimal strategy aims for.
	 * For maximum probabilities, this is to satisfy the formula. For minimum probabilities, it is to satisfy its negation.
	 * For the reward to reach a target, minimum values need the target to be satisfied. Maximum values need it to be avoided,
	 * but also need it to be reached at an integer time (otherwise too much reward is counted), so both cases are visited.
	 */
	abstract class PathFormulaTraverse extends ASTTraverse
	{
		// Do bounds, e.g., P>=0.5, need to hold for some strategy, not all of them? (as in multi(...) or <<*>>)
		private boolean exists = false;
		// Are min and max swapped in numerical queries, e.g., Pmax=? (as in <<>>)
		private boolean swapMinMax = false;

		/**
		 * Visit the path formula in operator e.
		 */
		public abstract void visitPathFormula(Expression e, Expression formula, boolean negated) throws PrismLangException;

		private boolean isMin(ExpressionQuant e)
		{
			if (e.getBound() == null) {
				return swapMinMax ? e.getRelOp().isMax() : e.getRelOp().isMin();
			}
			return exists ? e.getRelOp().isUpperBound() : e.getRelOp().isLowerBound();
		}

		private void visitQuant(ExpressionQuant e, boolean negated) throws PrismLangException
		{
			if (e.getExpression() != null) visitPathFormula(e, e.getExpression(), negated);
			if (e.getFilter() != null) e.getFilter().accept(this);
		}

		public Object visit(ExpressionProb e) throws PrismLangException
		{
			visitQuant(e, isMin(e));
			return null;
		}

		public Object visit(ExpressionReward e) throws PrismLangException
		{
			visitQuant(e, false);
			if (!isMin(e)) visitQuant(e, true);
			return null;
		}

		public Object visit(ExpressionExists e) throws PrismLangException
		{
			visitPathFormula(e, e.getExpression(), false);
			return null;
		}

		public Object visit(ExpressionForAll e) throws PrismLangException
		{
			visitPathFormula(e, e.getExpression(), true);
			return null;
		}

		public Object visit(ExpressionFunc e) throws PrismLangException
		{
			boolean existsOld = exists;
			exists |= e.getNameCode() == ExpressionFunc.MULTI;
			super.visit(e);
			exists = existsOld;
			return null;
		}

		public Object visit(ExpressionStrategy e) throws PrismLangException
		{
			boolean existsOld = exists;
			// An empty coalition negates the quantification
			exists = e.isThereExists() != (e.getCoalition() != null && e.getCoalition().isEmpty());
			boolean swapMinMaxOld = swapMinMax;
			swapMinMax = e.swapsMinMaxForSinglePlayer();
			super.visit(e);
			exists = existsOld;
			swapMinMax = swapMinMaxOld;
			return null;
		}
	}

	/**
	 * Class to check whether clock constraints in a path formula or invariant can be false between two consecutive integer time points,
	 * but true at both. While time passes from k to k+1, a (non-strict) upper bound on a clock keeps the value that it has at k+1,
	 * and a lower bound the value that it has at k. So a problem needs a disjunction of an upper and a lower bound.
	 */
	class ClockGaps
	{
		// Properties of a constraint (as bits): whether it has upper/lower bounds on clocks, and whether it can have gaps
		private static final int UPPER = 1;
		private static final int LOWER = 2;
		private static final int GAPS = 4;

		private LabelList labelList;

		public ClockGaps(LabelList labelList)
		{
			this.labelList = labelList;
		}

		/**
		 * Check a path formula, or its negation, throwing an exception (with the offending element) if there is a problem.
		 */
		public void check(Expression e, boolean negated) throws PrismLangException
		{
			info(e, negated);
		}

		/**
		 * Can a constraint (e.g., an invariant) be false between two consecutive integer time points, but true at both?
		 */
		public boolean hasGaps(Expression e) throws PrismLangException
		{
			return (info(e, false) & GAPS) != 0;
		}

		/** Info for a conjunction */
		private int and(int a, int b)
		{
			return a | b;
		}

		/** Info for a disjunction */
		private int or(int a, int b)
		{
			return a | b | ((overlap(a, b) || overlap(b, a)) ? GAPS : 0);
		}

		/** Does a have an upper bound and b a lower bound? */
		private boolean overlap(int a, int b)
		{
			return (a & UPPER) != 0 && (b & LOWER) != 0;
		}

		/** Check a constraint that has to hold for a period of time, until another one (or 0 if there is none) */
		private void checkHolds(Expression e, int holds, int until) throws PrismLangException
		{
			if ((holds & GAPS) != 0 || overlap(holds, until)) {
				throw new PrismLangException("Found one", e);
			}
		}

		/** Get info for an expression, or for its negation */
		private int info(Expression e, boolean neg) throws PrismLangException
		{
			if (e instanceof ExpressionFormula && ((ExpressionFormula) e).getDefinition() != null) {
				return info(((ExpressionFormula) e).getDefinition(), neg);
			}
			if (e instanceof ExpressionLabel && labelList != null) {
				int i = labelList.getLabelIndex(((ExpressionLabel) e).getName());
				return i == -1 ? 0 : info(labelList.getLabel(i), neg);
			}
			if (Expression.isParenth(e) || Expression.isNot(e)) {
				return info(((ExpressionUnaryOp) e).getOperand(), Expression.isNot(e) ? !neg : neg);
			}
			if (e instanceof ExpressionITE) {
				ExpressionITE ite = (ExpressionITE) e;
				// (!c | a) & (c | b), where a/b are negated if needed
				return and(or(info(ite.getOperand1(), true), info(ite.getOperand2(), neg)), or(info(ite.getOperand1(), false), info(ite.getOperand3(), neg)));
			}
			if (e instanceof ExpressionTemporal) {
				return infoTemporal((ExpressionTemporal) e, neg);
			}
			if (e instanceof ExpressionBinaryOp) {
				return infoBinaryOp((ExpressionBinaryOp) e, neg);
			}
			return infoOther(e);
		}

		private int infoBinaryOp(ExpressionBinaryOp e, boolean neg) throws PrismLangException
		{
			Expression e1 = e.getOperand1();
			Expression e2 = e.getOperand2();
			int op = e.getOperator();
			switch (op) {
			case ExpressionBinaryOp.AND:
				return neg ? or(info(e1, true), info(e2, true)) : and(info(e1, false), info(e2, false));
			case ExpressionBinaryOp.OR:
				return neg ? and(info(e1, true), info(e2, true)) : or(info(e1, false), info(e2, false));
			case ExpressionBinaryOp.IMPLIES:
				return neg ? and(info(e1, false), info(e2, true)) : or(info(e1, true), info(e2, false));
			}
			boolean ne = (op == ExpressionBinaryOp.NE) != neg;
			if (op == ExpressionBinaryOp.IFF || (ExpressionBinaryOp.isRelOp(op) && e1.getType() instanceof TypeBool)) {
				// (!a | b) & (a | !b), or (a | b) & (!a | !b)
				return and(or(info(e1, !ne), info(e2, false)), or(info(e1, ne), info(e2, true)));
			}
			// Clock constraint x~c or c~x
			boolean clock1 = getClock(e1) != null && infoOther(e2) == 0;
			boolean clock2 = getClock(e2) != null && infoOther(e1) == 0;
			if (clock1 || clock2) {
				switch (op) {
				case ExpressionBinaryOp.LE:
				case ExpressionBinaryOp.LT:
					return (clock1 != neg) ? UPPER : LOWER;
				case ExpressionBinaryOp.GE:
				case ExpressionBinaryOp.GT:
					return (clock1 != neg) ? LOWER : UPPER;
				case ExpressionBinaryOp.EQ:
				case ExpressionBinaryOp.NE:
					return ne ? or(UPPER, LOWER) : and(UPPER, LOWER);
				}
			}
			return infoOther(e);
		}

		private int infoTemporal(ExpressionTemporal e, boolean neg) throws PrismLangException
		{
			Expression e1 = e.getOperand1();
			Expression e2 = e.getOperand2();
			int i1 = e1 == null ? 0 : info(e1, neg);
			int i2 = e2 == null ? 0 : info(e2, neg);
			switch (e.getOperator()) {
			case ExpressionTemporal.P_F:
				// !(F b) = G !b
				if (neg) checkHolds(e2, i2, 0);
				break;
			case ExpressionTemporal.P_G:
				// !(G b) = F !b
				if (!neg) checkHolds(e2, i2, 0);
				break;
			case ExpressionTemporal.P_U:
				// !(a U b) = !a R !b
				if (neg) checkHolds(e2, i2, 0);
				else checkHolds(e1, i1, i2);
				break;
			case ExpressionTemporal.P_W:
				// !(a W b) = !b U (!a & !b)
				if (neg) checkHolds(e2, i2, and(i1, i2));
				else checkHolds(e1, i1, i2);
				break;
			case ExpressionTemporal.P_R:
				// !(a R b) = !a U !b
				if (neg) checkHolds(e1, i1, i2);
				else checkHolds(e2, i2, 0);
				break;
			}
			// If nested in another path formula, assume the worst
			return infoOther(e);
		}

		/** Info for anything else: assume the worst if there are any clocks */
		private int infoOther(Expression e) throws PrismLangException
		{
			boolean[] found = new boolean[1];
			e.accept(new ASTTraverse()
			{
				public void visitPost(ExpressionVar e) throws PrismLangException
				{
					found[0] |= e.getType() instanceof TypeClock;
				}

				public void visitPost(ExpressionLabel e) throws PrismLangException
				{
					int i = labelList == null ? -1 : labelList.getLabelIndex(e.getName());
					if (i != -1) labelList.getLabel(i).accept(this);
				}
			});
			return found[0] ? (UPPER | LOWER | GAPS) : 0;
		}
	}

	/**
	 * Traversal that checks that any time bounds in a property are supported, and stores the maximum one.
	 * Time is measured from the initial state, so bounds cannot be used later in a path.
	 * Also checks that filters are supported. The states reached at integer times may not be representative,
	 * so only the initial states are allowed if clocks or operators such as P are used, e.g., not filter(forall, x<=0|x>=1).
	 */
	class TimeBoundAndFilterCheck extends ASTTraverse
	{
		// Are we within a temporal operator?
		private boolean nested = false;
		// Are we within a reward operator that is not just for reachability?
		// (when a time bound is missed then affects the reward accumulated afterwards, which may not be preserved)
		private boolean inReward = false;
		private LabelList labelList;

		public TimeBoundAndFilterCheck(LabelList labelList)
		{
			this.labelList = labelList;
		}

		private void checkFilter(Expression e, Expression filterStates) throws PrismLangException
		{
			if (isInit(filterStates)) return;
			if (usesClocksOrOperators(e) || (filterStates != null && usesClocksOrOperators(filterStates))) {
				throw new PrismLangException("The digital clocks method only supports filters over the initial state if they use clocks or operators such as P");
			}
		}

		private boolean usesClocksOrOperators(Expression e) throws PrismLangException
		{
			return containsOperator(e) || findAClock(e, labelList) != null;
		}

		public Object visit(ExpressionFilter e) throws PrismLangException
		{
			checkFilter(e.getOperand(), e.getFilter());
			// The number of states reached also depends on the size of time steps
			FilterOperator op = e.getOperatorType();
			if (!isInit(e.getFilter()) && (op == FilterOperator.COUNT || op == FilterOperator.SUM || op == FilterOperator.AVG)) {
				throw new PrismLangException("The digital clocks method only supports " + e.getOperatorName() + " filters over the initial state");
			}
			return super.visit(e);
		}

		public Object visit(ExpressionProb e) throws PrismLangException
		{
			visitQuant(e);
			return null;
		}

		public Object visit(ExpressionReward e) throws PrismLangException
		{
			boolean inRewardOld = inReward;
			inReward = !Expression.isReach(e.getExpression());
			visitQuant(e);
			inReward = inRewardOld;
			return null;
		}

		private void visitQuant(ExpressionQuant e) throws PrismLangException
		{
			if (e.getExpression() == null) return;
			if (e.getFilter() != null) checkFilter(e, e.getFilter().getExpression());
			e.getExpression().accept(this);
		}

		public Object visit(ExpressionTemporal e) throws PrismLangException
		{
			if (e.getLowerBound() != null) {
				throw new PrismLangException("The digital clocks method does not yet support lower time bounds");
			}
			if (e.getUpperBound() != null) {
				if (!ExpressionTemporal.isFinally(e)) {
					throw new PrismLangException("The digital clocks method only supports time bounds on F");
				}
				// Like for clock constraints, F<T may not be preserved when times are rounded to integers
				// (it is in some cases, e.g., for a single probability, but not for rewards or multi-objective properties)
				if (e.upperBoundIsStrict()) {
					throw new PrismLangException("The digital clocks method does not support strict time bounds, only F<=T");
				}
				if (nested) {
					throw new PrismLangException("The digital clocks method does not support nested time bounds");
				}
				if (inReward) {
					throw new PrismLangException("The digital clocks method only supports time bounds for rewards of the form F<=T");
				}
				int bound = e.getUpperBound().evaluateInt(constantValues);
				if (bound < 0) {
					throw new PrismLangException("Negative bound in " + e);
				}
				maxTimeBound = Math.max(maxTimeBound, bound);
			}
			boolean nestedOld = nested;
			nested = true;
			super.visit(e);
			nested = nestedOld;
			return null;
		}
	}

	/** Does an expression contain a P, R, S, A or E operator? */
	private static boolean containsOperator(Expression expr) throws PrismLangException
	{
		boolean[] found = new boolean[1];
		expr.accept(new ASTTraverse()
		{
			public void visitPre(ExpressionProb e) { found[0] = true; }
			public void visitPre(ExpressionReward e) { found[0] = true; }
			public void visitPre(ExpressionSS e) { found[0] = true; }
			public void visitPre(ExpressionExists e) { found[0] = true; }
			public void visitPre(ExpressionForAll e) { found[0] = true; }
		});
		return found[0];
	}

	/** Find a reference to a clock (null if there are none). Labels are looked up, optionally, in a LabelList. */
	private static ASTElement findAClock(ASTElement ast, LabelList labelList) throws PrismLangException
	{
		ASTElement[] found = new ASTElement[1];
		ast.accept(new ASTTraverse()
		{
			public void visitPost(ExpressionVar e)
			{
				if (e.getType() instanceof TypeClock) found[0] = e;
			}

			public void visitPost(ExpressionObs e)
			{
				if (e.getType() instanceof TypeClock) found[0] = e;
			}

			public void visitPost(ExpressionLabel e) throws PrismLangException
			{
				int i = (labelList == null) ? -1 : labelList.getLabelIndex(e.getName());
				if (i != -1) labelList.getLabel(i).accept(this);
			}
		});
		return found[0];
	}

	/** Is this the set of states in a filter over just the initial states? */
	private static boolean isInit(Expression filterStates)
	{
		while (filterStates != null && Expression.isParenth(filterStates)) {
			filterStates = ((ExpressionUnaryOp) filterStates).getOperand();
		}
		return filterStates instanceof ExpressionLabel && ((ExpressionLabel) filterStates).getName().equals("init");
	}

	/**
	 * Class to extract information about clocks:
	 * - list of clocks for each module;
	 * - maximum value that each clock is compared against or set to;
	 * - g.c.d. of all integers used in clock comparisons or assignments.
	 */
	class ComputeClockInformation extends ASTTraverse
	{
		// Model/property info
		PropertiesFile propertiesFile = null;
		LabelList labelList = null;
		// Clock info
		private Map<String, List<String>> clockLists;
		private List<String> currentClockList;
		private Map<String, Integer> clockMaxs;
		private Set<Integer> allClockVals;
		private int scaleFactor;
		
		public ComputeClockInformation(ModulesFile modulesFile, PropertiesFile propertiesFile, Expression propertyToCheck) throws PrismLangException
		{
			// Extract some info needed for traversal 
			this.propertiesFile = propertiesFile;
			labelList = (propertiesFile == null) ? null : propertiesFile.getCombinedLabelList();
			// Set up storage
			clockLists = new HashMap<String, List<String>>();
			clockMaxs = new HashMap<String, Integer>();
			allClockVals = new HashSet<Integer>();
			// Traverse ModulesFile first (further storage created)
			// (including all labels, so that they are also correct in the translated model)
			modulesFile.accept(this);
			// Then property (but not whole property file, to maximise possible scaling)
			propertyToCheck.accept(this);
			// Finally, compute GCDs and scale factor
			scaleFactor = computeGCD(allClockVals);
		}

		private void updateMax(String clock, int val)
		{
			Integer i = clockMaxs.get(clock);
			if (i == null || val > i)
				clockMaxs.put(clock, val);
		}

		public List<String> getClocksForModule(String module)
		{
			List<String> list = clockLists.get(module);
			return (list == null) ? new ArrayList<String>() : list;
		}

		public int getClockMax(String clock)
		{
			Integer i = clockMaxs.get(clock);
			return (i == null) ? -1 : i;
		}

		public Map<String, Integer> getClockMaxs()
		{
			return clockMaxs;
		}

		/**
		 * Get the maximum value of a clock, scaled wrt. GCD (if required)
		 * @param clock
		 * @return
		 */
		public int getScaledClockMax(String clock)
		{
			Integer i = clockMaxs.get(clock);
			return (i == null) ? -1 : doScaling ? i / scaleFactor : i;
		}

		public int getScaleFactor()
		{
			return scaleFactor;
		}

		/**
		 * Compute greatest common divisor of several non-negative ints
		 */
		private int computeGCD(Iterable<Integer> ints)
		{
			int gcd = 0;
			for (int x : ints) {
				gcd = computeGCD(gcd, x);
			}
			if (gcd == 0) {
				// For the case where clock set is empty or all zeros
				gcd = 1;
			}
			return gcd;
		}

		/**
		 * Compute greatest common divisor of 2 non-negative ints
		 */
		private int computeGCD(int x, int y)
		{
			return (y == 0) ? x : computeGCD(y, x % y);
		}

		// AST traversal
		
		public void visitPre(parser.ast.Module e) throws PrismLangException
		{
			// Create new array to store clocks for this module
			currentClockList = new ArrayList<String>();
			clockLists.put(e.getName(), currentClockList);
		}

		public void visitPost(Declaration e) throws PrismLangException
		{
			// Detect clock variable and store info
			if (e.getDeclType() instanceof DeclarationClock) {
				currentClockList.add(e.getName());
			}
		}

		// Resets
		// (as before, the values assigned are not visited)
		public Object visit(ExpressionAssignment e) throws PrismLangException
		{
			Collection<Integer> allVals;
			if (e.getVarType() instanceof TypeClock) {
				String clock = e.getVarName();
				int maxVal = ParserUtils.findMaxForIntExpression(e.getValue(), varList, constantValues);
				updateMax(clock, maxVal);
				allVals = ParserUtils.findAllValsForIntExpression(e.getValue(), varList, constantValues);
				allClockVals.addAll(allVals);
			}
			return e;
		}

		// Clock constraints
		public void visitPost(ExpressionBinaryOp e) throws PrismLangException
		{
			// If this is a clock constraint, get and store max value
			// (only look at x ~ c or c ~ x)
			if (!ExpressionBinaryOp.isRelOp(e.getOperator())) return;
			ExpressionVar clock1 = getClock(e.getOperand1());
			ExpressionVar clock2 = getClock(e.getOperand2());
			if (clock1 != null && clock2 == null) {
				addConstraint(clock1.getName(), e.getOperand2());
			} else if (clock2 != null && clock1 == null) {
				addConstraint(clock2.getName(), e.getOperand1());
			}
		}

		private void addConstraint(String clock, Expression expr) throws PrismLangException
		{
			// Negative values can be ignored: a clock is always larger
			updateMax(clock, 0);
			for (int val : ParserUtils.findAllValsForIntExpression(expr, varList, constantValues)) {
				if (val > 0) {
					updateMax(clock, val);
					allClockVals.add(val);
				}
			}
		}

		// Time bounds in properties
		public void visitPost(ExpressionTemporal e) throws PrismLangException
		{
			// This is easier than for clock constraints since they must be constant
			// (so just evaluate directly)
			// We also don't care about the max value - this is done elsewhere;
			// we just want to make sure that the values is used to compute the GCD
			if (e.getLowerBound() != null) {
				allClockVals.add(e.getLowerBound().evaluateInt(constantValues));
			}
			if (e.getUpperBound() != null) {
				allClockVals.add(e.getUpperBound().evaluateInt(constantValues));
			}
		}
		
		// Recurse on labels
		public void visitPost(ExpressionLabel e) throws PrismLangException
		{
			if (labelList != null) {
				int i = labelList.getLabelIndex(e.getName());
				if (i != -1) {
					labelList.getLabel(i).accept(this);
				}
			}
		}
		
		// Recurse on property refs
		public void visitPost(ExpressionProp e) throws PrismLangException
		{
			// If possible, look up property and recurse
			if (propertiesFile != null) {
				Property prop = propertiesFile.lookUpPropertyObjectByName(e.getName());
				if (prop != null) {
					prop.accept(this);
				} else {
					throw new PrismLangException("Unknown property reference " + e, e);
				}
			}
		}
	}
}

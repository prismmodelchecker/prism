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

package parser.visitor;

import java.util.ArrayList;
import java.util.List;

import parser.ast.*;
import parser.type.*;
import prism.PrismLangException;

/**
 * Check for type-correctness and compute type.
 * Optionally pass in a PropertiesFile in order to find types of referenced properties.
 */
public class TypeCheck extends ASTTraverse
{
	private PropertiesFile propertiesFile = null;

	public TypeCheck()
	{
		this.propertiesFile = null;
	}

	public TypeCheck(PropertiesFile propertiesFile)
	{
		this.propertiesFile = propertiesFile;
	}

	public void visitPost(ModulesFile e) throws PrismLangException
	{
		if (e.getInitialStates() != null && !(e.getInitialStates().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: Initial states definition must be Boolean", e.getInitialStates());
		}
	}

	public void visitPost(Property e) throws PrismLangException
	{
		e.setType(e.getExpression().getType());
	}

	public void visitPost(FormulaList e) throws PrismLangException
	{
		// Formulas are defined at the text level and are type checked after
		// substitutions have been applied
	}

	public void visitPost(LabelList e) throws PrismLangException
	{
		int i, n;
		n = e.size();
		for (i = 0; i < n; i++) {
			if (!(e.getLabel(i).getType() instanceof TypeBool)) {
				throw new PrismLangException("Type error: Label \"" + e.getLabelName(i) + "\" is not Boolean", e.getLabel(i));
			}
		}
	}

	public void visitPost(ConstantList e) throws PrismLangException
	{
		int i, n;
		n = e.size();
		for (i = 0; i < n; i++) {
			if (e.getConstant(i) != null && !e.getConstantType(i).canCastTypeTo(e.getConstant(i).getType())) {
				throw new PrismLangException("Type mismatch in definition of constant \"" + e.getConstantName(i) + "\"", e.getConstant(i));
			}
		}
	}

	public void visitPost(Declaration e) throws PrismLangException
	{
		if (e.getStart() != null && !e.getType().canCastTypeTo(e.getStart().getType())) {
			throw new PrismLangException("Type error: Initial value of variable \"" + e.getName() + "\" does not match", e.getStart());
		}
	}

	public void visitPost(DeclarationInt e) throws PrismLangException
	{
		if (e.getLow() != null && !TypeInt.getInstance().canCastTypeTo(e.getLow().getType())) {
			throw new PrismLangException("Type error: Integer range lower bound \"" + e.getLow() + "\" is not an integer", e.getLow());
		}
		if (e.getHigh() != null && !TypeInt.getInstance().canCastTypeTo(e.getHigh().getType())) {
			throw new PrismLangException("Type error: Integer range upper bound \"" + e.getHigh() + "\" is not an integer", e.getHigh());
		}
	}

	public void visitPost(DeclarationArray e) throws PrismLangException
	{
		if (e.getLow() != null && !TypeInt.getInstance().canCastTypeTo(e.getLow().getType())) {
			throw new PrismLangException("Type error: Array lower bound \"" + e.getLow() + "\" is not an integer", e.getLow());
		}
		if (e.getHigh() != null && !TypeInt.getInstance().canCastTypeTo(e.getHigh().getType())) {
			throw new PrismLangException("Type error: Array upper bound \"" + e.getHigh() + "\" is not an integer", e.getHigh());
		}
	}

	public void visitPost(Command e) throws PrismLangException
	{
		if (!(e.getGuard().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: Guard is not Boolean", e.getGuard());
		}
	}

	public void visitPost(UpdateWeightedSum e) throws PrismLangException
	{
		int n = e.getNumTerms();
		for (int i = 0; i < n; i++) {
			if (e.getWeight(i) != null) {
				checkWeightType(e.getWeight(i));
			}
		}
	}

	public void visitPost(UpdateConditional e) throws PrismLangException
	{
		checkNotDistribution(e.getCondition());
		if (!(e.getCondition().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: condition of ? operator is not Boolean", e.getCondition());
		}
	}

	public void visitPost(ExpressionTuple e) throws PrismLangException
	{
		List<Type> types = new ArrayList<>();
		for (Expression c : e.getComponents()) {
			if (c.getType() instanceof TypeDistribution) {
				throw new PrismLangException("Type error: tuples cannot contain distributions (use & for a product of distributions)", c);
			}
			if (c.getType() instanceof TypeTuple) {
				throw new PrismLangException("Type error: tuples cannot be nested", c);
			}
			types.add(c.getType());
		}
		e.setType(new TypeTuple(types));
	}

	public void visitPost(ExpressionTupleAssignment e) throws PrismLangException
	{
		Type valueType = TypeDistribution.valueType(e.getValue().getType());
		int n = e.getNumVars();
		if (!(valueType instanceof TypeTuple) || ((TypeTuple) valueType).getNumComponents() != n) {
			throw new PrismLangException("Type error in update to (" + varNames(e) + "): the value must be a tuple with " + n + " components, or a distribution over them", e.getValue());
		}
		for (int i = 0; i < n; i++) {
			Type varType = e.getVarType(i);
			if (varType instanceof TypeClock) {
				throw new PrismLangException("Clocks cannot be assigned in a tuple assignment", e.getVar(i));
			}
			if (!varType.canCastTypeTo(((TypeTuple) valueType).getComponentType(i))) {
				throw new PrismLangException("Type error in update to variable \"" + e.getVarName(i) + "\"", e.getValue());
			}
		}
	}

	public void visitPost(ExpressionWeighted e) throws PrismLangException
	{
		// Weights are probabilities/rates/intervals
		// and the values are all of the same type, or all numerical
		// (or are distributions over them, i.e., distributions can be nested)
		Type type = null;
		int n = e.getNumTerms();
		for (int i = 0; i < n; i++) {
			checkWeightType(e.getWeight(i));
			Type typeVal = TypeDistribution.valueType(e.getValue(i).getType());
			type = type == null ? typeVal : joinTypes(type, typeVal);
			if (type == null) {
				throw new PrismLangException("Type error: values in distribution have incompatible types", e.getValue(i));
			}
		}
		e.setType(new TypeDistribution(type));
	}

	public void visitPost(ExpressionAssignment e) throws PrismLangException
	{
		Type varType = e.getVarType();
		Expression value = e.getValue();
		// Updates to non-clocks
		if (!(varType instanceof TypeClock)) {
			if (!varType.canCastTypeTo(TypeDistribution.valueType(value.getType()))) {
				throw new PrismLangException("Type error in update to variable \"" + e.getVarName() + "\"", value);
			}
		}
		// Updates to clocks
		else {
			if (!(value.getType().equals(TypeInt.getInstance())))
				throw new PrismLangException("Clocks can only be reset to constant integer values", e);
			if (!(value.isConstant()))
				throw new PrismLangException("Clocks can only be reset to constant integer values", e);
		}
	}

	public void visitPost(RewardStructItem e) throws PrismLangException
	{
		if (!(e.getStates().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error in reward struct item: guard must be Boolean", e.getStates());
		}
		if (!TypeDouble.getInstance().canCastTypeTo(e.getReward().getType())) {
			throw new PrismLangException("Type error in reward struct item: value must be an int or double", e.getReward());
		}
	}

	public void visitPost(ExpressionTemporal e) throws PrismLangException
	{
		Type type;
		if (e.getLowerBound() != null && !TypeDouble.getInstance().canCastTypeTo(e.getLowerBound().getType())) {
			throw new PrismLangException("Type error: Lower bound in " + e.getOperatorSymbol() + " operator must be an int or double", e.getLowerBound());
		}
		if (e.getUpperBound() != null && !TypeDouble.getInstance().canCastTypeTo(e.getUpperBound().getType())) {
			throw new PrismLangException("Type error: Upper bound in " + e.getOperatorSymbol() + " operator must be an int or double", e.getUpperBound());
		}
		if (e.getDiscount() != null && !TypeDouble.getInstance().canCastTypeTo(e.getDiscount().getType())) {
			throw new PrismLangException("Type error: Discount factor in " + e.getOperatorSymbol() + " operator must be an int or double", e.getDiscount());
		}
		switch (e.getOperator()) {
		case ExpressionTemporal.P_X:
		case ExpressionTemporal.P_U:
		case ExpressionTemporal.P_F:
		case ExpressionTemporal.P_G:
		case ExpressionTemporal.P_W:
		case ExpressionTemporal.P_R:
			if (e.getOperand1() != null) {
				type = e.getOperand1().getType();
				if (!(type instanceof TypeBool) && !(type instanceof TypePathBool))
					throw new PrismLangException("Type error: Argument of " + e.getOperatorSymbol() + " operator is not Boolean", e.getOperand1());
			}
			if (e.getOperand2() != null) {
				type = e.getOperand2().getType();
				if (!(type instanceof TypeBool) && !(type instanceof TypePathBool))
					throw new PrismLangException("Type error: Argument of " + e.getOperatorSymbol() + " operator is not Boolean", e.getOperand2());
			}
			e.setType(TypePathBool.getInstance());
			break;
		case ExpressionTemporal.R_C:
		case ExpressionTemporal.R_I:
		case ExpressionTemporal.R_S:
			e.setType(TypePathDouble.getInstance());
			break;
		}
	}

	public void visitPost(ExpressionITE e) throws PrismLangException
	{
		Type t1 = e.getOperand1().getType();
		Type t2 = e.getOperand2().getType();
		Type t3 = e.getOperand3().getType();

		checkNotDistribution(e.getOperand1());
		if (!(t1 instanceof TypeBool)) {
			throw new PrismLangException("Type error: condition of ? operator is not Boolean", e.getOperand1());
		}
		// Distributions and tuples: if either operand is a distribution, so is the result
		if (t2 instanceof TypeDistribution || t3 instanceof TypeDistribution || t2 instanceof TypeTuple || t3 instanceof TypeTuple) {
			Type t = joinTypes(TypeDistribution.valueType(t2), TypeDistribution.valueType(t3));
			if (t == null) {
				throw new PrismLangException("Type error: types for then/else operands of ? operator must match", e);
			}
			e.setType(t2 instanceof TypeDistribution || t3 instanceof TypeDistribution ? new TypeDistribution(t) : t);
			return;
		}
		if (!(t2.canCastTypeTo(t3) || t3.canCastTypeTo(t2))) {
			throw new PrismLangException("Type error: types for then/else operands of ? operator must match", e);
		}

		if (t2 instanceof TypeBool)
			e.setType(TypeBool.getInstance());
		else if (t2 instanceof TypeInt && t3 instanceof TypeInt)
			e.setType(TypeInt.getInstance());
		else
			e.setType(TypeDouble.getInstance());
	}

	public void visitPost(ExpressionBinaryOp e) throws PrismLangException
	{
		Type t1 = e.getOperand1().getType();
		if (t1 == null)
			e.getOperand1().getType();
		Type t2 = e.getOperand2().getType();
		boolean ok;

		// & is also the (independent) product of two distributions
		if (e.getOperator() == ExpressionBinaryOp.AND && (t1 instanceof TypeDistribution || t2 instanceof TypeDistribution)) {
			if (!(t1 instanceof TypeDistribution && t2 instanceof TypeDistribution)) {
				Expression other = t1 instanceof TypeDistribution ? e.getOperand2() : e.getOperand1();
				throw new PrismLangException("Type error: & cannot combine a distribution with a value (for a fixed value v, use the distribution (1:v))", other);
			}
			e.setType(TypeDistribution.product((TypeDistribution) t1, (TypeDistribution) t2));
			return;
		}
		checkNotDistribution(e.getOperand1());
		checkNotDistribution(e.getOperand2());

		switch (e.getOperator()) {
		case ExpressionBinaryOp.IMPLIES:
		case ExpressionBinaryOp.IFF:
		case ExpressionBinaryOp.OR:
		case ExpressionBinaryOp.AND:
			if (!(t1 instanceof TypeBool) && !(t1 instanceof TypePathBool)) {
				throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " applied to non-Boolean expression", e.getOperand1());
			}
			if (!(t2 instanceof TypeBool) && !(t2 instanceof TypePathBool)) {
				throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " applied to non-Boolean expression", e.getOperand2());
			}
			e.setType(t1 instanceof TypePathBool || t2 instanceof TypePathBool ? TypePathBool.getInstance() : TypeBool.getInstance());
			break;
		case ExpressionBinaryOp.EQ:
		case ExpressionBinaryOp.NE:
			ok = false;
			// equality of booleans
			if (t1 instanceof TypeBool && t2 instanceof TypeBool) {
				ok = true;
			}
			// equality of ints/doubles
			else if ((t1 instanceof TypeInt || t1 instanceof TypeDouble) && (t2 instanceof TypeInt || t2 instanceof TypeDouble)) {
				ok = true;
			}
			// equality of clocks against clocks/integers
			// (and int/int - but this is already covered above)
			else if ((t1 instanceof TypeInt || t1 instanceof TypeClock) && (t2 instanceof TypeInt || t2 instanceof TypeClock)) {
				ok = true;
			}
			if (!ok) {
				if (t1.equals(t2))
					throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " cannot compare " + t1 + "s", e);
				else
					throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " cannot compare " + t1 + " and " + t2, e);
			}
			e.setType(TypeBool.getInstance());
			break;
		case ExpressionBinaryOp.GT:
		case ExpressionBinaryOp.GE:
		case ExpressionBinaryOp.LT:
		case ExpressionBinaryOp.LE:
			ok = false;
			// comparison of ints/doubles
			if ((t1 instanceof TypeInt || t1 instanceof TypeDouble) && (t2 instanceof TypeInt || t2 instanceof TypeDouble)) {
				ok = true;
			}
			// equality of clocks against clocks/integers
			// (and int/int - but this is already covered above)
			else if ((t1 instanceof TypeInt || t1 instanceof TypeClock) && (t2 instanceof TypeInt || t2 instanceof TypeClock)) {
				ok = true;
			}
			if (!ok) {
				if (t1.equals(t2))
					throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " cannot compare " + t1 + "s", e);
				else
					throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " cannot compare " + t1 + " and " + t2, e);
			}
			e.setType(TypeBool.getInstance());
			break;
		case ExpressionBinaryOp.PLUS:
		case ExpressionBinaryOp.MINUS:
		case ExpressionBinaryOp.TIMES:
		case ExpressionBinaryOp.POW:
			if (!(t1 instanceof TypeInt || t1 instanceof TypeDouble)) {
				throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " can only be applied to ints or doubles", e.getOperand1());
			}
			if (!(t2 instanceof TypeInt || t2 instanceof TypeDouble)) {
				throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " can only be applied to ints or doubles", e.getOperand2());
			}
			e.setType(t1 instanceof TypeDouble || t2 instanceof TypeDouble ? TypeDouble.getInstance() : TypeInt.getInstance());
			break;
		case ExpressionBinaryOp.DIVIDE:
			if (!(t1 instanceof TypeInt || t1 instanceof TypeDouble)) {
				throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " can only be applied to ints or doubles", e.getOperand1());
			}
			if (!(t2 instanceof TypeInt || t2 instanceof TypeDouble)) {
				throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " can only be applied to ints or doubles", e.getOperand2());
			}
			e.setType(TypeDouble.getInstance());
			break;
		}
	}

	public void visitPost(ExpressionUnaryOp e) throws PrismLangException
	{
		Type t = e.getOperand().getType();

		if (e.getOperator() != ExpressionUnaryOp.PARENTH) {
			checkNotDistribution(e.getOperand());
		}
		switch (e.getOperator()) {
		case ExpressionUnaryOp.NOT:
			if (!(t instanceof TypeBool) && !(t instanceof TypePathBool)) {
				throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " applied to non-Boolean expression", e.getOperand());
			}
			e.setType(t);
			break;
		case ExpressionUnaryOp.MINUS:
			if (!(t instanceof TypeInt || t instanceof TypeDouble)) {
				throw new PrismLangException("Type error: " + e.getOperatorSymbol() + " can only be applied to ints or doubles", e.getOperand());
			}
			e.setType(t);
			break;
		case ExpressionUnaryOp.PARENTH:
			e.setType(t);
			break;
		}
	}

	public void visitPost(ExpressionFunc e) throws PrismLangException
	{
		int i, n;
		Type types[];

		// Ranges [a..b] are only allowed as the argument of unif (and have no type)
		n = e.getNumOperands();
		for (i = 0; i < n; i++) {
			if (e.getOperand(i) instanceof ExpressionRange && e.getNameCode() != ExpressionFunc.UNIF) {
				throw new PrismLangException("Type error: a range is only allowed as the argument of unif", e.getOperand(i));
			}
		}

		// Get types of operands
		types = new Type[n];
		for (i = 0; i < n; i++) {
			checkNotDistribution(e.getOperand(i));
			types[i] = e.getOperand(i).getType();
			if (types[i] instanceof TypeTuple) {
				throw new PrismLangException("Type error: a tuple is not allowed as an argument to function \"" + e.getName() + "\"", e.getOperand(i));
			}
		}

		// Check types of operands are ok
		switch (e.getNameCode()) {
		case ExpressionFunc.MIN:
		case ExpressionFunc.MAX:
		case ExpressionFunc.FLOOR:
		case ExpressionFunc.CEIL:
		case ExpressionFunc.ROUND:
		case ExpressionFunc.POW:
		case ExpressionFunc.LOG:
			// All operands must be ints or doubles
			for (i = 0; i < n; i++) {
				if (types[i] instanceof TypeBool) {
					throw new PrismLangException("Type error: Boolean argument not allowed as argument to function \"" + e.getName() + "\"", e.getOperand(i));
				}
				if (types[i] instanceof TypePathBool || types[i] instanceof TypePathDouble) {
					throw new PrismLangException("Type error: Path formula not allowed as argument to function \"" + e.getName() + "\"", e.getOperand(i));
				}
			}
			break;
		case ExpressionFunc.MOD:
			// All operands must be ints
			for (i = 0; i < n; i++) {
				if (!(types[i] instanceof TypeInt)) {
					throw new PrismLangException("Type error: non-integer argument to  function \"" + e.getName() + "\"", e.getOperand(i));
				}
			}
			break;
		case ExpressionFunc.MULTI:
			// All operands must be booleans or doubles, and doubles must come first.
			boolean seenBoolean = false;
			for (i = 0; i < n; i++) {
				if (!(types[i] instanceof TypeBool || types[i] instanceof TypeDouble)) {
					throw new PrismLangException("Type error: non-Boolean/Double argument to  function \"" + e.getName()
							+ "\"", e.getOperand(i));
				}
				if (seenBoolean && types[i] instanceof TypeDouble) {
					throw new PrismLangException("Type error: in the function \"" + e.getName() + "\", any Double arguments must come before any Boolean arguments.");
				}
				if (types[i] instanceof TypeBool) {
					seenBoolean = true;
				}
			}
			break;
		case ExpressionFunc.UNIF:
			// The operand is a range, with integer bounds
			if (!(e.getOperand(0) instanceof ExpressionRange)) {
				throw new PrismLangException("Type error: the argument of unif must be a range [a..b]", e.getOperand(0));
			}
			ExpressionRange range = (ExpressionRange) e.getOperand(0);
			for (Expression bound : new Expression[] { range.getLow(), range.getHigh() }) {
				checkNotDistribution(bound);
				if (!(bound.getType() instanceof TypeInt)) {
					throw new PrismLangException("Type error: bounds of the range in unif must be integers", bound);
				}
			}
			break;
		default:
			throw new PrismLangException("Cannot type check unknown function", e);
		}

		// Determine type of this function
		switch (e.getNameCode()) {
		case ExpressionFunc.MIN:
		case ExpressionFunc.MAX:
			// int if all ints, double otherwise
			e.setType(TypeInt.getInstance());
			for (i = 0; i < n; i++) {
				if (types[i] instanceof TypeDouble) {
					e.setType(TypeDouble.getInstance());
					break;
				}
			}
			break;
		case ExpressionFunc.FLOOR:
		case ExpressionFunc.CEIL:
		case ExpressionFunc.ROUND:
		case ExpressionFunc.MOD:
			// Resulting type is always int
			e.setType(TypeInt.getInstance());
			break;
		case ExpressionFunc.UNIF:
			// Resulting type is a distribution over ints
			e.setType(new TypeDistribution(TypeInt.getInstance()));
			break;
		case ExpressionFunc.POW:
			// int if both ints, double otherwise
			e.setType(types[0] instanceof TypeDouble || types[1] instanceof TypeDouble ? TypeDouble.getInstance() : TypeInt.getInstance());
			break;
		case ExpressionFunc.LOG:
			// Resulting type is always double
			e.setType(TypeDouble.getInstance());
			break;
		case ExpressionFunc.MULTI:
			// Resulting type is always same as first arg
			if (types[0] instanceof TypeBool)
				e.setType(TypeBool.getInstance());
			else if (types.length == 1 || types[1] instanceof TypeBool) //in this case type[0] is TypeDouble
				e.setType(TypeDouble.getInstance());
			else
				e.setType(TypeVoid.getInstance());
			break;

		}
	}

	public void visitPost(ExpressionIdent e) throws PrismLangException
	{
		// Should never happpen
		throw new PrismLangException("Cannot determine type of unknown identifier", e);
	}

	public void visitPost(ExpressionLiteral e) throws PrismLangException
	{
		// Type already known
	}

	public void visitPost(ExpressionConstant e) throws PrismLangException
	{
		// Type already known
	}

	public void visitPost(ExpressionFormula e) throws PrismLangException
	{
		// This should have been defined or expanded by now.
		// If so, just set type to that of the definition; otherwise error
		if (e.getDefinition() != null)
			e.setType(e.getDefinition().getType());
		else
			throw new PrismLangException("Cannot determine type of formula", e);
	}

	public void visitPost(ExpressionVar e) throws PrismLangException
	{
		// Type already known
	}

	public void visitPost(ExpressionInterval e) throws PrismLangException
	{
		Type t1 = e.getOperand1().getType();
		Type t2 = e.getOperand2().getType();
		checkNotDistribution(e.getOperand1());
		checkNotDistribution(e.getOperand2());
		// Only intervals of intervals or doubles allowed
		if (!(t1 instanceof TypeInt || t1 instanceof TypeDouble)) {
			throw new PrismLangException("Type error: intervals can only of ints or doubles", e.getOperand1());
		}
		if (!(t2 instanceof TypeInt || t2 instanceof TypeDouble)) {
			throw new PrismLangException("Type error: intervals can only of ints or doubles", e.getOperand1());
		}
		// Interval of int only if both ints
		Type subType = t1 instanceof TypeDouble || t2 instanceof TypeDouble ? TypeDouble.getInstance() : TypeInt.getInstance();
		e.setType(TypeInterval.getInstance(subType));
	}

	public void visitPost(ExpressionProb e) throws PrismLangException
	{
		// Check prob bound
		if (e.getProb() != null && !TypeDouble.getInstance().canCastTypeTo(e.getProb().getType())) {
			throw new PrismLangException("Type error: P operator probability bound is not a double", e.getProb());
		}
		// Check filter
		if (e.getFilter() != null && !(e.getFilter().getExpression().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: P operator filter is not a Boolean", e.getFilter().getExpression());
		}
		// Need to to do this type check here because some info has been lost when converted to ExpressionFilter
		if (e.getProb() != null && e.getFilter() != null) {
			if (e.getFilter().minRequested() || e.getFilter().maxRequested()) {
				throw new PrismLangException("Type error: Cannot use min/max filters in Boolean-valued properties");
			}
		}
		// Check path operator
		// Note: need to allow (non-path) Boolean types too, since propositional formulae are also LTL
		if (!(e.getExpression().getType() instanceof TypePathBool || e.getExpression().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: Contents of P operator is not a path formula", e.getExpression());
		}
		// Set type
		e.setType(e.getProb() == null ? TypeDouble.getInstance() : TypeBool.getInstance());
	}

	public void visitPost(ExpressionReward e) throws PrismLangException
	{
		// Check reward struct ref(s)
		if (e.getRewardStructIndex() != null && e.getRewardStructIndex() instanceof Expression) {
			Expression rsi = (Expression) e.getRewardStructIndex();
			if (!(rsi.getType() instanceof TypeInt)) {
				throw new PrismLangException("Type error: Reward structure index must be string or integer", rsi);
			}
		}
		if (e.getRewardStructIndexDiv() != null && e.getRewardStructIndexDiv() instanceof Expression) {
			Expression rsi = (Expression) e.getRewardStructIndexDiv();
			if (!(rsi.getType() instanceof TypeInt)) {
				throw new PrismLangException("Type error: Reward structure index must be string or integer", rsi);
			}
		}
		// Check reward bound
		if (e.getReward() != null && !TypeDouble.getInstance().canCastTypeTo(e.getReward().getType())) {
			throw new PrismLangException("Type error: R operator reward bound is not a double", e.getReward());
		}
		// Check filter
		if (e.getFilter() != null && !(e.getFilter().getExpression().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: R operator filter is not a Boolean", e.getFilter().getExpression());
		}
		// Need to to do this type check here because some info has been lost when converted to ExpressionFilter
		if (e.getReward() != null && e.getFilter() != null) {
			if (e.getFilter().minRequested() || e.getFilter().maxRequested()) {
				throw new PrismLangException("Type error: Cannot use min/max filters in Boolean-valued properties");
			}
		}
		// Check argument
		Type typeArg = e.getExpression().getType();
		if (!(typeArg instanceof TypePathDouble || typeArg instanceof TypePathBool || typeArg instanceof TypeBool)) {
			throw new PrismLangException("Type error: Contents of R operator is invalid", e.getExpression());
		}
		// Set type
		e.setType(e.getReward() == null ? TypeDouble.getInstance() : TypeBool.getInstance());
	}

	public void visitPost(ExpressionSS e) throws PrismLangException
	{
		// Check probability bound
		if (e.getProb() != null && !TypeDouble.getInstance().canCastTypeTo(e.getProb().getType())) {
			throw new PrismLangException("Type error: S operator probability bound is not a double", e.getProb());
		}
		// Check filter
		if (e.getFilter() != null && !(e.getFilter().getExpression().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: S operator filter is not a Boolean", e.getFilter().getExpression());
		}
		// Need to to do this type check here because some info has been lost when converted to ExpressionFilter
		if (e.getProb() != null && e.getFilter() != null) {
			if (e.getFilter().minRequested() || e.getFilter().maxRequested()) {
				throw new PrismLangException("Type error: Cannot use min/max filters in Boolean-valued properties");
			}
		}
		// Check argument
		if (!(e.getExpression().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: Contents of S operator is not a Boolean-valued expression", e.getExpression());
		}
		// Set type
		e.setType(e.getProb() == null ? TypeDouble.getInstance() : TypeBool.getInstance());
	}

	public void visitPost(ExpressionExists e) throws PrismLangException
	{
		e.setType(TypeBool.getInstance());
	}

	public void visitPost(ExpressionForAll e) throws PrismLangException
	{
		e.setType(TypeBool.getInstance());
	}

	public void visitPost(ExpressionStrategy e) throws PrismLangException
	{
		// Get types of operands
		int n = e.getNumOperands();
		Type types[] = new Type[n];
		for (int i = 0; i < n; i++) {
			types[i] = e.getOperand(i).getType();
		}

		// Currently, resulting type is always same as first arg
		if (types[0] instanceof TypeBool)
			e.setType(TypeBool.getInstance());
		else if (types.length == 1 || types[1] instanceof TypeBool) //in this case type[0] is TypeDouble
			e.setType(TypeDouble.getInstance());
		else
			e.setType(TypeVoid.getInstance());
	}

	public void visitPost(ExpressionLabel e) throws PrismLangException
	{
		e.setType(TypeBool.getInstance());
	}

	public void visitPost(ExpressionObs e) throws PrismLangException
	{
		// Type should be already known
		if (e.getTypeIfDefined() == null) {
			throw new PrismLangException("Cannot determine type of observable", e);
		}
	}

	public void visitPost(ExpressionProp e) throws PrismLangException
	{
		// Recursively type check referenced property
		// (may not have been done yet, e.g. because that property appears later than the current one in a PropertiesFile)
		// (NB: recursive check not triggered in visit() method because PropertiesFile not available there)
		// However, if a PropertiesFile is not available *and* we have a type stored already, don't recompute
		// (in case typeCheck() is called by getType() later without passing a PropertieFile)
		if (propertiesFile == null) {
			if (e.getTypeIfDefined() == null)
				throw new PrismLangException("No properties file to look up type of property reference " + e);
		} else {
			Property prop = propertiesFile.lookUpPropertyObjectByName(e.getName());
			if (prop == null)
				throw new PrismLangException("Could not look up type of property reference " + e);
			// Notice we explicitly start a type check using the current TypeCheck class, rather than let
			// it be triggered by the subsequent call to getType() becase need to keep ref to PropertiesFile
			prop.accept(this);
			e.setType(prop.getType());
		}
	}

	public void visitPost(ExpressionFilter e) throws PrismLangException
	{
		// Get type of operand
		Type t = e.getOperand().getType();

		// Check filter is ok
		if (e.getFilter() != null && !(e.getFilter().getType() instanceof TypeBool)) {
			throw new PrismLangException("Type error: Second argument of filter is not a Boolean", e.getFilter());
		}

		// Check type of operands is ok
		switch (e.getOperatorType()) {
		case MIN:
		case MAX:
		case ARGMIN:
		case ARGMAX:
		case SUM:
		case AVG:
		case RANGE:
			if (t instanceof TypeBool) {
				throw new PrismLangException("Type error: Boolean argument not allowed as operand for filter of type \"" + e.getOperatorName() + "\"",
						e.getOperand());
			}
			if (t instanceof TypeVoid) {
				// e.g., complex results from multi-objective checking
				throw new PrismLangException("Type error: Void/complex arguments not allowed as operand for filter of type \"" + e.getOperatorName() + "\"",
						e.getOperand());
			}
			break;
		case COUNT:
		case FORALL:
		case EXISTS:
			if (!(t instanceof TypeBool)) {
				throw new PrismLangException("Type error: Operand for filter of type \"" + e.getOperatorName() + "\" must be Boolean", e.getOperand());
			}
			break;
		case FIRST:
		case PRINT:
		case PRINTALL:
		case STORE:
			if (t instanceof TypeVoid) {
				throw new PrismLangException("Type error: Void/complex arguments not allowed as operand for filter of type \"" + e.getOperatorName() + "\"",
						e.getOperand());
			}
			break;
		case STATE:
			// Anything goes, has special handling for TypeVoid (e.g., some multi-objective results)
			break;
		default:
			throw new PrismLangException("Cannot type check filter of unknown type", e);
		}

		// Determine type of this filter
		switch (e.getOperatorType()) {
		case MIN:
		case MAX:
		case SUM:
		case FIRST:
		case PRINT:
		case PRINTALL:
		case STORE:
		case STATE:
			e.setType(t);
			break;
		case RANGE:
			e.setType(TypeInterval.getInstance(t));
			break;
		case COUNT:
			e.setType(TypeInt.getInstance());
			break;
		case AVG:
			e.setType(TypeDouble.getInstance());
			break;
		case ARGMIN:
		case ARGMAX:
		case FORALL:
		case EXISTS:
			e.setType(TypeBool.getInstance());
			break;
		}
	}

	/**
	 * Check that an operand, where a value is expected, is not a distribution.
	 */
	private static void checkNotDistribution(Expression e) throws PrismLangException
	{
		if (e.getType() instanceof TypeDistribution) {
			throw new PrismLangException(Expression.MISPLACED_DISTRIBUTION, e);
		}
	}

	/**
	 * Check the type of a weight (probability, rate or interval) in a weighted sum.
	 */
	private static void checkWeightType(Expression w) throws PrismLangException
	{
		checkNotDistribution(w);
		Type typeProb = w.getType();
		boolean typeOK = TypeDouble.getInstance().canCastTypeTo(typeProb);
		typeOK |= typeProb instanceof TypeInterval && TypeDouble.getInstance().canCastTypeTo(((TypeInterval) typeProb).getSubType());
		if (!typeOK) {
			throw new PrismLangException("Type error: Update probability/rate cannot have type " + typeProb, w);
		}
	}

	private static String varNames(ExpressionTupleAssignment e)
	{
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < e.getNumVars(); i++) {
			sb.append(i > 0 ? "," : "").append(e.getVarName(i)).append("'");
		}
		return sb.toString();
	}

	/**
	 * The type of a value that can be either of type {@code t1} or of type {@code t2}
	 * (e.g. a term of a distribution, or a branch of ?:): the same type, double for two numerical types,
	 * and for tuples, component-wise. Returns null if there is none.
	 */
	private static Type joinTypes(Type t1, Type t2)
	{
		if (t1.equals(t2)) {
			return t1;
		}
		if (t1 instanceof TypeTuple && t2 instanceof TypeTuple) {
			TypeTuple tt1 = (TypeTuple) t1, tt2 = (TypeTuple) t2;
			if (tt1.getNumComponents() != tt2.getNumComponents()) {
				return null;
			}
			List<Type> types = new ArrayList<>();
			for (int i = 0; i < tt1.getNumComponents(); i++) {
				Type t = joinTypes(tt1.getComponentType(i), tt2.getComponentType(i));
				if (t == null) {
					return null;
				}
				types.add(t);
			}
			return new TypeTuple(types);
		}
		if (TypeDouble.getInstance().canCastTypeTo(t1) && TypeDouble.getInstance().canCastTypeTo(t2)) {
			return TypeDouble.getInstance();
		}
		return null;
	}
}

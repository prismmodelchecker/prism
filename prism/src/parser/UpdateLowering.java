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

package parser;

import java.util.ArrayList;
import java.util.List;

import parser.ast.ASTElement;
import parser.ast.Expression;
import parser.ast.ExpressionAssignment;
import parser.ast.ExpressionBinaryOp;
import parser.ast.ExpressionConstant;
import parser.ast.ExpressionFunc;
import parser.ast.ExpressionITE;
import parser.ast.ExpressionIdent;
import parser.ast.ExpressionLiteral;
import parser.ast.ExpressionTuple;
import parser.ast.ExpressionTupleAssignment;
import parser.ast.ExpressionUnaryOp;
import parser.ast.ExpressionVar;
import parser.ast.ExpressionWeighted;
import parser.ast.Update;
import parser.ast.UpdateAnd;
import parser.ast.UpdateConditional;
import parser.ast.UpdateElement;
import parser.ast.UpdateWeightedSum;
import parser.ast.ModulesFile;
import parser.ast.Updates;
import parser.visitor.ASTTraverse;
import parser.type.TypeInt;
import prism.PrismLangException;

/**
 * Lowering of the (new) update AST of a command ({@link ExpressionAssignment}, {@link UpdateAnd},
 * {@link UpdateWeightedSum}, {@link ExpressionWeighted}) to the (old) {@link Updates} representation,
 * i.e., a list of probabilities/rates, each with a conjunction of deterministic assignments.
 * <br><br>
 * This is temporary: it is used by the symbolic engines, which still use {@link Updates}
 * (the explicit engine and simulator use {@link FactoredUpdate}). Distributions in values and products ({@code &}) of distributions
 * are expanded (multiplying weights). Forms that cannot be expressed this way
 * (primed variables on right-hand sides, distributions inside other expressions, unif,
 * tuples and conditional updates) are reported as not supported (and PRISM switches
 * to the explicit engine for models that use them: see {@link ModulesFile#findUpdateNotSupportedSymbolically()}).
 */
public class UpdateLowering
{
	/**
	 * One case of a lowered update: a weight (null means 1) and a list of assignments.
	 */
	private static class Case
	{
		Expression weight;
		List<UpdateElement> elements;

		Case(Expression weight, List<UpdateElement> elements)
		{
			this.weight = weight;
			this.elements = elements;
		}
	}

	/**
	 * Lower the update of a command to an {@link Updates} object.
	 */
	public static Updates lower(Expression update) throws PrismLangException
	{
		List<Case> cases = lowerUpdate(update);
		Updates ups = new Updates();
		if (cases.size() == 1 && cases.get(0).weight == null) {
			ups.addUpdate(null, toUpdate(cases.get(0), update));
		} else {
			for (Case c : cases) {
				if (c.weight == null) {
					throw new PrismLangException("Missing probability/rate in update", update);
				}
				ups.addUpdate(c.weight, toUpdate(c, update));
			}
		}
		ups.setPosition(update);
		return ups;
	}

	/**
	 * Check whether the update of a command can be lowered to an {@link Updates} object,
	 * i.e., uses no primed variables on right-hand sides and no distributions inside other expressions.
	 */
	public static boolean canLower(Expression update)
	{
		try {
			lowerUpdate(update);
			return true;
		} catch (PrismLangException e) {
			return false;
		}
	}

	private static Update toUpdate(Case c, ASTElement pos)
	{
		Update up = new Update();
		for (UpdateElement ue : c.elements) {
			up.addElement(ue);
		}
		if (c.elements.isEmpty()) {
			up.setPosition(pos);
		} else {
			up.setPosition(c.elements.get(0));
			up.setEndLine(c.elements.get(c.elements.size() - 1).getEndLine());
			up.setEndColumn(c.elements.get(c.elements.size() - 1).getEndColumn());
		}
		return up;
	}

	private static List<Case> lowerUpdate(Expression update) throws PrismLangException
	{
		List<Case> cases = new ArrayList<>();
		if (update instanceof ExpressionAssignment) {
			ExpressionAssignment assign = (ExpressionAssignment) update;
			lowerAssignment(assign, assign.getValue(), null, cases);
		} else if (update instanceof UpdateAnd) {
			// Product: combine each case of each operand
			cases.add(new Case(null, new ArrayList<>()));
			for (Expression op : ((UpdateAnd) update).getOperands()) {
				List<Case> opCases = lowerUpdate(op);
				List<Case> newCases = new ArrayList<>();
				for (Case c : cases) {
					for (Case d : opCases) {
						List<UpdateElement> elements = new ArrayList<>(c.elements);
						elements.addAll(d.elements);
						newCases.add(new Case(multiply(c.weight, d.weight), elements));
					}
				}
				cases = newCases;
			}
		} else if (update instanceof UpdateWeightedSum) {
			// Sum: each case of each term, scaled by the term's weight
			UpdateWeightedSum sum = (UpdateWeightedSum) update;
			int n = sum.getNumTerms();
			for (int i = 0; i < n; i++) {
				Expression w = sum.getWeight(i);
				if (w == null) {
					throw new PrismLangException("Missing probability/rate in update", sum.getUpdate(i));
				}
				checkSupported(w);
				for (Case d : lowerUpdate(sum.getUpdate(i))) {
					cases.add(new Case(multiply(w, d.weight), d.elements));
				}
			}
		} else if (update instanceof UpdateConditional) {
			throw new PrismLangException("The symbolic engines do not support conditional updates", update);
		} else if (update instanceof ExpressionTupleAssignment) {
			throw new PrismLangException("The symbolic engines do not support tuple assignments", update);
		} else {
			throw new PrismLangException("Invalid update", update);
		}
		return cases;
	}

	/**
	 * Lower assignment {@code assign}, with value {@code value} (which may be a distribution),
	 * scaled by {@code weight} (null means 1), adding the cases to {@code cases}.
	 */
	private static void lowerAssignment(ExpressionAssignment assign, Expression value, Expression weight, List<Case> cases) throws PrismLangException
	{
		Expression unwrapped = unwrapParentheses(value);
		if (unwrapped instanceof ExpressionWeighted) {
			ExpressionWeighted distr = (ExpressionWeighted) unwrapped;
			int n = distr.getNumTerms();
			for (int i = 0; i < n; i++) {
				checkSupported(distr.getWeight(i));
				lowerAssignment(assign, distr.getValue(i), multiply(weight, distr.getWeight(i)), cases);
			}
		} else if (unwrapped instanceof ExpressionITE && Expression.containsDistribution(unwrapped)) {
			// Distributions in the branches of ?: (g ? d1 : d2): the weights of the cases
			// from each branch are multiplied by (g ? 1 : 0) or (g ? 0 : 1)
			ExpressionITE ite = (ExpressionITE) unwrapped;
			checkSupported(ite.getOperand1());
			lowerAssignment(assign, ite.getOperand2(), multiply(weight, indicator(ite.getOperand1(), true)), cases);
			lowerAssignment(assign, ite.getOperand3(), multiply(weight, indicator(ite.getOperand1(), false)), cases);
		} else {
			checkSupported(value);
			List<UpdateElement> elements = new ArrayList<>();
			UpdateElement ue = new UpdateElement(assign.getVar(), value);
			ue.setType(assign.getVarType());
			ue.setVarIndex(assign.getVarIndex());
			ue.setPosition(assign);
			elements.add(ue);
			cases.add(new Case(weight, elements));
		}
	}

	/**
	 * Check that an expression (a value or a weight) can be lowered,
	 * i.e., contains no distributions or primed variables.
	 */
	private static void checkSupported(Expression expr) throws PrismLangException
	{
		expr.accept(new ASTTraverse()
		{
			@Override
			public void visitPost(ExpressionWeighted e) throws PrismLangException
			{
				throw new PrismLangException("The symbolic engines do not support distributions inside other expressions in updates", e);
			}

			@Override
			public void visitPost(ExpressionFunc e) throws PrismLangException
			{
				if (e.getNameCode() == ExpressionFunc.UNIF)
					throw new PrismLangException("The symbolic engines do not support uniform distributions (unif)", e);
			}

			@Override
			public void visitPost(ExpressionTuple e) throws PrismLangException
			{
				throw new PrismLangException("The symbolic engines do not support tuples", e);
			}

			@Override
			public void visitPost(ExpressionIdent e) throws PrismLangException
			{
				if (e.getPrime()) {
					throw new PrismLangException("The symbolic engines do not support primed variables on the right-hand side of updates", e);
				}
			}

			@Override
			public void visitPost(ExpressionVar e) throws PrismLangException
			{
				if (e.getPrime()) {
					throw new PrismLangException("The symbolic engines do not support primed variables on the right-hand side of updates", e);
				}
			}
		});
	}

	/**
	 * Create the weight (g ? 1 : 0), or (g ? 0 : 1) if {@code positive} is false.
	 */
	private static Expression indicator(Expression g, boolean positive)
	{
		Expression ind = new ExpressionITE(g, new ExpressionLiteral(TypeInt.getInstance(), positive ? 1 : 0), new ExpressionLiteral(TypeInt.getInstance(), positive ? 0 : 1));
		ind.setType(TypeInt.getInstance());
		ind.setPosition(g);
		Expression par = Expression.Parenth(ind);
		par.setType(TypeInt.getInstance());
		par.setPosition(g);
		return par;
	}

		private static Expression unwrapParentheses(Expression expr)
	{
		while (expr instanceof ExpressionUnaryOp && ((ExpressionUnaryOp) expr).getOperator() == ExpressionUnaryOp.PARENTH) {
			expr = ((ExpressionUnaryOp) expr).getOperand();
		}
		return expr;
	}

	/**
	 * Multiply two weights (null means 1).
	 */
	private static Expression multiply(Expression w1, Expression w2)
	{
		if (w1 == null) {
			return w2;
		}
		if (w2 == null) {
			return w1;
		}
		Expression prod = new ExpressionBinaryOp(ExpressionBinaryOp.TIMES, bracket(w1), bracket(w2));
		prod.setPosition(w1, w2);
		return prod;
	}

	private static Expression bracket(Expression expr)
	{
		boolean atomic = expr instanceof ExpressionLiteral || expr instanceof ExpressionIdent || expr instanceof ExpressionConstant
				|| expr instanceof ExpressionFunc
				|| (expr instanceof ExpressionUnaryOp && ((ExpressionUnaryOp) expr).getOperator() == ExpressionUnaryOp.PARENTH);
		if (atomic) {
			return expr;
		}
		Expression par = Expression.Parenth(expr);
		par.setPosition(expr);
		return par;
	}
}

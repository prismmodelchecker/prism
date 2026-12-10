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

package parser.visitor;

import java.util.LinkedHashMap;
import java.util.Map;

import parser.Values;
import parser.ast.*;
import parser.type.TypeClock;
import prism.PrismLangException;

/**
 * Perform further  semantic checks on a ModulesFile (or parts of it)
 * that can only be done once values for (at least some) undefined constants have been defined.
 */
public class ModulesFileSemanticCheckAfterConstants extends ASTTraverse
{
	private ModulesFile modulesFile;

	public ModulesFileSemanticCheckAfterConstants(ModulesFile modulesFile)
	{
		setModulesFile(modulesFile);
	}

	public void setModulesFile(ModulesFile modulesFile)
	{
		this.modulesFile = modulesFile;
	}

	public void visitPost(Command e) throws PrismLangException
	{
		// Check that no variables are set twice in the same update
		// Currently, could do this *before* constants are defined,
		// but one day we might need to worry about e.g. array indices...
		findAssignedVars(e.getUpdate());
	}

	/**
	 * Find the variables assigned by an update (to the assignments that do it),
	 * checking that none is assigned twice in a product ({@code &}),
	 * i.e., twice in the same outcome.
	 */
	private Map<String, ExpressionIdent> findAssignedVars(Expression update) throws PrismLangException
	{
		Map<String, ExpressionIdent> vars = new LinkedHashMap<>();
		if (update instanceof ExpressionAssignment) {
			ExpressionAssignment assign = (ExpressionAssignment) update;
			vars.put(assign.getVarName(), assign.getVar());
		} else if (update instanceof ExpressionTupleAssignment) {
			ExpressionTupleAssignment assign = (ExpressionTupleAssignment) update;
			for (int i = 0; i < assign.getNumVars(); i++) {
				if (vars.containsKey(assign.getVarName(i))) {
					throw new PrismLangException("Variable \"" + assign.getVarName(i) + "\" is set twice in the same update", assign.getVar(i));
				}
				vars.put(assign.getVarName(i), assign.getVar(i));
			}
		} else if (update instanceof UpdateAnd) {
			for (Expression op : ((UpdateAnd) update).getOperands()) {
				for (Map.Entry<String, ExpressionIdent> entry : findAssignedVars(op).entrySet()) {
					if (vars.containsKey(entry.getKey())) {
						throw new PrismLangException("Variable \"" + entry.getKey() + "\" is set twice in the same update", entry.getValue());
					}
					vars.put(entry.getKey(), entry.getValue());
				}
			}
		} else if (update instanceof UpdateConditional) {
			// The two branches are different outcomes, so can assign the same variables
			UpdateConditional cond = (UpdateConditional) update;
			vars.putAll(findAssignedVars(cond.getThenUpdate()));
			vars.putAll(findAssignedVars(cond.getElseUpdate()));
		} else if (update instanceof UpdateWeightedSum) {
			// Different terms are different outcomes, so can assign the same variables
			UpdateWeightedSum sum = (UpdateWeightedSum) update;
			int n = sum.getNumTerms();
			for (int i = 0; i < n; i++) {
				vars.putAll(findAssignedVars(sum.getUpdate(i)));
			}
		}
		return vars;
	}

	public void visitPost(ExpressionAssignment e) throws PrismLangException
	{
		// Check that clocks are not reset to negative values
		// (if all constants needed to evaluate the reset are defined)
		if (modulesFile != null && e.getVarType() instanceof TypeClock) {
			Expression expr = e.getValue();
			Values constantValues = modulesFile.getConstantValues();
			boolean allDefined = constantValues != null && expr.getAllUndefinedConstantsRecursively(modulesFile.getConstantList(), null, null).stream().allMatch(constantValues::contains);
			if (allDefined && expr.evaluateInt(modulesFile.getEvaluateContext()) < 0) {
				throw new PrismLangException("Clocks cannot be reset to negative values", e);
			}
		}
	}
}

//==============================================================================
//	
//	Copyright (c) 2027-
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

package parser.visitor;

import java.util.List;

import parser.ast.ExpressionIdent;
import parser.ast.ExpressionVar;
import parser.type.Type;
import prism.PrismLangException;

/**
 * Update references to variables (see {@link FindAllVars}) in, e.g., a property that was
 * parsed for one model, so that it can be used for another one with different variables.
 * Variables are matched by name and type. Any others become unresolved identifiers again,
 * so it is only an error if they are actually used.
 */
public class ResolveVars extends ASTTraverseModify
{
	private List<String> varIdents;
	private List<Type> varTypes;

	public ResolveVars(List<String> varIdents, List<Type> varTypes)
	{
		this.varIdents = varIdents;
		this.varTypes = varTypes;
	}

	@Override
	public Object visit(ExpressionVar e) throws PrismLangException
	{
		int i = varIdents.indexOf(e.getName());
		if (i != -1 && varTypes.get(i).equals(e.getType())) {
			e.setIndex(i);
			return e;
		}
		ExpressionIdent ident = new ExpressionIdent(e.getName());
		ident.setPrime(e.getPrime());
		ident.setType(e.getType());
		ident.setPosition(e);
		return ident;
	}
}

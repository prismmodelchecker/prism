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

package symbolic.build;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import jdd.JDD;
import jdd.JDDNode;
import parser.ast.ASTElement;

/**
 * Collects the states in which errors occur when building a model symbolically
 * (e.g., a value out of the range of a variable, or invalid probabilities),
 * so that errors are only reported if such a state is reachable,
 * rather than as soon as they are found, for any state.
 * <br><br>
 * Errors are recorded relative to a <i>context</i>: a BDD (over row variables) of the states
 * in which the expression or update being translated is actually evaluated, e.g.,
 * the guard of a command, narrowed by the conditions of {@code ? :} and by nonzero weights.
 * This mirrors the (lazy) evaluation in the explicit engine. Errors in the selectors of updates
 * (weights, and ranges of uniform choices), which the explicit engine evaluates whatever the weight,
 * are recorded relative to a <i>selector context</i>, which is not narrowed by weights
 * (see {@link #pushWeightContext} and {@link #addSelector}).
 * <br><br>
 * Each error is also recorded with a description, used to report it if
 * explicit evaluation in a particular state does not give a more precise one.
 */
public class ErrorStates
{
	/**
	 * An error recorded by {@link ErrorStates#add}: its description, its position and its states.
	 */
	public static class Source
	{
		/** Description of the error, e.g., "Value out of range for variable x" */
		public final String description;
		/** AST element at which the error occurs (may be null) */
		public final ASTElement where;
		/** Is the set of states an over-approximation, i.e., does the error not occur in some of them? */
		public final boolean approximate;
		/** BDD of the states with this error */
		private JDDNode states;

		private Source(String description, ASTElement where, boolean approximate, JDDNode states)
		{
			this.description = description;
			this.where = where;
			this.approximate = approximate;
			this.states = states;
		}
	}

	/** The errors recorded so far */
	private List<Source> sources = new ArrayList<>();
	/** Stack of contexts (the top one is the current one) */
	private Deque<JDDNode> contexts = new ArrayDeque<>();
	/** Stack of selector contexts, i.e., not narrowed by weights (the top one is the current one) */
	private Deque<JDDNode> selectorContexts = new ArrayDeque<>();
	/** States of the errors recorded since the last call to {@link #takeStates()} */
	private JDDNode states;

	/**
	 * Create an empty collection of errors, with the context of all states.
	 */
	public ErrorStates()
	{
		contexts.push(JDD.Constant(1));
		selectorContexts.push(JDD.Constant(1));
		states = JDD.Constant(0);
	}

	/**
	 * Narrow the current context to the states in {@code dd},
	 * until the matching call to {@link #popContext()}.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>dd</i> ]
	 */
	public void pushContext(JDDNode dd)
	{
		contexts.push(JDD.And(contexts.peek().copy(), dd.copy()));
		selectorContexts.push(JDD.And(selectorContexts.peek().copy(), dd));
	}

	/**
	 * Narrow the current context (but not the selector context) to the states in {@code dd},
	 * where some weight is nonzero, until the matching call to {@link #popContext()}.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>dd</i> ]
	 */
	public void pushWeightContext(JDDNode dd)
	{
		contexts.push(JDD.And(contexts.peek().copy(), dd));
		selectorContexts.push(selectorContexts.peek().copy());
	}

	/**
	 * Restore the contexts in place before the last call to {@link #pushContext} or {@link #pushWeightContext}.
	 */
	public void popContext()
	{
		if (contexts.size() <= 1) {
			throw new IllegalStateException("No context to pop");
		}
		JDD.Deref(contexts.pop());
		JDD.Deref(selectorContexts.pop());
	}

	/**
	 * Get (a copy of) the current context.
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	public JDDNode getContext()
	{
		return contexts.peek().copy();
	}

	/**
	 * Record an error, which occurs in the states of {@code dd} that are in the current context.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>dd</i> ]
	 * @param dd BDD (over row variables) of states in which the error occurs
	 * @param description Description of the error
	 * @param where AST element at which the error occurs (may be null)
	 */
	public void add(JDDNode dd, String description, ASTElement where)
	{
		add(dd, description, where, false);
	}

	/**
	 * Record an error, which occurs in the states of {@code dd} that are in the current context,
	 * or, if {@code approximate}, in some of them.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>dd</i> ]
	 * @param dd BDD (over row variables) of states in which the error occurs
	 * @param description Description of the error
	 * @param where AST element at which the error occurs (may be null)
	 * @param approximate Whether the set of states is an over-approximation
	 */
	public void add(JDDNode dd, String description, ASTElement where, boolean approximate)
	{
		dd = JDD.And(dd, contexts.peek().copy());
		if (dd.equals(JDD.ZERO)) {
			JDD.Deref(dd);
			return;
		}
		states = JDD.Or(states, dd.copy());
		sources.add(new Source(description, where, approximate, dd));
	}

	/**
	 * Record an error in a selector of an update (a weight, or the range of a uniform choice),
	 * which occurs in the states of {@code dd} that are in the current selector context.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>dd</i> ]
	 * @param dd BDD (over row variables) of states in which the error occurs
	 * @param description Description of the error
	 * @param where AST element at which the error occurs (may be null)
	 */
	public void addSelector(JDDNode dd, String description, ASTElement where)
	{
		dd = JDD.And(dd, selectorContexts.peek().copy());
		if (dd.equals(JDD.ZERO)) {
			JDD.Deref(dd);
			return;
		}
		states = JDD.Or(states, dd.copy());
		sources.add(new Source(description, where, false, dd));
	}

	/**
	 * Record the description of an error, for states {@code dd} (in the current context),
	 * but not the states themselves (see {@link #takeStates()}): for errors whose states
	 * are only known later, e.g., after synchronisation, and are collected separately.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>dd</i> ]
	 * @param approximate Whether the set of states is an over-approximation
	 */
	public void addSource(JDDNode dd, String description, ASTElement where, boolean approximate)
	{
		dd = JDD.And(dd, contexts.peek().copy());
		if (dd.equals(JDD.ZERO)) {
			JDD.Deref(dd);
			return;
		}
		sources.add(new Source(description, where, approximate, dd));
	}

	/**
	 * Get the states of all errors recorded since the last call to this method
	 * (or since creation), and reset them to none.
	 * The errors themselves are kept (see {@link #findSource}).
	 * <br>[ REFS: <i>result</i>, DEREFS: <i>none</i> ]
	 */
	public JDDNode takeStates()
	{
		JDDNode result = states;
		states = JDD.Constant(0);
		return result;
	}

	/**
	 * Get the first recorded error that occurs in some state of {@code dd}, or null if none.
	 * Errors whose states are an over-approximation are only used if there are no others.
	 * <br>[ REFS: <i>none</i>, DEREFS: <i>none</i> ]
	 */
	public Source findSource(JDDNode dd)
	{
		Source approximate = null;
		for (Source source : sources) {
			if ((approximate == null || !source.approximate) && JDD.AreIntersecting(source.states, dd)) {
				if (!source.approximate) {
					return source;
				}
				approximate = source;
			}
		}
		return approximate;
	}

	/**
	 * Free all DDs.
	 */
	public void clear()
	{
		for (Source source : sources) {
			JDD.DerefNonNull(source.states);
			source.states = null;
		}
		sources.clear();
		while (!contexts.isEmpty()) {
			JDD.Deref(contexts.pop());
		}
		while (!selectorContexts.isEmpty()) {
			JDD.Deref(selectorContexts.pop());
		}
		JDD.DerefNonNull(states);
		states = null;
	}
}

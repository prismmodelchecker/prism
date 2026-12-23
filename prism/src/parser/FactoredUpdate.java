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
import java.util.BitSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import parser.ast.Command;
import parser.ast.Expression;
import parser.ast.ExpressionAssignment;
import parser.ast.ExpressionFunc;
import parser.ast.ExpressionITE;
import parser.ast.ExpressionLiteral;
import parser.ast.ExpressionRange;
import parser.ast.ExpressionTupleAssignment;
import parser.ast.ExpressionUnaryOp;
import parser.ast.ExpressionVar;
import parser.ast.ExpressionWeighted;
import parser.ast.UpdateAnd;
import parser.ast.UpdateConditional;
import parser.ast.UpdateWeightedSum;
import parser.type.TypeInt;
import parser.visitor.ASTTraverse;
import prism.ModelType;
import prism.PrismLangException;

/**
 * The update of a command, in a factored (sum-product) form, built once
 * (when a model is loaded) and then evaluated in each state (explicit engine, simulator)
 * or translated (symbolic engines):
 * <ul>
 * <li>{@link Sum}: a weighted sum (from weighted sums of updates, {@code p1:u1 + p2:u2},
 *     and from distributions in values, {@code x' = p1:e1 + p2:e2});</li>
 * <li>{@link Cond}: a choice between two parts, depending on a condition
 *     (from distributions in the branches of {@code ?:} in values, {@code x' = g ? (p1:e1 + p2:e2) : e3});</li>
 * <li>{@link Product}: a product of independent parts (from {@code u1 & u2}; empty for {@code true});</li>
 * <li>{@link Unif}: a uniform choice of the value of a variable from a range (from {@code x' = unif([a..b])});</li>
 * <li>{@link Leaf}: a deterministic assignment {@code x'=e}.</li>
 * </ul>
 * Weighted sums in values become sums of assignments, so the leaves are
 * {@link ExpressionAssignment}s whose values are plain expressions.
 * <br><br>
 * Primed variables ({@code x'}, the next value of {@code x}) may appear in values, and in the
 * weights and conditions (here, "selectors") of sums and conditionals. The assignments of a transition
 * are evaluated in an order that respects the dependencies between them
 * (see {@link #applyAssignments}). Cyclic dependencies between the operands of a product,
 * each taken as a whole, are errors, found when this is built and, for commands
 * that synchronise, by {@link #findCycle}.
 * For selectors that refer to primed variables, the factors of products are ordered so that
 * those variables are assigned first, and the variables must be assigned by the same command.
 */
public class FactoredUpdate
{
	/** A node of the factored form */
	public static abstract class Node
	{
		/**
		 * If this node is deterministic (a leaf, or a product of deterministic nodes),
		 * its list of assignments (computed once, not to be modified); otherwise null.
		 */
		public List<ExpressionAssignment> fixedAssignments = null;
		/** Indices of the variables assigned in this node */
		final BitSet assigned = new BitSet();
		/** Indices of the variables referred to primed in this node (values and selectors) */
		final BitSet primedReads = new BitSet();
		/** Indices of the variables referred to primed in selectors (weights, conditions) in this node */
		final BitSet selectorPrimedReads = new BitSet();

		/** Get the indices of the variables assigned in this node (not to be modified) */
		public BitSet getAssigned()
		{
			return assigned;
		}

		/** Get the indices of the variables referred to primed in this node, in values and selectors (not to be modified) */
		public BitSet getPrimedReads()
		{
			return primedReads;
		}

		/** Get the indices of the variables referred to primed in selectors (weights, conditions, ranges) in this node (not to be modified) */
		public BitSet getSelectorPrimedReads()
		{
			return selectorPrimedReads;
		}
	}

	/** A deterministic assignment x'=e */
	public static class Leaf extends Node
	{
		public final ExpressionAssignment assignment;

		public Leaf(ExpressionAssignment assignment)
		{
			this.assignment = assignment;
			fixedAssignments = Collections.singletonList(assignment);
			assigned.set(assignment.getVarIndex());
			primedReads.or(getPrimedVars(assignment.getValue()));
		}
	}

	/** A product of independent parts (empty for "true") */
	public static class Product extends Node
	{
		public final List<Node> factors;

		public Product(List<Node> factors)
		{
			this.factors = factors;
			List<ExpressionAssignment> fixed = new ArrayList<>();
			for (Node factor : factors) {
				if (fixed != null && factor.fixedAssignments != null) {
					fixed.addAll(factor.fixedAssignments);
				} else {
					fixed = null;
				}
				assigned.or(factor.assigned);
				primedReads.or(factor.primedReads);
				selectorPrimedReads.or(factor.selectorPrimedReads);
			}
			fixedAssignments = fixed == null ? null : Collections.unmodifiableList(fixed);
		}
	}

	/** A weighted sum (weights may be null, meaning 1) */
	public static class Sum extends Node
	{
		public final List<Expression> weights;
		public final List<Node> terms;
		/** Do any of the weights refer to primed variables? */
		public final boolean weightsPrimed;
		/** The weighted sum (of updates or values) that this was built from (for errors) */
		public final Expression source;
		/** Is this a distribution, from the value of an assignment, rather than a weighted sum of updates? */
		public final boolean isDistribution;
		/** Indices of the variables referred to primed in the weights */
		public final BitSet weightReads = new BitSet();

		public Sum(List<Expression> weights, List<Node> terms, Expression source, boolean isDistribution)
		{
			this.weights = weights;
			this.terms = terms;
			this.source = source;
			this.isDistribution = isDistribution;
			for (Expression w : weights) {
				if (w != null) {
					weightReads.or(getPrimedVars(w));
				}
			}
			weightsPrimed = !weightReads.isEmpty();
			for (Node term : terms) {
				assigned.or(term.assigned);
				primedReads.or(term.primedReads);
				selectorPrimedReads.or(term.selectorPrimedReads);
			}
			primedReads.or(weightReads);
			selectorPrimedReads.or(weightReads);
		}

		/**
		 * Do the weights need to be checked, separately from those of the whole update {@code root},
		 * to see that they sum to one, for a model of type {@code modelType}?
		 * Distributions always sum to one, but weighted sums of updates do not if the weights are rates.
		 * Where everything sums to one, {@code root} itself is omitted, as it is checked as a whole.
		 * This is not enough for intervals: the bounds for the whole update can allow a sum of one
		 * even if those of {@code root} do not, if its terms contain other intervals.
		 */
		public boolean needsSumCheck(Node root, ModelType modelType)
		{
			return modelType.choicesSumToOne() ? (this != root || modelType.uncertain()) : isDistribution;
		}
	}

	/** A choice between two parts, depending on a (Boolean) condition */
	public static class Cond extends Node
	{
		public final Expression condition;
		public final Node thenNode;
		public final Node elseNode;
		/** Does the condition refer to primed variables? */
		public final boolean conditionPrimed;
		/** Indices of the variables referred to primed in the condition */
		public final BitSet condReads;

		public Cond(Expression condition, Node thenNode, Node elseNode)
		{
			this.condition = condition;
			this.thenNode = thenNode;
			this.elseNode = elseNode;
			condReads = getPrimedVars(condition);
			conditionPrimed = !condReads.isEmpty();
			for (Node node : new Node[] { thenNode, elseNode }) {
				assigned.or(node.assigned);
				primedReads.or(node.primedReads);
				selectorPrimedReads.or(node.selectorPrimedReads);
			}
			primedReads.or(condReads);
			selectorPrimedReads.or(condReads);
		}
	}

	/**
	 * A uniform choice of the value of a variable from a range {@code x' = unif([a..b])},
	 * i.e., a sum of the assignments x'=a, ..., x'=b, each with weight 1/(b-a+1).
	 * The bounds are evaluated in each state; like weights, they are selectors,
	 * so may refer to primed variables only if assigned by the same command.
	 */
	public static class Unif extends Node
	{
		/** The distribution unif(range) (for error reporting) */
		public final ExpressionFunc distr;
		/** The range (for its bounds) */
		public final ExpressionRange range;
		/** The original assignment (for the variable) */
		public final ExpressionAssignment assignment;
		/** Do the bounds refer to primed variables? */
		public final boolean boundsPrimed;
		/** Indices of the variables referred to primed in the bounds */
		public final BitSet boundReads;

		public Unif(ExpressionAssignment assignment, ExpressionFunc distr)
		{
			this.assignment = assignment;
			this.distr = distr;
			this.range = (ExpressionRange) distr.getOperand(0);
			assigned.set(assignment.getVarIndex());
			boundReads = getPrimedVars(range.getLow());
			boundReads.or(getPrimedVars(range.getHigh()));
			boundsPrimed = !boundReads.isEmpty();
			primedReads.or(boundReads);
			selectorPrimedReads.or(boundReads);
		}

		/**
		 * Create the (deterministic) assignment of value {@code value} to the variable.
		 */
		public ExpressionAssignment assignmentFor(int value)
		{
			ExpressionAssignment a = new ExpressionAssignment(assignment.getVar(), new ExpressionLiteral(TypeInt.getInstance(), value));
			a.setVarType(assignment.getVarType());
			a.setVarIndex(assignment.getVarIndex());
			a.setPosition(distr);
			return a;
		}
	}

	// The command and the root of its factored update
	private final Command command;
	private final Node root;
	// Does the update refer to primed variables that it does not assign?
	private final boolean readsOthersPrimed;
	// The variables referred to primed by each assignment (for those that refer to any)
	private final Map<ExpressionAssignment, BitSet> primedReadsOfAssignments = new IdentityHashMap<>();

	/**
	 * Build the factored form of the update of a command.
	 */
	public FactoredUpdate(Command command) throws PrismLangException
	{
		this.command = command;
		this.root = build(command.getUpdate());
		BitSet othersPrimed = (BitSet) root.primedReads.clone();
		othersPrimed.andNot(root.assigned);
		this.readsOthersPrimed = !othersPrimed.isEmpty();
		// Selectors can only refer to (the next values of) variables assigned by this command
		// (so, in particular, not to those assigned by other modules in synchronous transitions)
		BitSet notAssigned = (BitSet) root.selectorPrimedReads.clone();
		notAssigned.andNot(root.assigned);
		if (!notAssigned.isEmpty()) {
			throw new PrismLangException("A primed variable in a probability/rate, condition or range must be assigned by the same command", findPrimedVar(command.getUpdate(), notAssigned));
		}
		// The same goes for the primed variables that the values of those variables refer to (transitively),
		// e.g. for x'=y' & z'=unif([x'..x']), y must be assigned by this command too
		BitSet[] valueReads = new BitSet[0];
		valueReads = collectValueReads(root, valueReads);
		BitSet reached = (BitSet) root.selectorPrimedReads.clone();
		java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>();
		reached.stream().forEach(todo::add);
		while (!todo.isEmpty()) {
			int v = todo.poll();
			if (v < valueReads.length && valueReads[v] != null) {
				for (int w = valueReads[v].nextSetBit(0); w >= 0; w = valueReads[v].nextSetBit(w + 1)) {
					if (!reached.get(w)) {
						reached.set(w);
						todo.add(w);
						if (!root.assigned.get(w)) {
							BitSet missing = new BitSet();
							missing.set(w);
							throw new PrismLangException("A primed variable in a probability/rate, condition or range must be assigned by the same command, and so must those its value refers to", findPrimedVar(command.getUpdate(), missing));
						}
					}
				}
			}
		}
	}

	/**
	 * Add to {@code reads} (indexed by variable, extended as needed) the variables referred to primed
	 * by the values of the deterministic assignments in {@code node}, and return it.
	 */
	private static BitSet[] collectValueReads(Node node, BitSet[] reads)
	{
		if (node instanceof Leaf) {
			int v = ((Leaf) node).assignment.getVarIndex();
			if (v >= reads.length) {
				reads = java.util.Arrays.copyOf(reads, v + 1);
			}
			if (reads[v] == null) {
				reads[v] = new BitSet();
			}
			reads[v].or(node.primedReads);
		} else if (node instanceof Product) {
			for (Node factor : ((Product) node).factors) {
				reads = collectValueReads(factor, reads);
			}
		} else if (node instanceof Sum) {
			for (Node term : ((Sum) node).terms) {
				reads = collectValueReads(term, reads);
			}
		} else if (node instanceof Cond) {
			reads = collectValueReads(((Cond) node).thenNode, reads);
			reads = collectValueReads(((Cond) node).elseNode, reads);
		}
		return reads;
	}

	public Command getCommand()
	{
		return command;
	}

	public Node getRoot()
	{
		return root;
	}

	/**
	 * Does the value of some assignment in this update refer to primed variables?
	 * (If so, assignments need to be applied with {@link #applyAssignments}.)
	 */
	public boolean hasPrimedValues()
	{
		return !primedReadsOfAssignments.isEmpty();
	}

	/**
	 * Get the variables referred to primed by each assignment of this update (for those that refer to any).
	 */
	public Map<ExpressionAssignment, BitSet> getPrimedReadsOfAssignments()
	{
		return primedReadsOfAssignments;
	}

	private Node build(Expression update) throws PrismLangException
	{
		return build(update, false);
	}

	/**
	 * Build the node for {@code update}. If {@code fromValue} is true, this update represents the value
	 * of a tuple assignment, so any weighted sums in it are distributions.
	 */
	private Node build(Expression update, boolean fromValue) throws PrismLangException
	{
		if (update instanceof ExpressionAssignment) {
			ExpressionAssignment assign = (ExpressionAssignment) update;
			return buildAssignment(assign, assign.getValue());
		} else if (update instanceof UpdateAnd) {
			List<Node> factors = new ArrayList<>();
			for (Expression op : ((UpdateAnd) update).getOperands()) {
				// Flatten nested products (e.g., from brackets), so that all factors are ordered together
				// (but not tuple assignments, which are taken as a whole)
				Node factor = build(op, fromValue);
				if (factor instanceof Product && !(op instanceof ExpressionTupleAssignment)) {
					factors.addAll(((Product) factor).factors);
				} else {
					factors.add(factor);
				}
			}
			return new Product(orderFactors(factors, update));
		} else if (update instanceof UpdateWeightedSum) {
			UpdateWeightedSum sum = (UpdateWeightedSum) update;
			int n = sum.getNumTerms();
			List<Expression> weights = new ArrayList<>(n);
			List<Node> terms = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				if (sum.getWeight(i) == null) {
					throw new PrismLangException("Missing probability/rate in update", sum.getUpdate(i));
				}
				checkNoDistribution(sum.getWeight(i));
				weights.add(sum.getWeight(i));
				terms.add(build(sum.getUpdate(i), fromValue));
			}
			return checkSelector(new Sum(weights, terms, update, fromValue), update);
		} else if (update instanceof ExpressionTupleAssignment) {
			// The value determines all of the variables, so cannot refer to the next value of any of them
			ExpressionTupleAssignment assign = (ExpressionTupleAssignment) update;
			BitSet vars = new BitSet();
			for (int i = 0; i < assign.getNumVars(); i++) {
				vars.set(assign.getVarIndex(i));
			}
			checkValue(assign.getValue(), vars);
			// Rewritten as an update over the individual variables
			return build(assign.toUpdate(), true);
		} else if (update instanceof UpdateConditional) {
			UpdateConditional cond = (UpdateConditional) update;
			checkNoDistribution(cond.getCondition());
			return checkSelector(new Cond(cond.getCondition(), build(cond.getThenUpdate(), fromValue), build(cond.getElseUpdate(), fromValue)), update);
		}
		throw new PrismLangException("Invalid update", update);
	}

	/**
	 * Build the node for assignment {@code assign} with value {@code value},
	 * which may be a distribution (possibly nested, in brackets, or in the branches of ?:).
	 */
	private Node buildAssignment(ExpressionAssignment assign, Expression value) throws PrismLangException
	{
		Expression unwrapped = value;
		while (unwrapped instanceof ExpressionUnaryOp && ((ExpressionUnaryOp) unwrapped).getOperator() == ExpressionUnaryOp.PARENTH) {
			unwrapped = ((ExpressionUnaryOp) unwrapped).getOperand();
		}
		if (unwrapped instanceof ExpressionWeighted) {
			ExpressionWeighted distr = (ExpressionWeighted) unwrapped;
			int n = distr.getNumTerms();
			List<Expression> weights = new ArrayList<>(n);
			List<Node> terms = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				checkNoDistribution(distr.getWeight(i));
				weights.add(distr.getWeight(i));
				terms.add(buildAssignment(assign, distr.getValue(i)));
			}
			return checkSelector(new Sum(weights, terms, distr, true), distr);
		}
		if (Expression.isFunc(unwrapped, ExpressionFunc.UNIF)) {
			Unif unif = new Unif(assign, (ExpressionFunc) unwrapped);
			checkNoDistribution(unif.range.getLow());
			checkNoDistribution(unif.range.getHigh());
			return checkSelector(unif, unwrapped);
		}
		if (unwrapped instanceof ExpressionITE && Expression.containsDistribution(unwrapped)) {
			ExpressionITE ite = (ExpressionITE) unwrapped;
			checkNoDistribution(ite.getOperand1());
			Node thenNode = buildAssignment(assign, ite.getOperand2());
			Node elseNode = buildAssignment(assign, ite.getOperand3());
			return checkSelector(new Cond(ite.getOperand1(), thenNode, elseNode), ite);
		}
		checkNoDistribution(value);
		// Deterministic assignment: if the value is a part of the original one,
		// create an assignment for it (with the same variable info)
		ExpressionAssignment leaf = assign;
		if (value != assign.getValue()) {
			leaf = new ExpressionAssignment(assign.getVar(), value);
			leaf.setVarType(assign.getVarType());
			leaf.setVarIndex(assign.getVarIndex());
			leaf.setPosition(value);
		}
		Leaf node = new Leaf(leaf);
		checkValue(value, node.assigned);
		if (!node.primedReads.isEmpty()) {
			primedReadsOfAssignments.put(leaf, node.primedReads);
		}
		return node;
	}

	/**
	 * Get the operands of this update, if it is a product (with nested products split up, but
	 * tuple assignments kept whole); otherwise, just the update itself.
	 */
	private List<Node> getOperands()
	{
		return root instanceof Product && !(command.getUpdate() instanceof ExpressionTupleAssignment) ? ((Product) root).factors : Collections.singletonList(root);
	}

	/**
	 * Does this update refer to primed variables that it does not assign?
	 */
	public boolean readsOthersPrimed()
	{
		return readsOthersPrimed;
	}

	/**
	 * Look for a cyclic dependency, through primed variables, between commands that synchronise.
	 * As for a single product, the operands of all their updates are each taken as a whole.
	 * If there are several commands from the same module, which do not synchronise with each other,
	 * dependencies between them are ignored, but a cycle may still go through more than one of them.
	 * @return a primed variable in the cycle, or null if there is none
	 */
	public static Expression findCycle(List<FactoredUpdate> updates)
	{
		// Only commands that refer to variables assigned by others can be in a cycle
		List<Node> operands = new ArrayList<>();
		List<Command> commands = new ArrayList<>();
		for (FactoredUpdate fu : updates) {
			if (fu.readsOthersPrimed()) {
				for (Node operand : fu.getOperands()) {
					operands.add(operand);
					commands.add(fu.command);
				}
			}
		}
		// Repeatedly remove operands that do not depend on any others
		int n = operands.size();
		int[] next = new int[n];
		boolean[] done = new boolean[n];
		boolean progress = true;
		while (progress) {
			progress = false;
			for (int i = 0; i < n; i++) {
				if (!done[i]) {
					next[i] = findDependency(operands, commands, done, i);
					if (next[i] == -1) {
						done[i] = true;
						progress = true;
					}
				}
			}
		}
		// Any that are left depend on each other: following dependencies leads to a cycle
		int i = 0;
		while (i < n && done[i]) {
			i++;
		}
		if (i == n) {
			return null;
		}
		for (int k = 0; k < n; k++) {
			i = next[i];
		}
		BitSet vars = (BitSet) operands.get(i).primedReads.clone();
		vars.and(operands.get(next[i]).assigned);
		return findPrimedVar(commands.get(i).getUpdate(), vars);
	}

	/**
	 * Find an operand (not yet done) that assigns a variable that operand {@code i} refers to primed,
	 * in the same command or one of another module (or return -1).
	 */
	private static int findDependency(List<Node> operands, List<Command> commands, boolean[] done, int i)
	{
		for (int j = 0; j < operands.size(); j++) {
			if (j != i && !done[j] && operands.get(i).primedReads.intersects(operands.get(j).assigned)
					&& (commands.get(j) == commands.get(i) || commands.get(j).getParent() != commands.get(i).getParent())) {
				return j;
			}
		}
		return -1;
	}

	private static void checkNoDistribution(Expression expr) throws PrismLangException
	{
		if (Expression.containsDistribution(expr)) {
			throw new PrismLangException(Expression.MISPLACED_DISTRIBUTION, expr);
		}
	}

	/**
	 * Check that the value of an assignment does not refer to the next values of the variables {@code vars} that it assigns.
	 */
	private static void checkValue(Expression value, BitSet vars) throws PrismLangException
	{
		BitSet own = getPrimedVars(value);
		own.and(vars);
		if (!own.isEmpty()) {
			throw new PrismLangException("Cyclic dependency between primed variables: the value of an assignment refers to a variable whose next value it determines", findPrimedVar(value, own));
		}
	}

	/**
	 * Check that the selector (weights or condition) of a node does not depend on
	 * the variables that the node itself assigns.
	 */
	private static Node checkSelector(Node node, Expression pos) throws PrismLangException
	{
		BitSet own = new BitSet();
		if (node instanceof Sum && ((Sum) node).weightsPrimed) {
			for (Expression w : ((Sum) node).weights) {
				own.or(getPrimedVars(w));
			}
		} else if (node instanceof Cond && ((Cond) node).conditionPrimed) {
			own.or(getPrimedVars(((Cond) node).condition));
		} else if (node instanceof Unif && ((Unif) node).boundsPrimed) {
			own.or(getPrimedVars(((Unif) node).range.getLow()));
			own.or(getPrimedVars(((Unif) node).range.getHigh()));
		}
		own.and(node.assigned);
		if (!own.isEmpty()) {
			throw new PrismLangException("Cyclic dependency: a probability/rate, condition or range refers to a variable whose next value it determines", findPrimedVar(pos, own));
		}
		return node;
	}

	/**
	 * Check that the factors of a product, each taken as a whole, do not refer cyclically
	 * to primed variables that the others assign and, if selectors refer to primed variables,
	 * order the factors so that those assigning variables that a factor refers to come first
	 * (keeping the order otherwise). This does not depend on the state, or on which terms
	 * of sums or branches of conditionals are used.
	 */
	private static List<Node> orderFactors(List<Node> factors, Expression pos) throws PrismLangException
	{
		boolean selectorsPrimed = false;
		for (Node factor : factors) {
			selectorsPrimed |= !factor.selectorPrimedReads.isEmpty();
		}
		int n = factors.size();
		List<Node> ordered = new ArrayList<>(n);
		boolean[] done = new boolean[n];
		while (ordered.size() < n) {
			int next = -1;
			for (int i = 0; i < n && next == -1; i++) {
				if (!done[i] && !dependsOnRemaining(factors, done, i)) {
					next = i;
				}
			}
			if (next == -1) {
				throw new PrismLangException("Cyclic dependency between primed variables in update", pos);
			}
			done[next] = true;
			ordered.add(factors.get(next));
		}
		return selectorsPrimed ? ordered : factors;
	}

	private static boolean dependsOnRemaining(List<Node> factors, boolean[] done, int i)
	{
		for (int j = 0; j < factors.size(); j++) {
			if (j != i && !done[j] && factors.get(i).primedReads.intersects(factors.get(j).assigned)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Get the indices of the variables referred to primed in an expression.
	 */
	public static BitSet getPrimedVars(Expression expr)
	{
		BitSet vars = new BitSet();
		try {
			expr.accept(new ASTTraverse()
			{
				public void visitPost(ExpressionVar e)
				{
					if (e.getPrime()) {
						vars.set(e.getIndex());
					}
				}
			});
		} catch (PrismLangException e) {
			// Won't happen
		}
		return vars;
	}

	/**
	 * Find a reference to one of some primed variables in an expression (for error reporting);
	 * if none, return the expression.
	 */
	private static Expression findPrimedVar(Expression expr, BitSet vars)
	{
		try {
			expr.accept(new ASTTraverse()
			{
				public void visitPost(ExpressionVar e) throws PrismLangException
				{
					if (e.getPrime() && vars.get(e.getIndex())) {
						throw new PrismLangException("Found one", e);
					}
				}
			});
		} catch (PrismLangException e) {
			return (Expression) e.getASTElement();
		}
		return expr;
	}

	/**
	 * Apply a list of assignments, in state {@code currentState}, to {@code newState}
	 * (which should equal {@code currentState} when passed in, or contain the values of
	 * assignments applied before).
	 * If some values refer to primed variables ({@code primedReads} gives, for each such assignment,
	 * the variables it refers to primed), the assignments are evaluated in an order such that
	 * those variables are assigned first; a primed variable that is not assigned refers to its current value.
	 * @param ec Evaluation context (its mode is used; its states are set here)
	 */
	public static void applyAssignments(List<ExpressionAssignment> assignments, Map<ExpressionAssignment, BitSet> primedReads, State currentState, State newState, EvaluateContextStateAndNextState ec) throws PrismLangException
	{
		ec.setStates(currentState, newState);
		int n = assignments.size();
		boolean[] done = new boolean[n];
		int remaining = n;
		while (remaining > 0) {
			boolean progress = false;
			for (int i = 0; i < n; i++) {
				if (done[i]) {
					continue;
				}
				ExpressionAssignment a = assignments.get(i);
				BitSet reads = primedReads == null ? null : primedReads.get(a);
				if (reads != null) {
					boolean ready = true;
					for (int j = 0; j < n && ready; j++) {
						if (!done[j] && reads.get(assignments.get(j).getVarIndex())) {
							ready = false;
						}
					}
					if (!ready) {
						continue;
					}
				}
				newState.setValue(a.getVarIndex(), a.getVarType().castValueTo(a.getValue().evaluate(ec)));
				done[i] = true;
				remaining--;
				progress = true;
			}
			if (!progress) {
				// Should not happen: cycles are found when building updates or combining them
				throw new PrismLangException("Cyclic dependency between primed variables in update");
			}
		}
	}

	/**
	 * Create an evaluation context which knows only the next values of variables (primed variables),
	 * from {@code nextState}, e.g., to partially evaluate selectors.
	 */
	public static EvaluateContext primedOnlyContext(State nextState)
	{
		return new EvaluateContext()
		{
			@Override
			public Object getVarValue(String name, int index)
			{
				return null;
			}

			@Override
			public Object getPrimedVarValue(String name, int index)
			{
				return index == -1 ? null : nextState.varValues[index];
			}
		};
	}
}

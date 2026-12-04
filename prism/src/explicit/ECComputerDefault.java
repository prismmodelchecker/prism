//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <d.a.parker@cs.bham.ac.uk> (University of Birmingham/Oxford)
//	* Mateusz Ujma <mateusz.ujma@cs.ox.ac.uk> (University of Oxford)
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import it.unimi.dsi.fastutil.ints.IntArrayList;

import prism.PrismComponent;
import prism.PrismException;

/**
 * Explicit maximal end component computer for a nondeterministic model such as an MDP.
 * Implements the algorithm from p.48 of:
 * Luca de Alfaro. Formal Verification of Probabilistic Systems. Ph.D. thesis, Stanford University (1997)
 */
public class ECComputerDefault extends ECComputer
{
	/** The model to compute (M)ECs for **/
	private NondetModel<?> model;

	/** Computed list of MECs **/
	private List<BitSet> mecs = new ArrayList<BitSet>();

	// Working storage for the MEC computation

	/** The set of states currently being processed **/
	private BitSet cur;
	/** Tarjan: discovery index per state (-1 if unvisited) **/
	private int[] nodeIndex;
	/** Tarjan: lowlink per state **/
	private int[] lowlink;
	/** Tarjan: states on the Tarjan stack **/
	private BitSet onStack;
	/** SCCs found: their states, consecutively **/
	private int[] sccStates;
	/** SCCs found: their sizes **/
	private IntArrayList sccLengths;

	/**
	 * Build (M)EC computer for a given model.
	 */
	public ECComputerDefault(PrismComponent parent, NondetModel<?> model) throws PrismException
	{
		super(parent);
		this.model = model;
	}

	// Methods for ECComputer interface

	@Override
	public void computeMECStates() throws PrismException
	{
		mecs = findEndComponents(null, null);
	}

	@Override
	public void computeMECStates(BitSet restrict) throws PrismException
	{
		mecs = findEndComponents(restrict, null);
	}

	@Override
	public void computeMECStates(BitSet restrict, BitSet accept) throws PrismException
	{
		mecs = findEndComponents(restrict, accept);
	}

	@Override
	public List<BitSet> getMECStates()
	{
		return mecs;
	}

	@Override
	public void computeMECStatesStreaming(MECConsumer consumer) throws PrismException
	{
		BitSet restrict = new BitSet();
		restrict.set(0, model.getNumStates());
		findMECsStreaming(restrict, consumer);
	}

	// Computation

	/**
	 * Find all accepting maximal end components (MECs) in the submodel obtained
	 * by restricting this one to the set of states {@code restrict},
	 * where acceptance is defined as those which intersect with {@code accept}.
	 * If {@code restrict} is null, we look at the whole model, not a submodel.
	 * If {@code accept} is null, the acceptance condition is trivially satisfied.
	 * @param restrict BitSet for the set of states to restrict to
	 * @param accept BitSet for the set of accepting states
	 * @return a list of BitSets representing the MECs
	 */
	private List<BitSet> findEndComponents(BitSet restrict, BitSet accept) throws PrismException
	{
		// If restrict is null, look within set of all reachable states
		if (restrict == null) {
			restrict = new BitSet();
			restrict.set(0, model.getNumStates());
		}
		if (restrict.isEmpty())
			return new ArrayList<>();

		List<BitSet> MECs = new ArrayList<>();
		findMECsStreaming(restrict, MECs::add);

		// Filter and return those that contain a state in accept
		if (accept != null) {
			MECs.removeIf(mec -> !mec.intersects(accept));
		}
		return MECs;
	}

	/**
	 * Find all MECs within {@code states}, calling {@code mecConsumer} for each MEC found.
	 * <br><br>
	 * This is the algorithm of de Alfaro: restrict to the states that have a choice
	 * staying within the current set (to a fixpoint), decompose into SCCs and,
	 * if there is more than one, process each SCC in turn in the same way.
	 * The sets still to be processed are kept on a stack (so MECs are found in
	 * depth-first order, following the order in which SCCs are found) and are
	 * worked on directly over the original model, using a BitSet {@code cur}
	 * for the current set: the choices available in a state are those whose
	 * successors all lie within {@code cur}. This avoids building (nested) sub-models,
	 * which made the cost of each successor lookup grow with the recursion depth.
	 * The sets on the stack are pairwise disjoint, so storage is O(numStates).
	 */
	private void findMECsStreaming(BitSet states, MECConsumer mecConsumer) throws PrismException
	{
		int numStates = model.getNumStates();
		cur = new BitSet(numStates);
		nodeIndex = new int[numStates];
		Arrays.fill(nodeIndex, -1);
		lowlink = new int[numStates];
		onStack = new BitSet(numStates);
		sccStates = new int[numStates];
		sccLengths = new IntArrayList();
		// Stack of state sets still to be processed: their states (concatenated) and sizes
		int[] todoStates = new int[Math.max(states.cardinality(), 1)];
		int todoTop = 0;
		IntArrayList todoLengths = new IntArrayList();

		for (int s = states.nextSetBit(0); s >= 0; s = states.nextSetBit(s + 1)) {
			todoStates[todoTop++] = s;
		}
		todoLengths.add(todoTop);

		while (!todoLengths.isEmpty()) {
			// Pop the next set
			int len = todoLengths.removeInt(todoLengths.size() - 1);
			todoTop -= len;
			for (int i = todoTop; i < todoTop + len; i++) {
				cur.set(todoStates[i]);
			}
			// Remove states with no choice staying in the set, to a fixpoint
			prune(todoStates, todoTop, len);
			if (cur.isEmpty()) {
				continue;
			}
			// Compute SCCs (into sccStates/sccLengths)
			computeSCCs();
			int numSCCs = sccLengths.size();
			int numSCCStates = 0;
			for (int k = 0; k < numSCCs; k++) {
				numSCCStates += sccLengths.getInt(k);
			}
			if (numSCCs == 1) {
				// A single SCC (covering all of the set): a MEC
				BitSet mec = new BitSet();
				for (int i = 0; i < numSCCStates; i++) {
					mec.set(sccStates[i]);
				}
				mecConsumer.accept(mec);
			} else {
				// Several SCCs: push them in reverse order, so they are processed in order
				int end = numSCCStates;
				for (int k = numSCCs - 1; k >= 0; k--) {
					int sccLen = sccLengths.getInt(k);
					System.arraycopy(sccStates, end - sccLen, todoStates, todoTop, sccLen);
					todoTop += sccLen;
					todoLengths.add(sccLen);
					end -= sccLen;
				}
			}
			// Reset the current set (the SCCs partition it)
			for (int i = 0; i < numSCCStates; i++) {
				cur.clear(sccStates[i]);
			}
		}

		// Free working storage
		cur = null;
		nodeIndex = lowlink = sccStates = null;
		onStack = null;
		sccLengths = null;
	}

	/**
	 * Does state {@code s} have a choice whose successors all lie in {@code cur}?
	 */
	private boolean hasChoiceInCur(int s)
	{
		int numChoices = model.getNumChoices(s);
		for (int j = 0; j < numChoices; j++) {
			if (model.allSuccessorsInSet(s, j, cur)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Remove from {@code cur} (which contains the states {@code states[from..from+len-1]})
	 * all states that do not have a choice staying in {@code cur}, repeatedly, until a fixpoint.
	 * After a first pass, removals are propagated backwards along transitions using
	 * a predecessor relation local to the set (built only if needed), which records
	 * the choice of each transition; a count of the choices of each state still staying
	 * in {@code cur} is maintained, so each transition is processed only once.
	 */
	private void prune(int[] states, int from, int len)
	{
		boolean anyRemoved = false;
		for (int i = from; i < from + len; i++) {
			int s = states[i];
			if (!hasChoiceInCur(s)) {
				cur.clear(s);
				anyRemoved = true;
			}
		}
		if (!anyRemoved || cur.isEmpty()) {
			return;
		}
		// Index states by their position in states[from..from+len-1]
		// (nodeIndex is free to use here: it is reset to -1 afterwards),
		// and number the choices of the states still in cur consecutively
		for (int i = 0; i < len; i++) {
			nodeIndex[states[from + i]] = i;
		}
		int[] choiceStart = new int[len + 1];
		for (int i = 0; i < len; i++) {
			int s = states[from + i];
			choiceStart[i + 1] = choiceStart[i] + (cur.get(s) ? model.getNumChoices(s) : 0);
		}
		// For each choice, whether it still stays in cur; for each state, how many do
		BitSet choiceLeaves = new BitSet(choiceStart[len]);
		int[] numStaying = new int[len];
		// Build predecessor relation (restricted to the set), in CSR form,
		// storing for each transition s -j-> t (s != t) the index of choice j of s, and of s
		int[] predStart = new int[len + 1];
		for (int i = 0; i < len; i++) {
			int s = states[from + i];
			if (!cur.get(s)) {
				continue;
			}
			int numChoices = model.getNumChoices(s);
			for (int j = 0; j < numChoices; j++) {
				SuccessorsIterator it = model.getSuccessors(s, j);
				while (it.hasNext()) {
					int t = it.nextInt();
					if (t != s && t < nodeIndex.length && nodeIndex[t] >= 0) {
						predStart[nodeIndex[t] + 1]++;
					}
				}
			}
		}
		for (int i = 0; i < len; i++) {
			predStart[i + 1] += predStart[i];
		}
		int[] predChoices = new int[predStart[len]];
		int[] predStates = new int[predStart[len]];
		int[] fill = Arrays.copyOf(predStart, len);
		for (int i = 0; i < len; i++) {
			int s = states[from + i];
			if (!cur.get(s)) {
				continue;
			}
			int numChoices = model.getNumChoices(s);
			for (int j = 0; j < numChoices; j++) {
				int c = choiceStart[i] + j;
				boolean stays = true;
				SuccessorsIterator it = model.getSuccessors(s, j);
				while (it.hasNext()) {
					int t = it.nextInt();
					if (!cur.get(t)) {
						stays = false;
					}
					if (t != s && t < nodeIndex.length && nodeIndex[t] >= 0) {
						int p = fill[nodeIndex[t]]++;
						predChoices[p] = c;
						predStates[p] = i;
					}
				}
				if (stays) {
					numStaying[i]++;
				} else {
					choiceLeaves.set(c);
				}
			}
		}
		// States whose last staying choice was lost later in the first pass
		IntArrayList removed = new IntArrayList();
		for (int i = 0; i < len; i++) {
			int s = states[from + i];
			if (cur.get(s) && numStaying[i] == 0) {
				cur.clear(s);
				removed.add(i);
			}
		}
		// Propagate removals
		for (int r = 0; r < removed.size(); r++) {
			int ti = removed.getInt(r);
			for (int p = predStart[ti]; p < predStart[ti + 1]; p++) {
				int c = predChoices[p];
				if (choiceLeaves.get(c)) {
					continue;
				}
				choiceLeaves.set(c);
				int si = predStates[p];
				if (--numStaying[si] == 0) {
					cur.clear(states[from + si]);
					removed.add(si);
				}
			}
		}
		for (int i = 0; i < len; i++) {
			nodeIndex[states[from + i]] = -1;
		}
	}

	/**
	 * Compute the SCCs of the graph over the states in {@code cur}, with edges
	 * from the choices whose successors all lie in {@code cur}, using Tarjan's
	 * algorithm (iteratively, starting from states in ascending order, and
	 * exploring choices and their successors in order).
	 * The states of the SCCs are stored, consecutively, in {@code sccStates},
	 * and their sizes in {@code sccLengths}, in the order in which they are found.
	 * Trivial SCCs (single states without a self-loop) are included.
	 */
	private void computeSCCs()
	{
		sccLengths.clear();
		int sccTop = 0;
		int index = 0;
		// Tarjan stack
		int[] tarjanStack = new int[16];
		int tarjanTop = 0;
		// DFS stack: node, current choice, iterator over the current choice's successors
		int[] frameNode = new int[16];
		int[] frameChoice = new int[16];
		SuccessorsIterator[] frameIter = new SuccessorsIterator[16];
		int frameTop = 0;

		for (int start = cur.nextSetBit(0); start >= 0; start = cur.nextSetBit(start + 1)) {
			if (nodeIndex[start] != -1) {
				continue;
			}
			// Visit start
			nodeIndex[start] = lowlink[start] = index++;
			if (tarjanTop == tarjanStack.length) {
				tarjanStack = Arrays.copyOf(tarjanStack, 2 * tarjanTop);
			}
			tarjanStack[tarjanTop++] = start;
			onStack.set(start);
			if (frameTop == frameNode.length) {
				frameNode = Arrays.copyOf(frameNode, 2 * frameTop);
				frameChoice = Arrays.copyOf(frameChoice, 2 * frameTop);
				frameIter = Arrays.copyOf(frameIter, 2 * frameTop);
			}
			frameNode[frameTop] = start;
			frameChoice[frameTop] = -1;
			frameIter[frameTop] = null;
			frameTop++;

			while (frameTop > 0) {
				int fi = frameTop - 1;
				int v = frameNode[fi];
				boolean pushed = false;
				while (true) {
					// Get next successor of v (via choices staying in cur)
					SuccessorsIterator it = frameIter[fi];
					if (it == null || !it.hasNext()) {
						int j = frameChoice[fi] + 1;
						int numChoices = model.getNumChoices(v);
						while (j < numChoices && !model.allSuccessorsInSet(v, j, cur)) {
							j++;
						}
						frameChoice[fi] = j;
						if (j >= numChoices) {
							frameIter[fi] = null;
							break;
						}
						frameIter[fi] = it = model.getSuccessors(v, j);
						if (!it.hasNext()) {
							continue;
						}
					}
					int e = it.nextInt();
					if (e == v) {
						continue;
					}
					if (nodeIndex[e] == -1) {
						// Unvisited: visit e
						nodeIndex[e] = lowlink[e] = index++;
						if (tarjanTop == tarjanStack.length) {
							tarjanStack = Arrays.copyOf(tarjanStack, 2 * tarjanTop);
						}
						tarjanStack[tarjanTop++] = e;
						onStack.set(e);
						if (frameTop == frameNode.length) {
							frameNode = Arrays.copyOf(frameNode, 2 * frameTop);
							frameChoice = Arrays.copyOf(frameChoice, 2 * frameTop);
							frameIter = Arrays.copyOf(frameIter, 2 * frameTop);
						}
						frameNode[frameTop] = e;
						frameChoice[frameTop] = -1;
						frameIter[frameTop] = null;
						frameTop++;
						pushed = true;
						break;
					} else if (onStack.get(e)) {
						lowlink[v] = Math.min(lowlink[v], nodeIndex[e]);
					}
				}
				if (!pushed) {
					// Done with v
					frameTop--;
					if (frameTop > 0) {
						int parent = frameNode[frameTop - 1];
						lowlink[parent] = Math.min(lowlink[parent], lowlink[v]);
					}
					if (lowlink[v] == nodeIndex[v]) {
						// v is the root of an SCC: pop it
						int sccStart = sccTop;
						int n;
						do {
							n = tarjanStack[--tarjanTop];
							onStack.clear(n);
							sccStates[sccTop++] = n;
						} while (n != v);
						sccLengths.add(sccTop - sccStart);
					}
				}
			}
		}
		// Reset discovery indices
		for (int i = 0; i < sccTop; i++) {
			nodeIndex[sccStates[i]] = -1;
		}
	}
}

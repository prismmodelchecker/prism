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

package simulator;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;

import parser.FactoredUpdate;
import parser.ast.Module;
import parser.ast.ModulesFile;
import parser.ast.SystemBrackets;
import parser.ast.SystemDefn;
import parser.ast.SystemFullParallel;
import parser.ast.SystemHide;
import parser.ast.SystemInterleaved;
import parser.ast.SystemModule;
import parser.ast.SystemParallel;
import parser.ast.SystemReference;
import parser.ast.SystemRename;

/**
 * The composition of the modules of a model, as specified by system...endsystem.
 * <br>
 * This is a tree, built once from the {@link SystemDefn}, with just three types of node,
 * since all parallel operators synchronise on a fixed set of actions and
 * both hiding and renaming change the actions of transitions.
 * <br>
 * In a state, a (part of a) system is described by its available (action, update) pairs, where
 * the update combines those of one or more modules. Updates are not evaluated here:
 * a combined update is just represented by the list of updates for the modules.
 * The pairs are stored as a list, for each action, of these lists,
 * where action 0 denotes unlabelled and other actions are 1-indexed, as in {@link Updater}.
 */
abstract class SystemComposition
{
	/** The actions used in this part of the system, including in commands that are never enabled */
	protected BitSet alphabet = new BitSet();

	/**
	 * Get the available updates for each action.
	 * @param moduleUpdates The updates of the enabled commands in each module for each action
	 */
	abstract List<List<List<FactoredUpdate>>> compose(List<List<List<FactoredUpdate>>> moduleUpdates);

	/**
	 * Build the composition for a system definition of a model.
	 */
	static SystemComposition create(SystemDefn sys, ModulesFile modulesFile)
	{
		if (sys instanceof SystemModule) {
			return new SingleModule(modulesFile.getModuleIndex(((SystemModule) sys).getName()), modulesFile);
		} else if (sys instanceof SystemBrackets) {
			return create(((SystemBrackets) sys).getOperand(), modulesFile);
		} else if (sys instanceof SystemReference) {
			return create(modulesFile.getSystemDefnByName(((SystemReference) sys).getName()), modulesFile);
		} else if (sys instanceof SystemFullParallel) {
			// Synchronise on common actions
			SystemFullParallel par = (SystemFullParallel) sys;
			SystemComposition result = create(par.getOperand(0), modulesFile);
			for (int i = 1; i < par.getNumOperands(); i++) {
				SystemComposition next = create(par.getOperand(i), modulesFile);
				BitSet common = (BitSet) result.alphabet.clone();
				common.and(next.alphabet);
				result = new Parallel(result, next, common);
			}
			return result;
		} else if (sys instanceof SystemInterleaved) {
			SystemInterleaved par = (SystemInterleaved) sys;
			SystemComposition result = create(par.getOperand(0), modulesFile);
			for (int i = 1; i < par.getNumOperands(); i++) {
				result = new Parallel(result, create(par.getOperand(i), modulesFile), new BitSet());
			}
			return result;
		} else if (sys instanceof SystemParallel) {
			SystemParallel par = (SystemParallel) sys;
			BitSet synch = new BitSet();
			for (int i = 0; i < par.getNumActions(); i++) {
				synch.set(getActionIndex(par.getAction(i), modulesFile));
			}
			return new Parallel(create(par.getOperand1(), modulesFile), create(par.getOperand2(), modulesFile), synch);
		} else if (sys instanceof SystemHide) {
			SystemHide hide = (SystemHide) sys;
			int[] newActions = new int[modulesFile.getSynchs().size() + 1];
			for (int j = 1; j < newActions.length; j++) {
				newActions[j] = hide.containsAction(modulesFile.getSynch(j - 1)) ? 0 : j;
			}
			return new Relabel(create(hide.getOperand(), modulesFile), newActions);
		} else if (sys instanceof SystemRename) {
			SystemRename rename = (SystemRename) sys;
			int[] newActions = new int[modulesFile.getSynchs().size() + 1];
			for (int j = 1; j < newActions.length; j++) {
				newActions[j] = getActionIndex(rename.getNewName(modulesFile.getSynch(j - 1)), modulesFile);
			}
			return new Relabel(create(rename.getOperand(), modulesFile), newActions);
		} else {
			throw new IllegalArgumentException("Unknown operator in system definition: " + sys);
		}
	}

	/**
	 * Get the (1-indexed) index of an action.
	 */
	private static int getActionIndex(String action, ModulesFile modulesFile)
	{
		return modulesFile.getSynchs().indexOf(action) + 1;
	}

	/**
	 * A module.
	 */
	private static class SingleModule extends SystemComposition
	{
		private final int m;

		SingleModule(int m, ModulesFile modulesFile)
		{
			this.m = m;
			Module module = modulesFile.getModule(m);
			for (String action : module.getAllSynchs()) {
				alphabet.set(getActionIndex(action, modulesFile));
			}
		}

		@Override
		List<List<List<FactoredUpdate>>> compose(List<List<List<FactoredUpdate>>> moduleUpdates)
		{
			List<List<List<FactoredUpdate>>> result = new ArrayList<>();
			for (List<FactoredUpdate> updates : moduleUpdates.get(m)) {
				List<List<FactoredUpdate>> list = new ArrayList<>(updates.size());
				for (FactoredUpdate update : updates) {
					list.add(Collections.singletonList(update));
				}
				result.add(list);
			}
			return result;
		}
	}

	/**
	 * Parallel composition of two systems, synchronising on some actions.
	 */
	private static class Parallel extends SystemComposition
	{
		private final SystemComposition sys1;
		private final SystemComposition sys2;
		private final BitSet synch;

		Parallel(SystemComposition sys1, SystemComposition sys2, BitSet synch)
		{
			this.sys1 = sys1;
			this.sys2 = sys2;
			this.synch = synch;
			alphabet.or(sys1.alphabet);
			alphabet.or(sys2.alphabet);
		}

		@Override
		List<List<List<FactoredUpdate>>> compose(List<List<List<FactoredUpdate>>> moduleUpdates)
		{
			List<List<List<FactoredUpdate>>> result = sys1.compose(moduleUpdates);
			List<List<List<FactoredUpdate>>> result2 = sys2.compose(moduleUpdates);
			for (int j = 0; j < result.size(); j++) {
				if (synch.get(j)) {
					// (in the same order as for models without system...endsystem)
					List<List<FactoredUpdate>> product = new ArrayList<>();
					for (List<FactoredUpdate> updates2 : result2.get(j)) {
						for (List<FactoredUpdate> updates1 : result.get(j)) {
							List<FactoredUpdate> both = new ArrayList<>(updates1.size() + updates2.size());
							both.addAll(updates1);
							both.addAll(updates2);
							product.add(both);
						}
					}
					result.set(j, product);
				} else {
					result.get(j).addAll(result2.get(j));
				}
			}
			return result;
		}
	}

	/**
	 * A system where actions are hidden and/or renamed.
	 */
	private static class Relabel extends SystemComposition
	{
		private final SystemComposition sys;
		/** New index of each action (0 if hidden) */
		private final int[] newActions;

		Relabel(SystemComposition sys, int[] newActions)
		{
			this.sys = sys;
			this.newActions = newActions;
			for (int j = sys.alphabet.nextSetBit(0); j >= 0; j = sys.alphabet.nextSetBit(j + 1)) {
				if (newActions[j] != 0) {
					alphabet.set(newActions[j]);
				}
			}
		}

		@Override
		List<List<List<FactoredUpdate>>> compose(List<List<List<FactoredUpdate>>> moduleUpdates)
		{
			List<List<List<FactoredUpdate>>> updates = sys.compose(moduleUpdates);
			List<List<List<FactoredUpdate>>> result = new ArrayList<>(updates.size());
			for (int j = 0; j < updates.size(); j++) {
				result.add(new ArrayList<>());
			}
			for (int j = 0; j < updates.size(); j++) {
				result.get(newActions[j]).addAll(updates.get(j));
			}
			return result;
		}
	}
}

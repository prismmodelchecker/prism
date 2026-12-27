//==============================================================================
//
//	Copyright (c) 2025-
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

package io;

import common.Interval;
import common.SafeCast;
import explicit.NondetModel;
import io.github.pmctools.umbj.*;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import param.BigRational;
import parser.EvaluateContext;
import parser.VarList;
import parser.ast.DeclarationBool;
import parser.ast.DeclarationDoubleUnbounded;
import parser.ast.DeclarationInt;
import parser.ast.DeclarationType;
import parser.ast.Expression;
import prism.BasicModelInfo;
import prism.BasicRewardInfo;
import prism.Evaluator;
import prism.ModelInfo;
import prism.ModelType;
import prism.Prism;
import prism.PrismException;
import prism.PrismNotSupportedException;
import prism.RewardInfo;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.stream.IntStream;

/**
 * Class to manage importing models from UMB binary files.
 */
public class UMBImporter extends ExplicitModelImporter
{
	private File umbFile;
	private UMBReader umbReader;
	private UMBIndex umbIndex;

	// Model info extracted from file and then stored in a BasicModelInfo object
	private BasicModelInfo basicModelInfo;

	// Links between model info to UMB file
	private List<String> labelIDs;
	private List<String> rewardIDs;
	private List<String> varIDs;

	// Num states/transitions/etc.
	private int numStates = 0;
	private int numChoices = 0;
	private int numTransitions = 0;
	private int numObservations = 0;

	// Offsets of the transitions (Markov chains) or choices (nondeterministic models) for each state (null if not yet extracted)
	private int[] stateOffsets;
	// Which (Markov chain) transitions have probability/rate zero? These are omitted (null if not yet found)
	private BitSet zeroTransitions;
	// Which states are deadlocks, i.e., have no (non-zero) transitions? (null if not yet found)
	private BitSet deadlocks;

	// Reward info extracted from files and then stored in a BasicRewardInfo object
	private BasicRewardInfo basicRewardInfo;

	public UMBImporter(File umbFile) throws PrismException
	{
		this.umbFile = umbFile;

		try {
			umbReader = new UMBReader(umbFile);
			// Extract index and store model stats
			umbIndex = umbReader.getUMBIndex();
			numStates = SafeCast.toIntExact(umbIndex.getNumStates());
			numChoices = SafeCast.toIntExact(umbIndex.getNumChoices());
			numTransitions = SafeCast.toIntExact(umbIndex.getNumBranches());
			numObservations = SafeCast.toIntExact(umbIndex.getNumObservations());
		} catch (ArithmeticException e) {
			throw new PrismException("UMB model is too large to be imported");
		} catch (UMBException e) {
			throw new PrismException("Error importing from UMB: " + e.getMessage());
		}
	}

	@Override
	public boolean providesStates()
	{
		return umbIndex.hasValuations(UMBIndex.UMBEntity.STATES);
	}

	@Override
	public boolean providesObservations()
	{
		return umbIndex.hasValuations(UMBIndex.UMBEntity.OBSERVATIONS);
	}

	@Override
	public boolean providesLabels()
	{
		return umbIndex.hasAPAnnotations();
	}

	@Override
	public String sourceString()
	{
		return "\"" + umbFile.getName() + "\"";
	}

	@Override
	public ModelInfo getModelInfo() throws PrismException
	{
		// Construct lazily, as needed
		if (basicModelInfo == null) {
			buildModelInfo();
		}
		return basicModelInfo;
	}

	@Override
	public int getNumStates() throws PrismException
	{
		return numStates;
	}

	@Override
	public int getNumChoices() throws PrismException
	{
		// Add extras if deadlocks are being fixed
		return fixdl ? numChoices + getNumDeadlockStates() : numChoices;
	}

	@Override
	public int getNumTransitions() throws PrismException
	{
		// Add extras if deadlocks are being fixed
		return fixdl ? numTransitions + getNumDeadlockStates() : numTransitions;
	}

	@Override
	public int getNumObservations() throws PrismException
	{
		return numObservations;
	}

	@Override
	public BitSet getDeadlockStates() throws PrismException
	{
		// Do this lazily, as needed
		if (deadlocks == null) {
			findDeadlocks();
		}
		return deadlocks;
	}

	@Override
	public int getNumDeadlockStates() throws PrismException
	{
		return getDeadlockStates().cardinality();
	}

	/**
	 * Get offsets, for each state, into the list of transitions (Markov chains) or choices (nondeterministic models).
	 * These are kept, since they are also needed later to extract rewards.
	 */
	private int[] getStateOffsets() throws PrismException, UMBException
	{
		if (stateOffsets == null) {
			int[] offsets = extractIntArray(numStates + 1, umbReader::extractStateChoiceOffsets);
			ModelType modelType = getModelInfo().getModelType();
			if (!modelType.nondeterministic()) {
				int[] choiceOffsets = extractIntArray(numChoices + 1, umbReader::extractChoiceBranchOffsets);
				for (int s = 0; s < numStates; s++) {
					if (offsets[s + 1] - offsets[s] > 1) {
						throw new PrismException("State " + s + " of the " + modelType + " has " + (offsets[s + 1] - offsets[s]) + " choices, not one");
					}
				}
				for (int s = 0; s <= numStates; s++) {
					offsets[s] = choiceOffsets[offsets[s]];
				}
			}
			stateOffsets = offsets;
		}
		return stateOffsets;
	}

	/**
	 * Find any transitions with probability/rate zero (for Markov chains)
	 * and any deadlock states and store them in {@code zeroTransitions} and {@code deadlocks}.
	 */
	private void findDeadlocks() throws PrismException
	{
		try {
			int[] offsets = getStateOffsets();
			BitSet zeros = new BitSet();
			if (!getModelInfo().getModelType().nondeterministic()) {
				umbReader.extractBranchProbabilities(zeroFinder(umbIndex.getBranchProbabilityType(), zeros));
				if (getModelInfo().getModelType() == ModelType.CTMC) {
					BitSet zeroExitRates = new BitSet();
					umbReader.extractExitRates(zeroFinder(umbIndex.getExitRateType(), zeroExitRates));
					for (int s = zeroExitRates.nextSetBit(0); s >= 0; s = zeroExitRates.nextSetBit(s + 1)) {
						zeros.set(offsets[s], offsets[s + 1]);
					}
				}
			}
			storeDeadlocks(offsets, zeros);
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	/**
	 * Store which transitions have probability/rate zero (for Markov chains), and the resulting deadlock states.
	 */
	private void storeDeadlocks(int[] offsets, BitSet zeros)
	{
		zeroTransitions = zeros;
		deadlocks = new BitSet();
		for (int s = 0; s < numStates; s++) {
			if (zeros.nextClearBit(offsets[s]) >= offsets[s + 1]) {
				deadlocks.set(s);
			}
		}
	}

	/**
	 * Get a consumer for a sequence of numerical values extracted from a UMB file,
	 * of the specified type, which finds the indices of those that are zero.
	 */
	private static Consumer<?> zeroFinder(UMBType type, BitSet zeros)
	{
		// Each value is one double, or the numerator and denominator of a rational, or two of these for an interval
		int size = (type.type.isRational() ? 2 : 1) * (type.type.isInterval() ? 2 : 1);
		int step = type.type.isRational() ? 2 : 1;
		int[] count = new int[2]; // index of value, position within it
		boolean[] zero = { true };
		if (type.type.isRational()) {
			return (it.unimi.dsi.fastutil.longs.LongConsumer) l -> findZero(l == 0, size, step, count, zero, zeros);
		} else {
			return (it.unimi.dsi.fastutil.doubles.DoubleConsumer) d -> findZero(d == 0.0, size, step, count, zero, zeros);
		}
	}

	private static void findZero(boolean isZero, int size, int step, int[] count, boolean[] zero, BitSet zeros)
	{
		// (denominators are ignored)
		zero[0] &= isZero || count[1] % step != 0;
		if (++count[1] == size) {
			if (zero[0]) {
				zeros.set(count[0]);
			}
			count[0]++;
			count[1] = 0;
			zero[0] = true;
		}
	}

	@Override
	public RewardInfo getRewardInfo() throws PrismException
	{
		// Construct lazily, as needed
		if (basicRewardInfo == null) {
			buildRewardInfo();
		}
		return basicRewardInfo;
	}

	/**
	 * Build/store model info from the UMB index file.
	 * Can then be accessed via {@link #getModelInfo()}.
	 */
	private void buildModelInfo() throws PrismException
	{
		// Create BasicModelInfo object
		ModelType modelType = getModelTypeFromIndex(umbIndex);
		basicModelInfo = new BasicModelInfo(modelType);
		// Extract/initialise action list
		ArrayList<Object> actionStrings = new ArrayList<>();
		try {
			if (modelType.nondeterministic()) {
				if (umbReader.hasChoiceActionStrings()) {
					umbReader.extractChoiceActionStrings(actionStrings::add);
				} else {
					// No strings provided: use default action strings _1, _2, ...
					IntStream.rangeClosed(1, umbIndex.getNumChoiceActions()).mapToObj(i -> "_" + i).forEach(actionStrings::add);
				}
			} else {
				if (umbReader.hasBranchActionStrings()) {
					umbReader.extractBranchActionStrings(actionStrings::add);
				} else {
					// No strings provided: use default action strings _1, _2, ...
					IntStream.rangeClosed(1, umbIndex.getNumBranchActions()).mapToObj(i -> "_" + i).forEach(actionStrings::add);
				}
			}
			if (actionStrings.isEmpty()) {
				actionStrings.add(null);
			}
		} catch (UMBException e) {
			throw new PrismException("Could not extract actions from UMB file");
		}
		basicModelInfo.setActionList(actionStrings);
		// Add variable info, extracting from UMB file if provided
		VarList varList = basicModelInfo.getVarList();
		if (providesStates()) {
			buildVarInfo(UMBIndex.UMBEntity.STATES, varList);
		} else {
			varList.addVar(defaultVariableName(), defaultVariableDeclarationType(), -1);
		}
		// Add observable info, extracting from UMB file if provided
		if (providesObservations()) {
			VarList obsVarList = new VarList();
			obsVarList.setEvaluateContext(basicModelInfo.getEvaluateContext());
			buildVarInfo(UMBIndex.UMBEntity.OBSERVATIONS, obsVarList);
			for (int i = 0; i < obsVarList.getNumVars(); i++) {
				basicModelInfo.getObservableNames().add(obsVarList.getName(i));
				basicModelInfo.getObservableTypeList().add(obsVarList.getType(i));
			}
		} else {
			basicModelInfo.getObservableNames().add(defaultObservableName());
			basicModelInfo.getObservableTypeList().add(defaultObservableType());
		}
		// Add label info
		// We extract all labels (AP) annotations from the UMB file, ignoring "deadlock" if present
		// IDs are stores in labelIDs and (valid) names go in basicModelInfo
		labelIDs = new ArrayList<>();
		List<String> apNames = new ArrayList<>();
		for (UMBIndex.Annotation apAnnotation : umbIndex.getAPAnnotationsList()) {
			String apName = apAnnotation.getName();
			if (!apName.equals("deadlock")) {
				labelIDs.add(apAnnotation.id);
				apNames.add(apName);
			}
		}
		// Get valid, unique label names (usually just the AP annotation aliases)
		basicModelInfo.getLabelNameList().addAll(toUniqueIdentifiers(apNames));
	}

	/**
	 * Convert a list of names from a UMB file to valid, unique PRISM identifiers.
	 * Names that are already valid are left unchanged (or, if repeated, the first one is).
	 * Missing names (null) are allowed, and become empty strings (which can be repeated).
	 */
	private static List<String> toUniqueIdentifiers(List<String> names)
	{
		// Find valid names first, so that they are not used when converting others
		Set<String> validNames = new HashSet<>();
		for (String name : names) {
			if (Prism.isValidIdentifier(name)) {
				validNames.add(name);
			}
		}
		Set<String> used = new HashSet<>();
		List<String> identifiers = new ArrayList<>();
		for (String name : names) {
			String identifier = name == null ? "" : name;
			if (name != null && !(validNames.contains(name) && used.add(name))) {
				identifier = Prism.toIdentifier(name);
				while (validNames.contains(identifier) || !used.add(identifier)) {
					identifier = "_" + identifier;
				}
			}
			identifiers.add(identifier);
		}
		return identifiers;
	}

	/**
	 * Determine ModelType from UMBIndex metadata.
	 */
	private static ModelType getModelTypeFromIndex(UMBIndex umbIndex) throws PrismException
	{
		UMBIndex.ModelType modelType = umbIndex.getModelType();
		if (modelType == null) {
			throw new PrismException("Unsupported model type in UMB file");
		}
		switch (modelType) {
			case DTMC:
				return ModelType.DTMC;
			case CTMC:
				return ModelType.CTMC;
			case MDP:
				return ModelType.MDP;
			case POMDP:
				return ModelType.POMDP;
			case LTS:
				return ModelType.LTS;
			case IDTMC:
				return ModelType.IDTMC;
			case IMDP:
				return ModelType.IMDP;
			case IPOMDP:
				return ModelType.IPOMDP;
			default:
				throw new PrismException("Unsupported model type " + modelType + " in UMB file");
		}
	}

	/**
	 * Build/store reward info from the UMB index file.
	 * Can then be accessed via {@link #getRewardInfo()}.
	 */
	private void buildRewardInfo() throws PrismException
	{
		ModelType modelType = getModelInfo().getModelType();
		int numRewards = umbIndex.getNumRewardAnnotations();
		// Check for unsupported rewards (first, so that errors are reported every time)
		for (int r = 0; r < numRewards; r++) {
			if (umbIndex.getRewardAnnotation(r).getType().type.isInterval()) {
				throw new PrismNotSupportedException("Import of interval rewards from UMB files is not supported");
			}
			if (!modelType.nondeterministic() && umbIndex.hasChoiceRewards(r)) {
				throw new PrismNotSupportedException("Import of choice rewards from UMB files is not supported for " + modelType + "s");
			}
			if (modelType == ModelType.LTS && umbIndex.hasBranchRewards(r)) {
				throw new PrismNotSupportedException("Import of branch rewards from UMB files is not supported for " + modelType + "s");
			}
		}
		basicRewardInfo = new BasicRewardInfo();
		// Get valid, unique reward structure names (usually just the reward annotation aliases)
		// If there is no alias, and the ID is just an index, then it is unnamed (null here)
		List<String> rewardNames = new ArrayList<>();
		for (int r = 0; r < numRewards; r++) {
			UMBIndex.Annotation rewardAnnotation = umbIndex.getRewardAnnotation(r);
			boolean noAlias = rewardAnnotation.alias == null || rewardAnnotation.alias.isEmpty();
			rewardNames.add(!noAlias ? rewardAnnotation.alias : rewardAnnotation.id.matches("[0-9]+") ? null : rewardAnnotation.id);
		}
		rewardNames = toUniqueIdentifiers(rewardNames);
		for (int r = 0; r < numRewards; r++) {
			basicRewardInfo.addReward(rewardNames.get(r));
			basicRewardInfo.setHasStateRewards(r, umbIndex.hasStateRewards(r));
			if (modelType.nondeterministic()) {
				// Choice rewards (transition rewards) and branch rewards (transition successor rewards): there may be either or both
				basicRewardInfo.setHasTransitionRewards(r, umbIndex.hasChoiceRewards(r));
				if (modelType.supportsTransitionSuccRewards()) {
					basicRewardInfo.setHasTransitionSuccRewards(r, umbIndex.hasBranchRewards(r));
				}
			} else {
				basicRewardInfo.setHasTransitionRewards(r, umbIndex.hasBranchRewards(r));
			}
		}
	}

	/**
	 * Extract info about variables/observables for states/observations and store in the provided VarList.
	 * @param entity State or observations?
	 * @param varList Storage for variable/observable info
	 */
	private void buildVarInfo(UMBIndex.UMBEntity entity, VarList varList) throws PrismException
	{
		try {
			if (!umbIndex.hasValuations(entity)) {
				throw new PrismException("Missing UMB valuation data for " + entity);
			} else {
				if (umbIndex.getNumValuationClasses(entity) > 1) {
					throw new PrismException("Import of multiple valuation classes not yet supported");
				}
			}
			UMBBitPacking bitPacking = umbIndex.getValuationBitPacking(entity);
			int numVars = bitPacking.getNumVariables();
			// Compute ranges of all integer variables (in a single pass)
			UMBReader.LongRange[] varLongRanges = umbReader.getValuationLongRanges(entity, bitPacking);
			// Get valid, unique variable names (usually just the provided variable names)
			List<String> varNames = new ArrayList<>();
			for (int i = 0; i < numVars; i++) {
				varNames.add(bitPacking.getVariable(i).name);
			}
			varNames = toUniqueIdentifiers(varNames);
			for (int i = 0; i < numVars; i++) {
				UMBBitPacking.BitPackedVariable var = bitPacking.getVariable(i);
				// Determine type, range, etc. of variable
				DeclarationType varDecl = null;
				switch (var.getType().type) {
					case BOOL:
						varDecl = new DeclarationBool();
						break;
					case INT:
					case UINT:
						boolean computeRange = true;
						int varIntMin;
						int varIntMax;
						if (computeRange) {
							UMBReader.LongRange varLongRange = varLongRanges[i];
							long varLongMin = varLongRange.getMin();
							long varLongMax = varLongRange.getMax();
							try {
								varIntMin = SafeCast.toIntExact(varLongMin);
								varIntMax = SafeCast.toIntExact(varLongMax);
							} catch (ArithmeticException e) {
								throw new PrismException("UMB variable " + var.name + " exceeds the range of an int");
							}
						} else {
							// Default to min/max values for (u)ints
							if (var.getType().type == UMBType.Type.INT) {
								if (bitPacking.getVariableSize(i) > 32) {
									throw new PrismException("UMB variable " + var.name + " exceeds the range of an int");
								}
								varIntMin = -(1 << (bitPacking.getVariableSize(i) - 1));
								varIntMax = (1 << (bitPacking.getVariableSize(i) - 1)) -1;
							} else {
								if (bitPacking.getVariableSize(i) >= 32) {
									throw new PrismException("UMB variable " + var.name + " exceeds the range of an int");
								}
								varIntMin = 0;
								varIntMax = (1 << bitPacking.getVariableSize(i)) - 1;
							}
						}
						// Note: we do not yet allow 0-range variables
						if (varIntMin == varIntMax) {
							varIntMax++;
						}
						varDecl = new DeclarationInt(Expression.Int(varIntMin), Expression.Int(varIntMax));
						break;
					case DOUBLE:
						varDecl = new DeclarationDoubleUnbounded();
						break;
					default:
						throw new PrismException("Unknown variable type in UMB index: " + var.getType().type);
				}
				varList.addVar(varNames.get(i), varDecl, -1);
			}
		} catch (UMBException e) {
			throw new RuntimeException(e);
		}
	}

	@Override
	public void extractStates(IOUtils.StateDefnConsumer storeStateDefn) throws PrismException
	{
		// If there is no info, just assume that states comprise a single integer value
		if (!providesStates()) {
			super.extractStates(storeStateDefn);
			return;
		}
		// Otherwise, extract state variable info
		extractValuationDefinitions(UMBIndex.UMBEntity.STATES, storeStateDefn);
	}

	@Override
	public void extractObservationDefinitions(IOUtils.StateDefnConsumer storeObservationDefn) throws PrismException
	{
		// If there is no info, just assume that states comprise a single integer value
		if (!providesObservations()) {
			super.extractObservationDefinitions(storeObservationDefn);
			return;
		}
		// Otherwise, extract observation observable info
		extractValuationDefinitions(UMBIndex.UMBEntity.OBSERVATIONS, storeObservationDefn);
	}

	/**
	 * Extract the values of all variables from the valuations for an entity (states or observations).
	 * @param entity States or observations?
	 * @param storeDefn Consumer for (entity index, variable index, value) triples
	 */
	private void extractValuationDefinitions(UMBIndex.UMBEntity entity, IOUtils.StateDefnConsumer storeDefn) throws PrismException
	{
		try {
			// Look up variable info once, rather than for each valuation
			UMBBitPacking bitPacking = umbIndex.getValuationBitPacking(entity);
			int numVars = bitPacking.getNumVariables();
			UMBType.Type[] types = new UMBType.Type[numVars];
			int[] offsets = new int[numVars];
			int[] sizes = new int[numVars];
			for (int i = 0; i < numVars; i++) {
				types[i] = bitPacking.getVariable(i).getType().type;
				offsets[i] = bitPacking.getVariableOffset(i);
				sizes[i] = bitPacking.getVariableSize(i);
			}
			int[] index = new int[1];
			umbReader.extractValuations(entity, bitString -> {
				try {
					int s = index[0]++;
					for (int i = 0; i < numVars; i++) {
						storeDefn.accept(s, i, getBitStringValue(bitString, types[i], offsets[i], sizes[i], bitPacking, i));
					}
				} catch (UMBException | PrismException e) {
					throw new RuntimeException(e.getMessage());
				}
			});
		} catch (UMBException | RuntimeException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	/**
	 * Get the value of a variable, of the given type, offset and size, from a bit string, as an Object.
	 * The bit packing and variable index are only used for error messages.
	 */
	private static Object getBitStringValue(UMBBitString bitString, UMBType.Type type, int offset, int size, UMBBitPacking bitPacking, int i) throws UMBException
	{
		switch (type) {
			case BOOL:
				return bitString.getBoolean(offset, size);
			case INT:
				try {
					return SafeCast.toIntExact(bitString.getLong(offset, size));
				} catch (ArithmeticException e) {
					throw new UMBException("UMB variable " + bitPacking.getVariable(i).name + " exceeds the range of an int");
				}
			case UINT:
				try {
					return SafeCast.toIntExact(bitString.getULong(offset, size));
				} catch (ArithmeticException e) {
					throw new UMBException("UMB variable " + bitPacking.getVariable(i).name + " exceeds the range of an int");
				}
			case DOUBLE:
				return bitString.getDouble(offset, size);
			default:
				throw new UMBException("Unknown UMB variable type: " + type);
		}
	}

	@Override
	public int computeMaxNumChoices() throws PrismException
	{
		try {
			return SafeCast.toInt(umbReader.extractMaxStateChoiceCount());
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	@SuppressWarnings("unchecked")
	public <Value> void extractMCTransitions(IOUtils.MCTransitionConsumer<Value> storeTransition, Evaluator<Value> eval) throws PrismException
	{
		try {
			// Extract transition info
			int[] stateTransitionOffsets = getStateOffsets();
			BitSet deadlockStates = getDeadlockStates();
			IntList transitionSuccessors = new IntArrayList(numTransitions);
			umbReader.extractBranchTargets(l -> transitionSuccessors.add((int) l));
			ValueListFromPrimitives<Value> valueListFromPrimitives = new ValueListFromPrimitives<>(eval, numTransitions, umbIndex.getBranchProbabilityType());
			List<Value> transitionProbabilities = valueListFromPrimitives.valueList;
			umbReader.extractBranchProbabilities(valueListFromPrimitives.primitiveConsumer);

			// For CTMCs, extract exit rates
			List<Value> exitRates = null;
			boolean ctmc = getModelInfo().getModelType() == ModelType.CTMC;
			if (ctmc) {
				valueListFromPrimitives = new ValueListFromPrimitives<>(eval, numStates, umbIndex.getExitRateType());
				exitRates = valueListFromPrimitives.valueList;
				umbReader.extractExitRates(valueListFromPrimitives.primitiveConsumer);
			}

			// Extract action info
			Object firstAction = getModelInfo().getActions().get(0);
			IntList transitionActionIndices = null;
			boolean hasActions = umbReader.hasBranchActionIndices();
			if (hasActions) {
				transitionActionIndices = new IntArrayList(numTransitions);
				umbReader.extractBranchActionIndices(transitionActionIndices::add);
			}

			// Check transitions as they are stored
			// (for CTMCs, we check the probabilities, before they are multiplied by the exit rates)
			ImportChecks<Value> checks = new ImportChecks<>(getModelInfo().getModelType(), numStates, numChoices, checkSums, sumRoundOff, eval);

			// Convert sparse storage to transitions and store (unless zero)
			boolean intervals = getModelInfo().getModelType().intervals();
			for (int s = 0; s < numStates; s++) {
				if (ctmc && !(eval.isFinite(exitRates.get(s)) && eval.geq(exitRates.get(s), eval.zero()))) {
					throw new PrismException("Exit rate " + exitRates.get(s) + " of state " + s + " is not valid");
				}
				// (if the exit rate is zero, there are no transitions, so the probabilities do not matter)
				boolean check = !ctmc || !eval.isZero(exitRates.get(s));
				for (int j = stateTransitionOffsets[s]; j < stateTransitionOffsets[s + 1]; j++) {
					Value v;
					if (intervals) {
						v = (Value) new Interval<>(transitionProbabilities.get(2 * j), transitionProbabilities.get(2 * j + 1));
					} else {
						v = transitionProbabilities.get(j);
					}
					if (check) {
						checks.transition(s, 0, v);
					}
					if (zeroTransitions.get(j)) {
						continue;
					}
					if (ctmc) {
						v = eval.multiply(v, exitRates.get(s));
					}
					Object action = hasActions ? getModelInfo().getActions().get(transitionActionIndices.getInt(j)) : firstAction;
					storeTransition.accept(s, transitionSuccessors.getInt(j), v, action);
				}
				// Add self-loop for deadlocks if needed
				if (fixdl && deadlockStates.get(s)) {
					storeTransition.accept(s, s, eval.one(), null);
				}
			}

			checks.done();
			inexactState = ctmc ? -1 : checks.getInexactState();

			// Transitions now extracted, so the UMB reader no longer needs to hold them
			umbReader.releaseTransitionData();
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	@SuppressWarnings("unchecked")
	public <Value> void extractMDPTransitions(IOUtils.MDPTransitionConsumer<Value> storeTransition, Evaluator<Value> eval) throws PrismException
	{
		try {
			// Extract transition info
			int[] stateChoiceOffsets = getStateOffsets();
			BitSet deadlockStates = getDeadlockStates();
			IntList choiceTransitionOffsets = new IntArrayList(numChoices + 1);
			umbReader.extractChoiceBranchOffsets(l -> choiceTransitionOffsets.add((int) l));
			IntList transitionSuccessors = new IntArrayList(numTransitions);
			umbReader.extractBranchTargets(l -> transitionSuccessors.add((int) l));
			ValueListFromPrimitives<Value> valueListFromPrimitives = new ValueListFromPrimitives<>(eval, numTransitions, umbIndex.getBranchProbabilityType());
			List<Value> transitionProbabilities = valueListFromPrimitives.valueList;
			umbReader.extractBranchProbabilities(valueListFromPrimitives.primitiveConsumer);

			// Extract action info
			Object firstAction = getModelInfo().getActions().get(0);
			IntList choiceActionIndices = null;
			boolean hasActions = umbReader.hasChoiceActionIndices();
			if (hasActions) {
				choiceActionIndices = new IntArrayList(numChoices);
				umbReader.extractChoiceActionIndices(choiceActionIndices::add);
			}

			// Convert sparse storage to transitions, check and store (unless zero)
			ImportChecks<Value> checks = createChecks(numChoices, eval);
			boolean intervals = getModelInfo().getModelType().intervals();
			for (int s = 0; s < numStates; s++) {
				for (int i = stateChoiceOffsets[s]; i < stateChoiceOffsets[s + 1]; i++) {
					int iState = i - stateChoiceOffsets[s];
					if (choiceTransitionOffsets.getInt(i) == choiceTransitionOffsets.getInt(i + 1)) {
						throw new PrismException("Choice " + iState + " of state " + s + " has no transitions");
					}
					Object action = hasActions ? getModelInfo().getActions().get(choiceActionIndices.getInt(i)) : firstAction;
					for (int j = choiceTransitionOffsets.getInt(i); j < choiceTransitionOffsets.getInt(i + 1); j++) {
						Value v;
						if (intervals) {
							v = (Value) new Interval<>(transitionProbabilities.get(2 * j), transitionProbabilities.get(2 * j + 1));
						} else {
							v = transitionProbabilities.get(j);
						}
						checks.transition(s, iState, v);
						if (!eval.isZero(v)) {
							storeTransition.accept(s, iState, transitionSuccessors.getInt(j), v, action);
						}
					}
				}
				// Add self-loop for deadlocks if needed
				if (fixdl && deadlockStates.get(s)) {
					storeTransition.accept(s, 0, s, eval.one(), null);
				}
			}

			checks.done();
			inexactState = checks.getInexactState();

			// Transitions now extracted, so the UMB reader no longer needs to hold them
			umbReader.releaseTransitionData();
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	public IOUtils.SparseMCTransitions extractMCTransitionsSparse() throws PrismException
	{
		// We can extract directly from the UMB file for (double-valued) DTMCs
		UMBType probType = umbIndex.getBranchProbabilityType();
		boolean direct = getModelInfo().getModelType() == ModelType.DTMC
				&& probType != null && probType.type.isDouble() && !probType.type.isInterval();
		if (!direct) {
			return super.extractMCTransitionsSparse();
		}
		try {
			IOUtils.SparseMCTransitions trans = new IOUtils.SparseMCTransitions();
			trans.rowStarts = getStateOffsets();
			trans.probabilities = extractDoubleArray(numTransitions, umbReader::extractBranchProbabilities);
			// If there are transitions to omit (zeros) or add (deadlocks), or any that are not valid,
			// use extractMCTransitions instead, which does this and reports errors
			storeDeadlocks(trans.rowStarts, new BitSet());
			if (!areDistributions(trans.rowStarts, trans.probabilities) || (fixdl && !deadlocks.isEmpty())) {
				findDeadlocks();
				return super.extractMCTransitionsSparse();
			}
			trans.successors = extractIntArray(numTransitions, umbReader::extractBranchTargets);
			trans.actions = extractActions(numTransitions, umbReader.hasBranchActionIndices() ? umbReader::extractBranchActionIndices : null);
			// Transitions now extracted, so the UMB reader no longer needs to hold them
			umbReader.releaseTransitionData();
			return trans;
		} catch (UMBException | RuntimeException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	public IOUtils.SparseMDPTransitions extractMDPTransitionsSparse() throws PrismException
	{
		// We can extract directly from the UMB file for (double-valued) MDPs
		UMBType probType = umbIndex.getBranchProbabilityType();
		boolean direct = getModelInfo().getModelType() == ModelType.MDP
				&& probType != null && probType.type.isDouble() && !probType.type.isInterval();
		if (!direct) {
			return super.extractMDPTransitionsSparse();
		}
		try {
			IOUtils.SparseMDPTransitions trans = new IOUtils.SparseMDPTransitions();
			trans.rowStarts = getStateOffsets();
			trans.choiceStarts = extractIntArray(numChoices + 1, umbReader::extractChoiceBranchOffsets);
			trans.probabilities = extractDoubleArray(numTransitions, umbReader::extractBranchProbabilities);
			// If there are transitions to omit (zeros) or add (deadlocks), or any that are not valid,
			// use extractMDPTransitions instead, which does this and reports errors
			boolean emptyChoices = false;
			for (int i = 0; i < numChoices; i++) {
				emptyChoices |= trans.choiceStarts[i] == trans.choiceStarts[i + 1];
			}
			boolean deadlocksToFix = !getDeadlockStates().isEmpty() && fixdl;
			if (emptyChoices || deadlocksToFix || !areDistributions(trans.choiceStarts, trans.probabilities)) {
				return super.extractMDPTransitionsSparse();
			}
			trans.successors = extractIntArray(numTransitions, umbReader::extractBranchTargets);
			trans.actions = extractActions(numChoices, umbReader.hasChoiceActionIndices() ? umbReader::extractChoiceActionIndices : null);
			// Transitions now extracted, so the UMB reader no longer needs to hold them
			umbReader.releaseTransitionData();
			return trans;
		} catch (UMBException | RuntimeException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	public void extractLTSTransitions(IOUtils.LTSTransitionConsumer storeTransition) throws PrismException
	{
		try {
			// Extract transition info
			int[] stateChoiceOffsets = getStateOffsets();
			BitSet deadlockStates = getDeadlockStates();
			int[] choiceTransitionOffsets = extractIntArray(numChoices + 1, umbReader::extractChoiceBranchOffsets);
			for (int i = 0; i <= numChoices; i++) {
				if (choiceTransitionOffsets[i] != i) {
					throw new PrismException("Choices of LTSs should have exactly one transition");
				}
			}
			IntList transitionSuccessors = new IntArrayList(numTransitions);
			umbReader.extractBranchTargets(l -> transitionSuccessors.add((int) l));

			// Extract action info
			Object firstAction = getModelInfo().getActions().get(0);
			IntList choiceActionIndices = null;
			boolean hasActions = umbReader.hasChoiceActionIndices();
			if (hasActions) {
				choiceActionIndices = new IntArrayList(numChoices);
				umbReader.extractChoiceActionIndices(choiceActionIndices::add);
			}

			// Convert sparse storage to transitions and store
			int iLo = 0, iHi = 0;
			for (int s = 0; s < numStates; s++) {
				iLo = iHi;
				iHi = stateChoiceOffsets[s + 1];
				int iCount = 0;
				for (int i = iLo; i < iHi; i++) {
					Object action = hasActions ? getModelInfo().getActions().get(choiceActionIndices.getInt(i)) : firstAction;
					storeTransition.accept(s, iCount, transitionSuccessors.getInt(i), action);
					iCount++;
				}
				// Add self-loop for deadlocks if needed
				if (fixdl && deadlockStates.get(s)) {
					storeTransition.accept(s, 0, s, null);
				}
			}

			// Transitions now extracted, so the UMB reader no longer needs to hold them
			umbReader.releaseTransitionData();
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	public void extractLabelsAndInitialStates(BiConsumer<Integer, Integer> storeLabel, Consumer<Integer> storeInit, Consumer<Integer> storeDeadlock) throws PrismException
	{
		try {
			// Extract initial states
			umbReader.extractInitialStates(s -> storeInit.accept(SafeCast.toIntExact(s)));
			// Extract labels
			int numLabels = labelIDs.size();
			for (int i = 0; i < numLabels; i++) {
				int finalI = i;
				umbReader.extractStateAP(labelIDs.get(i), s -> storeLabel.accept(SafeCast.toIntExact(s), finalI));
			}
			// If a "deadlock" AP is stored, use it to store deadlock state info
			if (storeDeadlock != null) {
				String deadlockId = null;
				if (umbIndex.hasAPAnnotationWithAlias("deadlock")) {
					deadlockId = umbIndex.getAPAnnotationByAlias("deadlock").id;
				} else if (umbIndex.getAPAnnotations().get("deadlock") != null) {
					deadlockId = "deadlock";
				}
				if (deadlockId != null) {
					umbReader.extractStateAP(deadlockId, s -> storeDeadlock.accept(SafeCast.toIntExact(s)));
				}
			}
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	public void extractObservations(IOUtils.StateIntConsumer storeObservation) throws PrismException
	{
		try {
			// Extract observations from UMB
			IntList stateObservations = new IntArrayList(numStates);
			umbReader.extractStateObservations(l -> stateObservations.add((int) l));
			// Store observations in model
			for (int s = 0; s < numStates; s++) {
				storeObservation.accept(s, stateObservations.getInt(s));
			}
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	public <Value> void extractStateRewards(int rewardIndex, BiConsumer<Integer, Value> storeReward, Evaluator<Value> eval) throws PrismException
	{
		try {
			if (!basicRewardInfo.rewardStructHasStateRewards(rewardIndex)) {
				return;
			}
			umbReader.extractStateRewards(rewardIndex, primitivesToValues(eval, new IndexedConsumer<>(storeReward), umbIndex.getRewardAnnotation(rewardIndex).getType()));
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	public <Value> void extractMCTransitionRewards(int rewardIndex, IOUtils.TransitionRewardConsumer<Value> storeReward, Evaluator<Value> eval) throws PrismException
	{
		if (!basicRewardInfo.rewardStructHasTransitionRewards(rewardIndex)) {
			return;
		}

		try {
			// Extract transition rewards from UMB
			ValueListFromPrimitives<Value> valueListFromPrimitives = new ValueListFromPrimitives<>(eval, numTransitions, umbIndex.getRewardAnnotation(rewardIndex).getType());
			List<Value> transRewards = valueListFromPrimitives.valueList;
			umbReader.extractBranchRewards(rewardIndex, valueListFromPrimitives.primitiveConsumer);

			// Find where the transitions for each state are, and any with probability/rate zero,
			// which are omitted from the model, so do not have an index (and their rewards are ignored)
			int[] stateTransitionOffsets = getStateOffsets();
			if (zeroTransitions == null) {
				findDeadlocks();
			}
			IntList transitionSuccessors = null;
			if (transitionRewardIndexing == TransitionRewardIndexing.STATE) {
				IntList successors = new IntArrayList(numTransitions);
				umbReader.extractBranchTargets(l -> successors.add((int) l));
				transitionSuccessors = successors;
				mergeParallelTransitionRewards(transRewards, stateTransitionOffsets, transitionSuccessors, zeroTransitions, eval);
			}

			// Convert sparse storage to reward list and store
			for (int s = 0; s < numStates; s++) {
				int i = 0;
				for (int j = stateTransitionOffsets[s]; j < stateTransitionOffsets[s + 1]; j++) {
					if (zeroTransitions.get(j)) {
						continue;
					}
					Value v = transRewards.get(j);
					if (!eval.isZero(v)) {
						switch (transitionRewardIndexing) {
							case STATE:
								storeReward.accept(s, transitionSuccessors.getInt(j), v);
								break;
							case OFFSET:
								storeReward.accept(s, i, v);
								break;
							default:
								throw new PrismException("Unknown transition reward indexing " + transitionRewardIndexing);
						}
					}
					i++;
				}
			}
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	/**
	 * Merge the rewards for transitions with the same successor, from the same state (Markov chains, where
	 * they may have different actions) or choice (MDPs), for when they are not stored separately.
	 * The first one gets the average, weighted by probability, which preserves expected rewards,
	 * and the others get zero. Transitions with probability zero are ignored.
	 * For interval models, this is only possible if the rewards are the same.
	 * @param transRewards The rewards for all transitions (modified)
	 * @param transitionOffsets The index of the first transition for each state/choice (plus the total number)
	 * @param transitionSuccessors The successor states for all transitions
	 * @param zeroTransitions The transitions with probability zero
	 * @param eval Evaluator for Value objects
	 * @return The transitions that have been merged into an earlier one
	 */
	private <Value> BitSet mergeParallelTransitionRewards(List<Value> transRewards, int[] transitionOffsets, IntList transitionSuccessors, BitSet zeroTransitions, Evaluator<Value> eval) throws PrismException, UMBException
	{
		BitSet merged = new BitSet();
		boolean intervals = getModelInfo().getModelType().intervals();
		// Probabilities are only needed (so extracted) if there are any such transitions
		List<Value> probs = null;
		// Index of the last transition found that was the first one to each state
		int[] first = new int[numStates];
		Arrays.fill(first, -1);
		for (int c = 0; c < transitionOffsets.length - 1; c++) {
			int iLo = transitionOffsets[c];
			int iHi = transitionOffsets[c + 1];
			for (int i = iLo; i < iHi; i++) {
				if (zeroTransitions.get(i)) {
					continue;
				}
				int s2 = transitionSuccessors.getInt(i);
				int j = first[s2];
				if (j < iLo) {
					first[s2] = i;
					continue;
				}
				merged.set(i);
				if (intervals) {
					if (!eval.equals(transRewards.get(j), transRewards.get(i))) {
						throw new PrismNotSupportedException("Import of repeated transitions to state " + s2 + " with different rewards is not supported for " + getModelInfo().getModelType() + "s");
					}
					transRewards.set(i, eval.zero());
					continue;
				}
				if (probs == null) {
					ValueListFromPrimitives<Value> probsFromPrimitives = new ValueListFromPrimitives<>(eval, numTransitions, umbIndex.getBranchProbabilityType());
					probs = probsFromPrimitives.valueList;
					umbReader.extractBranchProbabilities(probsFromPrimitives.primitiveConsumer);
				}
				Value prob = eval.add(probs.get(j), probs.get(i));
				Value total = eval.add(eval.multiply(probs.get(j), transRewards.get(j)), eval.multiply(probs.get(i), transRewards.get(i)));
				transRewards.set(j, eval.divide(total, prob));
				transRewards.set(i, eval.zero());
				probs.set(j, prob);
			}
		}
		return merged;
	}

	@Override
	public <Value> void extractMDPTransitionRewards(int rewardIndex, IOUtils.TransitionRewardConsumer<Value> storeReward, Evaluator<Value> eval) throws PrismException
	{
		if (!basicRewardInfo.rewardStructHasTransitionRewards(rewardIndex)) {
			return;
		}

		try {
			// Extract transition rewards from UMB
			ValueListFromPrimitives<Value> valueListFromPrimitives = new ValueListFromPrimitives<>(eval, numChoices, umbIndex.getRewardAnnotation(rewardIndex).getType());
			List<Value> transRewards = valueListFromPrimitives.valueList;
			umbReader.extractChoiceRewards(rewardIndex, valueListFromPrimitives.primitiveConsumer);

			// Convert sparse storage to reward list and store
			int[] stateChoiceOffsets = getStateOffsets();
			for (int s = 0; s < numStates; s++) {
				for (int i = stateChoiceOffsets[s]; i < stateChoiceOffsets[s + 1]; i++) {
					Value v = transRewards.get(i);
					if (!eval.isZero(v)) {
						storeReward.accept(s, i - stateChoiceOffsets[s], v);
					}
				}
			}
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	@Override
	public <Value> void extractMDPTransitionSuccRewards(int rewardIndex, IOUtils.TransitionSuccRewardConsumer<Value> storeReward, Evaluator<Value> eval) throws PrismException
	{
		// Rewards are stored by position within the choice, amongst the transitions of the model
		extractMDPTransitionSuccRewards(rewardIndex, storeReward, null, eval);
	}

	@Override
	public <Value> void extractMDPTransitionSuccRewardsByTarget(int rewardIndex, IOUtils.TransitionStateSuccRewardConsumer<Value> storeReward, Evaluator<Value> eval) throws PrismException
	{
		extractMDPTransitionSuccRewards(rewardIndex, null, storeReward, eval);
	}

	/**
	 * Extract transition successor rewards (from the branch rewards in the UMB file),
	 * either by position within the choice or by target state, depending on which of
	 * {@code storeByPosition} and {@code storeByTarget} is non-null.
	 * Transitions with probability zero are omitted from the model, so their rewards are ignored.
	 * Transitions in a choice with the same successor are always merged if rewards are by target state.
	 * Otherwise, whether they are depends on how the model is stored.
	 */
	private <Value> void extractMDPTransitionSuccRewards(int rewardIndex, IOUtils.TransitionSuccRewardConsumer<Value> storeByPosition, IOUtils.TransitionStateSuccRewardConsumer<Value> storeByTarget, Evaluator<Value> eval) throws PrismException
	{
		if (!basicRewardInfo.rewardStructHasTransitionSuccRewards(rewardIndex)) {
			return;
		}

		try {
			// Extract (branch) rewards, and info about choices and transitions, from UMB
			ValueListFromPrimitives<Value> valueListFromPrimitives = new ValueListFromPrimitives<>(eval, numTransitions, umbIndex.getRewardAnnotation(rewardIndex).getType());
			List<Value> transRewards = valueListFromPrimitives.valueList;
			umbReader.extractBranchRewards(rewardIndex, valueListFromPrimitives.primitiveConsumer);
			int[] stateChoiceOffsets = getStateOffsets();
			int[] choiceTransitionOffsets = extractIntArray(numChoices + 1, umbReader::extractChoiceBranchOffsets);
			BitSet omitted = findZeroMDPTransitions();

			// Merge rewards if needed
			IntList transitionSuccessors = new IntArrayList(numTransitions);
			if (storeByTarget != null || transitionsAreMerged(stateChoiceOffsets, choiceTransitionOffsets, omitted)) {
				umbReader.extractBranchTargets(l -> transitionSuccessors.add((int) l));
				omitted.or(mergeParallelTransitionRewards(transRewards, choiceTransitionOffsets, transitionSuccessors, omitted, eval));
			}

			// Convert sparse storage to reward list and store
			for (int s = 0; s < numStates; s++) {
				for (int i = stateChoiceOffsets[s]; i < stateChoiceOffsets[s + 1]; i++) {
					int j = 0;
					for (int k = choiceTransitionOffsets[i]; k < choiceTransitionOffsets[i + 1]; k++) {
						if (omitted.get(k)) {
							continue;
						}
						Value v = transRewards.get(k);
						if (!eval.isZero(v)) {
							if (storeByTarget != null) {
								storeByTarget.accept(s, i - stateChoiceOffsets[s], transitionSuccessors.getInt(k), v);
							} else {
								storeByPosition.accept(s, i - stateChoiceOffsets[s], j, v);
							}
						}
						j++;
					}
				}
			}
		} catch (UMBException e) {
			throw new PrismException("UMB import problem: " + e.getMessage());
		}
	}

	/**
	 * Find any transitions with probability zero, for an MDP-like model.
	 */
	private BitSet findZeroMDPTransitions() throws PrismException, UMBException
	{
		BitSet zeros = new BitSet();
		umbReader.extractBranchProbabilities(zeroFinder(umbIndex.getBranchProbabilityType(), zeros));
		return zeros;
	}

	/**
	 * Does the model that has been built (if any) store transitions from the same choice to the same state
	 * as a single one, i.e., are there choices with fewer transitions than in the UMB file
	 * (not counting those with probability zero)?
	 */
	private boolean transitionsAreMerged(int[] stateChoiceOffsets, int[] choiceTransitionOffsets, BitSet zeros)
	{
		if (modelLookup == null) {
			return false;
		}
		NondetModel<?> model = (NondetModel<?>) modelLookup;
		for (int s = 0; s < numStates; s++) {
			for (int i = stateChoiceOffsets[s]; i < stateChoiceOffsets[s + 1]; i++) {
				int numNonZero = 0;
				for (int k = choiceTransitionOffsets[i]; k < choiceTransitionOffsets[i + 1]; k++) {
					if (!zeros.get(k)) {
						numNonZero++;
					}
				}
				if (model.getNumTransitions(s, i - stateChoiceOffsets[s]) < numNonZero) {
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public boolean supportsIndependentTransAndTransSuccRewards()
	{
		// UMB stores choice and branch rewards independently, so both can genuinely be
		// present at once for the same reward structure
		return true;
	}

	@Override
	public void importDone()
	{
		umbReader.releaseData();
	}

	// Utility methods

	/**
	 * Something that extracts (long) values from a UMB file and passes them to a consumer.
	 */
	@FunctionalInterface
	private interface UMBLongExtractor
	{
		void extract(LongConsumer longConsumer) throws UMBException;
	}

	/**
	 * Something that extracts (int) values from a UMB file and passes them to a consumer.
	 */
	@FunctionalInterface
	private interface UMBIntExtractor
	{
		void extract(IntConsumer intConsumer) throws UMBException;
	}

	/**
	 * Something that extracts (double) values from a UMB file and passes them to a consumer.
	 */
	@FunctionalInterface
	private interface UMBDoubleExtractor
	{
		void extract(it.unimi.dsi.fastutil.doubles.DoubleConsumer doubleConsumer) throws UMBException;
	}

	/**
	 * Extract (long) values from a UMB file into a new int array of the specified size.
	 */
	private static int[] extractIntArray(int size, UMBLongExtractor extractor) throws UMBException
	{
		int[] array = new int[size];
		int[] count = new int[1];
		extractor.extract(l -> array[count[0]++] = SafeCast.toIntExact(l));
		if (count[0] != size) {
			throw new UMBException("Expected " + size + " values but found " + count[0]);
		}
		return array;
	}

	/**
	 * Extract (double) values from a UMB file into a new double array of the specified size.
	 */
	private static double[] extractDoubleArray(int size, UMBDoubleExtractor extractor) throws UMBException
	{
		double[] array = new double[size];
		int[] count = new int[1];
		extractor.extract(d -> array[count[0]++] = d);
		if (count[0] != size) {
			throw new UMBException("Expected " + size + " values but found " + count[0]);
		}
		return array;
	}

	/**
	 * Check, for some probability distributions stored one after another, that all probabilities are positive
	 * (so not zero) and finite and, if required, that they sum to 1. Empty distributions are ignored.
	 * This does the same as {@link ImportChecks} but quickly, and without saying what is wrong.
	 * @param starts The index of the first probability in each distribution (plus the total number)
	 */
	private boolean areDistributions(int[] starts, double[] probs)
	{
		for (int i = 0; i < starts.length - 1; i++) {
			int jLo = starts[i];
			int jHi = starts[i + 1];
			double sum = 0.0;
			for (int j = jLo; j < jHi; j++) {
				// (written so as to detect NaN)
				if (!(probs[j] > 0.0)) {
					return false;
				}
				sum += probs[j];
			}
			if (checkSums ? jLo < jHi && !(Math.abs(sum - 1.0) <= sumRoundOff) : sum == Double.POSITIVE_INFINITY) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Extract action indices from a UMB file and convert them to a new array of action objects,
	 * or, if {@code extractor} is null, create an array storing the first (default) action.
	 */
	private Object[] extractActions(int size, UMBIntExtractor extractor) throws UMBException, PrismException
	{
		List<Object> actionList = getModelInfo().getActions();
		Object[] actions = new Object[size];
		if (extractor == null) {
			Arrays.fill(actions, actionList.get(0));
		} else {
			int[] count = new int[1];
			extractor.extract(i -> actions[count[0]++] = actionList.get(i));
			if (count[0] != size) {
				throw new UMBException("Expected " + size + " actions but found " + count[0]);
			}
		}
		return actions;
	}

	/**
	 * Decode (continuous numerical) values, supplied via a consumer,
	 * from an encoding into primitive types, and pass to a Value consumer.
	 * The primitives are either doubles or BigRationals encoded as pairs of longs
	 * (as done for export by UMBExporter), as specified by the
	 * UMB type of the values, and they are converted if needed to match the evaluator:
	 * doubles become BigRationals via their (shortest) decimal representation, e.g.,
	 * 0.4 becomes 2/5, matching how decimal values in text files are interpreted;
	 * BigRationals become the closest double.
	 * @param eval Evaluator for the values
	 * @param valueConsumer The consumer for the values to encode
	 * @param type The UMB type of the values
	 */
	@SuppressWarnings("unchecked")
	private static <Value> Consumer<?> primitivesToValues(Evaluator<Value> eval, Consumer<Value> valueConsumer, UMBType type)
	{
		boolean fromRationals = type.type.isRational();
		if (eval.exact()) {
			Consumer<BigRational> consumerBigRationals = (Consumer<BigRational>) valueConsumer;
			if (fromRationals) {
				return new ModelAccessIterators.PackBigRationals(consumerBigRationals);
			} else {
				return (it.unimi.dsi.fastutil.doubles.DoubleConsumer) d -> consumerBigRationals.accept(doubleToBigRational(d));
			}
		} else {
			if (fromRationals) {
				Consumer<Double> consumerDoubles = (Consumer<Double>) valueConsumer;
				return new ModelAccessIterators.PackBigRationals(r -> consumerDoubles.accept(r.doubleValue()));
			} else {
				return valueConsumer;
			}
		}
	}

	/**
	 * Convert a double to a BigRational, via its (shortest) decimal representation,
	 * e.g., 0.4 becomes 2/5, rather than the exact (binary) value of the double.
	 */
	private static BigRational doubleToBigRational(double d)
	{
		return new BigRational(Double.toString(d));
	}

	// Utility classes

	/**
	 * Helper class to create a list of Values, decoded from their encoding into primitives
	 * (see {@link #primitivesToValues(Evaluator, Consumer, UMBType)}).
	 */
	private static class ValueListFromPrimitives<Value>
	{
		List<Value> valueList;
		Consumer<?> primitiveConsumer;

		@SuppressWarnings("unchecked")
		ValueListFromPrimitives(Evaluator<Value> eval, int size, UMBType type)
		{
			boolean fromRationals = type.type.isRational();
			if (eval.exact()) {
				List<BigRational> valueListBigRationals = new ArrayList<>(size);
				valueList = (List<Value>) valueListBigRationals;
				if (fromRationals) {
					primitiveConsumer = new ModelAccessIterators.PackBigRationals(valueListBigRationals::add);
				} else {
					primitiveConsumer = (it.unimi.dsi.fastutil.doubles.DoubleConsumer) d -> valueListBigRationals.add(doubleToBigRational(d));
				}
			} else {
				DoubleList valueListDoubles = new DoubleArrayList(size);
				valueList = (List<Value>) valueListDoubles;
				if (fromRationals) {
					primitiveConsumer = new ModelAccessIterators.PackBigRationals(r -> valueListDoubles.add(r.doubleValue()));
				} else {
					primitiveConsumer = (it.unimi.dsi.fastutil.doubles.DoubleConsumer) valueListDoubles::add;
				}
			}
		}
	}

	/**
	 * Class to map a long consumer to an int consumer.
	 */
	private static class LongConsumerToIntConsumer implements LongConsumer
	{
		IntConsumer out;

		LongConsumerToIntConsumer(IntConsumer out)
		{
			this.out = out;
		}

		@Override
		public void accept(long v)
		{
			out.accept(SafeCast.toIntExact(v));
		}
	}

	/**
	 * Class to add an increasing index to values from a Value consumer.
	 */
	private static class IndexedConsumer<Value> implements Consumer<Value>
	{
		BiConsumer<Integer, Value> out;
		int index;

		IndexedConsumer(BiConsumer<Integer, Value> out)
		{
			this.out = out;
		}

		@Override
		public void accept(Value v)
		{
			out.accept(index++, v);
		}
	}

	/**
	 * Class to add an increasing index to values from a double consumer.
	 */
	private static class IndexedDoubleConsumer implements DoubleConsumer
	{
		BiConsumer<Integer, Double> out;
		int index;

		IndexedDoubleConsumer(BiConsumer<Integer, Double> out)
		{
			this.out = out;
		}

		@Override
		public void accept(double d)
		{
			out.accept(index++, d);
		}
	}
}

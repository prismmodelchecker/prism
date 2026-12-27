package io.github.pmctools.umbj;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongConsumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests that {@link UMBReader} checks indices and offsets as they are read.
 */
public class UMBReaderTest
{
	private static final long[] TARGETS = { 1, 2, 1, 2 };
	private static final long[] STATE_CHOICES = { 0, 1, 2, 3 };
	private static final long[] CHOICE_BRANCHES = { 0, 2, 3, 4 };

	@TempDir
	File dir;

	/** Extraction from a UMB file */
	private interface Extractor
	{
		void extract(UMBReader reader, LongArrayList list) throws UMBException;
	}

	/** Create a writer for a file for a model with 3 states, 3 choices, 4 branches, 2 choice/branch actions and 2 observations */
	private static UMBWriter createWriter()
	{
		UMBWriter writer = new UMBWriter();
		UMBIndex index = writer.getUmbIndex();
		index.setTime(UMBIndex.Time.DISCRETE);
		index.setNumPlayers(1);
		index.setNumStates(3);
		index.setNumInitialStates(1);
		index.setNumChoices(3);
		index.setNumBranches(4);
		index.setNumObservations(2);
		index.setObservationsApplyTo(UMBIndex.UMBEntity.STATES);
		index.setNumChoiceActions(2);
		index.setNumBranchActions(2);
		index.setBranchProbabilityType(UMBType.contNum(true, false));
		return writer;
	}

	/** Write to a file and then extract some values */
	private long[] extract(UMBWriter writer, Extractor extractor) throws UMBException
	{
		File file = new File(dir, "test.umb");
		writer.export(file);
		LongArrayList list = new LongArrayList();
		extractor.extract(new UMBReader(file), list);
		return list.toLongArray();
	}

	private void checkFails(String message, UMBWriter writer, Extractor extractor)
	{
		UMBException e = assertThrows(UMBException.class, () -> extract(writer, extractor));
		assertTrue(e.getMessage().contains(message), e.getMessage());
	}

	@Test
	public void testOffsets() throws UMBException
	{
		Extractor extractor = (r, l) -> r.extractChoiceBranchOffsets(l::add);
		UMBWriter writer = createWriter();
		writer.addChoiceBranchOffsets(Arrays.stream(CHOICE_BRANCHES).iterator());
		assertArrayEquals(CHOICE_BRANCHES, extract(writer, extractor));
		long[][] invalid = { { 1, 2, 3, 4 }, { 0, 2, 2, 2 }, { 0, 2, 3, 6 }, { 0, 3, 2, 4 }, { 0, 2, -1, 4 }, { 0, 1L << 32, 1L << 32, 4 } };
		for (long[] offsets : invalid) {
			writer = createWriter();
			writer.addChoiceBranchOffsets(Arrays.stream(offsets).iterator());
			checkFails("from choices to branches", writer, extractor);
			for (Extractor extractorChoices : List.<Extractor>of((r, l) -> r.extractStateChoiceOffsets(l::add), (r, l) -> r.extractMaxStateChoiceCount())) {
				writer = createWriter();
				writer.addStateChoiceOffsets(Arrays.stream(offsets).iterator());
				checkFails("from states to choices", writer, extractorChoices);
			}
		}
	}

	@Test
	public void testDefaultOffsets() throws UMBException
	{
		// Offsets can be omitted, but only if there is one for each
		assertArrayEquals(STATE_CHOICES, extract(createWriter(), (r, l) -> r.extractStateChoiceOffsets(l::add)));
		checkFails("missing", createWriter(), (r, l) -> r.extractChoiceBranchOffsets(l::add));
	}

	@Test
	public void testBranchTargets() throws UMBException
	{
		Extractor extractor = (r, l) -> r.extractBranchTargets(l::add);
		UMBWriter writer = createWriter();
		writer.addBranchTargets(Arrays.stream(TARGETS).iterator());
		assertArrayEquals(TARGETS, extract(writer, extractor));
		for (long target : new long[] { 3, 7, 1L << 32, -1 }) {
			writer = createWriter();
			writer.addBranchTargets(Arrays.stream(new long[] { 1, target, 1, 2 }).iterator());
			checkFails("Invalid branch target " + Long.toUnsignedString(target), writer, extractor);
		}
	}

	@Test
	public void testActions() throws UMBException
	{
		List<String> strings = List.of("a", "b");
		for (int action : new int[] { 1, 2, -1 }) {
			UMBWriter writer = createWriter();
			writer.addChoiceActions(IntStream.of(0, action, 0).iterator(), strings);
			Extractor extractor = (r, l) -> r.extractChoiceActionIndices(l::add);
			if (action == 1) {
				assertArrayEquals(new long[] { 0, 1, 0 }, extract(writer, extractor));
			} else {
				checkFails("Invalid choice action", writer, extractor);
			}
			writer = createWriter();
			writer.addBranchActions(IntStream.of(0, action, 0, 0).iterator(), strings);
			extractor = (r, l) -> r.extractBranchActionIndices(l::add);
			if (action == 1) {
				assertArrayEquals(new long[] { 0, 1, 0, 0 }, extract(writer, extractor));
			} else {
				checkFails("Invalid branch action", writer, extractor);
			}
		}
	}

	@Test
	public void testObservations() throws UMBException
	{
		Extractor extractor = (r, l) -> r.extractStateObservations(l::add);
		for (long observation : new long[] { 1, 2, -1 }) {
			long[] observations = { 0, observation, 0 };
			UMBWriter writer = createWriter();
			writer.addStateObservations(Arrays.stream(observations).iterator());
			if (observation == 1) {
				assertArrayEquals(observations, extract(writer, extractor));
			} else {
				checkFails("Invalid observation", writer, extractor);
			}
		}
	}

	@Test
	public void testStatePlayers() throws UMBException
	{
		Extractor extractor = (r, l) -> r.extractStatePlayers(l::add);
		for (int player : new int[] { 1, 2, -1 }) {
			UMBWriter writer = createWriter();
			writer.getUmbIndex().setNumPlayers(2);
			writer.getUmbIndex().setPlayerNames(List.of("p1", "p2"));
			writer.addStatePlayers(IntStream.of(0, player, 0).iterator());
			if (player == 1) {
				assertArrayEquals(new long[] { 0, 1, 0 }, extract(writer, extractor));
			} else {
				checkFails("Invalid state player", writer, extractor);
			}
		}
	}

	@Test
	public void testRationals() throws UMBException
	{
		Extractor extractor = (r, l) -> r.extractBranchProbabilities((LongConsumer) l::add);
		long[] rationals = { 0, 1, 1, 1, 1, 2, 1, 2 };
		UMBWriter writer = createWriter();
		writer.addBranchProbabilities(new LongArrayList(rationals).iterator());
		assertArrayEquals(rationals, extract(writer, extractor));
		rationals[3] = 0;
		writer = createWriter();
		writer.addBranchProbabilities(new LongArrayList(rationals).iterator());
		checkFails("denominator 0", writer, extractor);
	}
}

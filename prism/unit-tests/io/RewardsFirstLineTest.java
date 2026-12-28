package io;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import prism.PrismException;

/**
 * Tests that the first line of .srew/.trew files (numbers of states, choices and rewards) is checked:
 * if it is missing, the first reward should not be silently ignored.
 */
public class RewardsFirstLineTest
{
	private static final String DTMC = "3 3\n0 1 1\n1 2 1\n2 2 1\n";
	/** (including a second choice in state 0) */
	private static final String MDP = "3 4 4\n0 0 1 1\n0 1 2 1\n1 0 2 1\n2 0 2 1\n";

	@TempDir
	File dir;

	private ExplicitModelImporter importer(String tra, String srew, String trew) throws PrismException
	{
		PrismExplicitImporter importer = (PrismExplicitImporter) ImportTestUtils.importerForText(dir, tra, trew);
		if (srew != null) {
			File file = new File(dir, "model.srew");
			try {
				Files.writeString(file.toPath(), srew);
			} catch (IOException e) {
				throw new PrismException(e.getMessage());
			}
			importer.addStateRewardsFile(file);
		}
		return importer;
	}

	private void checkError(String tra, String srew, String trew, String message) throws PrismException
	{
		for (String engine : ImportTestUtils.ENGINES_IMPORT) {
			String prop = tra == MDP ? "Rmax=? [ C<=3 ]" : "R=? [ C<=3 ]";
			PrismException e = ImportTestUtils.checkError(engine, importer(tra, srew, trew), prop);
			assertTrue(e.getMessage().contains(message), e.getMessage());
		}
	}

	@Test
	public void testValid() throws PrismException
	{
		// (exact mode does not support the C operator)
		for (String engine : new String[] { "explicit", "mtbdd" }) {
			ImportTestUtils.check(engine, importer(DTMC, "3 2\n0 5\n1 4\n", null), "R=? [ C<=3 ]", 9);
			ImportTestUtils.check(engine, importer(DTMC, null, "# Reward structure\n# Transition rewards\n3 2\n0 1 5\n1 2 4\n"), "R=? [ C<=3 ]", 9);
			ImportTestUtils.check(engine, importer(DTMC, null, "3 0\n"), "R=? [ C<=3 ]", 0);
			ImportTestUtils.check(engine, importer(MDP, null, "3 4 2\n0 0 1 5\n1 0 2 4\n"), "Rmax=? [ C<=3 ]", 9);
			// If state 2 is a deadlock, the choice added to fix this can be included or not
			String deadlock = "# Transitions (MDP)\n3 2 2\n0 0 1 1\n1 0 2 1\n";
			for (int numChoices : new int[] { 2, 3 }) {
				ImportTestUtils.check(engine, importer(deadlock, null, "3 " + numChoices + " 2\n0 0 1 5\n1 0 2 4\n"), "Rmax=? [ C<=3 ]", 9);
			}
		}
	}

	@Test
	public void testMissing() throws PrismException
	{
		checkError(DTMC, "0 5\n1 4\n", null, "should be \"3 m\"");
		checkError(DTMC, null, "0 1 5\n1 2 4\n", "should be \"3 m\"");
		checkError(DTMC, null, "# Reward structure\n# Transition rewards\n0 1 5\n1 2 4\n", "not \"0 1 5\") at line 3 ");
		checkError(MDP, null, "0 0 1 5\n1 0 2 4\n", "should be \"3 4 m\"");
		// (just one reward, so no other lines)
		checkError(DTMC, null, "0 1 5\n", "should be \"3 m\"");
		checkError(MDP, null, "0 0 1 5\n", "should be \"3 4 m\"");
		checkError(DTMC, null, "", "should be \"3 m\"");
	}

	@Test
	public void testWrongNumbers() throws PrismException
	{
		// States/choices
		checkError(DTMC, "4 2\n0 5\n1 4\n", null, "should be \"3 m\"");
		checkError(MDP, null, "3 3 2\n0 0 1 5\n1 0 2 4\n", "should be \"3 4 m\"");
		// Rewards (for an MDP, also ones that depend on the successor)
		checkError(DTMC, "3 1\n0 5\n1 4\n", null, "found 2 rewards, not the 1 expected");
		checkError(DTMC, null, "3 3\n0 1 5\n1 2 4\n", "found 2 rewards, not the 3 expected");
		checkError(DTMC, null, "3 1\n", "found 0 rewards, not the 1 expected");
		checkError(MDP, null, "3 4 3\n0 0 1 5\n1 0 2 4\n", "found 2 rewards, not the 3 expected");
		String mdpSucc = "3 4 5\n0 0 1 0.5\n0 0 2 0.5\n0 1 2 1\n1 0 2 1\n2 0 2 1\n";
		for (String engine : ImportTestUtils.ENGINES_IMPORT) {
			PrismException e = ImportTestUtils.checkError(engine, importer(mdpSucc, null, "3 4 2\n0 0 1 5\n"), "Rmax=? [ C<=3 ]");
			assertTrue(e.getMessage().contains("found 1 rewards, not the 2 expected"), e.getMessage());
		}
	}
}

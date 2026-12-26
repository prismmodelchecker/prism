package io;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.ImportTestUtils.UMBModel;
import prism.PrismException;

/**
 * Import of model files that are structurally invalid, e.g., whose indices are out of range. All engines should reject them.
 */
public class ImportStructureTest
{
	@TempDir
	File dir;

	static List<String> engines()
	{
		return ImportTestUtils.ENGINES_IMPORT;
	}

	private static final String DTMC = "# Transitions (DTMC)\n3 4\n0 1 0.5\n0 2 0.5\n1 1 1\n2 2 1\n";

	private void checkFails(String engine, String message, String... files) throws PrismException
	{
		ImportTestUtils.checkFails(engine, ImportTestUtils.importerForTextFiles(dir, files), message);
	}

	private void checkTransFails(String engine, String message, String header, String transitions) throws PrismException
	{
		checkFails(engine, message, "tra", header + "\n" + transitions);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testStates(String engine) throws PrismException
	{
		String header = "# Transitions (DTMC)\n3 4";
		checkTransFails(engine, "state index 3 is too large for 3 states) at line 4 of", header, "0 1 0.5\n0 3 0.5\n1 1 1\n2 2 1\n");
		checkTransFails(engine, "state index 3 is too large for 3 states) at line 6 of", header, "0 1 1\n1 1 1\n2 2 1\n3 1 1\n");
		checkTransFails(engine, "state index -1 is invalid", header, "0 1 0.5\n0 -1 0.5\n1 1 1\n2 2 1\n");
		// (with 4 states, the index would otherwise wrap round to 0 in the symbolic engines)
		checkTransFails(engine, "state index 4 is too large", "# Transitions (DTMC)\n4 5", "0 1 0.5\n0 4 0.5\n1 1 1\n2 2 1\n3 3 1\n");
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testCounts(String engine) throws PrismException
	{
		String transitions = "0 1 0.5\n0 2 0.5\n1 1 1\n2 2 1\n";
		checkTransFails(engine, "expected number of transitions (3)) at line 6 of", "# Transitions (DTMC)\n3 3", transitions);
		checkTransFails(engine, "found only 4 transitions, not the 6 expected", "# Transitions (DTMC)\n3 6", transitions);
		transitions = "0 0 1 0.5\n0 0 2 0.5\n0 1 2 1\n1 0 1 1\n2 0 2 1\n";
		checkTransFails(engine, "expected number of choices (3)", "# Transitions (MDP)\n3 3 5", transitions);
		checkTransFails(engine, "There are 4 choices, not the expected number (6)", "# Transitions (MDP)\n3 6 5", transitions);
		checkTransFails(engine, "invalid number of choices -4", "# Transitions (MDP)\n3 -4 5", transitions);
		checkTransFails(engine, "invalid number of states -1", "# Transitions (DTMC)\n-1 4", "0 0 1\n");
		checkTransFails(engine, "invalid number of states 2147483647", "# Transitions (DTMC)\n2147483647 1", "0 0 1\n");
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testChoices(String engine) throws PrismException
	{
		String header = "# Transitions (MDP)\n3 5 5";
		String end = "1 0 1 1\n2 0 2 1\n";
		checkTransFails(engine, "Choice 1 of state 0 is missing", header, "0 0 1 0.5\n0 0 2 0.5\n0 2 2 1\n" + end);
		checkTransFails(engine, "hoice index 2000", header, "0 0 1 0.5\n0 0 2 0.5\n0 2000 2 1\n" + end);
		checkTransFails(engine, "choice index -1 is invalid", header, "0 -1 1 0.5\n0 -1 2 0.5\n0 1 2 1\n" + end);
	}

	@Test
	public void testUnordered() throws PrismException
	{
		// Unlike with -ex, any order is fine in exact mode
		ImportTestUtils.check("exact", ImportTestUtils.importerForTextFiles(dir, "tra", "# Transitions (MDP)\n3 4 5\n2 0 2 1\n0 1 2 1\n0 0 1 0.5\n1 0 1 1\n0 0 2 0.5\n"), "Pmax=? [ F x=1 ]", 0.5);
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testLabels(String engine) throws PrismException
	{
		String header = "# Labels\n0=\"init\" 1=\"deadlock\" 2=\"a\"\n0: 0\n";
		checkFails(engine, "state index 3 is too large for 3 states) at line 4 of", "tra", DTMC, "lab", header + "3: 2\n");
		checkFails(engine, "label index 3 is not declared) at line 5 of", "tra", DTMC, "lab", header + "1: 2\n2: 3\n");
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testStateDefinitions(String engine) throws PrismException
	{
		checkFails(engine, "state 1 is missing", "tra", DTMC, "sta", "(x)\n0:(0)\n2:(2)\n");
		checkFails(engine, "repeated state 1) at line 4 of", "tra", DTMC, "sta", "(x)\n0:(0)\n1:(1)\n1:(2)\n2:(2)\n");
		checkFails(engine, "state index 3 is too large", "tra", DTMC, "sta", "(x)\n0:(0)\n1:(1)\n2:(2)\n3:(3)\n");
	}

	@Test
	public void testObservations() throws PrismException
	{
		String header = "# Transitions (POMDP)\n3 3 4 2\n- - 0 - 0\n";
		checkTransFails("explicit", "observation index 2 is too large for 2 observations", header, "0 0 1 0.5 2\n0 0 2 0.5 0\n1 0 1 1 2\n2 0 2 1 0\n");
		String tra = header + "0 0 1 0.5 1\n0 0 2 0.5 0\n1 0 1 1 1\n2 0 2 1 0\n";
		checkFails("explicit", "observation 1 is missing) at line 3 of observations file", "tra", tra, "obs", "(o)\n0:(0)\n");
	}

	@Test
	public void testLTS() throws PrismException
	{
		checkTransFails("explicit", "Choice 0 of state 0 has more than one transition", "# Transitions (LTS)\n2 3 3", "0 0 1\n0 0 0\n1 0 1\n");
		checkTransFails("explicit", "Missing choice indices in state 0", "# Transitions (LTS)\n2 4 3", "0 0 1\n0 2 0\n1 0 1\n");
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testUMB(String engine) throws PrismException
	{
		double[] probs = { 0.5, 0.5, 1, 1 };
		long[] targets = { 1, 2, 1, 2 };
		long[] offsets = { 0, 2, 3, 4 };
		ImportTestUtils.checkFails(engine, new UMBModel(3, offsets, new long[] { 1, 1L << 32, 1, 2 }, probs).importer(dir), "Invalid branch target");
		ImportTestUtils.checkFails(engine, new UMBModel(3, new long[] { 0, 3, 2, 4 }, targets, probs).importer(dir), "from choices to branches");
		UMBModel twoChoices = new UMBModel(2, new long[] { 0, 1, 2, 3 }, new long[] { 0, 1, 1 }, new double[] { 1, 1, 1 });
		twoChoices.stateChoices = new long[] { 0, 2, 3 };
		ImportTestUtils.checkFails(engine, twoChoices.importer(dir), "State 0 of the DTMC has 2 choices");
		// Empty choices of MDPs
		UMBModel mdp = new UMBModel(3, new long[] { 0, 2, 3, 4 }, new long[] { 0, 2, 2, 3, 4 }, targets, probs);
		ImportTestUtils.checkFails(engine, mdp.importer(dir), "Choice 1 of state 0 has no transitions");
	}
}

package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.ModelExportFormat;
import io.ModelExportTask.ModelExportEntity;
import io.StateExportOptions;

/**
 * Computing and exporting objects other than the model itself: (B)SCCs, MECs,
 * steady-state and transient probabilities, for each engine.
 */
public class ObjectExportTest
{
	private static final String CHAIN = "module m s : [0..5] init 0; b : bool init false;\n"
			+ "[] s=0 -> 0.5:(s'=1) + 0.25:(s'=3) + 0.25:(s'=5); [] s=1 -> 0.5:(s'=2) + 0.5:(s'=0); [] s=2 -> (s'=1);\n"
			+ "[] s=3 -> (s'=4)&(b'=true); [] s=4 -> (s'=3); [] s=5 -> true; endmodule\n";
	private static final String MDP = "mdp\nmodule m s : [0..3] init 0;\n"
			+ "[a] s=0 -> 0.5:(s'=1) + 0.5:(s'=2); [b] s=0 -> true; [a] s=1 -> (s'=2); [a] s=2 -> (s'=1); [b] s=2 -> (s'=3); [a] s=3 -> true; endmodule\n";

	private static final Set<String> SCCS = Set.of("[0:(0,false), 1:(1,false), 2:(2,false)]", "[4:(3,true), 5:(4,true)]", "[6:(5,false)]");
	private static final Set<String> BSCCS = Set.of("[4:(3,true), 5:(4,true)]", "[6:(5,false)]");
	private static final Set<String> MECS = Set.of("[0:(0)]", "[1:(1), 2:(2)]", "[3:(3)]");

	private enum Component { SCC, BSCC, MEC }

	@TempDir
	Path dir;

	private Prism prism;

	@BeforeEach
	public void setUp()
	{
		prism = new Prism(new PrismDevNullLog());
	}

	@AfterEach
	public void closeDown()
	{
		prism.closeDown(true);
	}

	private void load(String model, int engine) throws PrismException
	{
		if (engine != Prism.EXPLICIT) {
			try {
				NativeLibrary.check();
			} catch (PrismException e) {
				assumeFalse(true, e.getMessage());
			}
		}
		prism.setEngine(engine);
		prism.loadPRISMModel(prism.parseModelString(model));
	}

	/**
	 * Export components and return the lines of the file.
	 */
	private List<String> export(Component type, int exportType) throws PrismException, IOException
	{
		File file = dir.resolve("out.txt").toFile();
		switch (type) {
		case SCC:
			prism.exportSCCsToFile(exportType, file);
			break;
		case BSCC:
			prism.exportBSCCsToFile(exportType, file);
			break;
		case MEC:
			prism.exportMECsToFile(exportType, file);
			break;
		}
		return Files.readAllLines(file.toPath());
	}

	/**
	 * Export components in plain text format, check the layout of the file
	 * and return the states of each component. Their order is not specified, so is ignored.
	 */
	private Set<String> exportPlain(Component type, String vars) throws PrismException, IOException
	{
		List<String> lines = export(type, Prism.EXPORT_PLAIN);
		assertEquals("Variables: (" + vars + ")", lines.get(0));
		long n = lines.stream().filter(String::isEmpty).count();
		Set<String> components = new TreeSet<>();
		int count = 0;
		for (int i = 1; i < lines.size();) {
			assertEquals("", lines.get(i++));
			assertEquals(type + " " + (++count) + "/" + n + ":", lines.get(i++));
			List<String> states = new ArrayList<>();
			while (i < lines.size() && !lines.get(i).isEmpty()) {
				states.add(lines.get(i++));
			}
			components.add(states.toString());
		}
		assertEquals(n, components.size());
		return components;
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testComponents(int engine) throws PrismException, IOException
	{
		for (String type : List.of("dtmc\n", "ctmc\n")) {
			load(type + CHAIN, engine);
			assertEquals(SCCS, exportPlain(Component.SCC, "s,b"));
			assertEquals(BSCCS, exportPlain(Component.BSCC, "s,b"));
		}
		load(MDP, engine);
		assertEquals(MECS, exportPlain(Component.MEC, "s"));
	}

	@Test
	public void testComponentsExact() throws PrismException, IOException
	{
		prism.getSettings().set(PrismSettings.PRISM_EXACT_ENABLED, true);
		prism.loadPRISMModel(prism.parseModelString("dtmc\n" + CHAIN));
		prism.setPRISMModelConstants(null, true);
		assertEquals(SCCS, exportPlain(Component.SCC, "s,b"));
		assertEquals(BSCCS, exportPlain(Component.BSCC, "s,b"));
		prism.loadPRISMModel(prism.parseModelString(MDP));
		prism.setPRISMModelConstants(null, true);
		assertEquals(MECS, exportPlain(Component.MEC, "s"));
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testComponentsMatlab(int engine) throws PrismException, IOException
	{
		load("dtmc\n" + CHAIN, engine);
		// The order of the BSCCs is not specified
		List<String> lines = export(Component.BSCC, Prism.EXPORT_MATLAB);
		boolean first = lines.get(4).equals("3,true");
		List<String> expected = new ArrayList<>(List.of("% Variables: (s,b)", "", "% BSCC 1/2:", "bscc1=["));
		expected.addAll(first ? List.of("3,true", "4,true") : List.of("5,false"));
		expected.addAll(List.of("];", "", "% BSCC 2/2:", "bscc2=["));
		expected.addAll(first ? List.of("5,false") : List.of("3,true", "4,true"));
		expected.add("];");
		assertEquals(expected, lines);
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testComponentsOptions(int engine) throws PrismException, IOException
	{
		// (just one (B)SCC, since their order is not specified)
		load("dtmc module m s:[0..2]; [] s=0 -> (s'=1); [] s=1 -> (s'=2); [] s=2 -> (s'=1); endmodule", engine);
		File file = dir.resolve("out.txt").toFile();
		prism.exportComponents(ModelExportEntity.SCCS, file, new StateExportOptions());
		assertEquals(List.of("Variables: (s)", "", "SCC 1/1:", "1:(1)", "2:(2)"), Files.readAllLines(file.toPath()));
		prism.exportComponents(ModelExportEntity.BSCCS, file, new StateExportOptions().setShowStates(false));
		assertEquals(List.of("Variables: (s)", "", "BSCC 1/1:", "1", "2"), Files.readAllLines(file.toPath()));
		prism.exportComponents(ModelExportEntity.BSCCS, file, new StateExportOptions().setShowIndices(false).setPrintHeaders(false));
		assertEquals(List.of("(1)", "(2)"), Files.readAllLines(file.toPath()));
		prism.exportComponents(ModelExportEntity.BSCCS, file, new StateExportOptions(ModelExportFormat.MATLAB).setPrintHeaders(false));
		assertEquals(List.of("bscc1=[", "1", "2", "];"), Files.readAllLines(file.toPath()));
		// Without headers, there is still a blank line between components
		load("mdp module m s:[0..1]; [a] s=0 -> true; [b] s=0 -> (s'=1); [] s=1 -> true; endmodule", engine);
		prism.exportComponents(ModelExportEntity.MECS, file, new StateExportOptions().setShowStates(false).setPrintHeaders(false));
		List<String> lines = Files.readAllLines(file.toPath());
		assertEquals(3, lines.size());
		assertEquals("", lines.get(1));
		assertEquals(Set.of("0", "1"), Set.of(lines.get(0), lines.get(2)));
		assertThrows(PrismException.class, () -> prism.exportComponents(ModelExportEntity.STATES, file, new StateExportOptions()));
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testComputeComponents(int engine) throws PrismException
	{
		load("dtmc\n" + CHAIN, engine);
		List<StateSet> sccs = prism.computeSCCs();
		assertEquals(3, sccs.size());
		sccs.forEach(StateSet::clear);
		List<StateSet> bsccs = prism.computeBSCCs();
		assertEquals(2, bsccs.size());
		for (StateSet states : bsccs) {
			boolean first = states.size() == 2;
			assertEquals(first ? "2" : "1", states.sizeString());
			assertEquals(first ? "{4, 5}" : "{6}", states.getBitSet().toString());
			assertEquals(first ? "[(3,true), (4,true)]" : "[(5,false)]", states.getStatesList().toString());
			// It is a copy
			states.getBitSet().clear();
			assertEquals(first ? 2 : 1, states.getBitSet().cardinality());
			states.clear();
		}
		assertThrows(PrismException.class, () -> prism.computeMECs());
		load(MDP, engine);
		Set<String> mecs = new TreeSet<>();
		for (StateSet states : prism.computeMECs()) {
			mecs.add(states.getBitSet().toString());
			states.clear();
		}
		assertEquals(Set.of("{0}", "{1, 2}", "{3}"), mecs);
	}

	private static List<String> print(StateSet states, StateExportOptions exportOptions) throws PrismException
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		PrismLog log = new PrismPrintStreamLog(new PrintStream(out));
		states.print(log, exportOptions);
		log.flush();
		return List.of(out.toString().split("\\R"));
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testPrintStates(int engine) throws PrismException
	{
		load("dtmc\n" + CHAIN, engine);
		for (StateSet states : prism.computeBSCCs()) {
			if (states.size() == 2) {
				assertEquals(List.of("4:(3,true)", "5:(4,true)"), print(states, new StateExportOptions()));
				assertEquals(List.of("(3,true)", "(4,true)"), print(states, new StateExportOptions().setShowIndices(false)));
				assertEquals(List.of("4", "5"), print(states, new StateExportOptions().setShowStates(false)));
				assertEquals(List.of("4", "5"), print(states, new StateExportOptions().setShowStates(false).setShowIndices(false)));
				assertEquals(List.of("4:(3,true)"), print(states, new StateExportOptions().setLimit(1)));
				assertEquals(List.of("3,true", "4,true"), print(states, new StateExportOptions(ModelExportFormat.MATLAB)));
				assertEquals(List.of("3,true"), print(states, new StateExportOptions(ModelExportFormat.MATLAB).setLimit(1)));
				assertThrows(PrismNotSupportedException.class, () -> print(states, new StateExportOptions(ModelExportFormat.DOT)));
			}
			states.clear();
		}
	}

	/**
	 * A model with 2^34 states, i.e., too many for an int (MTBDD engine only).
	 */
	@Test
	public void testManyStates() throws PrismException, IOException
	{
		StringBuilder model = new StringBuilder("dtmc\nmodule flag f : bool init false; [a] !f -> 0.5:(f'=false) + 0.5:(f'=true); [a] f -> true; endmodule\n");
		StringBuilder vars = new StringBuilder("f");
		StringBuilder state = new StringBuilder("8589934592:(true");
		for (int i = 0; i < 33; i++) {
			model.append("module m" + i + " b" + i + " : bool init false; [a] !f -> 0.5:(b" + i + "'=true) + 0.5:(b" + i + "'=false); [a] f -> (b" + i + "'=false); endmodule\n");
			vars.append(",b" + i);
			state.append(",false");
		}
		state.append(")");
		load(model.toString(), Prism.MTBDD);
		assertEquals(Set.of("[" + state + "]"), exportPlain(Component.BSCC, vars.toString()));
		StateSet bscc = prism.computeBSCCs().get(0);
		assertEquals(1, bscc.size());
		assertEquals(1, bscc.getStatesList().size());
		assertThrows(PrismNotSupportedException.class, () -> bscc.getBitSet());
		bscc.clear();
	}

	/**
	 * A model with 2^33 deadlock states, i.e., too many for an int (MTBDD engine only).
	 */
	@Test
	public void testManyDeadlocks() throws PrismException
	{
		StringBuilder model = new StringBuilder("dtmc\nmodule flag f : bool init false; [a] !f -> 0.5:(f'=false) + 0.5:(f'=true); endmodule\n");
		for (int i = 0; i < 33; i++) {
			model.append("module m" + i + " b" + i + " : bool init false; [a] !f -> 0.5:(b" + i + "'=true) + 0.5:(b" + i + "'=false); endmodule\n");
		}
		prism.setFixDeadlocks(false);
		load(model.toString(), Prism.MTBDD);
		PrismException e = assertThrows(PrismException.class, () -> prism.buildModel());
		assertEquals("Model contains 8589934592 deadlock states", e.getMessage());
	}

	/**
	 * Read values from a file of exported probabilities. If required, each should have an index.
	 */
	private void checkProbs(String filename, boolean indices, double... expected) throws IOException
	{
		List<String> lines = Files.readAllLines(dir.resolve(filename));
		assertEquals(expected.length, lines.size());
		for (int i = 0; i < expected.length; i++) {
			String s = lines.get(i);
			if (indices) {
				assertEquals(i + "=", s.substring(0, s.indexOf('=') + 1));
				s = s.substring(s.indexOf('=') + 1);
			}
			assertEquals(expected[i], Double.parseDouble(s), 1e-5);
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testProbabilities(int engine) throws PrismException, IOException
	{
		load("dtmc\n" + CHAIN, engine);
		StateExportOptions options = new StateExportOptions(ModelExportFormat.EXPLICIT);
		File file = dir.resolve("p.txt").toFile();
		prism.exportSteadyStateProbabilities(file, options, null);
		checkProbs("p.txt", false, 0, 0, 0, 0, 0.25, 0.25, 0.5);
		// A single time as a double or a string
		prism.exportTransientProbabilities(3, file, options, null);
		checkProbs("p.txt", false, 0, 0.375, 0, 0.0625, 0.25, 0, 0.3125);
		prism.exportTransientProbabilities("3", file, options, null);
		checkProbs("p.txt", false, 0, 0.375, 0, 0.0625, 0.25, 0, 0.3125);
		// Several times, including 0
		prism.exportTransientProbabilities("0:3", file, options, null);
		checkProbs("p0.txt", false, 1, 0, 0, 0, 0, 0, 0);
		checkProbs("p1.txt", false, 0, 0.5, 0, 0.25, 0, 0, 0.25);
		checkProbs("p3.txt", false, 0, 0.375, 0, 0.0625, 0.25, 0, 0.3125);
		// An initial distribution from a file (with or without indices, and maybe just non-zero values)
		File init = dir.resolve("p1.txt").toFile();
		File initIndices = dir.resolve("i.txt").toFile();
		for (boolean nonZero : new boolean[] { false, true }) {
			prism.exportTransientProbabilities(1, initIndices, new StateExportOptions().setShowIndices(true).setNonZeroOnly(nonZero), null);
			assertEquals(nonZero ? 3 : 7, Files.readAllLines(initIndices.toPath()).size());
			prism.exportTransientProbabilities(2, file, options, initIndices);
			checkProbs("p.txt", false, 0, 0.375, 0, 0.0625, 0.25, 0, 0.3125);
		}
		prism.exportTransientProbabilities(2, file, options, init);
		checkProbs("p.txt", false, 0, 0.375, 0, 0.0625, 0.25, 0, 0.3125);
		prism.exportTransientProbabilities("0:2", dir.resolve("q.txt").toFile(), options, init);
		checkProbs("q0.txt", false, 0, 0.5, 0, 0.25, 0, 0, 0.25);
		checkProbs("q2.txt", false, 0, 0.375, 0, 0.0625, 0.25, 0, 0.3125);
		// Matlab
		prism.exportSteadyStateProbabilities(file, ModelExportFormat.MATLAB);
		List<String> lines = Files.readAllLines(file.toPath());
		assertEquals("v = [", lines.get(0));
		assertEquals("];", lines.get(8));
		assertEquals(9, lines.size());
	}

	/**
	 * Several times (each one computed from the previous) give the same as each one separately.
	 */
	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testTransientContinuousTime(int engine) throws PrismException, IOException
	{
		load("ctmc\n" + CHAIN, engine);
		prism.exportTransientProbabilities("0:0.5:1", dir.resolve("p.txt").toFile(), new StateExportOptions(), null);
		for (double time : new double[] { 0, 0.5, 1 }) {
			StateVector probs = prism.computeTransientProbabilities(time, null);
			double[] expected = probs.getDoubleArray();
			probs.clear();
			checkProbs("p" + time + ".txt", false, expected);
		}
		// Similarly, from a file
		prism.exportTransientProbabilities(0.5, dir.resolve("q.txt").toFile(), new StateExportOptions(), dir.resolve("p0.5.txt").toFile());
		StateVector probs = prism.computeTransientProbabilities(1, null);
		checkProbs("q.txt", false, probs.getDoubleArray());
		probs.clear();
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testExportStateVector(int engine) throws PrismException, IOException
	{
		load("dtmc\n" + CHAIN, engine);
		StateVector probs = prism.computeTransientProbabilities(3, null);
		File file = dir.resolve("v.txt").toFile();
		prism.exportStateVector(probs, file, new StateExportOptions());
		checkProbs("v.txt", false, probs.getDoubleArray());
		// The vector can still be used
		prism.exportStateVector(probs, file, new StateExportOptions(ModelExportFormat.MATLAB));
		List<String> lines = Files.readAllLines(file.toPath());
		assertEquals("v = [", lines.get(0));
		assertEquals(9, lines.size());
		// States can be shown too, if asked for
		prism.exportStateVector(probs, file, new StateExportOptions().setShowStates(true).setLimit(1));
		lines = Files.readAllLines(file.toPath());
		assertEquals(1, lines.size());
		assertTrue(lines.get(0).startsWith("(0,false)="), lines.get(0));
		assertThrows(PrismNotSupportedException.class, () -> prism.exportStateVector(probs, file, new StateExportOptions(ModelExportFormat.DRN)));
		probs.clear();
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testVectorOptions(int engine) throws PrismException, IOException
	{
		load("dtmc\n" + CHAIN, engine);
		// Transient probabilities for time 1: 0.5 in state 1, 0.25 in states 3 and 6
		File file = dir.resolve("p.txt").toFile();
		StateExportOptions nonZero = new StateExportOptions().setNonZeroOnly(true);
		prism.exportTransientProbabilities("1", file, nonZero.clone().setShowStates(true).setShowIndices(true), null);
		assertEquals(List.of("1:(1,false)=0.5", "3:(3,false)=0.25", "6:(5,false)=0.25"), Files.readAllLines(file.toPath()));
		prism.exportTransientProbabilities("1", file, nonZero.clone().setShowStates(true).setShowIndices(false), null);
		assertEquals(List.of("(1,false)=0.5", "(3,false)=0.25", "(5,false)=0.25"), Files.readAllLines(file.toPath()));
		// (indices are shown by default for non-zero values, but not otherwise)
		prism.exportTransientProbabilities("1", file, nonZero.clone().setPrecision(1), null);
		assertEquals(List.of("1=0.5", "3=0.3", "6=0.3"), Files.readAllLines(file.toPath()));
		prism.exportSteadyStateProbabilities(file, new StateExportOptions().setPrecision(3), null);
		assertEquals(List.of("0", "0", "0", "0", "0.25", "0.25", "0.5"), Files.readAllLines(file.toPath()));
		prism.exportSteadyStateProbabilities(file, new StateExportOptions(ModelExportFormat.MATLAB).setNonZeroOnly(true).setPrecision(3), null);
		assertEquals(List.of("v = sparse(7,1);", "v(5)=0.25;", "v(6)=0.25;", "v(7)=0.5;"), Files.readAllLines(file.toPath()));
	}

	@Test
	public void testFastAdaptiveUniformisation() throws PrismException, IOException
	{
		load("ctmc\n" + CHAIN, Prism.EXPLICIT);
		prism.getSettings().set(PrismSettings.PRISM_TRANSIENT_METHOD, "Fast adaptive uniformisation");
		// States are always shown, since not all of them may have been explored
		prism.exportTransientProbabilities("0.5:0.5:1", dir.resolve("p.txt").toFile(), new StateExportOptions(), null);
		for (String filename : List.of("p0.5.txt", "p1.0.txt")) {
			List<String> lines = Files.readAllLines(dir.resolve(filename));
			assertEquals(7, lines.size());
			assertEquals("(0,false)", lines.get(0).substring(0, lines.get(0).indexOf('=')));
			assertEquals(1.0, lines.stream().mapToDouble(s -> Double.parseDouble(s.substring(s.indexOf('=') + 1))).sum(), 1e-5);
		}
		// Indices are not known
		File file = dir.resolve("q.txt").toFile();
		prism.exportTransientProbabilities(1, file, new StateExportOptions(), null);
		assertEquals("(0,false)", Files.readAllLines(file.toPath()).get(0).split("=")[0]);
		assertThrows(PrismNotSupportedException.class, () -> prism.exportTransientProbabilities(1, file, new StateExportOptions().setShowIndices(true), null));
		assertThrows(PrismNotSupportedException.class, () -> prism.exportTransientProbabilities("1", file, new StateExportOptions().setShowIndices(true), null));
	}

	/**
	 * Formats that are not supported should be rejected before doing any computation.
	 */
	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testProbabilitiesFormatNotSupported(int engine) throws PrismException
	{
		load("dtmc\n" + CHAIN, engine);
		File file = dir.resolve("p.txt").toFile();
		StateExportOptions options = new StateExportOptions(ModelExportFormat.DOT);
		assertThrows(PrismNotSupportedException.class, () -> prism.exportSteadyStateProbabilities(file, options, null));
		assertThrows(PrismNotSupportedException.class, () -> prism.exportTransientProbabilities(3, file, options, null));
		assertThrows(PrismNotSupportedException.class, () -> prism.exportTransientProbabilities("0:3", file, options, null));
		// So the model has not been built either
		assertFalse(prism.modelIsBuilt());
		assertFalse(file.exists());
	}

	/**
	 * Fast adaptive uniformisation is not used for DTMCs, so selecting it makes no difference.
	 */
	@Test
	public void testFastAdaptiveUniformisationIgnored() throws PrismException, IOException
	{
		load("dtmc\n" + CHAIN, Prism.EXPLICIT);
		prism.getSettings().set(PrismSettings.PRISM_TRANSIENT_METHOD, "Fast adaptive uniformisation");
		prism.exportTransientProbabilities("3", dir.resolve("p.txt").toFile(), new StateExportOptions(), null);
		checkProbs("p.txt", false, 0, 0.375, 0, 0.0625, 0.25, 0, 0.3125);
	}

	@Test
	public void testProbabilitiesNotSupported() throws PrismException
	{
		load(MDP, Prism.EXPLICIT);
		assertThrows(PrismException.class, () -> prism.computeSteadyStateProbabilities(null));
		assertThrows(PrismException.class, () -> prism.computeTransientProbabilities(1, null));
		load("dtmc\n" + CHAIN, Prism.EXPLICIT);
		assertThrows(PrismException.class, () -> prism.computeTransientProbabilities(-1, null));
	}
}

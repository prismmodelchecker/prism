package symbolic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.Result;
import prism.StateVector;

/**
 * References to BDDs when checking filters with the symbolic engines.
 * CUDD reports any that are wrong when it is closed, but directly to standard output,
 * so each test uses another JVM. Skipped if the native library is not available.
 */
public class FilterReferencesTest
{
	private static final String MODEL = "dtmc\n"
			+ "module m s : [0..2] init 0; [] s=0 -> 0.5:(s'=1) + 0.5:(s'=2); [] s>0 -> true; endmodule\n";

	@BeforeEach
	public void checkNative()
	{
		try {
			System.loadLibrary("prism");
		} catch (UnsatisfiedLinkError e) {
			assumeFalse(true, e.getMessage());
		}
	}

	/** Checks properties, given as arguments after the engine, storing the vector for each one. */
	public static class CheckProperties
	{
		public static void main(String[] args) throws PrismException
		{
			Prism prism = new Prism(new PrismDevNullLog());
			prism.setEngine(Integer.parseInt(args[0]));
			prism.setStoreVector(true);
			ModulesFile modulesFile = prism.parseModelString(MODEL);
			prism.loadPRISMModel(modulesFile);
			for (int i = 1; i < args.length; i++) {
				PropertiesFile propertiesFile = prism.parsePropertiesString(modulesFile, args[i]);
				// Several times, since one wrong reference is not always reported
				for (int k = 0; k < 3; k++) {
					String s;
					try {
						Result res = prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0));
						s = res.getResult() + " " + toString(res.getVector());
						res.getVector().clear();
					} catch (PrismException e) {
						s = e.getMessage();
					}
					if (k == 0) {
						System.out.println("Result: " + s);
					}
				}
			}
			prism.closeDown(true);
			System.out.println("Result: closed");
		}

		private static String toString(StateVector vector) throws PrismException
		{
			Object[] values = new Object[vector.getSize()];
			for (int i = 0; i < values.length; i++) {
				values[i] = vector.getValue(i);
			}
			return Arrays.toString(values);
		}
	}

	private void check(int engine, List<String> properties, List<String> expected) throws IOException, InterruptedException
	{
		List<String> command = new ArrayList<>(List.of(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
				"-Djava.awt.headless=true", "-Djava.library.path=" + System.getProperty("java.library.path"),
				"-classpath", System.getProperty("java.class.path"), CheckProperties.class.getName(), "" + engine));
		command.addAll(properties);
		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertEquals(0, process.waitFor(), output);
		assertFalse(output.contains("non-zero references"), output);
		List<String> results = List.of(output.lines().filter(l -> l.startsWith("Result: ")).map(l -> l.substring(8)).toArray(String[]::new));
		assertEquals(expected.size() + 1, results.size(), output);
		for (int i = 0; i < expected.size(); i++) {
			assertTrue(results.get(i).startsWith(expected.get(i)), output);
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID })
	public void testStoredVector(int engine) throws IOException, InterruptedException
	{
		check(engine,
				List.of("P>=0.6 [ F s=1 ]", "P>=0.4 [ F s=1 ]", "s<2", "filter(exists, s=1)", "P=? [ F s=1 ]", "filter(exists, s=1) & s=0"),
				List.of("false [false, true, false]", "true [true, true, false]", "true [true, true, false]", "true [true, true, true]", "0.5 [0.5, 1.0, 0.0]",
						"true [true, false, false]"));
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID })
	public void testErrors(int engine) throws IOException, InterruptedException
	{
		check(engine,
				List.of("filter(min, s, s=9)", "filter(state, s, s>0)", "filter(max, s, mod(1,s)=0)", "filter(max, mod(1,s))"),
				List.of("Filter satisfies no states", "Filter should be satisfied in exactly 1 state", "", ""));
	}
}

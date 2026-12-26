package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;

/**
 * Behaviour when PRISM's native library cannot be loaded.
 * Each test runs in its own JVM, since a library can only be loaded once.
 */
public class NativeLibraryTest
{
	private static final String MODEL = "dtmc\nmodule m s : [0..1] init 0; [] s=0 -> 0.5:(s'=1) + 0.5:(s'=0); [] s=1 -> true; endmodule\n";
	private static final String PROPERTY = "P=? [ F<=1 s=1 ]";

	@TempDir
	Path tempDir;

	/** Run a class in a JVM that cannot find the library. Its output is put in {@code output}. */
	private int run(StringBuilder output, Class<?> mainClass, String... args) throws IOException, InterruptedException
	{
		List<String> command = new ArrayList<>(List.of(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
				"-Djava.awt.headless=true", "-Djava.library.path=" + tempDir, "-classpath", System.getProperty("java.class.path"), mainClass.getName()));
		command.addAll(List.of(args));
		ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
		for (String var : List.of("LD_LIBRARY_PATH", "DYLD_LIBRARY_PATH")) {
			pb.environment().remove(var);
		}
		Process process = pb.start();
		output.append(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
		return process.waitFor();
	}

	/** Uses the API, first with a symbolic engine and then with the explicit one. */
	public static class UseAPI
	{
		public static void main(String[] args) throws PrismException
		{
			Prism prism = new Prism(new PrismDevNullLog());
			prism.initialise();
			ModulesFile modulesFile = prism.parseModelString(MODEL);
			PropertiesFile propertiesFile = prism.parsePropertiesString(modulesFile, PROPERTY);
			prism.loadPRISMModel(modulesFile);
			for (int engine : new int[] { Prism.HYBRID, Prism.MTBDD, Prism.EXPLICIT }) {
				prism.setEngine(engine);
				try {
					System.out.println("Result " + prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult());
				} catch (PrismException e) {
					System.out.println("Exception " + e.getMessage());
				}
			}
			prism.closeDown();
			System.out.println("Finished");
		}
	}

	@Test
	public void testAPI() throws IOException, InterruptedException
	{
		StringBuilder output = new StringBuilder();
		assertEquals(0, run(output, UseAPI.class), output.toString());
		// An exception each time, and the explicit engine still works
		// (ignoring anything printed by Java, e.g. warnings about native code)
		String[] lines = output.toString().lines().filter(l -> l.matches("(Exception|Result|Finished).*")).toArray(String[]::new);
		assertEquals(4, lines.length, output.toString());
		assertTrue(lines[0].startsWith("Exception Could not load PRISM's native library"), lines[0]);
		assertEquals(lines[0], lines[1]);
		assertEquals("Result 0.5", lines[2]);
		assertEquals("Finished", lines[3]);
	}

	@Test
	public void testCommandLine() throws IOException, InterruptedException
	{
		Path modelFile = Files.write(tempDir.resolve("model.prism"), MODEL.getBytes(StandardCharsets.UTF_8));
		// Exits, with an error, at the first property
		String[] properties = { modelFile.toString(), "-pf", PROPERTY + "; " + PROPERTY };
		StringBuilder output = new StringBuilder();
		assertEquals(1, run(output, PrismCL.class, properties), output.toString());
		assertEquals(2, output.toString().split("Error: Could not load PRISM's native library", -1).length, output.toString());
		// Fine for the explicit engine
		output = new StringBuilder();
		assertEquals(0, run(output, PrismCL.class, properties[0], properties[1], properties[2], "-ex"), output.toString());
		assertTrue(output.toString().contains("Result: 0.5"), output.toString());
		assertFalse(output.toString().contains("Error"), output.toString());
	}
}

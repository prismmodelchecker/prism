package io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.File;
import java.nio.file.Path;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;

/**
 * Export and import, in UMB format, of Markov chains where a state has several transitions
 * to the same state, with different actions and rewards.
 */
public class ParallelTransitionRewardsTest
{
	// From 0, a, b and c have reward 1, 0 and 4, and c has a different probability (in the CTMC); a and c go to the same state
	private static final String MODEL = "module m s:[0..3] init 0; [a] s=0 -> (s'=1); [b] s=0 -> (s'=1); [c] s=0 -> RATE(s'=1); [a] s=0 -> (s'=2);"
			+ "[b] s=1 -> (s'=3); [c] s=1 -> (s'=3); [] s=2 -> (s'=3); [] s=3 -> true; endmodule\n"
			+ "rewards \"r\" [a] true:1; [c] true:4; s=2:10; endrewards\n";
	private static final String PROPERTIES = "R{\"r\"}=? [ F s=3 ]; R{\"r\"}=? [ F (s=1|s=2) ];";

	@TempDir
	Path tempDir;

	private static void check(Prism prism, ModulesFile modulesFile, double... expected) throws PrismException
	{
		PropertiesFile propertiesFile = modulesFile != null ? prism.parsePropertiesString(modulesFile, PROPERTIES) : prism.parsePropertiesString(PROPERTIES);
		for (int i = 0; i < expected.length; i++) {
			assertEquals(expected[i], (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(i)).getResult(), 1e-4, propertiesFile.getProperty(i).toString());
		}
	}

	@ParameterizedTest
	@CsvSource({ "dtmc,4,4", "dtmc,4,1", "dtmc,1,4", "dtmc,1,1", "ctmc,4,4", "ctmc,4,1", "ctmc,1,4", "ctmc,1,1" })
	public void testExportImport(String type, int engineExport, int engineImport) throws PrismException
	{
		if (engineExport != Prism.EXPLICIT || engineImport != Prism.EXPLICIT) {
			try {
				System.loadLibrary("prism");
			} catch (UnsatisfiedLinkError e) {
				assumeFalse(true, e.getMessage());
			}
		}
		boolean ctmc = type.equals("ctmc");
		// Rewards on leaving state 0, 1 and 2, and the probability of going from 0 to 2
		double total = ctmc ? 6 : 4;
		double r0 = (1 + 0 + (ctmc ? 3 : 1) * 4 + 1) / total;
		double r1 = (0 + 4) / 2.0;
		double p2 = 1 / total;
		double[] expected = { r0 + (1 - p2) * r1 + p2 * 10, r0 };

		File file = tempDir.resolve("model.umb").toFile();
		Prism prism = new Prism(new PrismDevNullLog());
		try {
			prism.setEngine(engineExport);
			ModulesFile modulesFile = prism.parseModelString(type + "\n" + MODEL.replace("RATE", ctmc ? "3:" : ""));
			prism.loadPRISMModel(modulesFile);
			check(prism, modulesFile, expected);
			prism.exportBuiltModel(file, new ModelExportOptions(ModelExportFormat.UMB));
		} finally {
			prism.closeDown(false);
		}
		prism = new Prism(new PrismDevNullLog());
		try {
			prism.setEngine(engineImport);
			prism.loadModelFromUMBFile(file);
			check(prism, null, expected);
		} finally {
			prism.closeDown(false);
		}
	}
}

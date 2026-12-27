package io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;

/**
 * Export and import, in UMB and text formats, of models where a state has several transitions
 * to the same state, with different rewards (and, for Markov chains, different actions).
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

	private static void check(Prism prism, ModulesFile modulesFile, boolean names, double... expected) throws PrismException
	{
		PropertiesFile propertiesFile = modulesFile != null ? prism.parsePropertiesString(modulesFile, PROPERTIES) : prism.parsePropertiesString(names ? PROPERTIES : PROPERTIES.replace("s=", "x="));
		for (int i = 0; i < expected.length; i++) {
			assertEquals(expected[i], (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(i)).getResult(), 1e-4, propertiesFile.getProperty(i).toString());
		}
	}

	@ParameterizedTest
	@CsvSource({ "dtmc,4,4", "dtmc,4,1", "dtmc,1,4", "dtmc,1,1", "ctmc,4,4", "ctmc,4,1", "ctmc,1,4", "ctmc,1,1" })
	public void testExportImport(String type, int engineExport, int engineImport) throws Exception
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

		for (ModelExportFormat format : new ModelExportFormat[] { ModelExportFormat.UMB, ModelExportFormat.EXPLICIT }) {
			testExportImport(type, ctmc, engineExport, engineImport, format, expected);
		}
	}

	private void testExportImport(String type, boolean ctmc, int engineExport, int engineImport, ModelExportFormat format, double[] expected) throws Exception
	{
		boolean umb = format == ModelExportFormat.UMB;
		File file = tempDir.resolve("model.umb").toFile();
		File tra = tempDir.resolve("model.tra").toFile();
		File srew = tempDir.resolve("model.srew").toFile();
		File trew = tempDir.resolve("model.trew").toFile();
		Prism prism = new Prism(new PrismDevNullLog());
		try {
			prism.setEngine(engineExport);
			ModulesFile modulesFile = prism.parseModelString(type + "\n" + MODEL.replace("RATE", ctmc ? "3:" : ""));
			prism.loadPRISMModel(modulesFile);
			check(prism, modulesFile, true, expected);
			if (umb) {
				prism.exportBuiltModel(file, new ModelExportOptions(format));
			} else {
				prism.exportBuiltModelTransitions(tra, new ModelExportOptions(format).setTransitionsOnly());
				prism.exportBuiltModelStateRewards(srew, format);
				prism.exportBuiltModelTransRewards(trew, format);
			}
		} finally {
			prism.closeDown(false);
		}
		prism = new Prism(new PrismDevNullLog());
		try {
			prism.setEngine(engineImport);
			if (umb) {
				prism.loadModelFromUMBFile(file);
			} else {
				PrismExplicitImporter importer = new PrismExplicitImporter(tra);
				importer.addStateRewardsFile(srew);
				importer.addTransitionRewardsFile(trew);
				prism.loadModelFromExplicitFiles(importer);
			}
			check(prism, null, umb, expected);
		} finally {
			prism.closeDown(false);
		}
	}

	/** Import a model with the explicit engine, export it to .tra/.trew files, and return the contents of the latter (without headers). */
	private String exportTransRewards(ExplicitModelImporter importer) throws Exception
	{
		File trew = tempDir.resolve("out.trew").toFile();
		Prism prism = ImportTestUtils.createPrism("explicit");
		try {
			prism.loadModelFromExplicitFiles(importer);
			prism.exportBuiltModelTransitions(tempDir.resolve("out.tra").toFile(), new ModelExportOptions(ModelExportFormat.EXPLICIT).setTransitionsOnly());
			prism.exportBuiltModelTransRewards(trew, ModelExportFormat.EXPLICIT);
			return Files.readString(trew.toPath()).replace("\r\n", "\n").replaceAll("(?m)^#.*\\n", "");
		} finally {
			prism.closeDown(false);
		}
	}

	@Test
	public void testRepeatedMDP() throws Exception
	{
		// From 0, there are 2 transitions to 1, with probability 0.25 and 0.5, and rewards 6 and 0, and one to 2 with reward 8;
		// there is also a reward of 1 for the choice
		ImportTestUtils.UMBModel mdp = new ImportTestUtils.UMBModel(3, new long[] { 0, 1, 2, 3 }, new long[] { 0, 3, 4, 5 },
				new long[] { 1, 1, 2, 1, 2 }, new double[] { 0.25, 0.5, 0.25, 1, 1 }).rewards(1, 0, 0).succRewards(6, 0, 8, 0, 0);
		assertEquals("3 3 2\n0 0 1 3\n0 0 2 9\n", exportTransRewards(mdp.importer(tempDir.toFile())));
		for (String engine : ImportTestUtils.ENGINES_IMPORT) {
			PrismExplicitImporter importer = new PrismExplicitImporter(tempDir.resolve("out.tra").toFile());
			importer.addTransitionRewardsFile(tempDir.resolve("out.trew").toFile());
			ImportTestUtils.check(engine, importer, "Rmax=? [ F x>0 ]", 4.5);
		}
	}

	@Test
	public void testIntervals() throws Exception
	{
		// There is no average for different rewards, since the probabilities are not known
		ImportTestUtils.UMBModel idtmc = new ImportTestUtils.UMBModel(2, new long[] { 0, 2, 3 }, new long[] { 1, 1, 1 },
				new double[] { 0.4, 0.6, 0.4, 0.6, 1, 1 }).intervals();
		assertEquals("2 1\n0 1 5\n", exportTransRewards(idtmc.rewards(5, 5, 0).importer(tempDir.toFile())));
		PrismException e = assertThrows(PrismException.class, () -> exportTransRewards(idtmc.rewards(5, 4, 0).importer(tempDir.toFile())));
		assertTrue(e.getMessage().contains("different rewards"), e.getMessage());
	}

	@Test
	public void testRepeatedPair() throws PrismException
	{
		// There is just one reward for each pair of states, even if there are several transitions
		String tra = "# Transitions (DTMC)\n2 3\n0 1 0.5 a\n0 1 0.5 b\n1 1 1\n";
		for (String engine : ImportTestUtils.ENGINES_IMPORT) {
			ImportTestUtils.check(engine, ImportTestUtils.importerForText(tempDir.toFile(), tra, "2 1\n0 1 4\n"), "R=? [ F x=1 ]", 4);
			ExplicitModelImporter bad = ImportTestUtils.importerForText(tempDir.toFile(), tra, "2 2\n0 1 4\n0 1 4\n");
			PrismException e = ImportTestUtils.checkError(engine, bad, "R=? [ F x=1 ]");
			assertTrue(e.getMessage().contains("multiple rewards"), e.getMessage());
		}
	}
}

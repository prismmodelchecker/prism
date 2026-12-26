package io;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import parser.ast.PropertiesFile;
import prism.ModelType;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;

/**
 * Import of a model with one state, from explicit files with no information about variables.
 */
public class OneStateImportTest
{
	@TempDir
	Path tempDir;

	private void check(int engine) throws PrismException, IOException
	{
		File file = tempDir.resolve("model" + engine + ".tra").toFile();
		Files.write(file.toPath(), "1 1\n0 0 1\n".getBytes());
		Prism prism = new Prism(new PrismDevNullLog());
		try {
			prism.setEngine(engine);
			prism.loadModelFromExplicitFiles(null, file, null, null, null, ModelType.DTMC);
			PropertiesFile propertiesFile = prism.parsePropertiesString("P=? [ G x=0 ]");
			assertEquals(1.0, (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult(), 1e-6);
			assertEquals(1, prism.getBuiltModel().getNumStates());
		} finally {
			prism.closeDown(false);
		}
	}

	@Test
	public void testImport() throws PrismException, IOException
	{
		check(Prism.EXPLICIT);
		try {
			System.loadLibrary("prism");
		} catch (UnsatisfiedLinkError e) {
			return;
		}
		check(Prism.MTBDD);
	}
}

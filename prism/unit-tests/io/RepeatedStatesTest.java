package io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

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
 * Import of a model where two states have the same variable values.
 */
public class RepeatedStatesTest
{
	@TempDir
	Path tempDir;

	private File write(String name, String contents) throws IOException
	{
		return Files.write(tempDir.resolve(name), contents.getBytes()).toFile();
	}

	private double check(int engine) throws PrismException, IOException
	{
		File tra = write("m.tra", "3 4\n0 1 0.5\n0 2 0.5\n1 1 1\n2 2 1\n");
		File sta = write("m.sta", "(x)\n0:(0)\n1:(1)\n2:(1)\n");
		File lab = write("m.lab", "0=\"init\" 1=\"deadlock\" 2=\"g\"\n0: 0\n1: 2\n");
		Prism prism = new Prism(new PrismDevNullLog());
		try {
			prism.setEngine(engine);
			prism.loadModelFromExplicitFiles(sta, tra, lab, null, null, ModelType.DTMC);
			PropertiesFile propertiesFile = prism.parsePropertiesString("P=? [ F \"g\" ]");
			return (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult();
		} finally {
			prism.closeDown(false);
		}
	}

	@Test
	public void testExplicit() throws PrismException, IOException
	{
		assertEquals(0.5, check(Prism.EXPLICIT), 1e-6);
	}

	@Test
	public void testSymbolic()
	{
		try {
			System.loadLibrary("prism");
		} catch (UnsatisfiedLinkError e) {
			assumeFalse(true, e.getMessage());
		}
		PrismException e = assertThrows(PrismException.class, () -> check(Prism.MTBDD));
		assertTrue(e.getMessage().contains("States 1 and 2"), e.getMessage());
	}
}

package io;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import prism.Prism;
import prism.PrismException;

/**
 * Tests for errors when importing rewards.
 */
public class ImportRewardsTest
{
	@TempDir
	File dir;

	static List<String> engines()
	{
		return ImportTestUtils.ENGINES_IMPORT;
	}

	@ParameterizedTest
	@MethodSource("engines")
	public void testErrorRepeated(String engine) throws PrismException
	{
		// The error should be reported each time, rather than using the rewards before it
		Prism prism = ImportTestUtils.createPrism(engine);
		try {
			prism.loadModelFromExplicitFiles(ImportTestUtils.importerForText(dir, "# Transitions (DTMC)\n3 4\n0 1 0.5\n0 2 0.5\n1 2 1\n2 2 1\n", "3 2\n0 1 4\n0 2 bad\n"));
			for (int i = 0; i < 2; i++) {
				PrismException e = assertThrows(PrismException.class, () -> ImportTestUtils.check(prism, "R=? [ F x=2 ]", 5));
				assertTrue(e.getMessage().contains("at line 3 of"), e.getMessage());
			}
		} finally {
			prism.closeDown(false);
		}
	}
}

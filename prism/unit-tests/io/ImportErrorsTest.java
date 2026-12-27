package io;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import prism.Prism;
import prism.PrismException;
import symbolic.build.ExplicitFiles2MTBDD;

/**
 * Errors when importing models.
 */
public class ImportErrorsTest
{
	@TempDir
	File dir;

	/** An error found before any DDs are created should be reported, not hidden by an error when clearing up. */
	@Test
	public void testEarlyErrorSymbolic() throws PrismException
	{
		ExplicitModelImporter importer = ImportTestUtils.importerForText(dir, "# Transitions (DTMC)\nbad\n0 1 1\n", null);
		Prism prism = ImportTestUtils.createPrism("sparse");
		try {
			PrismException e = assertThrows(PrismException.class, () -> new ExplicitFiles2MTBDD(prism).build(importer));
			assertTrue(e.getMessage().contains("transitions file"), e.getMessage());
		} finally {
			prism.closeDown(false);
		}
	}
}

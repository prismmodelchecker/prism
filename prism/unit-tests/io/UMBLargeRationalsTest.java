package io;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import parser.Values;
import prism.Prism;
import prism.PrismException;

/**
 * Export to UMB, in exact mode, of values whose numerator/denominator is at (or beyond) the limit of 64 bits.
 */
public class UMBLargeRationalsTest
{
	@TempDir
	File dir;

	@ParameterizedTest
	@CsvSource({ "pow(2;62),true", "1/pow(2;62),true", "pow(2;63),false", "1/pow(2;63),false", "1e-25,false" })
	public void testExport(String reward, boolean fits) throws Exception
	{
		Prism prism = ImportTestUtils.createPrism("exact");
		try {
			reward = reward.replace(';', ',');
			prism.loadPRISMModel(prism.parseModelString("dtmc module m s:[0..1] init 0; [] true -> (s'=1); endmodule rewards s=0 : " + reward + "; endrewards"));
			prism.setPRISMModelConstants(new Values(), true);
			File umb = new File(dir, "model.umb");
			if (fits) {
				prism.exportBuiltModel(umb, ModelExportFormat.UMB);
				prism.loadModelFromExplicitFiles(new UMBImporter(umb));
				ImportTestUtils.check(prism, "R=? [ F s=1 ] = " + reward, true);
			} else {
				PrismException e = assertThrows(PrismException.class, () -> prism.exportBuiltModel(umb, ModelExportFormat.UMB));
				assertTrue(e.getMessage().contains("must fit in 64 bits"), e.getMessage());
			}
		} finally {
			prism.closeDown(false);
		}
	}
}

package io;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.github.pmctools.umbj.UMBIndex;
import io.github.pmctools.umbj.UMBReader;
import prism.Prism;

/**
 * Export to UMB (and import again) of integer variables with different ranges, including ones that end at the extremes of an int.
 */
public class UMBIntRangesTest
{
	@TempDir
	File dir;

	/**
	 * Export/import a DTMC that moves between the lowest and highest values of a variable x (and also has another variable, y),
	 * and check the values and the number of bits used to store x.
	 */
	@ParameterizedTest
	@CsvSource({
		"0, 1, 1", "0, 7, 3", "0, 8, 4", "5, 6, 3",
		"-1, 0, 1", "-1, 1, 2", "-8, 7, 4", "-8, 8, 5", "-9, 7, 5", "-9, -8, 5",
		"0, 1073741823, 30", "0, 1073741824, 31", "0, 2147483646, 31", "1, 2147483647, 31", "2147483645, 2147483647, 31",
		"-1, 2147483645, 32", "-1073741824, 0, 31", "-1073741825, 0, 32", "-2147483647, -1, 32",
		"-2147483648, -2147483646, 32", "-2147483648, -2, 32"
	})
	public void testRanges(int low, int high, int numBits) throws Exception
	{
		// (the smallest int cannot be written as a literal)
		String lowString = low == Integer.MIN_VALUE ? "-2147483647-1" : String.valueOf(low);
		String highString = high == Integer.MIN_VALUE ? "-2147483647-1" : String.valueOf(high);
		String model = "dtmc\nmodule M\n"
				+ "y : [0..1] init 0;\n"
				+ "x : [" + lowString + ".." + highString + "] init " + lowString + ";\n"
				+ "[] true -> (x'=" + highString + ") & (y'=1);\nendmodule\n";
		for (String engine : ImportTestUtils.ENGINES_IMPORT) {
			// The symbolic engines go through all the values in the range
			if (engine.equals("mtbdd") && (long) high - low > 1000) {
				continue;
			}
			Prism prism = ImportTestUtils.createPrism(engine);
			try {
				prism.loadPRISMModel(prism.parseModelString(model));
				prism.setPRISMModelConstants(null, engine.equals("exact"));
				File umb = new File(dir, engine + ".umb");
				prism.exportBuiltModel(umb, ModelExportFormat.UMB);
				UMBIndex index = new UMBReader(umb).getUMBIndex();
				int size = 0;
				for (UMBIndex.ValuationVariable var : index.valuations.get(UMBIndex.UMBEntity.STATES).classes.get(0).variables) {
					size = "x".equals(var.name) ? var.numBits() : size;
				}
				assertEquals(numBits, size, engine);
				prism.loadModelFromExplicitFiles(new UMBImporter(umb));
				ImportTestUtils.check(prism, "y=0 & x=" + lowString, true);
				ImportTestUtils.check(prism, "P>=1 [ F (y=1 & x=" + highString + ") ]", true);
			} finally {
				prism.closeDown(false);
			}
		}
	}
}

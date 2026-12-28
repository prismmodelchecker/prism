package parser;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;

/**
 * Tests for the checks on system...endsystem that are done when a model is loaded.
 */
public class SystemDefnTest
{
	/** Load a model with modules M1, M2 and M3, and the system...endsystem construct(s) given */
	private static void load(String system) throws PrismException
	{
		String model = "mdp\n"
				+ "module M1 x:[0..1]; [a] true -> true; endmodule\n"
				+ "module M2 y:[0..1]; [a] true -> true; endmodule\n"
				+ "module M3 z:[0..1]; [a] true -> true; endmodule\n";
		new Prism(new PrismDevNullLog()).parseModelString(model + system);
	}

	private static void assertLoadError(String message, String system)
	{
		PrismException e = assertThrows(PrismException.class, () -> load(system));
		assertTrue(e.getMessage().contains(message), e.getMessage());
	}

	@Test
	public void everyModuleOnce()
	{
		assertDoesNotThrow(() -> load("system M3 || (M1 ||| M2) endsystem"));
		assertDoesNotThrow(() -> load("system \"Sub\" || M3 endsystem system \"Sub\" M1 || M2 endsystem"));
	}

	@Test
	public void missingModule()
	{
		assertLoadError("Module M3 does not appear in the \"system\" construct", "system M1 || M2 endsystem");
		assertLoadError("Module M2 does not appear in the \"system\" construct", "system \"Sub\" || M3 endsystem system \"Sub\" M1/{a} endsystem");
	}

	@Test
	public void repeatedModule()
	{
		assertLoadError("Module M1 appears more than once in the \"system\" construct", "system M1 || M2 || M3 || M1 endsystem");
		assertLoadError("Module M3 appears more than once in the \"system\" construct", "system \"Sub\" || M3 endsystem system \"Sub\" M1 || M2 || M3 endsystem");
	}

	@Test
	public void unknownModule()
	{
		assertLoadError("Module M4 in \"system\" construct does not exist", "system M1 || M2 || M3 || M4 endsystem");
		assertLoadError("Module M4 in \"system\" construct does not exist", "system \"Sub\" || M3 endsystem system \"Sub\" M1 || M2 || M4 endsystem");
	}

	@ParameterizedTest
	@CsvSource(delimiter = ';', value = {
			"M1 |[z]| M2; Invalid action \"z\"",
			"M1/{z} || M2; Invalid action \"z\"",
			"M1{z<-a} || M2; Invalid action \"z\"",
			"M1 |[a,a]| M2; Duplicated action \"a\"",
			"M1 || M2 || \"Q\"; Reference to system Q which does not exist",
	})
	public void invalidContents(String sys, String message)
	{
		// Checked in all blocks that are used: the main one, one that it refers to, and one referred to from there
		assertLoadError(message, "system (" + sys + ") || M3 endsystem");
		assertLoadError(message, "system \"Sub\" || M3 endsystem system \"Sub\" " + sys + " endsystem");
		assertLoadError(message, "system (\"Sub\") endsystem system \"Sub\" \"Sub2\" || M3 endsystem system \"Sub2\" " + sys + " endsystem");
	}

	@Test
	public void renamedActionInOtherBlock()
	{
		// An action introduced by renaming in one block can be used in another
		assertDoesNotThrow(() -> load("system \"Sub\"/{z} || M3 endsystem system \"Sub\" M1{a<-z} || M2 endsystem"));
	}
}

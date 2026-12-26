package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import strat.Strategy;
import strat.StrategyExportOptions.StrategyExportType;

/**
 * Strategies from results can be used after other properties have been checked.
 */
public class StrategyLifetimeTest
{
	// The choices in state 0 that are optimal for each property are unique
	private static final String MODEL = "mdp\nmodule m s : [0..2] init 0; [a] s=0 -> 0.9:(s'=1) + 0.1:(s'=2); [b] s=0 -> 0.2:(s'=1) + 0.8:(s'=2); [] s>0 -> true; endmodule\n";

	@TempDir
	Path tempDir;

	private Prism prism;
	private PropertiesFile propertiesFile;

	@BeforeEach
	public void setUp() throws PrismException
	{
		prism = new Prism(new PrismDevNullLog());
		prism.setEngine(Prism.EXPLICIT);
		prism.setGenStrat(true);
		load();
	}

	private void load() throws PrismException
	{
		ModulesFile modulesFile = prism.parseModelString(MODEL);
		prism.loadPRISMModel(modulesFile);
		propertiesFile = prism.parsePropertiesString(modulesFile, "Pmax=? [ F s=1 ]; Pmin=? [ F s=1 ];");
	}

	@AfterEach
	public void closeDown()
	{
		prism.closeDown(false);
	}

	private Strategy<?> generate(int property) throws PrismException
	{
		return prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(property)).getStrategy();
	}

	private double checkUnder(Strategy<?> strat) throws PrismException
	{
		return (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0), strat, false).getResult();
	}

	private String export(Strategy<?> strat, String name) throws PrismException, IOException
	{
		File file = tempDir.resolve(name).toFile();
		prism.exportStrategy(strat, StrategyExportType.ACTIONS, file);
		return new String(Files.readAllBytes(file.toPath()));
	}

	@Test
	public void testAfterOtherCheck() throws PrismException, IOException
	{
		Strategy<?> stratMax = generate(0);
		String exportMax = export(stratMax, "max1");
		Strategy<?> stratMin = generate(1);
		// The latest one is the one stored
		assertEquals(stratMin, prism.getStrategy());
		// Both can be used, in any order
		assertEquals(0.9, checkUnder(stratMax), 1e-6);
		assertEquals(0.2, checkUnder(stratMin), 1e-6);
		assertEquals(0.9, checkUnder(stratMax), 1e-6);
		assertEquals(exportMax, export(stratMax, "max2"));
		assertNotEquals(exportMax, export(stratMin, "min"));
		prism.applyStrategy(stratMax);
		prism.unapplyStrategy();
	}

	@Test
	public void testAfterModelLoaded() throws PrismException, IOException
	{
		Strategy<?> strat = generate(0);
		String exported = export(strat, "before");
		load();
		generate(1);
		// It cannot be applied, but the error is clear
		PrismException e = assertThrows(PrismException.class, () -> prism.applyStrategy(strat));
		assertTrue(e.getMessage().contains("not for the current"), e.getMessage());
		// It can still be exported
		assertEquals(exported, export(strat, "after"));
	}
}

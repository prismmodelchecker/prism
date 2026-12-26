package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.ModelExportFormat;
import io.ModelExportOptions;
import jdd.SanityJDD;
import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import symbolic.build.Modules2MTBDD;

/**
 * Several {@link Prism} objects and the symbolic engines, whose state is global in native code.
 * Skipped if the native library is not available.
 */
public class PrismNativeUseTest
{
	private final List<Prism> all = new ArrayList<>();

	@BeforeEach
	public void checkNative()
	{
		try {
			NativeLibrary.check();
		} catch (PrismException e) {
			assumeFalse(true, e.getMessage());
		}
	}

	@AfterEach
	public void closeAll()
	{
		all.forEach(p -> p.closeDown(false));
	}

	/** Create a Prism object, with a model loaded that has probability {@code p} of s=1. */
	private Prism create(double p, int engine) throws PrismException
	{
		Prism prism = new Prism(new PrismDevNullLog());
		all.add(prism);
		prism.setEngine(engine);
		load(prism, p);
		return prism;
	}

	private static void load(Prism prism, double p) throws PrismException
	{
		prism.loadPRISMModel(prism.parseModelString("mdp\nmodule m s : [0..2] init 0; [a] s=0 -> " + p + ":(s'=1) + " + (1 - p) + ":(s'=2); [b] s>0 -> true; endmodule\n"));
	}

	private static double check(Prism prism) throws PrismException
	{
		ModulesFile modulesFile = prism.getPRISMModel();
		PropertiesFile propertiesFile = prism.parsePropertiesString(modulesFile, "Pmax=? [ F s=1 ]");
		return (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult();
	}

	@Test
	public void testAlternate() throws PrismException
	{
		for (int engine : new int[] { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID }) {
			Prism a = create(0.25, engine);
			assertEquals(0.25, check(a), 1e-6);
			Prism b = create(0.5, engine);
			assertEquals(0.25, check(a), 1e-6);
			// Each takes over from the other, rebuilding its model
			for (int i = 0; i < 3; i++) {
				assertEquals(0.5, check(b), 1e-6);
				assertFalse(a.modelIsBuilt());
				assertEquals(0.25, check(a), 1e-6);
				assertFalse(b.modelIsBuilt());
			}
			// Also when reloading a model each time
			for (int i = 0; i < 3; i++) {
				load(b, 0.125);
				assertEquals(0.125, check(b), 1e-6);
				load(a, 0.75);
				assertEquals(0.75, check(a), 1e-6);
			}
			// Exporting also rebuilds the model
			assertEquals(0.125, check(b), 1e-6);
			a.exportBuiltModelTransitions(null, new ModelExportOptions(ModelExportFormat.EXPLICIT));
			assertTrue(a.modelIsBuilt());
			// Changes to an object that is not using native code do not affect the one that is
			assertEquals(0.125, check(b), 1e-6);
			a.getSettings().set(PrismSettings.PRISM_CUDD_EPSILON, 1e-3);
			a.setMainLog(new PrismDevNullLog());
			a.setEngine(Prism.EXPLICIT);
			assertEquals(0.75, check(a), 1e-6);
			assertTrue(b.modelIsBuilt());
			a.closeDown();
			assertTrue(b.modelIsBuilt());
			assertEquals(0.125, check(b), 1e-6);
			// An object can also take over after being closed
			a.setEngine(engine);
			assertEquals(0.75, check(a), 1e-6);
			assertEquals(0.125, check(b), 1e-6);
		}
	}

	@Test
	public void testBuiltModel() throws PrismException
	{
		// A model that was loaded already built cannot be rebuilt
		Prism a = create(0.25, Prism.HYBRID);
		Prism b = create(0.5, Prism.HYBRID);
		a.loadBuiltModel(new Modules2MTBDD(a, a.getPRISMModel()).translate());
		a.buildModelIfRequired();
		assertEquals(0.5, check(b), 1e-6);
		PrismException e = assertThrows(PrismException.class, () -> a.buildModelIfRequired());
		assertTrue(e.getMessage().contains("cannot be rebuilt"), e.getMessage());
	}

	@Test
	public void testSettings() throws PrismException
	{
		// Settings are passed to native code, whenever they were changed
		Prism a = create(0.25, Prism.SPARSE);
		a.getSettings().set(PrismSettings.PRISM_JDD_SANITY_CHECKS, true);
		Prism b = create(0.5, Prism.SPARSE);
		for (int i = 0; i < 2; i++) {
			check(a);
			assertTrue(SanityJDD.enabled);
			check(b);
			assertFalse(SanityJDD.enabled);
		}
	}

	@Test
	public void testStrategy() throws PrismException
	{
		// Generating a strategy switches to the explicit engine, so is not affected
		Prism a = create(0.25, Prism.SPARSE);
		assertEquals(0.25, check(a), 1e-6);
		a.setGenStrat(true);
		assertEquals(0.25, check(a), 1e-6);
		assertNotNull(a.getStrategy());
		Prism b = create(0.5, Prism.SPARSE);
		assertEquals(0.5, check(b), 1e-6);
		assertNotNull(a.getStrategy());
		assertEquals(0.25, check(a), 1e-6);
		a.closeDown();
		assertEquals(0.5, check(b), 1e-6);
	}

	@Test
	public void testExplicitOnly() throws PrismException
	{
		// Any number of objects can use the explicit engine, whatever others do
		Prism a = create(0.25, Prism.EXPLICIT);
		Prism b = create(0.5, Prism.HYBRID);
		Prism c = create(0.75, Prism.EXPLICIT);
		for (int i = 0; i < 2; i++) {
			assertEquals(0.25, check(a), 1e-6);
			assertEquals(0.5, check(b), 1e-6);
			assertEquals(0.75, check(c), 1e-6);
		}
		c.closeDown();
		assertEquals(0.5, check(b), 1e-6);
	}

	@Test
	public void testOneAfterAnother() throws PrismException
	{
		// Objects that are closed, or never closed, do not stop others being used later
		for (int i = 0; i < 6; i++) {
			Prism prism = create(0.25, Prism.HYBRID);
			assertEquals(0.25, check(prism), 1e-6);
			if (i % 2 == 0) {
				prism.closeDown();
			}
		}
	}
}

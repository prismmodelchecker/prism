//==============================================================================
//	
//	Copyright (c) 2027-
//	Authors:
//	* Dave Parker <david.parker@cs.ox.ac.uk> (University of Oxford)
//	
//------------------------------------------------------------------------------
//	
//	This file is part of PRISM.
//	
//	PRISM is free software; you can redistribute it and/or modify
//	it under the terms of the GNU General Public License as published by
//	the Free Software Foundation; either version 2 of the License, or
//	(at your option) any later version.
//	
//	PRISM is distributed in the hope that it will be useful,
//	but WITHOUT ANY WARRANTY; without even the implied warranty of
//	MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
//	GNU General Public License for more details.
//	
//	You should have received a copy of the GNU General Public License
//	along with PRISM; if not, write to the Free Software Foundation,
//	Inc., 59 Temple Place, Suite 330, Boston, MA  02111-1307  USA
//	
//==============================================================================

package prism;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import io.ModelExportFormat;
import parser.ast.PropertiesFile;
import simulator.method.CIwidth;
import symbolic.build.Modules2MTBDD;

/**
 * Tests for changing the model (loading another one, or applying a strategy) in the same {@link Prism}.
 */
public class ModelChangeTest
{
	private Prism prism;

	@BeforeEach
	public void setUp() throws PrismException
	{
		prism = new Prism(new PrismDevNullLog());
		prism.initialise();
		prism.setEngine(Prism.EXPLICIT);
	}

	/** Set the engine, skipping the rest of the test if it needs PRISM's native library and that is missing */
	private void setEngine(int engine) throws PrismException
	{
		if (engine != Prism.EXPLICIT) {
			try {
				NativeLibrary.check();
			} catch (PrismException e) {
				assumeFalse(true, e.getMessage());
			}
		}
		prism.setEngine(engine);
	}

	/** A model where s=1 is reached with probability p */
	private static String model(String p)
	{
		return "dtmc module m s:[0..2]; [] s=0 -> " + p + ":(s'=1) + 1-" + p + ":(s'=2); [] s>0 -> true; endmodule";
	}

	private double check(PropertiesFile pf, int i) throws PrismException
	{
		return (Double) prism.modelCheck(pf, pf.getPropertyObject(i)).getResult();
	}

	private double simulate(PropertiesFile pf, int i) throws PrismException
	{
		prism.setSimulatorSeed(1);
		return ((Number) prism.modelCheckSimulator(pf, pf.getProperty(i), null, null, 1000, new CIwidth(0.01, 2000)).getResult()).doubleValue();
	}

	private double simulate() throws PrismException
	{
		return simulate(prism.parsePropertiesString("P=? [ F s=1 ]"), 0);
	}

	@Test
	public void testSimulateImportedModel(@TempDir Path dir) throws PrismException
	{
		File file = dir.resolve("model.umb").toFile();
		prism.loadPRISMModel(prism.parseModelString(model("0.75")));
		prism.exportBuiltModel(file, ModelExportFormat.UMB);
		prism.loadPRISMModel(prism.parseModelString(model("0.25")));
		assertEquals(0.25, simulate(), 0.1);
		prism.loadModelFromUMBFile(file);
		assertEquals(0.75, simulate(), 0.1);
		// Not possible for symbolic engines: an error, not the previous model
		prism.loadPRISMModel(prism.parseModelString(model("0.25")));
		assertEquals(0.25, simulate(), 0.1);
		setEngine(Prism.HYBRID);
		prism.loadModelFromUMBFile(file);
		assertThrows(PrismException.class, () -> simulate());
	}

	@Test
	public void testSimulateLoadedBuiltModel() throws PrismException
	{
		setEngine(Prism.HYBRID);
		symbolic.model.Model built = new Modules2MTBDD(prism, prism.parseModelString(model("0.75"))).translate();
		prism.loadPRISMModel(prism.parseModelString(model("0.25")));
		assertEquals(0.25, simulate(), 0.1);
		prism.loadBuiltModel(built);
		assertThrows(PrismException.class, () -> simulate());
		assertEquals(0.75, check(prism.parsePropertiesString("P=? [ F s=1 ]"), 0), 1e-5);
	}

	/** All kinds of rewards in a built model are known, with no PRISM model to get them from */
	@Test
	public void testRewardsOfLoadedBuiltModel(@TempDir Path dir) throws PrismException
	{
		String mdp = "mdp module m x:[0..2]; [a] x=0 -> 0.5:(x'=1)+0.5:(x'=2); [b] x>0 -> true; endmodule"
				+ " rewards \"state\" x=0 : 1; endrewards rewards \"trans\" [a] true : 3; endrewards rewards \"succ\" [a] x'=1 : 4; endrewards";
		String props = "R{\"state\"}max=? [ F x>0 ]; R{\"trans\"}max=? [ F x>0 ]; R{\"succ\"}max=? [ F x>0 ];";
		double[] expected = { 1, 3, 2 };
		File file = dir.resolve("model.umb").toFile();
		setEngine(Prism.HYBRID);
		prism.loadBuiltModel(new Modules2MTBDD(prism, prism.parseModelString(mdp)).translate());
		for (int i = 0; i < 3; i++) {
			assertEquals(expected[i], check(prism.parsePropertiesString(props), i), 1e-5);
		}
		assertTrue(prism.getRewardInfo().rewardStructHasTransitionSuccRewards(2));
		assertFalse(prism.getRewardInfo().rewardStructHasTransitionSuccRewards(1));
		prism.exportBuiltModel(file, ModelExportFormat.UMB);
		prism.setEngine(Prism.EXPLICIT);
		prism.loadModelFromUMBFile(file);
		for (int i = 0; i < 3; i++) {
			assertEquals(expected[i], check(prism.parsePropertiesString(props), i), 1e-5);
		}
	}

	/** If files can't be imported, the current model is kept */
	@Test
	public void testFailedImport(@TempDir Path dir) throws Exception
	{
		File trans = Files.writeString(dir.resolve("model.tra"), "1 1\n0 0 1\n").toFile();
		File states = Files.writeString(dir.resolve("model.sta"), "").toFile();
		prism.loadPRISMModel(prism.parseModelString(model("0.25")));
		assertThrows(PrismException.class, () -> prism.loadModelFromExplicitFiles(states, trans, null, null, ModelType.DTMC));
		assertEquals(Prism.ModelSource.PRISM_MODEL, prism.getModelSource());
		assertEquals(0.25, check(prism.parsePropertiesString("P=? [ F s=1 ]"), 0), 1e-5);
		assertEquals(0.25, simulate(), 0.1);
	}

	/** Loading null clears the current model */
	@Test
	@SuppressWarnings("deprecation")
	public void testLoadNull() throws PrismException
	{
		List<Executable> loads = List.of(() -> prism.loadPRISMModel(null), () -> prism.loadModelGenerator(null),
				() -> prism.loadBuiltModel(null), () -> prism.loadPRISMModelAndBuiltModel(null, null));
		for (Executable load : loads) {
			prism.loadPRISMModel(prism.parseModelString(model("0.25")));
			prism.buildModel();
			assertDoesNotThrow(load);
			assertNull(prism.getModelSource());
			assertNull(prism.getModelInfo());
			assertNull(prism.getPRISMModel());
			assertFalse(prism.modelIsBuilt());
		}
	}
}

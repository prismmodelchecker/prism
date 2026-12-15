package explicit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.ImportTestUtils;
import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;

/**
 * Markov chains where a state has several transitions to the same state, with different actions
 * (and so maybe different rewards).
 */
public class ParallelTransitionsTest
{
	private static final String REWARDS = "rewards [a] true:1; [b] true:2; [c] true:10; endrewards\n";
	// From state 0: to 1 by a or b, to 2 by c. From 1: to 3 by a, to 0 by b. From 2: to 3 by a or c.
	private static final String MODULE = "module m s:[0..3] init 0; [a] s=0 -> (s'=1); [b] s=0 -> (s'=1); [c] s=0 -> RATE(s'=2);"
			+ "[a] s=1 -> (s'=3); [b] s=1 -> (s'=0); [c] s=2 -> (s'=3); [a] s=2 -> (s'=3); [] s=3 -> true; endmodule\n" + REWARDS;

	@TempDir
	File dir;

	private Prism prism;

	@BeforeEach
	public void setUp() throws PrismException
	{
		prism = new Prism(new PrismDevNullLog());
		prism.setEngine(Prism.EXPLICIT);
	}

	@AfterEach
	public void closeDown()
	{
		prism.closeDown(false);
	}

	private double get(String model, String property) throws PrismException
	{
		ModulesFile modulesFile = prism.parseModelString(model);
		prism.loadPRISMModel(modulesFile);
		PropertiesFile propertiesFile = prism.parsePropertiesString(modulesFile, property);
		return (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult();
	}

	private void check(String model, String property, double expected) throws PrismException
	{
		assertEquals(expected, get(model, property), 1e-4, property);
	}

	@Test
	public void testDTMC() throws PrismException
	{
		String model = "dtmc\n" + MODULE.replace("RATE", "");
		check(model, "P=? [ (F s=1) & (F s=2) ]", 1.0 / 6);
		check(model, "P=? [ (G s!=2) & (F s=3) ]", 0.5);
		// The order of transitions in the product matters for rewards: x = (1+2+10)/3 + 2/3*y + 1/3*5.5, y = 1.5 + 1/2*x
		check(model, "R=? [ F s=3 ]", 10.75);
		// Finished on reaching 2 or 3: x = 13/3 + 2/3*y, y = 1.5 + 1/2*x
		check(model, "R=? [ (F s=2) | (F s=3) ]", 8.0);
	}

	@Test
	public void testCTMC() throws PrismException
	{
		// Now 2 is reached from 0 with probability 3/5
		String model = "ctmc\n" + MODULE.replace("RATE", "3:");
		check(model, "P=? [ (F s=1) & (F s=2) ]", 0.4 * 0.5 * 0.6 / (1 - 0.4 * 0.5));
		check(model, "P=? [ (G s!=2) & (F s=3) ]", 0.4 * 0.5 / (1 - 0.4 * 0.5));
		check(model, "R=? [ (F s=2) | (F s=3) ]", 9.0);
	}

	@Test
	public void testCTMCWithNoRate() throws PrismException
	{
		// State 1 has an added self-loop
		check("ctmc\nmodule m s:[0..2] init 0; [a] s=0 -> (s'=1); [b] s=0 -> 2:(s'=1); [c] s=0 -> (s'=2); [] s=2 -> true; endmodule\n",
				"P=? [ F G s=1 ]", 0.75);
	}

	@Test
	public void testIDTMC() throws PrismException
	{
		// (imported, since at most one command can be enabled in each state of an IDTMC)
		String tra = "4 7\n0 1 [0.1,0.9] a\n0 2 [0.1,0.9] a\n0 1 [0.1,0.9] b\n0 3 [0.1,0.9] b\n1 1 [1,1]\n2 2 [1,1]\n3 3 [1,1]\n";
		prism.loadModelFromExplicitFiles(ImportTestUtils.importerForText(dir, tra, null));
		// The LTL formula, checked on a product, is equivalent to the first one for this model
		for (String op : new String[] { "Pmin", "Pmax" }) {
			double expected = op.equals("Pmin") ? 0.2 : 0.8;
			ImportTestUtils.check(prism, op + "=? [ F x=1 ]", expected);
			ImportTestUtils.check(prism, op + "=? [ (F x=1) & (G x<2) ]", expected);
		}
	}
}

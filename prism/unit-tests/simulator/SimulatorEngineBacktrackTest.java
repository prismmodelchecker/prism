package simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import prism.ModelGenerator;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.RewardGenerator;

/**
 * Property values in {@link SimulatorEngine} after backtracking,
 * when they are recomputed from prefixes of the path (as in the GUI simulator).
 */
public class SimulatorEngineBacktrackTest
{
	// A deterministic chain 0 -> 1 -> 2 -> 3, with reward 1 in each state before 3
	private static final String MODEL = "dtmc\n"
			+ "module m s : [0..3] init 0; [] s<3 -> (s'=s+1); [] s=3 -> true; endmodule\n"
			+ "rewards s<3 : 1; endrewards\n";
	private static final String PROPS = "P=? [ X s=1 ]; P=? [ F<=2 s=2 ]; R=? [ C<=2 ]; R=? [ I=1 ]; R=? [ F s=3 ];";

	private Prism prism;
	private PropertiesFile propertiesFile;
	private SimulatorEngine sim;

	@BeforeEach
	@SuppressWarnings("unchecked")
	public void setUp() throws PrismException
	{
		prism = new Prism(new PrismDevNullLog());
		prism.setEngine(Prism.EXPLICIT);
		ModulesFile modulesFile = prism.parseModelString(MODEL);
		propertiesFile = prism.parsePropertiesString(modulesFile, PROPS);
		prism.loadPRISMModel(modulesFile);
		sim = prism.getSimulator();
		sim.loadModel((ModelGenerator<Double>) prism.getModelGenerator(), (RewardGenerator<Double>) prism.getRewardGenerator());
		sim.createNewPath();
		for (int i = 0; i < propertiesFile.getNumProperties(); i++) {
			sim.addProperty(propertiesFile.getProperty(i), propertiesFile);
		}
		sim.initialisePath(null);
	}

	private List<Object> values()
	{
		List<Object> values = new ArrayList<>();
		for (int i = 0; i < propertiesFile.getNumProperties(); i++) {
			values.add(sim.queryProperty(i));
		}
		return values;
	}

	@Test
	public void testBacktrack() throws PrismException
	{
		for (int i = 0; i < 3; i++) {
			sim.automaticTransition();
		}
		List<Object> forward = values();
		assertEquals(List.of(true, true, 2.0, 1.0, 3.0), forward);
		// Backtracking to the current step recomputes the same values
		sim.backtrackTo(3);
		assertEquals(forward, values());
		// Backtracking to an earlier step gives the values for that prefix
		sim.backtrackTo(1);
		List<Object> values = values();
		assertEquals(true, values.get(0));
		assertNull(values.get(1));
		assertNull(values.get(2));
		assertEquals(1.0, values.get(3));
		assertNull(values.get(4));
		// Including the initial state alone
		sim.backtrackTo(0);
		assertNull(sim.queryProperty(0));
	}
}

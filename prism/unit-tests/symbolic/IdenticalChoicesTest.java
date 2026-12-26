package symbolic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.ModelExportFormat;
import parser.State;
import parser.ast.PropertiesFile;
import parser.type.Type;
import parser.type.TypeInt;
import prism.ModelGenerator;
import prism.ModelType;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;
import prism.RewardGenerator;

/**
 * Symbolic construction of MDPs where all states have choices with the same transitions,
 * but with different actions and rewards.
 */
public class IdenticalChoicesTest
{
	private static final String MODEL = "mdp\nmodule m s:[0..1] init 0; [a] true -> (s'=0); [b] true -> (s'=0); endmodule\n"
			+ "rewards \"r\" [a] true:2; [b] true:0.5; endrewards\n";

	@TempDir
	Path tempDir;

	private Prism prism;

	@BeforeEach
	public void setUp()
	{
		try {
			System.loadLibrary("prism");
		} catch (UnsatisfiedLinkError e) {
			assumeFalse(true, e.getMessage());
		}
		prism = new Prism(new PrismDevNullLog());
	}

	@AfterEach
	public void closeDown()
	{
		if (prism != null) {
			prism.closeDown(false);
		}
	}

	private void check() throws PrismException
	{
		PropertiesFile propertiesFile = prism.parsePropertiesString("Rmin=? [ C<=4 ]; Rmax=? [ C<=4 ]");
		for (int engine : new int[] { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT }) {
			prism.setEngine(engine);
			assertEquals(2.0, (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult(), 1e-6, "min, engine " + engine);
			assertEquals(8.0, (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(1)).getResult(), 1e-6, "max, engine " + engine);
		}
	}

	@Test
	public void testImport() throws PrismException
	{
		File file = tempDir.resolve("model.umb").toFile();
		prism.setEngine(Prism.EXPLICIT);
		prism.loadPRISMModel(prism.parseModelString(MODEL));
		prism.exportBuiltModel(file, ModelExportFormat.UMB);
		prism.loadModelFromUMBFile(file);
		check();
	}

	@Test
	public void testExport() throws PrismException
	{
		// The rewards for c should not be affected by there being two identical choices for a, before or after it
		String model = "mdp\nmodule m s:[0..2] init 0; [c] s=0 -> (s'=1); [a] s=0 -> (s'=2); [a] s=0 -> (s'=2); [d] s=0 -> (s'=1); [] s>0 -> true; endmodule\n"
				+ "rewards \"r\" [c] true:0.5; [a] true:2; [d] true:4; endrewards\n";
		File file = tempDir.resolve("model.umb").toFile();
		prism.setEngine(Prism.MTBDD);
		prism.loadPRISMModel(prism.parseModelString(model));
		prism.exportBuiltModel(file, ModelExportFormat.UMB);
		prism.loadModelFromUMBFile(file);
		PropertiesFile propertiesFile = prism.parsePropertiesString("Rmin=? [ F s>0 ]; Rmax=? [ F s>0 ]; Rmin=? [ C<=1 ]");
		for (int engine : new int[] { Prism.EXPLICIT, Prism.MTBDD }) {
			prism.setEngine(engine);
			for (int i = 0; i < 3; i++) {
				assertEquals(i == 1 ? 4.0 : 0.5, (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(i)).getResult(), 1e-6);
			}
			assertEquals(6, prism.getBuiltModel().getNumTransitions());
		}
	}

	@Test
	public void testImportExport() throws PrismException
	{
		// Also when exported from a symbolic engine
		File file = tempDir.resolve("model1.umb").toFile(), file2 = tempDir.resolve("model2.umb").toFile();
		prism.setEngine(Prism.EXPLICIT);
		prism.loadPRISMModel(prism.parseModelString(MODEL));
		prism.exportBuiltModel(file, ModelExportFormat.UMB);
		prism.setEngine(Prism.MTBDD);
		prism.loadModelFromUMBFile(file);
		prism.exportBuiltModel(file2, ModelExportFormat.UMB);
		prism.loadModelFromUMBFile(file2);
		check();
	}

	@Test
	public void testModelGenerator() throws PrismException
	{
		OneStateMDP modelGen = new OneStateMDP();
		prism.loadModelGenerator(modelGen);
		check();
	}

	/** An MDP with one state (x=0), and a self-loop for each of actions a and b. */
	private static class OneStateMDP implements ModelGenerator<Double>, RewardGenerator<Double>
	{
		@Override
		public ModelType getModelType()
		{
			return ModelType.MDP;
		}

		@Override
		public List<String> getVarNames()
		{
			return Collections.singletonList("x");
		}

		@Override
		public List<Type> getVarTypes()
		{
			return Collections.singletonList(TypeInt.getInstance());
		}

		@Override
		public parser.ast.DeclarationType getVarDeclarationType(int i)
		{
			return new parser.ast.DeclarationInt(parser.ast.Expression.Int(0), parser.ast.Expression.Int(1));
		}

		@Override
		public List<Object> getActions()
		{
			return Arrays.asList("a", "b");
		}

		@Override
		public State getInitialState()
		{
			return new State(1).setValue(0, 0);
		}

		@Override
		public void exploreState(State state)
		{
		}

		@Override
		public int getNumChoices()
		{
			return 2;
		}

		@Override
		public int getNumTransitions(int i)
		{
			return 1;
		}

		@Override
		public Object getTransitionAction(int i, int offset)
		{
			return i == 0 ? "a" : "b";
		}

		@Override
		public Double getTransitionProbability(int i, int offset)
		{
			return 1.0;
		}

		@Override
		public State computeTransitionTarget(int i, int offset)
		{
			return getInitialState();
		}

		@Override
		public List<String> getRewardStructNames()
		{
			return Collections.singletonList("r");
		}

		@Override
		public Double getStateReward(int r, State state, boolean allowNegative)
		{
			return 0.0;
		}

		@Override
		public Double getStateActionReward(int r, State state, Object action, boolean allowNegative)
		{
			return "a".equals(action) ? 2.0 : 0.5;
		}
	}
}

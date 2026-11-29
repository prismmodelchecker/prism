package simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import parser.Values;
import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import prism.Prism;
import prism.PrismDevNullLog;
import prism.PrismException;

/**
 * Tests for {@link ModulesFileModelGenerator}
 * (explicit engine only, so no native code is needed).
 */
public class ModulesFileModelGeneratorTest
{
	private static final String MODEL = "dtmc\n"
			+ "const double p;\n"
			+ "module m s : [0..2] init 0; [] s=0 -> p:(s'=1) + (1-p):(s'=2); [] s>0 -> true; endmodule\n"
			+ "label \"one\" = s=1;\n"
			+ "label \"two\" = s=2;\n";

	@Test
	public void testLabelsBeforeConstantsAreSet() throws PrismException
	{
		Prism prism = new Prism(new PrismDevNullLog());
		prism.setEngine(Prism.EXPLICIT);
		ModulesFile modulesFile = prism.parseModelString(MODEL);
		ModulesFileModelGenerator<?> modelGen = ModulesFileModelGenerator.create(modulesFile, prism);
		// Label info is available before the undefined constant p is given a value
		assertEquals(2, modelGen.getNumLabels());
		assertEquals(List.of("one", "two"), modelGen.getLabelNames());
		assertEquals("two", modelGen.getLabelName(1));
		assertEquals(1, modelGen.getLabelIndex("two"));
		// So the generator can be loaded (which prints model info) before setting constants
		prism.loadModelGenerator(modelGen);
		Values values = new Values();
		values.addValue("p", 0.25);
		modelGen.setSomeUndefinedConstants(values);
		PropertiesFile propertiesFile = prism.parsePropertiesString(modulesFile, "P=? [ F \"one\" ]");
		assertEquals(0.25, (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult(), 1e-10);
		// And the same afterwards
		assertEquals(2, modelGen.getNumLabels());
		assertEquals(List.of("one", "two"), modelGen.getLabelNames());
	}
}

package prism;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import parser.Values;
import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;

/**
 * Model checking PTAs with the digital clocks method on the Prism API:
 * the translated model is only used during model checking
 * (explicit engine only, so no native code is needed).
 */
public class PrismDigitalClocksTest
{
	private static final String PTA = "pta\n"
			+ "const int T;\n"
			+ "module m l:[0..1] init 0; t:clock; invariant l=0 => t<=T endinvariant [] l=0 & t>=T -> (l'=1); endmodule\n";

	private Prism prism;
	private ModulesFile modulesFile;

	@BeforeEach
	public void loadModel() throws PrismException
	{
		prism = new Prism(new PrismDevNullLog());
		prism.setEngine(Prism.EXPLICIT);
		prism.getSettings().set(PrismSettings.PRISM_PTA_METHOD, "Digital clocks");
		modulesFile = prism.parseModelString(PTA);
		prism.loadPRISMModel(modulesFile);
	}

	@Test
	public void testStateAfterModelChecking() throws PrismException
	{
		setT(2);
		PropertiesFile propertiesFile = prism.parsePropertiesString("Pmax=? [ F<=1 l=1 ]; Pmax=? [ F l=1 ]");
		for (int i = 0; i < 2; i++) {
			assertEquals(i, (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(i)).getResult(), 1e-10);
			// Afterwards, everything is about the PTA again
			assertSame(modulesFile, prism.getPRISMModel());
			assertSame(modulesFile, prism.getModelInfo());
			assertSame(modulesFile, prism.getRewardInfo());
			assertEquals(ModelType.PTA, prism.getModelType());
			assertEquals(values(2), prism.getUndefinedModelValues());
			assertFalse(prism.isModelSourceDigitalClocks());
		}
	}

	@Test
	public void testChangeConstantsAfterModelChecking() throws PrismException
	{
		setT(2);
		assertEquals(1.0, check("Pmax=? [ F l=1 ]"), 1e-10);
		// The constant M should use the new value of T, not the one from the previous check
		PropertiesFile propertiesFile = prism.parsePropertiesString("const int M=T-1; Pmax=? [ F<=M l=1 ]");
		setT(1);
		propertiesFile.setSomeUndefinedConstants(new Values());
		assertEquals(0.0, (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult(), 1e-10);
	}

	private double check(String property) throws PrismException
	{
		PropertiesFile propertiesFile = prism.parsePropertiesString(property);
		return (Double) prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0)).getResult();
	}

	private void setT(int t) throws PrismException
	{
		prism.setPRISMModelConstants(values(t));
	}

	private static Values values(int t)
	{
		Values values = new Values();
		values.addValue("T", t);
		return values;
	}
}

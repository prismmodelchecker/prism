package prism;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import explicit.DTMCSimple;
import explicit.StateValues;
import io.ModelExportFormat;
import io.StateExportOptions;
import param.BigRational;
import parser.State;
import parser.ast.ModulesFile;
import parser.ast.PropertiesFile;
import parser.type.TypeDouble;

/**
 * Vectors of results for all states ({@link StateVector}), for each engine.
 */
public class StateVectorTest
{
	// Some combinations of values are not reachable: just (0,false), (2,true), (3,false) and (5,true)
	private static final String MODEL = "dtmc\n"
			+ "module m s : [0..6] init 0; b : bool init false;\n"
			+ "[] s=0 -> 0.25:(s'=2)&(b'=true) + 0.75:(s'=3); [] s=2 -> true; [] s=3 -> 0.5:(s'=5)&(b'=true) + 0.5:(s'=2)&(b'=true); [] s=5 -> true; endmodule\n";
	private static final double[] PROBS = { 0.625, 1.0, 0.5, 0.0 };

	private Prism prism;
	private PropertiesFile propertiesFile;

	@BeforeEach
	public void setUp() throws PrismException
	{
		prism = new Prism(new PrismDevNullLog());
		prism.setStoreVector(true);
		ModulesFile modulesFile = prism.parseModelString(MODEL);
		prism.loadPRISMModel(modulesFile);
		propertiesFile = prism.parsePropertiesString(modulesFile, "P=? [ F s=2 ]; s+1; b;");
	}

	@AfterEach
	public void closeDown()
	{
		prism.closeDown(true);
	}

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

	private StateVector check(int property) throws PrismException
	{
		return prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(property)).getVector();
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testValuesAndStates(int engine) throws PrismException
	{
		setEngine(engine);
		for (int property = 0; property < 3; property++) {
			StateVector vector = check(property);
			assertEquals(4, vector.getSize());
			double[] array = vector.getDoubleArray();
			List<State> states = vector.getStatesList();
			assertEquals(List.of("(0,false)", "(2,true)", "(3,false)", "(5,true)"), List.of(states.stream().map(State::toString).toArray()));
			// Each value should be the right one for its state
			for (int i = 0; i < 4; i++) {
				int s = (Integer) states.get(i).varValues[0];
				boolean b = (Boolean) states.get(i).varValues[1];
				assertEquals(property == 0 ? PROBS[i] : property == 1 ? s + 1 : b ? 1.0 : 0.0, array[i], 1e-5);
				Object value = vector.getValue(i);
				assertEquals(value instanceof Boolean ? ((Boolean) value ? 1.0 : 0.0) : ((Number) value).doubleValue(), array[i]);
			}
			// It is a copy, and can be read again
			array[0] = -1;
			assertEquals(property == 0 ? PROBS[0] : property == 1 ? 1.0 : 0.0, vector.getDoubleArray()[0], 1e-5);
			// It can still be read when another property has been checked
			StateVector vector2 = check(0);
			assertEquals(states, vector.getStatesList());
			vector.clear();
			assertArrayEquals(PROBS, vector2.getDoubleArray(), 1e-5);
			vector2.clear();
		}
	}

	/**
	 * Print a vector and get the output, as a list of lines.
	 */
	private static List<String> print(StateVector vector, StateExportOptions exportOptions) throws PrismException
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		PrismLog log = new PrismPrintStreamLog(new PrintStream(out));
		vector.print(log, exportOptions);
		log.flush();
		return List.of(out.toString().split("\\R"));
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	@SuppressWarnings("deprecation")
	public void testPrint(int engine) throws PrismException
	{
		setEngine(engine);
		propertiesFile = prism.parsePropertiesString("s/2;");
		StateVector vector = check(0);
		// Default options, and each one of them
		assertEquals(List.of("0:(0,false)=0.0", "1:(2,true)=1.0", "2:(3,false)=1.5", "3:(5,true)=2.5"), print(vector, new StateExportOptions()));
		assertEquals(List.of("(0,false)=0.0", "(2,true)=1.0", "(3,false)=1.5", "(5,true)=2.5"), print(vector, new StateExportOptions().setShowIndices(false)));
		assertEquals(List.of("0=0.0", "1=1.0", "2=1.5", "3=2.5"), print(vector, new StateExportOptions().setShowStates(false)));
		assertEquals(List.of("1:(2,true)=1.0", "2:(3,false)=1.5", "3:(5,true)=2.5"), print(vector, new StateExportOptions().setNonZeroOnly(true)));
		assertEquals(List.of("v = [", "0.0", "1.0", "1.5", "2.5", "];"), print(vector, new StateExportOptions(ModelExportFormat.MATLAB)));
		assertEquals(List.of("v = sparse(4,1);", "v(2)=1.0;", "v(3)=1.5;", "v(4)=2.5;"), print(vector, new StateExportOptions(ModelExportFormat.MATLAB).setNonZeroOnly(true)));
		// The limit is for the values that are shown
		assertEquals(List.of("0:(0,false)=0.0", "1:(2,true)=1.0"), print(vector, new StateExportOptions().setLimit(2)));
		assertEquals(List.of("1:(2,true)=1.0", "2:(3,false)=1.5"), print(vector, new StateExportOptions().setLimit(2).setNonZeroOnly(true)));
		// Other formats
		assertThrows(PrismNotSupportedException.class, () -> print(vector, new StateExportOptions(ModelExportFormat.DOT)));
		// Old version of the method
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		PrismLog log = new PrismPrintStreamLog(new PrintStream(out));
		vector.print(log, true, false, false, true);
		log.flush();
		assertEquals(List.of("1=1.0", "2=1.5", "3=2.5"), List.of(out.toString().split("\\R")));
		vector.clear();
	}

	@Test
	public void testAfterModelChanged() throws PrismException
	{
		// For the explicit engine, everything can still be read after the model has changed
		setEngine(Prism.EXPLICIT);
		StateVector vector = check(0);
		prism.loadPRISMModel(prism.parseModelString("dtmc\nmodule m s : [0..1] init 0; [] true -> true; endmodule\n"));
		assertArrayEquals(PROBS, vector.getDoubleArray(), 1e-5);
		assertEquals(4, vector.getStatesList().size());
	}

	@Test
	public void testUnsupportedTypes() throws PrismException
	{
		DTMCSimple<BigRational> model = new DTMCSimple<>(1);
		StateVector rationals = StateValues.createFromObjectArray(TypeDouble.getInstance(), new Object[] { new BigRational(1, 3) }, model);
		PrismException e = assertThrows(PrismNotSupportedException.class, () -> rationals.getDoubleArray());
		assertTrue(e.getMessage().contains("rationals"), e.getMessage());
		StateVector missing = StateValues.createFromObjectArray(TypeDouble.getInstance(), new Object[] { null }, model);
		assertThrows(PrismNotSupportedException.class, () -> missing.getDoubleArray());
	}
}

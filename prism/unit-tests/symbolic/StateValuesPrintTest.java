package symbolic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import parser.ast.PropertiesFile;
import prism.Prism;
import prism.PrismException;
import prism.PrismFileLog;

/**
 * Test printing of values for states, whose variables can have any lower bound.
 */
public class StateValuesPrintTest
{
	private static final String MODEL = "dtmc\nmodule m\nx : [-1..1] init -1;\nb : bool init false;\ny : [3..5] init 3;\n"
			+ "[] x=-1 -> 0.5:(x'=0)&(b'=true)&(y'=5) + 0.5:(x'=1);\n[] x>=0 -> true;\nendmodule\n";

	@TempDir
	Path dir;

	private Path file;
	private PrismFileLog log;
	private Prism prism;

	@BeforeEach
	public void setUp() throws PrismException
	{
		try {
			System.loadLibrary("prism");
		} catch (UnsatisfiedLinkError e) {
			assumeFalse(true, e.getMessage());
		}
		file = dir.resolve("log.txt");
		log = new PrismFileLog(file.toString());
		prism = new Prism(log);
		prism.initialise();
	}

	@AfterEach
	public void tearDown()
	{
		if (prism != null) {
			prism.closeDown(false);
			log.close();
		}
	}

	private List<String> check(int engine, String property) throws PrismException, IOException
	{
		prism.setEngine(engine);
		prism.loadPRISMModel(prism.parseModelString(MODEL));
		PropertiesFile propertiesFile = prism.parsePropertiesString(property);
		prism.modelCheck(propertiesFile, propertiesFile.getPropertyObject(0));
		log.flush();
		// Just get lines of the form i:(...)=v
		return Files.readAllLines(file).stream().filter(l -> l.matches("\\d+:\\(.*\\)=.*")).collect(Collectors.toList());
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testPrintAll(int engine) throws PrismException, IOException
	{
		assertEquals(List.of("0:(-1,false,3)=0.0", "1:(0,true,5)=2.5", "2:(1,false,3)=0.0"), check(engine, "filter(printall, b?y/2:0.0)"));
	}

	@ParameterizedTest
	@ValueSource(ints = { Prism.MTBDD, Prism.SPARSE, Prism.HYBRID, Prism.EXPLICIT })
	public void testPrintFiltered(int engine) throws PrismException, IOException
	{
		assertEquals(List.of("1:(0,true,5)=2.5", "2:(1,false,3)=1.5"), check(engine, "filter(print, y/2, x>=0)"));
	}
}

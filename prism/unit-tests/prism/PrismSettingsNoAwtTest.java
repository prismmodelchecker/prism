package prism;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import org.junit.jupiter.api.Test;

/**
 * Setting values in {@link PrismSettings}, as the command line does,
 * must not start the AWT event thread: it is non-daemon, so the JVM
 * waits for it (about a second) before exiting at the end of a run.
 */
public class PrismSettingsNoAwtTest
{
	private static boolean awtEventThreadRunning()
	{
		return Thread.getAllStackTraces().keySet().stream()
				.anyMatch(t -> t.getName().startsWith("AWT-EventQueue"));
	}

	@Test
	public void testSetDoesNotStartAwt() throws PrismException
	{
		// Only meaningful if nothing else in this JVM has started AWT already
		assumeFalse(awtEventThreadRunning(), "AWT event thread already running");
		PrismSettings settings = new PrismSettings();
		// One setting of each common type: choice, boolean, integer, double
		settings.set(PrismSettings.PRISM_ENGINE, "Explicit");
		settings.set(PrismSettings.PRISM_PRECOMPUTATION, false);
		settings.set(PrismSettings.PRISM_MAX_ITERS, 1000);
		settings.set(PrismSettings.PRISM_TERM_CRIT_PARAM, 1e-8);
		assertFalse(awtEventThreadRunning(), "Setting values started the AWT event thread");
	}
}

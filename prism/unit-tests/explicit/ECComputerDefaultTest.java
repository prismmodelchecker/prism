package explicit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import prism.PrismComponent;
import prism.PrismException;

/**
 * Tests for {@link ECComputerDefault} (maximal end component computation).
 */
public class ECComputerDefaultTest
{
	/** Add a choice to state s of an MDP, given as pairs (successor, probability). */
	private static void addChoice(MDPSimple<Double> mdp, int s, double... succProbs)
	{
		Distribution<Double> distr = Distribution.ofDouble();
		for (int i = 0; i < succProbs.length; i += 2) {
			distr.add((int) succProbs[i], succProbs[i + 1]);
		}
		mdp.addChoice(s, distr);
	}

	private static BitSet bits(int... states)
	{
		BitSet bs = new BitSet();
		for (int s : states) {
			bs.set(s);
		}
		return bs;
	}

	private static List<BitSet> mecs(MDPSimple<Double> mdp, BitSet restrict, BitSet accept) throws PrismException
	{
		ECComputer ec = new ECComputerDefault(new PrismComponent(), mdp);
		ec.computeMECStates(restrict, accept);
		return ec.getMECStates();
	}

	/**
	 * 0 -> 1 (one choice); 1 -> 0, or 1 -> 0/2 (two choices);
	 * 2 -> 0/3 (one choice); 3 -> 3.
	 * {0,1,2} is an SCC, but 2 must leave it, so the MECs are {0,1} and {3}.
	 */
	private static MDPSimple<Double> nestedMDP()
	{
		MDPSimple<Double> mdp = new MDPSimple<>(4);
		addChoice(mdp, 0, 1, 1.0);
		addChoice(mdp, 1, 0, 1.0);
		addChoice(mdp, 1, 0, 0.5, 2, 0.5);
		addChoice(mdp, 2, 0, 0.5, 3, 0.5);
		addChoice(mdp, 3, 3, 1.0);
		mdp.addInitialState(0);
		return mdp;
	}

	@Test
	void nestedDecomposition() throws PrismException
	{
		MDPSimple<Double> mdp = nestedMDP();
		assertEquals(Set.of(bits(0, 1), bits(3)), new HashSet<>(mecs(mdp, null, null)));
		// Restrict and accept
		assertEquals(Set.of(bits(0, 1)), new HashSet<>(mecs(mdp, bits(0, 1, 2), null)));
		assertEquals(Set.of(bits(3)), new HashSet<>(mecs(mdp, null, bits(2, 3))));
		assertEquals(Set.of(), new HashSet<>(mecs(mdp, bits(1, 2, 3), bits(1, 2))));
	}

	@Test
	void restrictIsNotModified() throws PrismException
	{
		BitSet restrict = bits(0, 1, 2);
		mecs(nestedMDP(), restrict, null);
		assertEquals(bits(0, 1, 2), restrict);
	}

	@Test
	void cascadingRemoval() throws PrismException
	{
		// 0 <-> 1 is a MEC; states 2..n-1 each move only to the next state,
		// and n-1 only to 0, so all of them get removed (one after another,
		// in descending order) when restricting to {1..n-1}
		int n = 50;
		MDPSimple<Double> mdp = new MDPSimple<>(n);
		addChoice(mdp, 0, 1, 1.0);
		addChoice(mdp, 1, 0, 1.0);
		addChoice(mdp, 1, 2, 1.0);
		for (int s = 2; s < n - 1; s++) {
			addChoice(mdp, s, s + 1, 1.0);
		}
		addChoice(mdp, n - 1, 0, 1.0);
		mdp.addInitialState(0);
		BitSet all = new BitSet();
		all.set(0, n);
		assertEquals(List.of(all), mecs(mdp, null, null));
		BitSet notZero = new BitSet();
		notZero.set(1, n);
		assertEquals(List.of(), mecs(mdp, notZero, null));
	}

	@Test
	void longChainOfSingletonMECs()
	{
		// As chain.prism: each state s<n has a self-loop and a choice to s+1 or 0,
		// state n has a self-loop. The whole of 0..n-1 is one SCC,
		// but every MEC is a single state, found one level deeper each time.
		// This used to take time cubic in n.
		int n = 3000;
		MDPSimple<Double> mdp = new MDPSimple<>(n + 1);
		for (int s = 0; s < n; s++) {
			addChoice(mdp, s, s, 1.0);
			addChoice(mdp, s, s + 1, 0.9, 0, 0.1);
		}
		addChoice(mdp, n, n, 1.0);
		mdp.addInitialState(0);
		List<BitSet> mecs = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> mecs(mdp, null, null));
		assertEquals(n + 1, mecs.size());
		Set<BitSet> expected = new HashSet<>();
		for (int s = 0; s <= n; s++) {
			expected.add(bits(s));
		}
		assertEquals(expected, new HashSet<>(mecs));
	}
}

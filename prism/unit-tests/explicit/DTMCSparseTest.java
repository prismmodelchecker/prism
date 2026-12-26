//==============================================================================
//
//	Copyright (c) 2026-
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


package explicit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Iterator;

import org.junit.jupiter.api.Test;

public class DTMCSparseTest
{
	/** Create a DTMC with two transitions in state 0, with the specified actions. */
	private DTMCSparse create(Object action1, Object action2)
	{
		DTMCSimple<Double> dtmc = new DTMCSimple<>(3);
		dtmc.addToProbability(0, 1, 0.5, action1);
		dtmc.addToProbability(0, 2, 0.5, action2);
		dtmc.addToProbability(1, 1, 1.0);
		dtmc.addToProbability(2, 2, 1.0);
		return new DTMCSparse(dtmc);
	}

	private void checkActions(DTMCSparse dtmc, Object... actions)
	{
		Iterator<Object> iter = dtmc.getActionsIterator(0);
		for (Object action : actions) {
			assertTrue(iter.hasNext());
			assertEquals(action, iter.next());
		}
		assertFalse(iter.hasNext());
	}

	@Test
	public void testActionsIterator()
	{
		checkActions(create("a", "b"), "a", "b");
		checkActions(create(null, "b"), null, "b");
		// No actions stored at all
		checkActions(create(null, null), null, null);
	}
}

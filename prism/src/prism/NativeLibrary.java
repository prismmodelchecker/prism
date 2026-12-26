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

package prism;

/**
 * Loading of the "prism" shared library, which contains PRISM's native code.
 * This is only needed for the symbolic engines (and a few other features).
 */
public class NativeLibrary
{
	/** Error from the first attempt to load the library (null if none) */
	private static UnsatisfiedLinkError loadError = null;

	/**
	 * Load the library, if not already done. This is called when any class with native methods
	 * is first used, so throws an (unchecked) error. Call {@link #check()} first to avoid this.
	 */
	public static synchronized void load()
	{
		if (loadError != null) {
			throw loadError;
		}
		try {
			System.loadLibrary("prism");
		} catch (UnsatisfiedLinkError e) {
			loadError = e;
			throw e;
		}
	}

	/**
	 * Load the library, if not already done, and throw an exception if this is not possible.
	 */
	public static void check() throws PrismException
	{
		try {
			load();
		} catch (UnsatisfiedLinkError e) {
			throw new PrismException("Could not load PRISM's native library (" + e.getMessage() + ")");
		}
	}

	/**
	 * Has loading the library been tried, and failed?
	 */
	public static synchronized boolean loadFailed()
	{
		return loadError != null;
	}
}

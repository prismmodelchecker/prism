//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <david.parker@comlab.ox.ac.uk> (University of Oxford)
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

import io.ModelExportOptions;
import jdd.JDD;

/**
 * Set methods to pass options to native code.
 * And a few utility methods, relying on native methods in the "prism" shared library.
 */ 
public class PrismNative
{
	// Types of export, as passed to native code
	// (these need to match the definitions in include/PrismNativeGlob.h)
	public static final int EXPORT_PLAIN = 1;
	public static final int EXPORT_MATLAB = 2;
	public static final int EXPORT_DOT = 3;
	public static final int EXPORT_ROWS = 5;
	public static final int EXPORT_DOT_STATES = 6;

	// Load "prism" shared library
	static
	{
		NativeLibrary.load();
	}

	// Initialise/close down methods
	
	public static void initialise(Prism prism)
	{
		setPrism(prism);
		setCUDDManager();
	}
	
	public static void closeDown()
	{
		// Tidy up any JNI stuff
		PN_FreeGlobalRefs();
	}

	// tidy up in jni (free global references)
	private static native void PN_FreeGlobalRefs();

	// Prism object
	
	// Place to store Prism object for Java code
	private static Prism prism;
	// JNI method to set Prism object for native code
	private static native void PN_SetPrism(Prism prism);
	// Method to set Prism object both in Java and C++
	public static void setPrism(Prism prism)
	{
		PrismNative.prism = prism;
		PN_SetPrism(prism);
	}

	// cudd manager

	// jni method to set cudd manager for native code
	private static native void PN_SetCUDDManager(long ddm);
	public static void setCUDDManager()
	{
		PN_SetCUDDManager(JDD.GetCUDDManager());
	}

	// main log

	// place to store main log for java code
	private static PrismLog mainLog;
	// jni method to set main log for native code
	private static native void PN_SetMainLog(PrismLog log);
	// method to set main log both in java and c++
	public static void setMainLog(PrismLog log)
	{
		mainLog = log;
		PN_SetMainLog(log);
	}

	// Error message handling
	public static native String PN_GetErrorMessage();

	private static native void PN_SetExportIterations(boolean value);
	public static void SetExportIterations(boolean value)
	{
		PN_SetExportIterations(value);
	}

	// Conversion of export options

	/**
	 * Get the type of export to pass to native code, for some {@link ModelExportOptions}.
	 */
	public static int getExportType(ModelExportOptions exportOptions)
	{
		switch (exportOptions.getFormat()) {
			case EXPLICIT:
				return EXPORT_PLAIN;
			case MATLAB:
				return EXPORT_MATLAB;
			case DOT:
				return EXPORT_DOT;
		}
		return EXPORT_PLAIN;
	}

	/**
	 * Get the type of export to pass to native code, for some {@link ModelExportOptions},
	 * when exporting a transition matrix or transition rewards.
	 */
	public static int getExportTypeTrans(ModelExportOptions exportOptions)
	{
		switch (exportOptions.getFormat()) {
			case EXPLICIT:
				return exportOptions.getExplicitRows() ? EXPORT_ROWS : EXPORT_PLAIN;
			case MATLAB:
				return EXPORT_MATLAB;
			case DOT:
				return exportOptions.getShowStates() ? EXPORT_DOT_STATES : EXPORT_DOT;
		}
		return EXPORT_PLAIN;
	}

	// Options passing
	
	private static native void PN_SetCompact(boolean b);
	public static void setCompact(boolean b)
	{
		PN_SetCompact(b);
	}

	private static native void PN_SetLinEqMethod(int i);
	public static void setLinEqMethod(int i)
	{
		PN_SetLinEqMethod(i);
	}
	
	private static native void PN_SetLinEqMethodParam(double d);
	public static void setLinEqMethodParam(double d)
	{
		PN_SetLinEqMethodParam(d);
	}
	
	private static int termCrit;
	private static native void PN_SetTermCrit(int i);
	public static void setTermCrit(int i)
	{
		PN_SetTermCrit(i);
		// Cache locally too
		termCrit = i;
	}
	public static int getTermCrit()
	{
		return termCrit;
	}
	
	private static double termCritParam;
	private static native void PN_SetTermCritParam(double d);
	public static void setTermCritParam(double d)
	{
		PN_SetTermCritParam(d);
		// Cache locally too
		termCritParam = d;
	}
	public static double getTermCritParam()
	{
		return termCritParam;
	}
	
	private static native void PN_SetMaxIters(int i);
	public static void setMaxIters(int i)
	{
		PN_SetMaxIters(i);
	}

	private static native void PN_SetExportModelPrecision(int prec);
	public static void setExportModelPrecision(int prec)
	{
		if (prec < 1)
			throw new IllegalArgumentException("Precision has to be >= 1; got " + prec);
		PN_SetExportModelPrecision(prec);
	}

	private static native void PN_SetSBMaxMem(int i);
	public static void setSBMaxMem(int i)
	{
		PN_SetSBMaxMem(i);
	}
	
	private static native void PN_SetNumSBLevels(int i);
	public static void setNumSBLevels(int i)
	{
		PN_SetNumSBLevels(i);
	}
	
	private static native void PN_SetSORMaxMem(int i);
	public static void setSORMaxMem(int i)
	{
		PN_SetSORMaxMem(i);
	}
	
	private static native void PN_SetNumSORLevels(int i);
	public static void setNumSORLevels(int i)
	{
		PN_SetNumSORLevels(i);
	}
	
	private static native void PN_SetDoSSDetect(boolean b);
	public static void setDoSSDetect(boolean b)
	{
		PN_SetDoSSDetect(b);
	}

	private static native void PN_SetExportAdv(int i);
	public static void setExportAdv(int i)
	{
		PN_SetExportAdv(i);
	}
	
	private static native void PN_SetExportAdvFilename(String filename);
	public static void setExportAdvFilename(String filename)
	{
		PN_SetExportAdvFilename(filename);
	}

	private static native void PN_SetDefaultExportIterationsFilename(String filename);
	public static void setDefaultExportIterationsFilename(String filename)
	{
		PN_SetDefaultExportIterationsFilename(filename);
	}

	private static native int PN_SetWorkingDirectory(String dirname);
	/** Changes the current working directory. Returns 0 on success. */
	public static int setWorkingDirectory(String dirname) {
		return PN_SetWorkingDirectory(dirname);
	}
	
	// Getting (or resetting) information about model checking
	
	public static void resetModelCheckingInfo()
	{
		PN_SetLastErrorBound(Double.POSITIVE_INFINITY);
	}
	
	private static native void PN_SetLastErrorBound(double d);
	private static native double PN_GetLastErrorBound();
	public static double getLastErrorBound()
	{
		return PN_GetLastErrorBound();
	}

	// Some miscellaneous native methods
	public static native long PN_GetStdout();
	public static native long PN_OpenFile(String filename);
	public static native long PN_OpenFileAppend(String filename);
	public static native void PN_PrintToFile(long fp, String s);
	public static native void PN_FlushFile(long fp);
	public static native void PN_CloseFile(long fp);
}

//------------------------------------------------------------------------------

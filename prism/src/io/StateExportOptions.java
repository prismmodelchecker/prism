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

package io;

import java.util.Optional;

import prism.PrismNotSupportedException;

/**
 * Class to represent options for printing/exporting information about the states of a model,
 * i.e., a vector of values for states ({@link prism.StateVector}) or a set of states ({@link prism.StateSet}).
 * <br><br>
 * By default, everything is shown, as plain text: states and their indices, for all values
 * (including zero/false), with no limit. Methods that take these options may use other
 * defaults for any that are not set.
 */
public class StateExportOptions implements Cloneable
{
	/**
	 * Export format (plain text, i.e. {@link ModelExportFormat#EXPLICIT}, or Matlab)
	 */
	private Optional<ModelExportFormat> format = Optional.empty();

	/**
	 * Whether to show states (the values of their variables)
	 */
	private Optional<Boolean> showStates = Optional.empty();

	/**
	 * Whether to show the indices of states
	 */
	private Optional<Boolean> showIndices = Optional.empty();

	/**
	 * For vectors, whether to only show values that are not zero/false
	 */
	private Optional<Boolean> nonZeroOnly = Optional.empty();

	/**
	 * Maximum number of states to show
	 */
	private Optional<Long> limit = Optional.empty();

	/**
	 * For vectors, the precision of floating point values (number of significant figures)
	 */
	private Optional<Integer> precision = Optional.empty();

	/**
	 * For several sets of states (e.g. SCCs), whether to print headers (names of variables, and of each set)
	 */
	private Optional<Boolean> printHeaders = Optional.empty();

	// Constructors

	/**
	 * Construct a StateExportOptions with default options.
	 */
	public StateExportOptions()
	{
	}

	/**
	 * Construct a StateExportOptions with specified format and default options.
	 */
	public StateExportOptions(ModelExportFormat format)
	{
		setFormat(format);
	}

	// Set methods

	/**
	 * Set the export format: {@link ModelExportFormat#EXPLICIT} (plain text) or {@link ModelExportFormat#MATLAB}.
	 */
	public StateExportOptions setFormat(ModelExportFormat format)
	{
		this.format = Optional.of(format);
		return this;
	}

	/**
	 * Set whether to show states (the values of their variables). Only used for plain text.
	 */
	public StateExportOptions setShowStates(boolean showStates)
	{
		this.showStates = Optional.of(showStates);
		return this;
	}

	/**
	 * Set whether to show the indices of states. Only used for plain text.
	 */
	public StateExportOptions setShowIndices(boolean showIndices)
	{
		this.showIndices = Optional.of(showIndices);
		return this;
	}

	/**
	 * Set whether to only show values that are not zero/false. Only used for vectors.
	 */
	public StateExportOptions setNonZeroOnly(boolean nonZeroOnly)
	{
		this.nonZeroOnly = Optional.of(nonZeroOnly);
		return this;
	}

	/**
	 * Set the maximum number of states to show.
	 */
	public StateExportOptions setLimit(long limit)
	{
		this.limit = Optional.of(limit);
		return this;
	}

	/**
	 * Set the precision of floating point values (number of significant figures). Only used for vectors.
	 */
	public StateExportOptions setPrecision(int precision)
	{
		this.precision = Optional.of(precision);
		return this;
	}

	/**
	 * Set whether to print headers (names of variables, and of each set).
	 * Only used for several sets of states, e.g. SCCs.
	 */
	public StateExportOptions setPrintHeaders(boolean printHeaders)
	{
		this.printHeaders = Optional.of(printHeaders);
		return this;
	}

	/**
	 * Apply any options that have been set in another {@link StateExportOptions} to this one.
	 */
	public StateExportOptions apply(StateExportOptions other)
	{
		other.format.ifPresent(this::setFormat);
		other.showStates.ifPresent(this::setShowStates);
		other.showIndices.ifPresent(this::setShowIndices);
		other.nonZeroOnly.ifPresent(this::setNonZeroOnly);
		other.limit.ifPresent(this::setLimit);
		other.precision.ifPresent(this::setPrecision);
		other.printHeaders.ifPresent(this::setPrintHeaders);
		return this;
	}

	// Get methods

	/**
	 * Get the export format (plain text by default).
	 */
	public ModelExportFormat getFormat()
	{
		return format.orElse(ModelExportFormat.EXPLICIT);
	}

	/**
	 * Whether to show states, i.e. the values of their variables (true by default).
	 */
	public boolean getShowStates()
	{
		return showStates.orElse(true);
	}

	/**
	 * Whether to show the indices of states (true by default).
	 */
	public boolean getShowIndices()
	{
		return showIndices.orElse(true);
	}

	/**
	 * For vectors, whether to only show values that are not zero/false (false by default).
	 */
	public boolean getNonZeroOnly()
	{
		return nonZeroOnly.orElse(false);
	}

	/**
	 * Get the maximum number of states to show ({@code Long.MAX_VALUE}, i.e. no limit, by default).
	 */
	public long getLimit()
	{
		return limit.orElse(Long.MAX_VALUE);
	}

	/**
	 * Get the precision of floating point values (number of significant figures).
	 * By default, this is empty: they are shown in full, i.e. as many as are needed to tell values apart.
	 */
	public Optional<Integer> getPrecision()
	{
		return precision;
	}

	/**
	 * For several sets of states, whether to print headers (true by default).
	 */
	public boolean getPrintHeaders()
	{
		return printHeaders.orElse(true);
	}

	/**
	 * Have any options been set that are only used for plain text (whether to show states or indices)?
	 */
	public boolean hasPlainTextOnlyOptions()
	{
		return showStates.isPresent() || showIndices.isPresent();
	}

	/**
	 * Check that the format is one of those supported (plain text, Matlab), and throw an exception if not.
	 * @param description What is being exported, for the error message
	 */
	public void checkFormatSupported(String description) throws PrismNotSupportedException
	{
		if (getFormat() != ModelExportFormat.EXPLICIT && getFormat() != ModelExportFormat.MATLAB) {
			throw new PrismNotSupportedException("Export of " + description + " " + getFormat().description() + " is not supported");
		}
	}

	@Override
	public StateExportOptions clone()
	{
		try {
			// (all fields are immutable, so a shallow copy is enough)
			return (StateExportOptions) super.clone();
		} catch (CloneNotSupportedException e) {
			throw new InternalError("Object#clone is expected to work for Cloneable objects", e);
		}
	}
}

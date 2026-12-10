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

package parser.type;

import java.util.ArrayList;
import java.util.List;

/**
 * The type of (finite) probability distributions over values of some type, e.g.,
 * {@code 0.5:1 + 0.5:2} and {@code unif([1..6])} are distributions over {@code int}.
 * An expression of this type denotes the distribution itself, not a value sampled from it,
 * so it can't be used where a value is expected.
 * (Currently, distributions are only used as the values of assignments in updates.)
 */
public class TypeDistribution extends Type
{
	// Type of the values
	private final Type subType;

	public TypeDistribution(Type subType)
	{
		this.subType = subType;
	}

	/**
	 * Get the type of the values that this is a distribution over.
	 */
	public Type getSubType()
	{
		return subType;
	}

	/**
	 * Get the type of values that an expression of type {@code type} provides:
	 * {@code T} if {@code type} is a distribution over {@code T}, and {@code type} otherwise.
	 */
	public static Type valueType(Type type)
	{
		return type instanceof TypeDistribution ? ((TypeDistribution) type).getSubType() : type;
	}

	/**
	 * Get the type of the product of distributions over {@code t1} and {@code t2}: a distribution over tuples.
	 * Products concatenate, e.g., the product of distributions over {@code (int,bool)} and {@code int}
	 * is a distribution over {@code (int,bool,int)}, so they are associative.
	 */
	public static TypeDistribution product(TypeDistribution t1, TypeDistribution t2)
	{
		List<Type> types = new ArrayList<>();
		for (Type t : new Type[] { t1.getSubType(), t2.getSubType() }) {
			if (t instanceof TypeTuple) {
				types.addAll(((TypeTuple) t).getComponentTypes());
			} else {
				types.add(t);
			}
		}
		return new TypeDistribution(new TypeTuple(types));
	}

	@Override
	public boolean isPrimitive()
	{
		return false;
	}

	@Override
	public String getTypeString()
	{
		return "distribution over " + subType.getTypeString();
	}

	@Override
	public boolean canCastTypeTo(Type type)
	{
		return type instanceof TypeDistribution && subType.canCastTypeTo(((TypeDistribution) type).getSubType());
	}

	@Override
	public boolean equals(Object obj)
	{
		return obj instanceof TypeDistribution && subType.equals(((TypeDistribution) obj).subType);
	}

	@Override
	public int hashCode()
	{
		return 31 * subType.hashCode() + 1;
	}
}

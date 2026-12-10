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
import java.util.Objects;

/**
 * The type of tuples {@code (e1,...,en)}, with a type for each component, e.g., {@code (int,bool)}.
 * (Currently, tuples are only used as the values of tuple assignments in updates, e.g., {@code (x',y') = (1,2)}.)
 */
public class TypeTuple extends Type
{
	// Types of the components
	private final List<Type> componentTypes;

	public TypeTuple(List<Type> componentTypes)
	{
		this.componentTypes = new ArrayList<>(componentTypes);
	}

	/**
	 * Get the number of components.
	 */
	public int getNumComponents()
	{
		return componentTypes.size();
	}

	/**
	 * Get the type of the {@code i}th component.
	 */
	public Type getComponentType(int i)
	{
		return componentTypes.get(i);
	}

	/**
	 * Get the types of the components.
	 */
	public List<Type> getComponentTypes()
	{
		return componentTypes;
	}

	@Override
	public boolean isPrimitive()
	{
		return false;
	}

	@Override
	public String getTypeString()
	{
		StringBuilder sb = new StringBuilder("(");
		for (int i = 0; i < componentTypes.size(); i++) {
			sb.append(i > 0 ? "," : "").append(componentTypes.get(i).getTypeString());
		}
		return sb.append(")").toString();
	}

	@Override
	public boolean canCastTypeTo(Type type)
	{
		// Component-wise
		if (!(type instanceof TypeTuple) || ((TypeTuple) type).getNumComponents() != getNumComponents()) {
			return false;
		}
		for (int i = 0; i < getNumComponents(); i++) {
			if (!getComponentType(i).canCastTypeTo(((TypeTuple) type).getComponentType(i))) {
				return false;
			}
		}
		return true;
	}

	@Override
	public boolean equals(Object obj)
	{
		return obj instanceof TypeTuple && componentTypes.equals(((TypeTuple) obj).componentTypes);
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(componentTypes);
	}
}

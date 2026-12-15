//==============================================================================
//	
//	Copyright (c) 2002-
//	Authors:
//	* Dave Parker <david.parker@comlab.ox.ac.uk> (University of Oxford, formerly University of Birmingham)
//	Description: Basic DD functions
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

#include <cstdio>
#include <cstdlib>
#include <cmath>
#include <util.h>
#include <cudd.h>
#include "dd_basics.h"

//------------------------------------------------------------------------------

DdNode *DD_Create(DdManager *ddman)
{
	DdNode *res;

	res = Cudd_addConst(ddman, 0);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_Constant(DdManager *ddman, double value)
{
	DdNode *res;

	res = Cudd_addConst(ddman, value);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_PlusInfinity(DdManager *ddman)
{
	DdNode *res;

	res = Cudd_ReadPlusInfinity(ddman);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_MinusInfinity(DdManager *ddman)
{
	DdNode *res;

	res = Cudd_ReadMinusInfinity(ddman);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_Var(DdManager *ddman, int i)
{
	DdNode *res;

	res = Cudd_addIthVar(ddman, i);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_Not(DdManager *ddman, DdNode *dd)
{
	DdNode *res;

	if (dd == NULL) return NULL;

	res = Cudd_addCmpl(ddman, dd);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	Cudd_RecursiveDeref(ddman, dd);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_Or(DdManager *ddman, DdNode *dd1, DdNode *dd2)
{
	DdNode *res;

	if (dd1 == NULL) return NULL;
	if (dd2 == NULL) return NULL;

	res = Cudd_addApply(ddman, Cudd_addOr, dd1, dd2);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	Cudd_RecursiveDeref(ddman, dd1);
	Cudd_RecursiveDeref(ddman, dd2);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_And(DdManager *ddman, DdNode *dd1, DdNode *dd2)
{
	if (dd1 == NULL) return NULL;
	if (dd2 == NULL) return NULL;

	return DD_Not(ddman, DD_Or(ddman, DD_Not(ddman, dd1), DD_Not(ddman, dd2))); 
}

//------------------------------------------------------------------------------

DdNode *DD_Xor(DdManager *ddman, DdNode *dd1, DdNode *dd2)
{
	DdNode *res;

	if (dd1 == NULL) return NULL;
	if (dd2 == NULL) return NULL;

	res = Cudd_addApply(ddman, Cudd_addXor, dd1, dd2);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	Cudd_RecursiveDeref(ddman, dd1);
	Cudd_RecursiveDeref(ddman, dd2);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_Implies(DdManager *ddman, DdNode *dd1, DdNode *dd2)
{
	if (dd1 == NULL) return NULL;
	if (dd2 == NULL) return NULL;

	return DD_Or(ddman, DD_Not(ddman, dd1), dd2);
}

//------------------------------------------------------------------------------

// Operators that follow IEEE 754 for infinity and NaN, unlike CUDD's own ones, which take shortcuts
// (0*x=0, 0/x=0, x-x=0, and x=x, x>=x and x<=x are true, even when x is NaN or infinite)
// and do not treat NaN consistently in min/max.
// They are used for APPLY_MIN, APPLY_MAX and the comparisons.
// For minus, times and divide, model checking relies on CUDD's shortcuts (e.g. 0*infinity=0 when
// filtering, 0/0=0 when normalising, and infinity-infinity=0 when the numerical solvers estimate
// their accuracy), so APPLY_MINUS, APPLY_TIMES and APPLY_DIVIDE keep them, and the IEEE versions
// APPLY_MINUS_IEEE, APPLY_TIMES_IEEE and APPLY_DIVIDE_IEEE are used to evaluate expressions.

static bool is_nan(DdNode *f) { return Cudd_IsConstant(f) && Cudd_V(f) != Cudd_V(f); }

static DdNode *ieee_minus(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (G == Cudd_ReadZero(dd)) return F;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) return Cudd_addConst(dd, Cudd_V(F) - Cudd_V(G));
	return NULL;
}

static DdNode *ieee_times(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (F == Cudd_ReadOne(dd)) return G;
	if (G == Cudd_ReadOne(dd)) return F;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) return Cudd_addConst(dd, Cudd_V(F) * Cudd_V(G));
	// commutative: swap operands so that the cache is used for both orders
	if (F > G) { *f = G; *g = F; }
	return NULL;
}

static DdNode *ieee_divide(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (G == Cudd_ReadOne(dd)) return F;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) return Cudd_addConst(dd, Cudd_V(F) / Cudd_V(G));
	return NULL;
}

static DdNode *ieee_max(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (F == G) return F;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) {
		if (is_nan(F)) return F;
		if (is_nan(G)) return G;
		return Cudd_V(F) >= Cudd_V(G) ? F : G;
	}
	if (F > G) { *f = G; *g = F; }
	return NULL;
}

static DdNode *ieee_min(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (F == G) return F;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) {
		if (is_nan(F)) return F;
		if (is_nan(G)) return G;
		return Cudd_V(F) <= Cudd_V(G) ? F : G;
	}
	if (F > G) { *f = G; *g = F; }
	return NULL;
}

// For =, >= and <=, two distinct constant nodes are never equal: CUDD merges constants
// that differ by less than its epsilon into a single node, so equality is up to that epsilon.

static DdNode *ieee_equals(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) return (F == G && !is_nan(F)) ? Cudd_ReadOne(dd) : Cudd_ReadZero(dd);
	if (F > G) { *f = G; *g = F; }
	return NULL;
}

static DdNode *ieee_not_equals(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) return (F == G && !is_nan(F)) ? Cudd_ReadZero(dd) : Cudd_ReadOne(dd);
	if (F > G) { *f = G; *g = F; }
	return NULL;
}

static DdNode *ieee_greater_than_equals(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) return (F == G ? !is_nan(F) : Cudd_V(F) >= Cudd_V(G)) ? Cudd_ReadOne(dd) : Cudd_ReadZero(dd);
	return NULL;
}

static DdNode *ieee_less_than_equals(DdManager *dd, DdNode **f, DdNode **g)
{
	DdNode *F = *f, *G = *g;
	if (Cudd_IsConstant(F) && Cudd_IsConstant(G)) return (F == G ? !is_nan(F) : Cudd_V(F) <= Cudd_V(G)) ? Cudd_ReadOne(dd) : Cudd_ReadZero(dd);
	return NULL;
}

// Rounding as in Java's Math.round (halfway rounds up), without its conversion to long:
// floor(x+0.5) is wrong for e.g. 0.49999999999999994, where x+0.5 rounds to 1.
static DdNode *round_half_up(DdManager *dd, DdNode *f)
{
	if (Cudd_IsConstant(f)) {
		double x = Cudd_V(f), r = floor(x);
		if (x - r >= 0.5) r += 1.0;
		return Cudd_addConst(dd, r);
	}
	return NULL;
}

//------------------------------------------------------------------------------

DdNode *DD_Apply(DdManager *ddman, int op, DdNode *dd1, DdNode *dd2)
{
	DdNode *res;

	if (dd1 == NULL) return NULL;
	if (dd2 == NULL) return NULL;

	switch (op) {
		case APPLY_PLUS: res = Cudd_addApply(ddman, Cudd_addPlus, dd1, dd2); break;
		case APPLY_MINUS: res = Cudd_addApply(ddman, Cudd_addMinus, dd1, dd2); break;
		case APPLY_TIMES: res = Cudd_addApply(ddman, Cudd_addTimes, dd1, dd2); break;
		case APPLY_DIVIDE: res = Cudd_addApply(ddman, Cudd_addDivide, dd1, dd2); break;
		case APPLY_MIN: res = Cudd_addApply(ddman, ieee_min, dd1, dd2); break;
		case APPLY_MAX: res = Cudd_addApply(ddman, ieee_max, dd1, dd2); break;
		case APPLY_EQUALS: res = Cudd_addApply(ddman, ieee_equals, dd1, dd2); break;
		case APPLY_NOTEQUALS: res = Cudd_addApply(ddman, ieee_not_equals, dd1, dd2); break;
		case APPLY_GREATERTHAN: res = Cudd_addApply(ddman, Cudd_addGreaterThan, dd1, dd2); break;
		case APPLY_GREATERTHANEQUALS: res = Cudd_addApply(ddman, ieee_greater_than_equals, dd1, dd2); break;
		case APPLY_LESSTHAN: res = Cudd_addApply(ddman, Cudd_addLessThan, dd1, dd2); break;
		case APPLY_LESSTHANEQUALS: res = Cudd_addApply(ddman, ieee_less_than_equals, dd1, dd2); break;
		case APPLY_POW: res = Cudd_addApply(ddman, Cudd_addPow, dd1, dd2); break;
		case APPLY_MOD: res = Cudd_addApply(ddman, Cudd_addMod, dd1, dd2); break;
		case APPLY_LOGXY: res = Cudd_addApply(ddman, Cudd_addLogXY, dd1, dd2); break;
		case APPLY_MINUS_IEEE: res = Cudd_addApply(ddman, ieee_minus, dd1, dd2); break;
		case APPLY_TIMES_IEEE: res = Cudd_addApply(ddman, ieee_times, dd1, dd2); break;
		case APPLY_DIVIDE_IEEE: res = Cudd_addApply(ddman, ieee_divide, dd1, dd2); break;
		default: printf("\nError: Invalid APPLY operator.\n"); exit(1);
	}
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	Cudd_RecursiveDeref(ddman, dd1);
	Cudd_RecursiveDeref(ddman, dd2);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_MonadicApply(DdManager *ddman, int op, DdNode *dd)
{
	DdNode *res;

	if (dd == NULL) return NULL;

	switch (op) {
		case APPLY_FLOOR: res = Cudd_addMonadicApply(ddman, Cudd_addFloor, dd); break;
		case APPLY_CEIL: res = Cudd_addMonadicApply(ddman, Cudd_addCeil, dd); break;
		case APPLY_ROUND: res = Cudd_addMonadicApply(ddman, round_half_up, dd); break;
		default: printf("\nError: Invalid monadic APPLY operator.\n"); exit(1);
	}
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	Cudd_RecursiveDeref(ddman, dd);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_Restrict(DdManager *ddman, DdNode *dd, DdNode *cube)
{
	DdNode *res;

	if (dd == NULL) return NULL;
	if (cube == NULL) return NULL;

	res = Cudd_addRestrict(ddman, dd, cube);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	Cudd_RecursiveDeref(ddman, dd);
	Cudd_RecursiveDeref(ddman, cube);
	
	return res;
}

//------------------------------------------------------------------------------

DdNode *DD_ITE(DdManager *ddman, DdNode *dd1, DdNode *dd2, DdNode *dd3)
{
	DdNode *res;

	if (dd1 == NULL) return NULL;
	if (dd2 == NULL) return NULL;
	if (dd3 == NULL) return NULL;

	res = Cudd_addIte(ddman, dd1, dd2, dd3);
	if (res == NULL) return NULL;
	Cudd_Ref(res);
	Cudd_RecursiveDeref(ddman, dd1);
	Cudd_RecursiveDeref(ddman, dd2);
	Cudd_RecursiveDeref(ddman, dd3);
	
	return res;
}

//------------------------------------------------------------------------------

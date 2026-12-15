# PRISM expression semantics

This page defines the core **types** used in PRISM's modelling and property languages
and the semantics of its **expressions**.
We describe how each operator and built-in function is typed and evaluated, including its errors and special cases.
The syntax of expressions, including operator precedence, is on the
[syntax page](PRISMLanguageSyntax.md#expressions).

<a id="types"></a>
## Types

Every expression has one of three core types, fixed when the model or properties are parsed:

- `bool`: the Boolean values `true` and `false`;
- `int`: integers;
- `double`: real numbers.

The type of an expression comes from its parts:

- **Literals:** `true` and `false` are `bool`; a number without a decimal point or exponent, such as `42`, is an `int`;
  any other number, such as `0.5` or `1e-3`, is a `double` ([literals](PRISMLanguageSyntax.md#literals)).
- **Variables:** a variable with a range, such as `x : [0..10]`, is an `int`, and a `bool` variable is a `bool`
  ([variables](../ThePRISMLanguage/Variables.md#variable-declarations)).
  Clocks in [PTAs](../ModelTypes/Real-timeModels.md) have their own type, `clock`,
  which can only be used in the restricted ways described under [clocks](#clocks).
- **Constants** have their declared type: `const int`, `const double` or `const bool`
  ([constants](../ThePRISMLanguage/ConstantsLabelsAndFormulas.md#constants)).
- **Formulas** have the type of the expression that defines them
  ([formulas](../ThePRISMLanguage/ConstantsLabelsAndFormulas.md#formulas)).
- **Operators and functions** give a type that depends on the types of their operands, as listed below.
- In properties, a numerical query such as `P=? [ ... ]`, `R=? [ ... ]` or `S=? [ ... ]` is a `double`,
  a query with a bound, such as `P>0.5 [ ... ]`, is a `bool`,
  and so is a label, such as `"goal"` or `"init"`.

<a id="type-conversions"></a>
### Type conversions

An `int` value can be used wherever a `double` is expected, and is converted to one:
in arithmetic with a `double` (`x+0.5`), in a comparison (`x=2.0`),
or as the value of a `double` constant (`const double p = 1;`).
Nothing is converted the other way: a `double` cannot be used where an `int` is expected,
so `const int c = 1.5;` and an update `x'=1.0` to an integer variable are type errors.
To turn a `double` into an `int`, use [`floor`, `ceil` or `round`](#rounding).
Booleans are never converted to or from numbers: `true=1` is a type error.

<a id="evaluation-modes"></a>
## Evaluation modes

How numerical (`int` and `double`) values are represented and evaluated depends on the **evaluation mode**.
There are two: **floating-point**, the default, and **exact**, which is used by the
[exact engine](../ConfiguringPRISM/ComputationEngines.md#exact) (switch [`-exact`](CommandLineSwitches.md#exact))
and for [parametric model checking](../RunningPRISM/ParametricModelChecking.md) (switch [`-param`](CommandLineSwitches.md#param)).

<a id="floating-point"></a>
### Floating-point evaluation

- An `int` is a 32-bit signed integer, from -2147483648 (-2<sup>31</sup>) to 2147483647 (2<sup>31</sup>-1).
  Any operation on integers whose exact result lies outside this range, such as `2147483647+1`, is an error
  (an **integer overflow**); it does not wrap around.
  An integer literal can be at most 2147483647, so -2<sup>31</sup> is written `-2147483647-1`.
- A `double` is a 64-bit [IEEE 754](https://en.wikipedia.org/wiki/IEEE_754) floating-point number.
  A literal such as `0.1` is rounded to the nearest such number, and so is the result of each operation.
  So `0.1+0.2=0.3` is `false`, as in most programming languages.
- Following IEEE 754, a `double` can also be infinite or "not a number" (NaN),
  for example from division by zero: `1/0` is infinity, `-1/0` is minus infinity and `0/0` is NaN.
  These propagate through arithmetic (`1/0-1/0` is NaN).
  A comparison with NaN is `false`, except `!=`, which is `true`; so `0/0=0/0` is `false`.
  The two zeros of IEEE 754 are equal: `0.0=-0.0` is `true`.
  Some places where a model uses a value, such as a probability or a reward, require it to be finite:
  see [where values are used](#values-in-models).

The [symbolic engines](../ConfiguringPRISM/ComputationEngines.md) (MTBDD, sparse and hybrid)
store all values, including integers and Booleans, as `double`s in MTBDDs,
and the underlying CUDD library treats two numbers that differ by less than a small epsilon as the same value.
So when these engines evaluate an expression that depends on the state, such as a guard or a property,
`=` and `!=` treat numbers that are very close as equal (`0.1+0.2=0.3+x` is `true` if `x` is 0),
and other operations may lose the same small amount of precision.
A guard that compares computed `double`s with `=` can therefore give a different model in a symbolic engine
than in the explicit engine: compare them with a tolerance, as in `max(a-b,b-a)<1e-6`, or use integers.
The epsilon is set with [`-cuddepsilon`](../Reference/CommandLineSwitches.md#cuddepsilon) (default 10<sup>-15</sup>),
and `-cuddepsilon 0` turns this off.
CUDD also has only one zero, so these engines do not distinguish `-0.0` from `0.0`
in an expression that depends on the state: `1/(-(x*0.0))` is infinity there, not minus infinity.
Expressions that do not depend on the state, such as the values of constants,
are evaluated as described above in every engine.

<a id="exact"></a>
### Exact evaluation

- An `int` is an integer of unbounded size, so there is no integer overflow:
  `2147483647+1` is 2147483648.
  The range of each variable still applies, so assigning such a value to a variable may still be an error.
- A `double` is a rational number of unbounded size, and a literal is read exactly: `0.1` is 1/10,
  so `0.1+0.2=0.3` is `true`, and `1/3` is exactly one third.
- Division by zero gives infinity or NaN, as in floating-point evaluation,
  but these do not follow all the IEEE 754 rules above:
  `1/0-1/0` and `0*(1/0)` are 0, not NaN; `0/0=0/0` is `true`; and `max(1,0/0)` is 1.
- Operations whose result is not, in general, rational cannot be computed exactly and are errors:
  [`log`](#log), and [`pow`](#pow) with an exponent that is not an integer, such as `pow(2.0,0.5)`.

In [parametric model checking](../RunningPRISM/ParametricModelChecking.md),
an expression whose value depends on the parameters is a rational function of them.
Such an expression can only use `+`, `-`, `*`, `/`, `^` with a constant integer exponent,
and `? :` with a condition that does not depend on the parameters.

<a id="expression-evaluation"></a>
## Expression evaluation

An expression in a model or a property is evaluated in a state of the model, using the values of the
state's variables and of the constants. An expression in a model is evaluated in every reachable state.
One in a property is evaluated in the states that model checking needs: for example, the property
itself in the initial state, and the argument of `F` in a `P` operator in every reachable state.
An error when evaluating an expression in one of these states, such as an
[integer overflow](#floating-point) or [`mod`](#mod) by zero, stops model construction or model checking,
and PRISM reports the error. Errors in other states, such as unreachable ones, are ignored.

Constants are evaluated once, before the model is built or any property is checked.
An error in the definition of a constant is always reported, even if the constant is not used:
`const int c = mod(1,0);` is an error.

Operands are evaluated before the operator is applied, with four exceptions, which evaluate
only as much as they need, from left to right:

- `a & b` does not evaluate `b` if `a` is `false`;
- `a | b` does not evaluate `b` if `a` is `true`;
- `a => b` does not evaluate `b` if `a` is `false`;
- `c ? a : b` evaluates only `a` (if `c` is `true`) or only `b` (if `c` is `false`).

So an operand that is not evaluated cannot cause an error, and `x>0 & mod(y,x)=0` is safe when `x` is 0.

<a id="operators"></a>
## Operators

In the tables below, "number" means `int` or `double`.
Where an operator takes two numbers and one is a `double`, the other is [converted](#type-conversions) to a `double` first.

<a id="arithmetic"></a>
### Arithmetic

| Operator | Operand types | Result type | Value |
| --- | --- | --- | --- |
| `-a` | number | same as `a` | negation; for `int`, `-(-2147483647-1)` is an [overflow](#floating-point) |
| `a + b`, `a - b`, `a * b` | numbers | `int` if both are `int`, otherwise `double` | sum, difference, product; for `int`, an overflow is an error |
| `a / b` | numbers | `double` | division, never integer division: `7/2` is 3.5; division by zero gives infinity or NaN (`1/0`, `0/0`) |
| `a ^ b` | numbers | `int` if both are `int`, otherwise `double` | `a` to the power `b`, the same as [`pow(a,b)`](#pow) |

<a id="relations"></a>
### Comparisons

| Operator | Operand types | Result type | Value |
| --- | --- | --- | --- |
| `a < b`, `a <= b`, `a >= b`, `a > b` | numbers | `bool` | numerical comparison; `false` if either is NaN |
| `a = b`, `a != b` | two numbers, or two `bool`s | `bool` | equality of values, so `3=3.0` is `true`; with NaN, `=` is `false` and `!=` is `true` (except in [exact evaluation](#exact)) |

<a id="boolean"></a>
### Boolean operators

| Operator | Operand types | Result type | Value |
| --- | --- | --- | --- |
| `!a` | `bool` | `bool` | negation |
| `a & b` | `bool`s | `bool` | conjunction; `b` is not evaluated if `a` is `false` |
| `a \| b` | `bool`s | `bool` | disjunction; `b` is not evaluated if `a` is `true` |
| `a <=> b` | `bool`s | `bool` | `true` if `a` and `b` are equal |
| `a => b` | `bool`s | `bool` | implication, `!a \| b`; `b` is not evaluated if `a` is `false` |

<a id="conditional"></a>
### Conditional

| Operator | Operand types | Result type | Value |
| --- | --- | --- | --- |
| `c ? a : b` | `c` a `bool`; `a` and `b` both `bool`, or both numbers | `bool`; or `int` if `a` and `b` are both `int`, otherwise `double` | `a` if `c` is `true`, otherwise `b`; only that one is evaluated |

<a id="functions"></a>
## Built-in functions

<a id="min-max"></a>
### min and max

`min(a,b,...)` and `max(a,b,...)` take one or more numbers, and give the smallest or largest of them.
The result is an `int` if all the arguments are `int`s, and a `double` otherwise.
If any argument is NaN, the result is NaN.

<a id="rounding"></a>
### floor, ceil and round

`floor(x)`, `ceil(x)` and `round(x)` take a number and give an `int`:
the largest integer not greater than `x`, the smallest integer not less than `x`,
and the integer nearest to `x`, respectively.
For `round`, a value halfway between two integers rounds up: `round(2.5)` is 3 and `round(-2.5)` is -2.
It is an error if `x` is infinite or NaN, or if, in [floating-point evaluation](#floating-point),
the result is outside the range of an `int` (as for `floor(1e10)`).

<a id="pow"></a>
### pow

`pow(x,y)`, which can also be written `x^y`, is `x` to the power `y`.

- If `x` and `y` are both `int`s, the result is an `int`.
  It is an error if `y` is negative (use a `double`, as in `pow(2.0,-1)`)
  or if the result [overflows](#floating-point). `pow(0,0)` is 1.
- Otherwise, the result is a `double`, following IEEE 754 (and Java's `Math.pow`):
  for example `pow(0.0,-1)` is infinity, and `pow(-8.0,1/3)` is NaN,
  since a negative number has no real power that is not an integer.
  In [exact evaluation](#exact), `y` must have an integer value, which can be negative:
  `pow(2.0,-1)` is exactly 1/2.

<a id="mod"></a>
### mod

`mod(i,n)` takes two `int`s and gives an `int`: `i` modulo `n`, which is the remainder
on dividing `i` by `n`, taken to be between 0 and `n`-1, even for negative `i`: `mod(-7,3)` is 2.
It is an error if `n` is zero or negative.

<a id="log"></a>
### log

`log(x,b)` takes two numbers and gives a `double`: the logarithm of `x` to base `b`.
`log(0,b)` is minus infinity if `b>1` and infinity if `b<1`;
`log(1/0,b)`, the logarithm of infinity, is infinity if `b>1` and minus infinity if `b<1`.
The result is NaN if `x` is negative or NaN,
or if the base `b` is not positive, is 1, is infinite or is NaN.
In [exact evaluation](#exact), `log` is an error.

<a id="other-functions"></a>
### Other functions

The function `multi` (in properties) is described on the [syntax page](PRISMLanguageSyntax.md#functions).

<a id="values-in-models"></a>
## Where values are used

Some uses of an expression in a model put extra conditions on its value,
which are checked in each reachable state:

- a probability must be between 0 and 1, and the probabilities of each command must sum to 1
  ([commands](../ThePRISMLanguage/ModulesAndCommands.md));
- a rate in a CTMC must be finite and non-negative ([CTMCs](../ThePRISMLanguage/ContinuousTime.md));
- a reward must be finite and non-negative ([rewards](../ThePRISMLanguage/CostsAndRewards.md));
- the new value of a variable must lie within its range ([variables](../ThePRISMLanguage/Variables.md)).

<a id="clocks"></a>
## Clocks

In [PTAs](../ModelTypes/Real-timeModels.md), variables can have type `clock`.
The value of a clock is a non-negative real number, which increases as time passes,
at the same rate for all clocks, and can be reset by updates.
Expressions can use clocks only in the following ways:

- **Comparisons:** a clock can be compared with an `int` expression (`x<=5`, `x>=K`)
  or with another clock (`x<=y`), using `<`, `<=`, `>=`, `>` or `=`, which gives a `bool`.
  This is the only operation on clocks: they cannot be used in arithmetic (`x+1`, `x-y`)
  or in functions, or be compared with a `double` (`x<=1.5`).
- **Guards and invariants:** comparisons involving clocks can only be combined with `&`,
  with each other and with conditions that do not involve clocks, as in `s=0 & x>=1 & x<=y`.
  They cannot be negated or compared with `!=`, or be used in `|`, `=>` or `? :`.
- **Updates:** a clock can only be reset to a constant, non-negative `int` value,
  such as `(x'=0)` or `(x'=K)` for an `int` constant `K`; it cannot depend on other variables or clocks.
- **Rewards** cannot refer to clocks ([PTA rewards](../ModelTypes/Real-timeModels.md#modelling)).
- **Properties** can refer to clocks only with the digital clocks engine.
  Depending on the engine, there are further restrictions, such as no strict comparisons (`x<5`)
  or comparisons of two clocks: see [PTA solution methods](../ModelTypes/Real-timeModels.md#solution-methods).

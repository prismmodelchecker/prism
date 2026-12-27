# Modules and commands

A PRISM model comprises one or more **modules**,
usually representing distinct system components that may interact with each other.
A module has two key ingredients:
**variables**, whose values define the state of the module,
and **commands**, which describe how the state of the module evolves over time.

## An example DTMC

The following simple example illustrates these basic concepts
on a PRISM model that defines a **discrete-time Markov chain** (DTMC).

[walk-var.prism](../files/walk-var.prism "include")

The model's type (discrete-time Markov chain) is denoted by the initial `dtmc` keyword.
It contains one module `M` whose state is defined by two integer-valued variables `x` and `y`,
with ranges `[0..3]` and `[0..1]`, respectively.
It models a variant of a one-sided, one-dimensional random walk:
it repeatedly randomly increments or decrements the value of `x` by one, until `x` reaches value `3`.
This only happens when variable `y` equals `0`.
On each increment of `x`, there is a chance that the value of `y` is flipped to `1`.
It will then be reset to `0` one step later.

The resulting Markov chain, whose states take the form `(x,y)`, is shown below.

![Markov chain for the random walk](../files/walk-var.svg)

<a id="commands"></a>
## Commands

A module's definition includes its [variables](Variables.md), discussed in more detail later, and its commands.
Each command comprises a guard, a probabilistic update and an optional action:

```prism
[action] guard -> update;
```

The **action**, which appears between the initial pair of square brackets, is optional and not used in the current example.
Actions have multiple uses, including labelling [nondeterministic](ActionsAndNondeterminism.md) choices in MDPs
and [synchronisation](CompositionAndSynchronisation.md#synchronisation) between commands in different modules,
which are discussed in more detail later.

The **guard** is a predicate over all the variables in the model, indicating when the command is enabled.

The **update** describes the result of executing the command, in terms of how the values of the module's variables change.
The simplest form of an update is a list of possible assignments where (for a Markov chain model, as above)
each one has a probability `prob_i` and the probabilities in the command sum to one.

```prism
prob_1 : assm_1 + ... + prob_n : assm_n
```

Each `assm_i` comprises one or more assignments, describing a possible change to the module's variables,
with `x'=...` denoting the new value of variable `x`.

So, a simple command looks like:

```prism
[] x=0 -> 0.8:(x'=1) + 0.2:(x'=2);
```

which, when variable `x` has value `0`, randomly updates it to either `1` or `2`,
with probability `0.8` or `0.2`, respectively.

The right-hand side of an assignment can be an [expression](../Reference/PRISMLanguageSyntax.md#expressions)
in terms of the current values of the model's variables,
as in the first command of the `walk-var.prism` example above:

```prism
[] y=0 & x<3 -> 0.5:(x'=max(x-1,0)) + 0.4:(x'=x+1) + 0.1:(x'=x+1)&(y'=1);
```
where `(x'=x+1)` increments `x` by `1`
and `(x'=max(x-1,0))` decrements it by `1`, but ensures that it does not go below `0`.
Assignments to multiple variables are concatenated with `&`, as in the last case above, which increments `x` and flips the value of `y` to `1`.
If a variable is not mentioned in an update, its value is assumed to remain unchanged,
i.e., `(x'=x+1)` above is equivalent to `(x'=x+1)&(y'=y)`.

The new value of a variable must lie within its range.
An update that gives a value outside the range, in some reachable state, is an error.
This is why the command above uses `max(x-1,0)`, and why its guard includes `x<3`, since `x` has range `[0..3]`.
Likewise, probabilities that are negative or do not sum to one are only an error in reachable states.

Thanks to its guard, the command above is enabled whenever `y=0` and `x<3`.
It therefore defines the behaviour for three of the states in the Markov chain shown above:
`(0,0)`, `(1,0)` and `(2,0)`. For simple Markov chain models like the above,
we will usually assume that the guards are disjoint.
This will usually not be the case for models with [nondeterminism](ActionsAndNondeterminism.md)
or models with [synchronisation](CompositionAndSynchronisation.md#synchronisation) between modules.

If there are no enabled commands in some reachable state of the model,
this is referred to as a **deadlock** state.
PRISM's default behaviour is to add (probability 1) self-loops to such states and emit a warning.

## Updates

The general form of an update is much more expressive than the simple examples above.
We first clarify a few aspects of the basic syntax and then discuss the more complex forms.

The brackets around each assignment are optional, so these two commands are the same:

```prism
[] x=0 -> 0.5:(x'=1)&(y'=1) + 0.5:(x'=2);
[] x=0 -> 0.5: x'=1 & y'=1 + 0.5: x'=2;
```

If a probability is omitted, it is assumed to be one:  

```prism
[] y=1 -> y'=0;
```

and `true` is used to denote an empty update where no variable's value changes:

```prism
[] y=0 & x=3 -> true;
```

<a id="distributions"></a>
### Probability distributions in updates

The example updates above are written as weighted sums of (deterministic) assignments, e.g.:

```prism
[] x=0 -> 0.8 : x'=1 + 0.2 : x'=2;
```

This can equivalently be written as a single assignment to `x` using a probability distribution over possible values:

```prism
[] x=0 -> x' = 0.8:1 + 0.2:2;
```

The probabilities can be any expressions over the current state,
as long as they sum to one anywhere that the distribution is used.
For example:

```prism
[] x>0 & x<10 -> x' = x/10:1 + 1-x/10:2;
```

Distributions for different variables, combined with `&`, are independent.
So this update has four distinct outcomes:

```prism
[] x=0 -> (x' = 0.8:1 + 0.2:2) & (y' = 0.5:1 + 0.5:2);
```

We can achieve the same thing by using `&` to define a joint distribution
as the **product** of two separate distributions and updating a **tuple** of variables:

```prism
[] x=0 -> (x',y') = (0.8:1 + 0.2:2) & (0.5:1 + 0.5:2);
```

<a id="tuples"></a>
A joint distribution whose variables are not independent can be written as a distribution over tuples of values.
Here, `x` and `y` are always equal:

```prism
[] s=0 -> (x',y') = 0.3:(0,0) + 0.7:(1,1);
```

A tuple contains values, not distributions, and both sides of a product are distributions.
To include a fixed value in a product, give it probability 1, as in `(x',y') = unif([1..3]) & (1:5)`
(using `unif`, described below).
Products can also be taken of joint distributions, as in `(x',y',z') = (0.3:(0,0) + 0.7:(1,1)) & unif([1..3])`.

Distributions and weighted sums can also be nested. In this command, half the time `x` becomes `0`,
and otherwise `x` becomes `1` and `y` becomes `0` or `1` with probability 0.2 or 0.8:

```prism
[] s=0 -> 0.5:(x'=0) + 0.5:(x'=1 & y' = 0.2:0 + 0.8:1);
```

And this command gives `x` the values 1 and 2 with probability 0.25 each, and 3 with probability 0.5:

```prism
[] s=0 -> x' = 0.5:unif([1..2]) + 0.5:3;
```

<a id="built-in-distributions"></a>
### Built-in distributions

<a id="unif"></a>
A **uniform** distribution over the integers from `a` to `b` (inclusive) is written `unif([a..b])`.
For example, this command rolls a die:

```prism
[] d=0 -> d' = unif([1..6]);
```

which is the same as `d' = 1/6:1 + 1/6:2 + 1/6:3 + 1/6:4 + 1/6:5 + 1/6:6`.

The bounds `a` and `b` are integer expressions, which can depend on the state,
and `unif([a..b])` can be combined with other distributions, as in the examples above.
So these two commands are equivalent:

```prism
[] d=0 & n>0 & n<10 -> (d' = unif([1..n])) & (n' = 0.5:n + 0.5:n+1);
[] d=0 & n>0 & n<10 -> (d',n') = unif([1..n]) & (0.5:n + 0.5:n+1);
```

A range with no values (`a > b`) is an error, in any reachable state where the command is enabled and the range is used.
Like weighted sums, `unif` can only be used in updates.

<a id="conditional-updates"></a>
### Conditional updates

Which distribution is used can depend on the state, using the [conditional operator](../Reference/PRISMLanguageSyntax.md#operators) `? :`:

```prism
[] true -> x' = x<3 ? (0.5:x+1 + 0.5:x) : x;
```

The conditional operator `? :` can also choose between whole updates:
`c ? u1 : u2` is update `u1` if condition `c` is true, and update `u2` otherwise.
The two updates can assign different variables (any others are unchanged),
and can be products, weighted sums or `true`.
For example, this command increments `x` until it reaches `N`, and then sets `s` to `1`:

```prism
[] s=0 -> x<N ? (0.5:(x'=x+1) + 0.5:(x'=x)) : (s'=1);
```

The branches of a conditional update must be bracketed (or be `true`), as in `c ? (x'=1) : (x'=2)`.
A branch can be a product, such as `c ? (x'=1) & (y'=1) : true`,
and the second branch can be another conditional update: `c1 ? (x'=1) : c2 ? (x'=2) : (x'=3)`.
Inside a weighted sum or a product, a conditional update needs brackets:
`0.5:(c ? (x'=1) : (x'=2)) + 0.5:(x'=0)`.

<a id="primed-variables"></a>
### Primed variables

In the examples above, all the assignments in an update happen simultaneously,
and a variable on the right-hand side of an assignment refers to its value *before* the update.
So, this command sets `y` to `0`, not `1`:

```prism
[] x=0 & y=0 -> (x'=1) & (y'=x);
```

To refer to the value of a variable *after* the update instead, use its primed version, e.g., `x'`.
This command sets `y` to `1` (the new value of `x`):

```prism
[] x=0 & y=0 -> (x'=1) & (y'=x');
```

If the update leaves `x` unchanged, then `x'` is the same as `x`.
The order in which the assignments are written does not matter,
so `(y'=x') & (x'=1)` has the same effect as the update above.
But the new values cannot depend on each other in a cycle: `(x'=y') & (y'=x')` is an error.
(See the [reference](../Reference/PRISMLanguageSyntax.md#updates) for the precise rules.)

Primed variables are particularly useful in combination with [probability distributions](#distributions),
since they allow the new value of one variable to depend on the random choice made for another.
Here, `x` becomes `1` or `2`, with equal probability, and `y` always becomes one more than the new value of `x`:

```prism
[] s=0 -> (x' = 0.5:1 + 0.5:2) & (y' = x'+1);
```

References to variables of other modules can also be used in prime form.
This is useful to make a variable's new value depend on a random choice
made in another module, when [synchronising](CompositionAndSynchronisation.md#synchronisation-primed) on an action.

The distribution itself can also depend on a primed variable.
Below, `n` is chosen uniformly from `1`, `2` and `3`, and then `x` is chosen uniformly from `0` to `n'-1`:

```prism
[] s=0 -> (n' = unif([1..3])) & (x' = unif([0..n'-1]));
```

Similarly, primed variables can be used in probabilities. Here, `x` becomes `0` with probability `1/n'`:

```prism
[] s=0 -> (n' = unif([1..3])) & (x' = 1/n':0 + 1-1/n':1);
```

and in the condition of a [conditional update](#conditional-updates):

```prism
[] s=0 -> (x' = 0.5:1 + 0.5:2) & (x'>1 ? (y'=1) : (z'=1));
```

When a primed variable is used in one of these ways, i.e., to determine which distribution or update is used,
it must be assigned a value in the same command,
and so must any other primed variables that its new value depends on.
Primed variables can only be used in updates and in [transition rewards](CostsAndRewards.md#successor-state),
not in guards or elsewhere in a model.

<a id="brackets"></a>
### When brackets are needed

Values in weighted sums can contain arithmetic without brackets:
in `x' = 0.5:x+1 + 0.5:x`, a `+` followed by a weight and `:` starts the next term.
In a few cases, brackets are needed:

- A weight containing `+`, after a term without brackets:
  in `0.5: x'=1 + p+q: x'=2`, write `(p+q)` instead.
- A weight containing `+` that starts with brackets around a condition such as `x'=1`:
  write `((x'=1 ? 1 : 0)+1):(y'=1)`.
- Terms of a weighted sum that are not arithmetic, such as relational or conditional expressions,
  or another weighted sum: write `x' = 0.5:(y>1 ? 1 : 2) + 0.5:3`.
- A weighted sum in a product of distributions: write `(x',y') = (0.5:1 + 0.5:2) & (1:3)`.
- A distribution in a branch of `? :`, since `:` is used by both:
  write `x' = b ? (0.5:1 + 0.5:2) : 3`.
- The branches of a [conditional update](#conditional-updates): write `c ? (x'=1) : (x'=2)`,
  or `c ? ((x',y')=(1,2)) : true` for a [tuple assignment](#tuples).
- A weight or condition that starts with a primed variable and `=`, since `x'=` starts an assignment:
  write `(x' = 0.5:0 + 0.5:1) & ((x'=0 ? 0.2 : 0.8):(y'=1) + (x'=0 ? 0.8 : 0.2):(y'=0))`.
- An assignment inside a weighted sum of updates, if its distribution contains such a condition:
  write `0.5:(y'=1) & (x' = 0.5:1 + 0.5:(y'=1 ? 2 : 3)) + 0.5:(y'=2)`.

Inside a value, `&` followed by an assignment, or by a bracketed update, starts a new update.
So `b' = c & y'=2` and `b' = c & (y'=2)` both assign `y`, rather than comparing `y'` with `2`.
To compare them, put brackets around the whole value: `b' = (c & y'=2)`.

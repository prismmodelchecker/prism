# PRISM language syntax

This page gives the syntax of PRISM's modelling and property languages:
the grammar that defines it, plus various constraints that are imposed.
Grammar rules are interleaved throughout the text and written in EBNF:

```ebnf
x ::= ...       /* definition of x */
'module'        /* a keyword or symbol, written as is */
"'"             /* the same, for a symbol containing ' */
[a-z]           /* one character from a range */
a b             /* a followed by b */
a | b           /* a or b */
a?  a*  a+      /* optional, zero or more, one or more */
( ... )         /* grouping */
x<a>            /* a rule with a parameter (see Expressions) */
/* ... */       /* a comment */
```

Older forms of syntax that are still accepted for compatibility are omitted and listed under [legacy syntax](#legacy).
The main changes to the modelling language in each version of PRISM are listed under [version history](#changes).

<a id="model-property-files"></a>
## Model and property files

Files containing models specified in the PRISM modelling language
and properties expressed in the PRISM property specification language
are stored as plain text files, with the **file extensions** `.prism` and `.props`, respectively.

Files can contain any amount of **white space** (spaces, tabs, new lines, etc.),
all of which is ignored when the file is parsed, except that it separates words and symbols.
**Comments** are written using `//`, which starts a comment that runs to the end of the line.

<a id="identifiers"></a>
## Identifiers and keywords

**Identifiers** (names of variables, constants, modules, formulas, etc.)
are made up of letters, digits and underscores, but cannot start with a digit, and are case-sensitive.

```ebnf
ident      ::= [A-Za-z_] [A-Za-z0-9_]*
ident-list ::= ident ( ',' ident )*
```

<a id="keywords"></a>
Identifiers cannot be any of PRISM's **keywords**:

<!-- generated: keywords (by doc/update-generated.py; do not edit) -->
`A`, `bool`, `C`, `clock`, `const`, `ctmc`, `double`, `dtmc`, `E`, `endinit`, `endinvariant`, `endmodule`, `endobservables`, `endrewards`, `endsystem`, `F`, `false`, `filter`, `formula`, `func`, `G`, `global`, `I`, `init`, `int`, `invariant`, `label`, `max`, `maxmax`, `maxmin`, `mdp`, `min`, `minmax`, `minmin`, `module`, `nondeterministic`, `observable`, `observables`, `P`, `Pmax`, `Pmaxmax`, `Pmaxmin`, `Pmin`, `Pminmax`, `Pminmin`, `pomdp`, `popta`, `prob`, `probabilistic`, `pta`, `R`, `rate`, `rewards`, `Rmax`, `Rmaxmax`, `Rmaxmin`, `Rmin`, `Rminmax`, `Rminmin`, `S`, `stochastic`, `system`, `true`, `U`, `W`, `X`.
<!-- end generated -->

<a id="namespaces"></a>
**Uniqueness**: The names of variables (global, or local to any module), constants and formulas share a single namespace,
so they must all be distinct.
Constants defined in an accompanying properties file must also be distinct from all of these names in the model.
The names written in quotes of labels, observables and named properties form another namespace:
these must be distinct from each other, across both the model and the properties file.
The labels `"init"` and `"deadlock"` are built in and cannot be redefined.
The names of modules, reward structures and `system` blocks each have their own, separate, namespace,
so their names only need to be distinct from others of the same kind.
Action names, which are not explicitly declared but exist if appearing in a command, also have their own namespace.

<a id="model"></a>
## Model files

```ebnf
model-file ::= model-item*
model-item ::= model-type | constant | formula | label | global
             | module | renamed-module | rewards | init | observables | observable | system

constant    ::= 'const' ( 'int' | 'double' | 'bool' ) ident ( '=' expr )? ';'
formula     ::= 'formula' ident '=' expr ';'
label       ::= 'label' '"' ident '"' '=' expr ';'
global      ::= 'global' var-decl
init        ::= 'init' expr 'endinit'
```

Constraints:
- Items can be in any order. There is at most one `model-type`, at most one `init`, at least one module and at least one variable.
- Constants cannot contain references to variables; labels, observables and formulas can.
- A constant with no `= expr` is undefined, and must be [given a value later](../RunningPRISM/Experiments/),
  e.g., with the `-const` switch, or treated as a [parameter](../RunningPRISM/ParametricModelChecking/).
- Constants and formulas cannot be defined in terms of themselves, directly or indirectly.
- Labels and the `init ... endinit` expression are Boolean-valued.

<a id="model-types"></a>
## Model types

```ebnf
model-type ::= 'dtmc' | 'ctmc' | 'mdp' | 'pta' | 'pomdp' | 'popta'
```

The `model-type` keyword, usually at the very start of a model file, indicates the type of model being specified,
and can be any of the following:

- `dtmc` (DTMC: discrete-time Markov chain)
- `ctmc` (CTMC: continuous-time Markov chain)
- `mdp` (MDP: Markov decision process)
- `pta` (PTA: probabilistic timed automaton)
- `pomdp` (POMDP: partially observable MDP)
- `popta` (POPTA: partially observable PTA)

Based on features that are included in a model,
PRISM will, to some extent, auto-detect the model type if no keyword is given
and, for some keywords, extend the model type if features are added that require it.
Indeed, some model types do not have explicit keywords (e.g., interval MDPs),
and are only identified by the features that they use.

- With no keyword, the model is an MDP if any update has a probability (even `1:`) or a distribution,
and otherwise an [LTS](../ModelTypes/Non-probabilisticModels.md) (labelled transition system).
- A model with no keyword, or `mdp`, that has [clock](../ModelTypes/Real-timeModels.md#modelling) variables
is treated as a PTA.
- A model with no keyword, `mdp` or `pta`, that has [observables](../ModelTypes/PartiallyObservableModels.md#modelling)
is treated as a POMDP, or a POPTA (partially observable PTA) if it also has clocks.
- If a DTMC, MDP or POMDP uses [intervals](../ModelTypes/UncertainModels.md#modelling) for probabilities,
it is treated as an interval variant: an IDTMC (interval DTMC), IMDP (interval MDP) or IPOMDP (interval POMDP).
- Otherwise, features that the declared model type does not allow are errors:
for example, a `dtmc` with clocks or observables, or a `ctmc` with intervals.
- Note that some models (e.g., IPOMDPs) can be defined, built and exported, even if there is no current support for their analysis.

<a id="variables"></a>
## Variables

```ebnf
var-decl ::= ident ':' var-type ( 'init' expr )? ';'
var-type ::= range | 'int' | 'bool' | 'clock'
```

A variable is declared either inside a module (a **local** variable)
or at the top-level of the model file with the `global` keyword (a **global** variable).
A [range](#ranges) `[a..b]` gives the integers from `a` to `b`, where `a` and `b` are constant integer-valued expressions.
Without an initial value (and with no `init ... endinit` block),
a variable starts at the lower bound of its range, `false`, or 0 (for `int` and `clock`).

Constraints:
- The bounds of ranges and initial values are constant expressions,
  the upper bound of a range is greater than its lower bound, and initial values must be in range.
- Clocks have no initial value, and are only allowed in PTAs and POPTAs (see [Clocks](#clocks)).
- Initial values and an `init ... endinit` block cannot both be used in the same model.

<a id="modules"></a>
## Modules and commands

```ebnf
module         ::= 'module' ident
                       var-decl* ( 'invariant' expr 'endinvariant' )? command*
                   'endmodule'
renamed-module ::= 'module' ident '=' ident '[' rename ( ',' rename )* ']' 'endmodule'
rename         ::= rename-name '=' rename-name
rename-name    ::= ident | 'min' | 'max'

command ::= '[' ident? ']' plain-expr '->' update ';'
```

In a `command`, the `ident` is the action label and the `plain-expr` is the guard.

Constraints:
- Guards are Boolean.
- Invariants are Boolean, and are only used in PTAs and POPTAs.
- In PTAs and POPTAs, guards and invariants can use clocks only in [clock constraints](#clocks).
- In a `renamed-module`, the second `ident` is a module, and each name is renamed at most once.
  Formulas cannot be renamed, since they are expanded before renaming;
  `min` and `max` rename the built-in functions.

<a id="updates"></a>
## Updates

```ebnf
update     ::= 'true'
             | assignment
             | update '&' update                              /* product (conjunction) */
             | weight ':' update ( '+' weight ':' update )*   /* weighted sum */
             | plain-expr '?' update ':' update               /* conditional */
             | '(' update ')'
assignment ::= target '=' expr
target     ::= primed-ident | '(' primed-ident ( ',' primed-ident )+ ')'
```

An update specifies the new values of variables. It takes one of the following forms, which can be nested:

- `true` is the **empty update**, which changes no variables.
- `x' = e` is an **assignment**, where `e` is either a single value for `x`, as in `x' = y+1`,
  or a [distribution](#distributions) over its possible values, as in `x' = 0.5:1 + 0.5:2`.
- `(x',y') = e` is a **tuple assignment**, which assigns several variables together,
  where `e` is either a tuple of values, as in `(x',y') = (1,2)`,
  or a joint distribution, as in `(x',y') = 0.5:(0,0) + 0.5:(1,1)`.
- `u1 & u2` is a **product**, which applies both of the updates `u1` and `u2`, simultaneously.
- `p1:u1 + p2:u2 + ...` is a **weighted sum**, which applies one of the updates `u1`, `u2`, ...,
  chosen according to the weights `p1`, `p2`, ...
  These are probabilities or, in a CTMC, rates. They can also be [intervals](../ModelTypes/UncertainModels.md#modelling) `[a,b]`.
- `c ? u1 : u2` is a **conditional update**, which applies `u1` if the condition `c` is true, and `u2` otherwise.

Values, weights and conditions can refer to any variable, including those of other modules, except for [clocks](#clocks).
An unprimed variable `x` is the value before the update,
and a [primed variable](../ThePRISMLanguage/ModulesAndCommands.md#primed-variables) `x'` is the value after it.

See [modules and commands](../ThePRISMLanguage/ModulesAndCommands.md#updates) for an introduction to updates
and the [semantics reference](PRISMModelSemantics.md#updates) for their precise meaning.

<a id="update-precedence"></a>
**Precedence**: `&` binds most tightly, then weighted sums, then `? :`. For example:

- `0.5: x'=1 & y'=1 + 0.5: x'=2` is a choice between `x'=1 & y'=1` and `x'=2`;
- `c ? (x'=1) : (x'=2) & (y'=1)` only assigns `y` if `c` is false.

So a weighted sum or a conditional update must be bracketed to be part of a product or a term of a weighted sum.
In addition, the branches of a conditional update must be bracketed,
except for `true`, products of updates that are themselves bracketed (or `true`),
and a second branch that is another conditional update, as in `c1 ? (x'=1) : c2 ? (x'=2) : (x'=3)`.
A condition that itself contains `? :` must also be bracketed.

The value of an assignment ends before an `&` that is followed by another assignment, or by a bracketed update containing one.
So, for Boolean variables, `b1'=b2 & (b3'=b4)` assigns both `b1` and `b3`.
To compare `b3'` with `b4` instead, bracket the whole value: `b1'=(b2 & (b3'=b4))`.

See also [when brackets are needed](../ThePRISMLanguage/ModulesAndCommands.md#brackets) and the [parsing notes](#parsing-notes).

Constraints on types:
- Weights are numbers and conditions are Boolean.
  In DTMCs, MDPs and POMDPs, weights can also be intervals (making the models IDTMCs, IMDPs or IPOMDPs).
- The value assigned to a variable has a type that matches the variable's,
  or is a distribution over a matching type.
- The value in a tuple assignment is a tuple with one component for each variable,
  each of a type that matches the variable's, or is a distribution over such tuples.

Constraints on the variables that are assigned:
- A variable is not assigned on both sides of a product, or twice in the same tuple assignment.
- A command only assigns variables of its own module and global variables.
- Clocks can only be assigned constants (see [Clocks](#clocks)), and not in a tuple assignment.

Constraints on primed variables (where the **parameters** of an update are the expressions that determine which update or distribution is used:
weights, conditions that choose between updates or distributions,
and the arguments of built-in distributions, such as `a` and `b` in `unif([a..b])`):
- A primed variable in a parameter is assigned by the same command,
  and so are any primed variables that its new value depends on.
- An assigned value or a parameter does not refer to the new value of a variable that it helps to determine,
  as in `x'=x'+1`, `(x',y')=(1,x')`, `x'=unif([0..x'])` or `(x'=1) ? (x'=1) : true`.
- The operands of a product `u1 & u2 & ...` do not refer cyclically to primed variables that the others assign, as in `(x'=y') & (y'=x')`.
  Each operand is taken as a whole, including all terms of a weighted sum and both branches of `? :`
  (operands that are products themselves are split up).
  This also applies to the product of the updates of commands that [synchronise](../ThePRISMLanguage/CompositionAndSynchronisation.md#synchronisation-primed).

Breaking one of these is an error if the command is enabled in a reachable state.
The symbolic engines report it even if the command is never enabled.

There are further conditions on updates that depend on the state, such as probabilities summing to one.
These are given in the [semantics reference](PRISMModelSemantics.md#conditions-on-updates).

<a id="rewards"></a>
## Rewards

```ebnf
rewards     ::= 'rewards' ( '"' ident '"' )? reward-item* 'endrewards'
reward-item ::= ( '[' ident? ']' )? plain-expr ':' expr ';'
```

A `reward-item` with `[...]` gives transition rewards (for the action `ident`, or for unlabelled commands if `[]`), otherwise state rewards.
The `plain-expr` is a Boolean guard, and the `expr` is a numeric reward.
In transition rewards, both can refer to [primed variables](../ThePRISMLanguage/CostsAndRewards.md#successor-state) `x'`,
which are the values in the state that the transition leads to.

Constraints: the action in a transition reward is one used in the model, and rewards cannot refer to [clocks](#clocks).

<a id="clocks"></a>
## Clocks

Variables of type `clock` are used in [real-time models](../ModelTypes/Real-timeModels.md), i.e., PTAs and POPTAs.
A clock starts at 0 and its value increases as time passes: see [clocks](PRISMExpressionSemantics.md#clocks)
in the expression semantics.
In expressions, clocks can only be compared, and guards and invariants that refer to clocks
must reduce to **clock constraints** (see the constraints below), which are expressions of the following form:

```ebnf
clock-constraint ::= clock-comparison ( '&' clock-comparison )*
clock-comparison ::= 'true' | 'false'
                   | clock clock-op int-expr | int-expr clock-op clock | clock clock-op clock
clock-op         ::= relop | '='
int-expr         ::= plain-expr     /* of type int, not referring to clocks */
```

Here, `clock` is a clock variable, `relop` is as for [expressions](#expressions), and `int-expr` is an `int`-valued expression that does not refer to clocks,
and brackets can be used as usual.
These are not separate rules of the parser: they describe which expressions are clock constraints.
Clocks cannot be used in arithmetic (`x+1`, `x-y`) or functions, or compared with a `double` (`x<=1.5`).

Constraints:
- Clocks are only allowed in PTAs and POPTAs, and have no initial value.
- A guard or invariant that refers to clocks is a clock constraint
  once the other variables have been replaced by their values in a state.
  So it can combine clock constraints with conditions on other variables,
  as in `s=0 & x>=1`, or the conjunction of implications
  `(s=0 => x<=2) & (s=2 => x<=3)` often used as an invariant,
  but `x<=1 | x>=2` is not allowed. Since this depends on the values of the other variables,
  it is a condition on the reachable states: see the [semantics reference](PRISMModelSemantics.md#real-time-models).
- A clock is only assigned a constant, non-negative integer, as in `(x'=0)` or `(x'=K)` for an `int` constant `K`.
- Labels can refer to clocks. This does not need to be a clock constraint, but there are restrictions on the properties
  in which such labels can be used: see [PTA solution methods](../ModelTypes/Real-timeModels.md#solution-methods).
- Rewards and the `init ... endinit` expression cannot refer to clocks.
- In POPTAs, all clocks are [observable](#observables).

Some engines for PTAs have further restrictions on clocks:
see [PTA solution methods](../ModelTypes/Real-timeModels.md#solution-methods).

<a id="observables"></a>
## Observables

```ebnf
observables ::= 'observables' ident-list 'endobservables'
observable  ::= 'observable' '"' ident '"' '=' expr ';'
```

In [partially observable models](../ModelTypes/PartiallyObservableModels.md) (POMDPs and POPTAs),
**observables** determine what a strategy can see of the current state.
Each variable `x` listed in an `observables` block is an observable named `"x"`, whose value is that of the variable.
`observable "o" = e;` defines an observable named `"o"`, whose value is that of the expression `e`.
A model can use any number of either, in any order.
Like labels, observables can be referred to by their quoted names in properties.
The observation of a state is made up of the values of all the observables:
see the [semantics reference](PRISMModelSemantics.md#partially-observable-models).

Constraints:
- POMDPs and POPTAs have at least one observable, and other model types have none.
- An `observables` block lists variables.
- The expression of an observable can refer to variables, constants and formulas, and can have any type.
- The names of observables are distinct from each other and from labels (see [uniqueness](#namespaces)),
  so a variable is listed at most once.
- In POPTAs, every clock is observable, as a variable listed in `observables` (or defined as `observable "x" = x;`).

<a id="system"></a>
## Parallel composition

```ebnf
system ::= 'system' ( '"' ident '"' )? sys 'endsystem'
sys    ::= sys '|||' sys                     /* asynchronous (interleaved): no synchronisation */
         | sys '||' sys                      /* alphabetised: synchronise on shared actions */
         | sys '|[' ident-list ']|' sys      /* generalised: synchronise on the listed actions */
         | sys '/' '{' ident-list '}'        /* hiding */
         | sys '{' ident '<-' ident ( ',' ident '<-' ident )* '}'   /* renaming */
         | ident                             /* a module */
         | '"' ident '"'                     /* another (named) system */
         | '(' sys ')'
```

Hiding and renaming bind most tightly, then `|[...]|`, then `||`, then `|||`.
The binary operators are left associative.

With no `system` block, all modules are composed with `||` (in the order they are defined).
A model can have several `system` blocks, distinguished by their names.
The model is the one without a name, or if all have names, the first.
Within a block, `"name"` refers to the block with that name, as if its contents were written there in brackets.

Constraints:
- At most one `system` has no name, and names are distinct.
- In the block that gives the model, with references expanded, each module appears exactly once.
- References name existing blocks, and are not cyclic (a block cannot refer to itself, directly or indirectly).
- The actions in `|[...]|` and hiding, and the actions renamed (on the left of `<-`), are used in the model and not repeated in the list.
  The new name in a renaming can be any action name, new or existing.

<a id="expressions"></a>
## Expressions

Expressions are used in both models and properties.
The basic grammar for expressions is given below as `expr<a>`, parameterised by the atoms `a` from which they are built,
and is used for general-purpose expressions, properties and path formulas.
An expression is either a [distribution](#distributions) or a `plain-expr<a>`, which is built with the [operators](#operators):

```ebnf
expr<a>       ::= plain-expr<a> | distribution<a>
plain-expr<a> ::= a
                | '(' expr<a> ( ',' expr<a> )* ')'   /* brackets, or a tuple */
                | unary-op plain-expr<a>
                | plain-expr<a> binary-op plain-expr<a>
                | plain-expr<a> '?' plain-expr<a> ':' plain-expr<a>   /* middle operand: no unbracketed ? : */
                | range<a>
                | function '(' expr<a> ( ',' expr<a> )* ')'
range<a>        ::= '[' plain-expr<a> '..' plain-expr<a> ']'
distribution<a> ::= weight<a> ':' plain-expr<a> ( '+' weight<a> ':' plain-expr<a> )*
weight<a>       ::= plain-expr<a> | '[' plain-expr<a> ',' plain-expr<a> ']'   /* a probability, or an interval */
unary-op  ::= '-' | '!'
binary-op ::= '^' | '*' | '/' | '+' | '-' | relop | '=' | '!='
            | '&' | '|' | '<=>' | '=>'
relop     ::= '<' | '<=' | '>=' | '>'
function  ::= ident | 'min' | 'max'
```

The [operator precedence](#operators) below resolves the ambiguity in `plain-expr<a>`,
and the `function`s are the [built-in functions](#functions), described below.
Wherever the grammar has a `plain-expr`, rather than an `expr`, a distribution must be bracketed.
These are mostly places where an expression is followed by `:` or `->`, such as the guard of a reward item or a command,
or where an unbracketed `:` would otherwise be ambiguous, such as weights and bounds.
So are the contents of the operators `P`, `S`, `R`, `E` and `A` in properties (`prop` and `path`).

General-purpose expressions, e.g., as appearing in models, are defined as:

```ebnf
expr         ::= expr<atom>
plain-expr   ::= plain-expr<atom>
range        ::= range<atom>
weight       ::= weight<atom>
atom         ::= literal | ident | primed-ident
primed-ident ::= ident "'"     /* no white space before the ' */
```

where identifiers `ident` are variables, constants or formulas,
and a primed variable `x'` refers to the [new value](../ThePRISMLanguage/ModulesAndCommands.md#primed-variables) of the variable `x`.

<a id="distributions"></a>
A list of two or more items in brackets is a [tuple](../ThePRISMLanguage/ModulesAndCommands.md#tuples), as in `(1,2)`.
A [probability distribution](../ThePRISMLanguage/ModulesAndCommands.md#distributions) `p1:e1 + p2:e2 + ...`
has value `ei` with probability `pi`.
The [built-in function](#functions) `unif` also gives a distribution.
The product `d1 & d2` of two distributions is the joint distribution, over tuples, in which they are independent:
`(0.5:1 + 0.5:2) & unif([3..4])` has the values `(1,3)`, `(1,4)`, `(2,3)` and `(2,4)`, each with probability 0.25.
If `d1` or `d2` is itself over tuples, these are concatenated, so `d1 & d2 & d3` is over tuples with three components
if each of the three is over single values.
Both operands must be distributions: `1:5` is the one whose value is always 5, as in `unif([1..3]) & (1:5)`.
A distribution binds less tightly than all the [operators](#operators),
so a weighted sum must be bracketed when it is an operand of one of them, i.e., of `&` or in a branch of `? :`,
as in `b ? (0.5:1 + 0.5:2) : 3`.
Within a distribution, each value `ei` contains only operators with precedences 1 to 4 (arithmetic) unless bracketed,
and each weight `pi` runs from the start of the distribution, or the `+` before it, to its `:`.
So `0.5:x+1 + 0.5:x` is a distribution over `x+1` and `x`, and `x>0 ? 0.2 : 0.8 : 1 + ...` has weight `x>0 ? 0.2 : 0.8`.

<a id="ranges"></a>
A range `[a..b]` is the set of integers from `a` to `b` (inclusive), as in [variable declarations](#variables).
In an expression, its type is a set of integers, not an integer, so it can only be used where such a set is expected.

Constraints:
- Distributions (including `unif`) and tuples are only allowed in [updates](#updates),
  and primed variables only in updates and in [transition rewards](#rewards),
  not anywhere else (guards, invariants, constants, initial values, formulas, labels, state rewards, observables, properties, etc.).
  The exception is that a formula in a model can refer to primed variables, if it is only used in updates and transition rewards.
- Within an update, a distribution is only allowed as the value of an assignment, a value `ei` of another distribution,
  an operand of a product `&` of distributions, or a branch of `? :` in one of these places.
  Other operators and functions cannot be applied to it, so `unif([1..2])+1` is not allowed.
- A tuple is only allowed as the value of a tuple assignment, or within a distribution or a branch of `? :` there.
  Its components are single values, not distributions or other tuples.
- In expressions, a range is only allowed as the argument of `unif`, and its bounds are integers.

<a id="literals"></a>
### Literals

```ebnf
literal ::= int | double | 'true' | 'false'
int     ::= '0' | [1-9] [0-9]*
double  ::= [0-9]* '.'? [0-9]+ ( [eE] [-+]? [0-9]+ )?
```

For example, `0` and `42` are integers, and `0.5`, `.5`, `1e-3` and `2.5E+6` are doubles.
A number is read as the longest match for either rule, and as an `int` if both match (as for `42`).
So a number with a leading zero, such as `007`, is a double, and `5.` is not a number.
An `int` must be at most 2147483647 (2<sup>31</sup>-1).

<a id="operators"></a>
### Operators

The table below lists operators that can be used in expressions,
from the most strongly binding (1) to least.

| Precedence | Operator | Meaning | Associativity |
| --- | --- | --- | --- |
| 1 | `-` | unary minus | |
| 2 | `^` | power | right |
| 3 | `*`, `/` | multiplication, division | left |
| 4 | `+`, `-` | addition, subtraction | left |
| 5 | `<`, `<=`, `>=`, `>` | relational operators | left |
| 6 | `=`, `!=` | equality operators | left |
| 7 | `!` | negation | |
| 8 | `&` | conjunction, or the product of two [distributions](#distributions) | left |
| 9 | `\|` | disjunction | left |
| 10 | `<=>` | if-and-only-if | left |
| 11 | `=>` | implication | right |
| 12 | `? :` | condition: `c ? a : b` is `a` if `c` is true and `b` otherwise | right |
| 13 | `p1:e1 + p2:e2 + ...` | [distribution](#distributions): the values `ei` only contain precedences 1 to 4 | |

So, for example, `-x^2` means `(-x)^2`, and `2^3^2` means `2^(3^2)`.
A prefix operator (`-` or `!`) can also be the operand of a more tightly binding operator,
in which case it applies to as much as its own precedence allows:
`a = !b` means `a = (!b)`, and `a = !b & c` means `(a = (!b)) & c`.
Division `/` always gives a double, not integer division: `22/7` is 3.142857..., not 3.
The types of operands and results, and how each operator is evaluated, are on the [expression semantics](PRISMExpressionSemantics.md#operators) page.
In properties (see below), the [temporal operators](#temporal-operators) bind less tightly than all of these.

<a id="functions"></a>
### Built-in functions

| Function | Result |
| --- | --- |
| `min(a,b,...)`, `max(a,b,...)` | minimum or maximum of one or more numbers |
| `floor(x)`, `ceil(x)` | `x` rounded down or up to an integer |
| `round(x)` | `x` rounded to the nearest integer (ties round up: `round(-1.5)` is `-1`) |
| `pow(x,y)` | `x` to the power `y` (as `x^y`); if both are integers, `y` cannot be negative |
| `mod(i,n)` | `i` modulo `n`, for integers, with `n` positive (`mod(-7,3)` is 2) |
| `log(x,b)` | logarithm of `x` to base `b` |
| `unif(r)` | in updates only: the [uniform distribution](../ThePRISMLanguage/ModulesAndCommands.md#unif) over the integers in the [range](#ranges) `r`, as in `unif([1..6])` |
| `multi(p,...)` | in properties only: a [multi-objective](../PropertySpecification/Multi-objectiveProperties.md) query |

Their types, errors and special cases are on the [expression semantics](PRISMExpressionSemantics.md#functions) page.

<a id="properties"></a>
## Properties

A properties file contains a list of properties, designed to be evaluated in the context of a model.
It can also contain additional constants and labels that can be used in the properties.

```ebnf
properties-file ::= ( property | constant | label )*
property        ::= ( '"' ident '"' ':' )? expr<prop-atom> ';'
```

A property can be named, in which case it is preceded by a quoted name and a colon.
So a property that starts with `"a" :` is named `a`, rather than being a distribution with the label `"a"` as a weight.

A property is an [expression](#expressions) built from `prop-atom` atoms,
which also allow references to named properties and labels
and various temporal logic operators (`P`, `R`, etc.):

```ebnf
prop      ::= plain-expr<prop-atom>
prop-atom ::= atom | '"' ident '"'
            | p-op | s-op | r-op | e-op | a-op | filter | strategy-op

p-op ::= ( 'P' modifier? p-bound | p-keyword '=?' ) '[' path ']'
s-op ::= 'S' modifier? ( relop plain-expr | '=?' ) '[' prop ']'
r-op ::= ( 'R' modifier? reward-index? p-bound | r-keyword '=?' ) '[' reward-path ']'
e-op ::= 'E' '[' path ']'
a-op ::= 'A' '[' path ']'

p-bound  ::= relop plain-expr | optimise? '=?'
optimise ::= ( 'min' | 'max' ) ( 'min' | 'max' )? | 'minmin' | 'minmax' | 'maxmin' | 'maxmax'
p-keyword ::= 'Pmin' | 'Pmax' | 'Pminmin' | 'Pminmax' | 'Pmaxmin' | 'Pmaxmax'
r-keyword ::= 'Rmin' | 'Rmax' | 'Rminmin' | 'Rminmax' | 'Rmaxmin' | 'Rmaxmax'
modifier ::= '(' ident ')'     /* for extensions: not supported by PRISM itself */
reward-index ::= '{' reward-name '}' ( '/' '{' reward-name '}' )?
reward-name  ::= '"' ident '"' | plain-expr
reward-path  ::= path
               | 'C' discount? ( '<=' plain-expr )?
               | 'F' discount path
               | 'I' '=' plain-expr
               | 'S'
discount ::= '{' 'discount' '=' plain-expr '}'

filter    ::= 'filter' '(' filter-op ',' expr<prop-atom> ( ',' expr<prop-atom> )? ')'
filter-op ::= ident | 'min' | 'max' | '+' | '&' | '|'

strategy-op ::= ( '<<' coalition '>>' | '[[' coalition ']]' ) ( p-op | r-op | '(' prop ')' )
coalition   ::= '*' | ( ( int | ident ) ( ',' ( int | ident ) )* )?
```

A quoted name `"ident"` is a label, an [observable](#observables), or a reference to a named property;
`"init"` and `"deadlock"` are built-in labels.
`Pmin=?` means the same as `P min=?` (and similarly for the other `p-keyword`s and `r-keyword`s),
but the single keywords cannot be followed by a modifier or reward index: `R{"cost"} min=?` is allowed, but `Rmin{"cost"}=?` is not.
A pair such as `maxmin` (or `max min`) is used for [uncertain models](../ModelTypes/UncertainModels.md#properties):
the first optimises over strategies and the second over the uncertainty.
A `strategy-op` gives a coalition of players (`*` for all) and applies to a `P` or `R` operator, or a bracketed property.
It is mainly used by PRISM-games: for [other models](PRISMPropertySemantics.md#strategy-operators), the coalition must be `*` or empty.
The contents of `P`, `E` and `A`, and some of those of `R`, are [path formulas](#paths).

Constraints:
- Bounds (`relop plain-expr`) and discount factors are constant numbers.
- In `F` with a `discount`, the operand has no unbracketed `U`, `W` or `R`.
- The contents of `S`, and the states in a filter, are Boolean.
- Reward indices are constant: a name is that of a reward structure, and a number `i` selects the `i`th one (from 1).
  With no index, the first reward structure is used.
- Properties cannot refer to themselves, directly or indirectly, by name.
- `filter-op` is one of the [filter operators](../PropertySpecification/Filters.md#filter-operators).
- Which operators and bounds are allowed depends on the model type and the engine.

<a id="paths"></a>
### Path formulas

```ebnf
path       ::= plain-expr<path-atom>
path-atom  ::= prop-atom | '(' path ')'
             | ( 'X' | 'F' | 'G' ) time-bound? path
             | path ( 'U' | 'W' | 'R' ) time-bound? path
time-bound ::= relop plain-expr | '=' plain-expr | '[' plain-expr ',' plain-expr ']'
```

<a id="temporal-operators"></a>
The [temporal operators](../PropertySpecification/ThePOperator.md#path) bind less tightly than all the [others](#operators).
The binary ones (`U`, `W`, `R`) bind least, and are right associative: `a U b U c` is `a U (b U c)`.
The unary ones (`X`, `F`, `G`) apply to everything after them that their precedence allows:
`F a & b` is `F (a & b)`, and `F a U b` is `(F a) U b`.
As for `!`, a unary temporal operator can also be the operand of a non-temporal operator:
`a & F b` is `a & (F b)`.
Most LTL tools (e.g. Spot) bind unary temporal operators more tightly than `&`, `|`, etc.,
so where the two readings differ, brackets are required (see the constraints below).

Constraints:
- Time bounds are constant numbers, and the two ends of a time bound `[a,b]` are in
  [order](../PropertySpecification/ThePOperator.md#bounded). `X` cannot have a time bound.
- Where the scope of a unary temporal operator (`X`, `F` or `G`) would be unclear, it must be
  bracketed. This is when it is the operand of a non-temporal operator, such as `&` or `!`, and either:
  - the top-level operator of its own operand (after any further `X`, `F` or `G`) is `&`, `|`, `=>`, `<=>` or `? :`,
    as in `a & F b & c`, where the operand of `F` is `b & c`; or
  - it is within the operand of another temporal operator, reached from there only through non-temporal operators,
    without brackets, as in `F a & G b` (to be written `(F a) & (G b)` or `F (a & G b)`) or `a & F b U c`.

  So `G F a`, `F a U G b` and `a => F b` need no brackets.

<a id="parsing-notes"></a>
## Parsing notes

- PRISM also accepts properties without a `;` after them (or with several), but `;` is recommended.
- Some symbols are sequences of single characters, which PRISM also accepts with spaces in between:
  `||`, `|||`, `|[`, `]|` and `=?` (so `P = ? [ F s=1 ]` is accepted).
- After `<`, `<=`, `>=` or `>`, a time bound that is a single identifier followed by a bracket, as in `F<=t (b)`,
  is not taken as a function call `t(b)`. This does not apply after `=`: write `F=(t) (b)`.
  Time bounds that are not a single identifier or number are best bracketed, e.g. `F<=(t1+t2) b`.
- In `R[...]`, a leading `S` is the long-run reward (`R=? [ S ]`).
  To start a path formula with an `S` operator, bracket it: `R=? [ (S>0.5 [ a ]) U b ]`.
- `[[` and `]]` are single symbols (used by PRISM-games), so `P=? [ P>=1 [ a ]]` is a syntax error: write `P=? [ P>=1 [ a ] ]`.
- In an update, the value of an assignment ends before `&` followed by another assignment or a bracketed update containing one:
  `b' = c & y'=2` and `b' = c & (y'=2)` assign `y`, rather than comparing `y'` with `2`.
  Within a bracketed value, `&` never starts another update, so `b' = (c & y'=2)` compares `y'` with `2`.
  Before `&` followed by anything else, including `true` or `(true)`, the value continues, so write `(x'=1) & true`, not `x'=1 & true`.
  It also continues if the brackets are followed by another operator:
  `b' = c & (y'=2) | d` only assigns `b`, the value being `(c & (y'=2)) | d`.
  It also ends before `+` followed by a weight, `:` and an assignment, which starts the next term of a weighted sum of updates;
  otherwise, `+` followed by a weight and `:` continues a distribution.
  So in `0.5: x' = 0.5:1 + 0.5:2 + 0.5: y'=1`, the value of `x'` is `0.5:1 + 0.5:2`.
- Similarly, a weight or condition in an update that starts with a primed variable and `=` is bracketed,
  since `x'=` starts an assignment. For these and other cases where brackets are needed,
  see [when brackets are needed](../ThePRISMLanguage/ModulesAndCommands.md#brackets).
- Inside a path formula, PRISM also accepts path formulas as the arguments of `filter(...)`, which this grammar does not include.
- PRISM only parses a range in an expression as the argument of a function (and then rejects it, by the constraint above, unless the function is `unif`): elsewhere, it is a syntax error.

<a id="legacy"></a>
## Legacy syntax

Older versions of PRISM used some different conventions and syntax, which are still accepted for compatibility.
New models and properties should use the current forms.

- File extensions: model files used to have extensions `.pm` (DTMCs), `.nm` (MDPs, PTAs) or `.sm` (CTMCs), not `.prism`.
- File extensions: property files used to have extensions `.pctl` or `.csl`, not `.props`.
- Model types: `probabilistic`, `nondeterministic` and `stochastic` were formerly synonyms for `dtmc`, `mdp`, `ctmc`.
- Integer-valued constants: were previously declared as `const N = 5;`, meaning `const int N = 5;`.
- Double-valued constants: could previously also be written as `rate r = 0.5;` or `prob p = 0.1;`, meaning `const double r = 0.5;`.
- Functions: could be written with a special `func` keyword, e.g., `func(floor, x)` or `func(min, a, b)`, instead of the current forms `floor(x)` and `min(a, b)`.
- Filters: the old-style syntax for [filters](../PropertySpecification/Filters.md) in properties was, e.g., `P=? [ path {states} ]` for `filter(state, P=? [ path ], states)`,
  with `{states}{min}`, `{states}{max}` and `{states}{min}{max}` for the `min`, `max` and `range` filters.
  For a Boolean property, such as `P>0.5 [ path {states} ]`, it means `filter(forall, P>0.5 [ path ], states)`,
  and the `min` and `max` forms cannot be used.

<a id="changes"></a>
## Version history

This section lists the main changes to the modelling language, including [expressions](#expressions),
in each version of PRISM, most recent first.
Changes only to the property language are not included,
and versions with no significant changes are omitted.
Changes marked **(!)** can affect existing models.
Older syntax that is still accepted is described under [legacy syntax](#legacy).

### Version 4.13

- [Updates](#updates) can be written without brackets: `x'=1 & y'=2`
- Updates can be nested, combining products (`&`), weighted sums and [conditional updates](../ThePRISMLanguage/ModulesAndCommands.md#conditional-updates): `c ? (x'=1) : (x'=2)`
- [Distributions](../ThePRISMLanguage/ModulesAndCommands.md#distributions) as values, including uniform ones: `x' = 0.25:1 + 0.75:2`, `x' = unif([1..6])`
- [Tuple assignments](../ThePRISMLanguage/ModulesAndCommands.md#tuples): `(x',y') = (1,2)`
- [Primed variables](../ThePRISMLanguage/ModulesAndCommands.md#primed-variables) on the right-hand side of updates: `(x'=1) & (y'=x'+1)`
- [Transition rewards](../ThePRISMLanguage/CostsAndRewards.md#successor-state) can depend on the successor state, using primed variables: `[a] s=1 & s'=2 : 5;`
- [Formulas](../ThePRISMLanguage/ConstantsLabelsAndFormulas.md) can refer to primed variables, if only used in updates and transition rewards: `formula inc = x'-x;`
- [Global variables](../ThePRISMLanguage/CompositionAndSynchronisation.md#global-variables) can be assigned by synchronising commands
- [Labels](#clocks) in PTAs can refer to clocks

### Version 4.12

- [Parallel composition](#system) operators `|||`, `||` and `|[...]|` can be mixed without brackets
- `!` can be used without brackets as an operand of a more tightly binding operator: `a = !b`

### Version 4.10

- [Interval](../ModelTypes/UncertainModels.md#modelling) probabilities can be used in POMDPs

### Version 4.9

- Power operator `a^b`, equivalent to `pow(a,b)`
- **(!)** Implication is right associative: `a => b => c` means `a => (b => c)`, not `(a => b) => c`

### Version 4.8

- [Interval](../ModelTypes/UncertainModels.md#modelling) probabilities in DTMCs and MDPs: `[0.1,0.2]:(x'=1) + [0.8,0.9]:(x'=2)`
- **(!)** New keywords, which cannot be used as identifiers: `minmin`, `minmax`, `maxmin`, `maxmax`, and the same prefixed with `P` or `R`, e.g. `Pminmax`

### Version 4.7

- [Partially observable models](../ModelTypes/PartiallyObservableModels.md): model types `pomdp` and `popta`, and [observables](#observables) (`observables ... endobservables` and `observable "o" = ...;`)
- **(!)** New keywords: `pomdp`, `popta`, `observable`, `observables`, `endobservables`
- **(!)** The [model type](#model-types) is auto-detected if omitted, and so can be an LTS or a PTA; previously, it was always an MDP

### Version 4.5

- Function `round`
- **(!)** Integer overflow in an expression is an error

### Version 4.2.1

- Multiple, named [`system ... endsystem`](#system) blocks, which can refer to each other

### Version 4.2

- Unbounded integer [variables](#variables): `x : int;`

### Version 4.0.1

- If-and-only-if operator `<=>`

### Version 4.0

- [Probabilistic timed automata](../ModelTypes/Real-timeModels.md): model type `pta`, `clock` variables and `invariant ... endinvariant`
- **(!)** New keyword: `filter`

### Version 3.3

- Functions are written `mod(i,n)`, rather than `func(mod,i,n)`
- Implication (`=>`) can be used in any expression
- **(!)** Relational operators (`<`, `<=`, `>=`, `>`) bind more tightly than `=` and `!=`
- **(!)** Assignments in updates must be bracketed: `(x'=1)`, not `x'=1` (no longer required after version 4.12)
- **(!)** Ranges in expressions, such as `x=1..3,5`, are not supported
- **(!)** New keywords: `A`, `E`, `W`, `pta`, `clock`, `invariant`, `endinvariant`

### Version 3.2

- [Labels](../ThePRISMLanguage/ConstantsLabelsAndFormulas.md) can be defined in model files, not just properties files
- Function `log`

### Version 3.1

- Multiple, named [reward structures](#rewards): `rewards "time" ... endrewards`
- The model type does not need to be the first item in the file
- Unary minus, and numbers in exponential form: `-1`, `1.4e-9`

### Version 3.0

- Costs and rewards: `rewards ... endrewards`
- [Multiple initial states](../ThePRISMLanguage/Variables.md#multiple-initial-states): `init ... endinit`
- Updates can be `true` (no variables change)
- Conditional operator `c ? a : b`
- Functions `pow` and `mod`
- **(!)** Synchronising commands cannot modify global variables (allowed again after version 4.12)

### Version 2.0

- Types (`int`, `double` and `bool`) and type checking
- Probabilities, rates, variable ranges, initial values and constants can be expressions
- `system ... endsystem` can be used for MDPs

### Version 1.3

- More flexible parallel composition for DTMCs and CTMCs

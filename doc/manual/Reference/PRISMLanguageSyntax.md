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

- With no keyword, the model is an MDP if any update has a probability (even `1:`),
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
var-type ::= '[' expr '..' expr ']' | 'int' | 'bool' | 'clock'
```

A variable is declared either inside a module (a **local** variable)
or at the top-level of the model file with the `global` keyword (a **global** variable).
A range `[a..b]` gives the integers from `a` to `b`, where `a` and `b` are constant integer-valued expressions.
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

command ::= '[' ident? ']' expr '->' update ';'
```

In a `command`, the `ident` is the action label and the `expr` is the guard.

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
update       ::= assignments
               | weight ':' assignments ( '+' weight ':' assignments )*   /* weighted sum */
assignments  ::= 'true' | assignment ( '&' assignment )*
assignment   ::= '(' primed-ident '=' expr ')'
weight       ::= expr | '[' expr ',' expr ']'   /* a probability or rate, or an interval */
primed-ident ::= ident "'"     /* no white space before the ' */
```

An update specifies the new values of variables. It is built from the following:

- `true` is the **empty update**, which changes no variables.
- `(x'=e)` is an **assignment**, where `e` is the new value for `x`, as in `(x'=y+1)`.
- `a1 & a2 & ...` applies all of the assignments `a1`, `a2`, ..., simultaneously.
- `p1:u1 + p2:u2 + ...` is a **weighted sum**, which applies one of `u1`, `u2`, ...
  (each `true` or a list of assignments), chosen according to the weights `p1`, `p2`, ...
  These are probabilities or, in a CTMC, rates. They can also be [intervals](../ModelTypes/UncertainModels.md#modelling) `[a,b]`.

Values and weights can refer to any variable, including those of other modules.
A variable `x` in one of these expressions is the value before the update: in `(x'=y) & (y'=x)`, `x` and `y` swap values.

See [modules and commands](../ThePRISMLanguage/ModulesAndCommands.md#updates) for an introduction to updates
and the [semantics reference](PRISMModelSemantics.md#updates) for their precise meaning.

Constraints on types:
- Weights are numbers.
  In DTMCs, MDPs and POMDPs, weights can also be intervals (making the models IDTMCs, IMDPs or IPOMDPs).
- The value assigned to a variable has a type that matches the variable's.

Constraints on the variables that are assigned:
- A variable is not assigned twice in the same list of assignments.
- A command only assigns variables of its own module and global variables,
  and only commands without an action label assign global variables.
- Clocks can only be assigned constants (see [Clocks](#clocks)).

There are further conditions on updates that depend on the state, such as probabilities summing to one.
These are given in the [semantics reference](PRISMModelSemantics.md#conditions-on-updates).

<a id="rewards"></a>
## Rewards

```ebnf
rewards     ::= 'rewards' ( '"' ident '"' )? reward-item* 'endrewards'
reward-item ::= ( '[' ident? ']' )? expr ':' expr ';'
```

A `reward-item` with `[...]` gives transition rewards (for the action `ident`, or for unlabelled commands if `[]`), otherwise state rewards.
The first `expr` is a Boolean guard, and the second is a numeric reward.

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
int-expr         ::= expr     /* of type int, not referring to clocks */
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

```ebnf
expr<a> ::= a
          | '(' expr<a> ')'
          | unary-op expr<a>
          | expr<a> binary-op expr<a>
          | expr<a> '?' expr<a> ':' expr<a>   /* middle operand: no unbracketed ? : */
          | function '(' expr<a> ( ',' expr<a> )* ')'
unary-op  ::= '-' | '!'
binary-op ::= '^' | '*' | '/' | '+' | '-' | relop | '=' | '!='
            | '&' | '|' | '<=>' | '=>'
relop     ::= '<' | '<=' | '>=' | '>'
function  ::= ident | 'min' | 'max'
```

The [operator precedence](#operators) below resolves the ambiguity in `expr<a>`,
and the `function`s are the [built-in functions](#functions), described below.

General-purpose expressions, e.g., as appearing in models, are defined as:

```ebnf
expr ::= expr<atom>
atom ::= literal | ident
```

where identifiers `ident` are variables, constants or formulas.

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
| 8 | `&` | conjunction | left |
| 9 | `\|` | disjunction | left |
| 10 | `<=>` | if-and-only-if | left |
| 11 | `=>` | implication | right |
| 12 | `? :` | condition: `c ? a : b` is `a` if `c` is true and `b` otherwise | right |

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
| `multi(p,...)` | in properties only: a [multi-objective](../PropertySpecification/Multi-objectiveProperties.md) query |

Their types, errors and special cases are on the [expression semantics](PRISMExpressionSemantics.md#functions) page.

<a id="properties"></a>
## Properties

A properties file contains a list of properties, designed to be evaluated in the context of a model.
It can also contain additional constants and labels that can be used in the properties.

```ebnf
properties-file ::= ( property | constant | label )*
property        ::= ( '"' ident '"' ':' )? prop ';'
```

A property can be named, in which case it is preceded by a quoted name and a colon.

A property is an [expression](#expressions) built from `prop-atom` atoms,
which also allow references to named properties and labels
and various temporal logic operators (`P`, `R`, etc.):

```ebnf
prop      ::= expr<prop-atom>
prop-atom ::= atom | '"' ident '"'
            | p-op | s-op | r-op | e-op | a-op | filter | strategy-op

p-op ::= ( 'P' modifier? p-bound | p-keyword '=?' ) '[' path ']'
s-op ::= 'S' modifier? ( relop expr | '=?' ) '[' prop ']'
r-op ::= ( 'R' modifier? reward-index? p-bound | r-keyword '=?' ) '[' reward-path ']'
e-op ::= 'E' '[' path ']'
a-op ::= 'A' '[' path ']'

p-bound  ::= relop expr | optimise? '=?'
optimise ::= ( 'min' | 'max' ) ( 'min' | 'max' )? | 'minmin' | 'minmax' | 'maxmin' | 'maxmax'
p-keyword ::= 'Pmin' | 'Pmax' | 'Pminmin' | 'Pminmax' | 'Pmaxmin' | 'Pmaxmax'
r-keyword ::= 'Rmin' | 'Rmax' | 'Rminmin' | 'Rminmax' | 'Rmaxmin' | 'Rmaxmax'
modifier ::= '(' ident ')'     /* for extensions: not supported by PRISM itself */
reward-index ::= '{' reward-name '}' ( '/' '{' reward-name '}' )?
reward-name  ::= '"' ident '"' | expr
reward-path  ::= path
               | 'C' discount? ( '<=' expr )?
               | 'F' discount path
               | 'I' '=' expr
               | 'S'
discount ::= '{' 'discount' '=' expr '}'

filter    ::= 'filter' '(' filter-op ',' prop ( ',' prop )? ')'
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
A `strategy-op` is used by PRISM-games:
it gives a coalition of players (`*` for all) and applies to a `P` or `R` operator, or a bracketed property.
The contents of `P`, `E` and `A`, and some of those of `R`, are [path formulas](#paths).

Constraints:
- Bounds (`relop expr`) and discount factors are constant numbers.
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
path       ::= expr<path-atom>
path-atom  ::= prop-atom | '(' path ')'
             | ( 'X' | 'F' | 'G' ) time-bound? path
             | path ( 'U' | 'W' | 'R' ) time-bound? path
time-bound ::= relop expr | '=' expr | '[' expr ',' expr ']'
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
- In a command, a weight that starts with `true` is taken as the update `true`, so `true ? 1 : 0 : (x'=1)` is a syntax error:
  write `(true ? 1 : 0) : (x'=1)`.
- Inside a path formula, PRISM also accepts path formulas as the arguments of `filter(...)`, which this grammar does not include.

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

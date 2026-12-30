# PRISM model semantics

This page describes the formal semantics of the [PRISM modelling language](../ThePRISMLanguage/README.md).
Precise details of the language notation and its grammar are given in the [syntax reference](PRISMLanguageSyntax.md)
and there is a separate page on the [semantics of expressions](PRISMExpressionSemantics.md).

We first give the semantics for three core models:

- discrete-time Markov chains (DTMCs)
- continuous-time Markov chains (CTMCs)
- Markov decision processes (MDPs)

We then cover the following models:

- [Real-time models](#real-time-models): probabilistic timed automata (PTAs)
- [Partially observable models](#partially-observable-models): partially observable Markov decision processes (POMDPs)
  and partially observable probabilistic timed automata (POPTAs)
- [Uncertain models](#uncertain-models): interval discrete-time Markov chains (IDTMCs),
  interval Markov decision processes (IMDPs) and interval POMDPs (IPOMDPs)
- [Non-probabilistic models](#non-probabilistic-models): labelled transition systems (LTSs)

## Preliminaries

### Notation

- $\mathrm{Dist}(X)$ is the set of discrete probability distributions over a countable set $X$
- $2^X$ is the powerset of a set $X$
- $\{\!\{\dots\}\!\}$ denotes a multiset, in which an element can occur more than once

### Models

The PRISM modelling language is used to specify several different types of model, which we briefly describe here.
Common components of all these models are:

- a set of **states** $S$
- an **initial state** $\underline{s} \in S$ (PRISM also allows a set $\underline{S}\subseteq S$ of initial states: see "[Initial states](#initial-states)")
- a set of **actions** $A$, including the empty action $\tau$ for unlabelled transitions

We also assume several annotations of the models for the purposes of model checking:

- a set of **atomic propositions** $AP$
- a **labelling function** $L:S\to 2^{AP}$
- one or more **reward structures**

Models differ primarily in how their **transitions** between states are defined.

A DTMC is a tuple $\mathcal{M}=(S,\underline{s},P)$ where:

- $P:S\times S\to[0,1]$ is a transition probability matrix such that $\sum_{s'\in S}P(s,s')=1$ for all $s\in S$

A CTMC is a tuple $\mathcal{M}=(S,\underline{s},R)$ where:

- $R:S\times S\to\mathbb{R}_{\geq 0}$ is a transition rate matrix

Optionally, transitions of both DTMCs and CTMCs can be labelled with actions:

- $P:S \times A \times S\to[0,1]$ such that $\sum_{a\in A}\sum_{s'\in S}P(s,a,s')=1$ for all $s\in S$
- $R:S \times A \times S\to\mathbb{R}_{\geq 0}$

The transition probabilities $P(s,s')$ and rates $R(s,s')$ are then obtained by summing over all actions.

An MDP is a tuple $\mathcal{M}=(S,\underline{s},A,P)$ where:

- $P:S \times A \to \mathrm{Dist}(S)$ is a (partial) transition probability function

and we write $A(s)=\{a\in A \mid P(s,a)\text{ is defined}\}$ for the actions available in state $s$.

In fact, PRISM does not strictly enforce the convention that each choice in a state of an MDP has a unique action label,
so it can actually model a probabilistic automaton (PA),
which is a tuple $\mathcal{M}=(S,\underline{s},A,P)$ where:

- $P \subseteq S \times A \times \mathrm{Dist}(S)$ is a transition probability relation

and we then write $P(s)=\{(a,\mu) \mid (s,a,\mu)\in P\}$ for the action-distribution pairs available in state $s$.
(PRISM keeps two identical choices in a state separate, but this does not affect any of the properties it checks.)

## PRISM models

A PRISM model $\mathcal{P}$ comprises a set of **modules** $M_1, \ldots, M_m$,
each of which has a set of **variables** and a set of **commands**.
The variables determine the state space of the model,
and the commands define its transitions.
Each command includes an optional **action** label,
a **guard** that defines when the command is enabled
and an **update** specifying how the variables change (probabilistically) when the command is executed.
The rest of this page defines the model $\mathcal{M}$, of one of the types above, that $\mathcal{P}$ describes.

The type of the model is usually given by a keyword at its start, such as `dtmc`, `ctmc` or `mdp`.
Without one, or for features that need a different type, PRISM determines it from the features that the model uses:
see "[Model types](PRISMLanguageSyntax.md#model-types)" in the syntax reference.

The semantics below assumes that some purely syntactic constructs have already been expanded.
All [constants](PRISMLanguageSyntax.md#model) have been given values,
and [module renaming](../ThePRISMLanguage/CompositionAndSynchronisation.md#module-renaming) has been expanded,
so that `module M2 = M1 [...] endmodule` is replaced by a copy of `M1` with the renamings applied.

## Variables, states and expressions

$V$ denotes the set of all **variables** in a model, which are used to define its state.
Re-using $V$, we write $V(M_i)$ for the **local variables** declared in module $M_i$
and $V_\mathit{global}$ for the model's (possibly empty) set of **global variables**.
So:

$$V = V_\mathit{global} \ \cup \ \bigcup_{i=1}^m V(M_i)$$

The sets of local variables of different modules are disjoint.
Each module can read any variable in the model,
but can only modify its own local variables and global variables
(see the [constraints on updates](PRISMLanguageSyntax.md#updates) in the syntax reference).

For any variable $v\in V$, we write $D_v$ for its **domain** (the set of values it can take),
which is determined by its [type](PRISMLanguageSyntax.md#variables):
$\{\mathrm{false},\mathrm{true}\}$ for `bool`,
the integers from $a$ to $b$ for a range `[a..b]`,
and all integers for an unbounded `int`.
Clocks, which are only used in real-time models, are treated separately: see "[Real-time models](#real-time-models)".

A **state** $s$ is a valuation assigning each $v\in V$ a value $s(v)\in D_v$.
The set of all states is:

$$S=\prod_{v\in V}D_v$$

The model itself only contains the states that are reachable from its initial states
(see "[Initial states](#initial-states)").

An **expression** $e$ over variables $V$ yields a value for each state.
Constants are replaced by their values and [formulas](../ThePRISMLanguage/ConstantsLabelsAndFormulas.md#formulas) are expanded before this interpretation.
We write $\llbracket e\rrbracket_s$ for the value of expression $e$ in state $s$.
The [expression semantics](PRISMExpressionSemantics.md) page gives the types of expressions and how they are evaluated,
and the [syntax reference](PRISMLanguageSyntax.md#expressions) gives the operators and functions they can use.
We assume that the expressions of a model can be evaluated without error (e.g., without converting $1/0$ to an integer)
in all the states where they are used: PRISM reports [evaluation errors](PRISMExpressionSemantics.md#expression-evaluation)
in reachable states.
For a Boolean expression $g$, we write $s\models g$ to mean that $\llbracket g\rrbracket_s=\mathrm{true}$.

## Updates

Transitions between states are defined by **updates**, which specify how variables change and the likelihood of this happening.
An update $u$ takes one of the following forms (see the [syntax reference](PRISMLanguageSyntax.md#updates)),
which can be nested:

```prism
true                       // the empty update
v'=e                       // an assignment
(v1',...,vk')=e            // a tuple assignment
u1 & u2                    // a product (or conjunction)
p1:u1 + ... + pn:un        // a weighted sum
c ? u1 : u2                // a conditional update
```

where the $e$ are expressions giving new values for variables (possibly as distributions),
each $p_i$ is an expression defining a **weight** (usually a **probability**)
and $c$ is a Boolean expression.

These expressions can refer to any variable in the model
(e.g., an update `x'=z+1`, where `z` is a variable from another module).
So, the semantics of an update $u$ defines, for any **source state** $s \in S$,
a function $\llbracket u \rrbracket_s$ giving the weight (probability) $\llbracket u \rrbracket_s(s')$
of a transition to each **target state** $s'$ if $u$ were applied in $s$:

$$\llbracket u \rrbracket_s : S \rightarrow \mathbb{R}_{\geq 0}$$

This is usually a probability distribution over target states.
The exception is for CTMCs, where the weights are rates, which do not need to sum to one.

We write $\mathit{asg}(u)\subseteq V$ for the set of variables that are assigned *anywhere* in update $u$.
For a product $u_1\,\&\,u_2$ (e.g. `(x'=1)&(y'=0.5:2+0.5:3)`),
we require that $\mathit{asg}(u_1)$ and $\mathit{asg}(u_2)$ are disjoint.
For a weighted sum or conditional update $u$, there are no such restrictions,
but $\mathit{asg}(u)$ is the union of the sets $\mathit{asg}(u_i)$ for its component updates $u_i$.
So, e.g., `0.2:x'=1 + 0.8:y'=2` and `z=1 ? (x'=1) : (y'=2)` are both
considered to be updates over `x` and `y`, even though they never update them both.

A variable that is not assigned keeps its value
and a variable $v$ in an expression refers to its value in the source state, before any variable changes.
So, for example, assuming three variables `x`, `y` and `z`,
the update `(x'=x+1)&(y'=x)` increments `x`, sets `y` to the old value of `x` and leaves `z` unchanged.

An expression in an update can also contain a [primed variable](../ThePRISMLanguage/ModulesAndCommands.md#primed-variables) $v'$,
which refers to the new value of $v$, i.e., its value in the target state.
With `(x'=x+1)&(y'=x')`, `y` is set to the new value of `x`.
We write $\llbracket e\rrbracket_{s,s'}$ for the value of an expression $e$
in which each unprimed variable $v$ has value $s(v)$ and each primed variable $v'$ has value $s'(v)$.
If $e$ has no primed variables, this is just $\llbracket e\rrbracket_s$.

The value $e$ on the right-hand side of an assignment is always evaluated as a **distribution**,
as defined in the [expression semantics](PRISMExpressionSemantics.md#distributions):
if $e$ is a single value, it is [converted](PRISMExpressionSemantics.md#distribution-conversion)
to the distribution that gives this value probability 1.
So $\llbracket e\rrbracket_{s,s'}(d)$ is the probability with which the value $d$ is assigned.
For a tuple assignment, $d$ is a tuple $(d_1,\dots,d_k)$.

### Semantics of updates

We define $\llbracket u \rrbracket_s$ recursively, over the structure of $u$.
Each part $u$ of an update is evaluated with respect to a **scope**: a set $X\supseteq\mathit{asg}(u)$ of variables whose new values it must determine.
Any that it does not assign are left unchanged.
A whole update $u$ is evaluated with the set $V$ of all variables as its scope, so its semantics is $\llbracket u\rrbracket_s=\llbracket u\rrbracket^V_s$.
The semantics of $u$ for scope $X$ is a function $\llbracket u\rrbracket^X_s : S\to\mathbb{R}_{\geq 0}$, defined as follows:

$$
\begin{aligned}
\llbracket \mathtt{true}\rrbracket^X_s(s') &= \mathbf{1}_X(s')\\
\llbracket v'=e\rrbracket^X_s(s') &= \llbracket e\rrbracket_{s,s'}(s'(v))\cdot\mathbf{1}_{X\setminus\{v\}}(s')\\
\llbracket (v_1',\dots,v_k')=e\rrbracket^X_s(s') &= \llbracket e\rrbracket_{s,s'}(s'(v_1),\dots,s'(v_k))\cdot\mathbf{1}_{X\setminus\{v_1,\dots,v_k\}}(s')\\
\llbracket u_1\,\&\,u_2\rrbracket^X_s(s') &= \llbracket u_1\rrbracket^{X_1}_s(s')\cdot\llbracket u_2\rrbracket^{X\setminus X_1}_s(s') \quad\text{where }X_1=\mathit{asg}(u_1)\\
\llbracket p_1{:}u_1+\dots+p_n{:}u_n\rrbracket^X_s(s') &= \textstyle\sum_{i=1}^{n} \llbracket p_i\rrbracket_{s,s'}\cdot\llbracket u_i\rrbracket^X_s(s')\\
\llbracket c\,?\,u_1:u_2\rrbracket^X_s(s') &=
\begin{cases}
\llbracket u_1\rrbracket^X_s(s') & \text{if }\llbracket c\rrbracket_{s,s'}=\mathrm{true},\\
\llbracket u_2\rrbracket^X_s(s') & \text{otherwise}
\end{cases}
\end{aligned}
$$

where $\mathbf{1}_X : S\to\{0,1\}$ checks that the variables in $X$ are unchanged:
$\mathbf{1}_X(s')=1$ if $s'(v)=s(v)$ for all $v\in X$, and $\mathbf{1}_X(s')=0$ otherwise.

The two sides of a product `&` split the scope between them,
whereas each term of a weighted sum, and each branch of a conditional update, is evaluated with the whole scope.
So a variable that is assigned in one term of a sum, but not in another, is left unchanged by the latter.
The summation in the weighted sum rule means that the weights for updates leading to the same target state are added together.

<a id="updates-without-primed-variables"></a>
**Without primed variables** appearing in weights $p_i$, conditions $c$ or assigned values $e$,
each update $u$ depends only on the source state $s$.
The recursive definition can then be simplified, directly combining whole functions:

$$
\begin{aligned}
\llbracket \mathtt{true}\rrbracket^X_s &= \mathbf{1}_X\\
\llbracket v'=e\rrbracket^X_s &= [v\mapsto\llbracket e\rrbracket_s]\otimes\mathbf{1}_{X\setminus\{v\}}\\
\llbracket (v_1',\dots,v_k')=e\rrbracket^X_s &= [(v_1,\dots,v_k)\mapsto\llbracket e\rrbracket_s]\otimes\mathbf{1}_{X\setminus\{v_1,\dots,v_k\}}\\
\llbracket u_1\,\&\,u_2\rrbracket^X_s &= \llbracket u_1\rrbracket^{X_1}_s\otimes\llbracket u_2\rrbracket^{X\setminus X_1}_s \quad\text{where }X_1=\mathit{asg}(u_1)\\
\llbracket p_1{:}u_1+\dots+p_n{:}u_n\rrbracket^X_s &= \textstyle\sum_{i=1}^{n} \llbracket p_i\rrbracket_s\cdot\llbracket u_i\rrbracket^X_s\\
\llbracket c\,?\,u_1:u_2\rrbracket^X_s &=
\begin{cases}
\llbracket u_1\rrbracket^X_s & \text{if }\llbracket c\rrbracket_s=\mathrm{true},\\
\llbracket u_2\rrbracket^X_s & \text{otherwise}
\end{cases}
\end{aligned}
$$

where:

- $[v\mapsto\mu]$ gives the new value of $v$ the distribution $\mu$, i.e., $[v\mapsto\mu](s')=\mu(s'(v))$, and similarly for tuples;
- $f\otimes g$ is the **product** of two functions $f,g:S\to\mathbb{R}_{\geq 0}$, i.e., $(f\otimes g)(s')=f(s')\cdot g(s')$;
- sums of functions, and their multiplication by a number, are also defined separately for each $s'$.

If weights are probabilities, then $\otimes$ is the usual product of independent distributions.
This is the form of a **sum-product network**: the leaves are distributions for individual variables (or tuples),
products combine distributions over disjoint sets of variables, and sums are mixtures of distributions over the same set.

An even simpler common case is an update $u=p_1{:}u_1+\dots+p_n{:}u_n$ without primed variables,
where each $u_i$ is a list of assignments $(v_1'=e_1)\,\&\dots\&\,(v_k'=e_k)$ of single values.
Then each $u_i$ leads to one state, which we write $s[u_i]$, in which each $v_j$ has value $\llbracket e_j\rrbracket_s$
and the other variables are unchanged. The definition then simplifies to:

$$
\llbracket u \rrbracket_s (s')=\sum_{i:\,s[u_i] = s'}\llbracket p_i\rrbracket_s.
$$

### Conditions on updates

For each update $u$ of a command that is enabled in a reachable state $s$, the conditions below must hold,
as well as the [constraints on primed variables](PRISMLanguageSyntax.md#updates), which do not depend on $s$.
The conditions apply to the parts of $u$ that are **used**, which is all of it except for
the branches of `? :` that are not taken, and only for the next values that the rest of the update gives (even with probability zero):
in `(x'=1) & (y'=unif([1..x']))`, the range of `unif` is only used with `x'=1`.

- Weights are non-negative and finite.
- For probabilities (in all model types except CTMCs), the weights in each weighted sum add up to one.
- For rates (in CTMCs), $\llbracket u \rrbracket_s(s')$ is positive for some $s'$.
- In all model types, each distribution in the value of an assignment is
  [valid](PRISMExpressionSemantics.md#distributions): its probabilities sum to one, and the range of each `unif` is not empty.
- Each value that is assigned to a variable with non-zero weight is in the variable's domain
  (a term of a sum with weight zero gives no transition).

Except in CTMCs, these conditions ensure that $\llbracket u \rrbracket_s \in \mathrm{Dist}(S)$.
This relies on the dependencies between primed variables not being cyclic: the new values of the variables can then be determined one at a time,
in an order that respects the dependencies, each with a distribution that depends only on those before it.
The order is not the order in which the update is written:
`(y'=x')&(x'=1)` is the same as `(x'=1)&(y'=x')`.

PRISM checks the weights when it builds the model and reports an error if they are invalid
(see "[Probability/rate checks](../ConfiguringPRISM/OtherOptions.md#probabilityrate-checks)" for how to change these checks).

## Commands and modules

The transitions that can occur in a state $s$ of a model are defined by a multiset of **action-update** pairs $(a,u)$.
The action label $a$ is optional and can be omitted, which we denote by writing $a=\tau$ for the empty action label.
The way in which these action-update pairs are then combined to form transitions depends on the model type
(notably, whether or not the model exhibits nondeterminism).

The available action-update pairs for a PRISM model are defined by one or more **commands**, often spread across several **modules**.
A module $M_i$ has a multiset of commands $C(M_i)$,
where each command is a triple $(a,g,u)$ comprising an (optional) action label $a$, a guard $g$ and an update $u$.

```prism
[a] g -> u;
```

with `[]` denoting the absence of an action label, i.e., $a=\tau$.
The command is **enabled** in a state $s$ if its guard evaluates to true: $s\models g$.
So each module potentially has multiple enabled commands in each state $s$.
The semantics of module $M_i$ in state $s$ is the multiset of action-update pairs $(a,u)$ for all its enabled commands:

$$\llbracket M_i \rrbracket_s = \{\!\{ (a,u) \mid (a,g,u) \in C(M_i) \text{ and } s \models g \}\!\}$$

This is a multiset, with one element for each enabled command,
so that two identical commands give two (identical) choices,
which matters for DTMCs and CTMCs (see the "[Transition semantics](#transition-semantics)" section below).

Note that the semantics of a module remains **symbolic**, in that it is given in terms of updates $u$
rather than the semantics $\llbracket u \rrbracket_s$ of those updates.
This is because, when modules synchronise, their updates are combined into a single update
(see "[Parallel composition](#parallel-composition)" below), and it is this combined update that is then evaluated.

In the case of a PRISM model $\mathcal{P}$ with a single module $M_1$, the semantics $\llbracket \mathcal{P} \rrbracket_s = \llbracket M_1 \rrbracket_s$
suffices to define the transitions of the model in state $s$.
This is described in the "[Transition semantics](#transition-semantics)" section below.

## Parallel composition

More generally, a PRISM model $\mathcal{P}$ comprises several modules $M_1, \ldots, M_m$.
In state $s$, the commands that are available across these modules depend on their **parallel composition**
$\mathcal{P} = M_1 \parallel \dots \parallel M_m$
(because some of these commands may execute simultaneously through [synchronisation](../ThePRISMLanguage/CompositionAndSynchronisation.md#synchronisation) between modules).

The default composition is for modules to synchronise on their common actions.
For this, we need to know the **alphabet** $A(M_i)$ of each module $M_i$,
which is the set of action labels that appear in its commands:

$$A(M_i) = \{a \mid (a,g,u) \in C(M_i) \text{ and } a\neq\tau \}$$

An action $a\neq\tau$ synchronises all the modules whose alphabets contain it, i.e., those whose indices are in the set:

$$I(a) = \{ i \mid a\in A(M_i) \}$$

An $a$-labelled transition can only occur if there is an $a$-labelled update $u_i$ for every module $M_i$ with $i\in I(a)$,
and these are combined into a single update using `&`, written $\mathop{\&}\nolimits_{i\in I(a)}u_i$.
If $I(a)$ contains just one module, that module performs action $a$ on its own.
Unlabelled ($\tau$) commands never synchronise, so each module performs them independently.

The combined semantics $\llbracket \mathcal{P} \rrbracket_s$ for $\mathcal{P} = M_1 \parallel \dots \parallel M_m$ is therefore given by the following rules:

$$
\frac{(a,u_i)\in\llbracket M_i \rrbracket_s \text{ for each } i\in I(a) \qquad a\neq\tau}
{(a,\mathop{\&}\nolimits_{i\in I(a)}u_i) \in \llbracket \mathcal{P} \rrbracket_s}
\qquad\qquad
\frac{(\tau,u_i)\in\llbracket M_i \rrbracket_s}
{(\tau,u_i) \in \llbracket \mathcal{P} \rrbracket_s}
$$

As for modules, $\llbracket \mathcal{P} \rrbracket_s$ is a multiset: each combination of commands gives a separate element.

The semantics of a combined update is as defined [above](#semantics-of-updates).
For the updates $u$ and $v$ of two modules, it is the product of their individual semantics:
$\llbracket u\,\&\,v\rrbracket_s=\llbracket u\rrbracket^{X}_s\otimes\llbracket v\rrbracket^{V\setminus X}_s$ where $X=\mathit{asg}(u)$.
If $u$ and $v$ are weighted sums $p_1{:}u_1 + \dots + p_n{:}u_n$ and $q_1{:}v_1 + \dots + q_l{:}v_l$,
this is equivalent to a sum with a term $(p_i\cdot q_j) : (u_i \,\&\, v_j)$ for each pair of their terms.
So probabilities are multiplied and, in CTMCs, so are rates
(which is why it is common to make all but one of the modules [*passive*](../ThePRISMLanguage/CompositionAndSynchronisation.md#composition-ctmcs), with rate 1).
The two updates are independent, unless one refers to [primed variables](../ThePRISMLanguage/CompositionAndSynchronisation.md#synchronisation-primed) that the other assigns.
They must assign disjoint sets of variables, as `&` requires:
it is an error if, in a reachable state, two synchronising commands assign the same [global variable](../ThePRISMLanguage/CompositionAndSynchronisation.md#global-variables).
Since $\otimes$ is associative and commutative, the order in which updates are combined does not matter.

PRISM also allows the parallel composition of modules to be defined in more complex ways, using the `system ... endsystem` construct:
see "[System composition](#system-composition)" below.

<a name="transition-semantics"></a>
## Transition semantics

As described above, regardless of whether a PRISM model $\mathcal{P}$ comprises a single module ($\mathcal{P}=M_1$),
several modules ($\mathcal{P}=M_1 \parallel \dots \parallel M_m$) or a [system expression](#system-composition) (described below),
the transitions that can occur in a state $s$ are defined by a multiset $\llbracket \mathcal{P} \rrbracket_s$ of action-update pairs $(a,u)$.
The case where $\llbracket \mathcal{P} \rrbracket_s$ is empty (a [deadlock](#deadlocks) state) is discussed below.

The way in which these action-update pairs are then combined to form transitions depends on the model type.
We describe the core model types (MDPs and Markov chains) here, and the other model types in later sections.

In an **MDP**, there is a *nondeterministic* choice between the action-update pairs in $\llbracket \mathcal{P} \rrbracket_s$.
If, for each action $a$, $\llbracket \mathcal{P} \rrbracket_s$ contains at most one $a$-labelled pair, then:

$$
P(s,a)=
\begin{cases}
\llbracket u \rrbracket_s  & \text{if there is some }(a,u) \in \llbracket \mathcal{P} \rrbracket_s ,\\
\text{undefined} & \text{otherwise.}
\end{cases}
$$

PRISM does not check this for MDPs (only for POMDPs), so in general it treats an MDP as a PA.

A **PA** generalises an MDP by not requiring unique actions,
and instead associating each state with a set of action-distribution pairs:

$$
P(s)=
\{(a,\llbracket u \rrbracket_s) \mid (a,u) \in \llbracket \mathcal{P} \rrbracket_s\}.
$$

For a **DTMC**, there is a uniform probabilistic choice between the elements of $\llbracket \mathcal{P} \rrbracket_s$:

$$
P(s,a,s')=\frac{1}{|\llbracket \mathcal{P} \rrbracket_s|}\sum_{u:\,(a,u)\in \llbracket \mathcal{P} \rrbracket_s} \llbracket u \rrbracket_s(s') \ \text{ and } \ P(s,s')=\sum_{a\in A} P(s,a,s')
$$

where $|\llbracket \mathcal{P} \rrbracket_s|$ and the sum count each element as often as it occurs in the multiset.
This is a single uniform choice over all enabled commands (after synchronisation), whichever modules they come from.
For example, if one module has two enabled unlabelled commands and another has one,
each of the three is chosen with probability $\frac{1}{3}$.

For a **CTMC**, the rates are just summed:

$$
R(s,a,s')=\sum_{u:\,(a,u)\in \llbracket \mathcal{P} \rrbracket_s} \llbracket u \rrbracket_s(s') \ \text{ and } \ R(s,s')=\sum_{a\in A} R(s,a,s')
$$

where, again, the sum counts each element as often as it occurs.
For example, a CTMC module containing the command `[] true -> 1:(x'=x+1);` twice has a rate of 2 for this transition.
A self-loop (a transition from $s$ to $s$) does not change how the CTMC evolves over time,
since the state stays the same, but it does count as a transition for [transition rewards](#rewards).

## Initial states

The **initial state** $\underline{s}$ of a model (for any of the types above)
is given by the initial values provided in variable declarations

```prism
v : type init init_val;
```

using the [default value](../ThePRISMLanguage/Variables.md#variable-declarations) where one is omitted.
Alternatively, an **initial state set** $\underline{S}$ can be specified using

```prism
init init_pred endinit
```

with a Boolean-valued expression $\mathit{init\_pred}$ over the model's variables:
$\underline{S} = \{s\in S\mid s\models \mathit{init\_pred}\}$.

The initial state (or states) define the **reachable state space** of the model,
which is the part of the model that PRISM normally explores and analyses.
This is the set of states reachable from an initial state by a finite sequence of transitions with positive probability (or rate).
The model built by PRISM has just these states: in the definitions of the models in "[Preliminaries](#preliminaries)",
$S$ is the set of reachable states, and the conditions there (e.g., that the probabilities from each state sum to one)
only apply to them.

## Labels

A **label** is PRISM's terminology for what are often called **atomic propositions** in the model checking literature,
used to identify states that have some property of interest.
A model can contain several labels, declared with

```prism
label "name" = e;
```

where `e` is a Boolean expression over the model's variables,
indicating that states $\{s\mid s\models e\}$ are labelled with $\mathit{name}$.

$AP$ is the set of all label names, and the **labelling function** $L:S\to 2^{AP}$ maps states to their labels.

The built-in `"init"` label denotes initial states, and the built-in `"deadlock"` has the meaning given below.

## Rewards

PRISM models can define one or more **reward structures**,
which annotate states and transitions with numeric values.
In general, a reward structure $r$ comprises both **state rewards** and **transition rewards**.
For all models, we write $r_S:S\to \mathbb{R}$ for the state rewards.
Transition rewards vary between model types,
and come in two types: **state-action rewards** $r_{SA}:S\times A\to \mathbb{R}$
and **state-action-state rewards** $r_{SAS}:S\times A\times S\to \mathbb{R}$.
For Markov chains, we just use the reward $r_{SAS}(s,a,s')$
for taking an $a$-labelled transition from $s$ to $s'$.
For models with nondeterminism, such as MDPs and their extensions (which we call *MDP-like* here),
transition rewards can be defined in two parts:
$r_{SA}(s,a)$ for the choice of action $a$ in state $s$, and
$r_{SAS}(s,a,s')$ for the transition to state $s'$ after that choice.

A reward structure definition is of the form:

```prism
rewards "rew"
  g_1 : sr_1;
  ...
  g_n : sr_n;
  [a_1] h_1 : tr_1;
  ...
  [a_m] h_m : tr_m;
endrewards
```

The name `"rew"` is optional. There are zero or more **state reward** items `g_i : sr_i;`
and zero or more **transition reward** items `[a_j] h_j : tr_j;`,
in any order.
The guards `g_i` and `h_j` are Boolean expressions, the rewards `sr_i` and `tr_j` are numeric expressions,
and each `a_j` is an action label, or empty (written `[]`), which denotes $\tau$.
In state rewards, these expressions are evaluated in the current state $s$.
In transition rewards, they are evaluated for a transition from a source state $s$ to a target state $s'$:
as for [updates](#updates), $\llbracket e\rrbracket_{s,s'}$ is the value of an expression $e$
in which unprimed variables refer to $s$ and [primed variables](../ThePRISMLanguage/CostsAndRewards.md#successor-state) to $s'$.
If $e$ has no primed variables, this is just $\llbracket e\rrbracket_s$.

For all models, the state reward of a state $s$ is the sum of the rewards of all the state items whose guards are true in $s$:

$$
r_S(s)=\sum_{i:\,s\models g_i}\llbracket sr_i\rrbracket_s
$$

For Markov chains, the transition reward of an $a$-labelled transition from $s$ to $s'$
is the sum of the rewards of all the matching transition items:

$$
r_{SAS}(s,a,s')=\sum_{j:\,a_j=a,\ \llbracket h_j\rrbracket_{s,s'}=\mathrm{true}}\llbracket tr_j\rrbracket_{s,s'}
$$

For MDP-like models, the transition items `[a_j] h_j : tr_j` are split into two sets:
the state-action-state items, which contain primed variables (in `h_j` or `tr_j`),
and the state-action items, which do not.
Writing $J_{SAS}$ and $J_{SA}$ for the indices of these two sets,
we define the corresponding rewards as:

$$
r_{SA}(s,a)=\sum_{j\in J_{SA}:\,a_j=a,\ s\models h_j}\llbracket tr_j\rrbracket_s
$$

$$
r_{SAS}(s,a,s')=\sum_{j\in J_{SAS}:\,a_j=a,\ \llbracket h_j\rrbracket_{s,s'}=\mathrm{true}}\llbracket tr_j\rrbracket_{s,s'}
$$

In transition rewards, the action $a$ is that of the composed model, i.e., of an element $(a,u)$ of $\llbracket \mathcal{P} \rrbracket_s$.
So, when modules synchronise on $a$, the reward is given once, for the combined transition, not once per module.
With a [`system ... endsystem`](#system-composition) construct, $a$ is the action after any hiding and renaming:
for example, a reward item `[]` applies to transitions whose action is hidden.

In each reachable state $s$, the values $\llbracket sr_i\rrbracket_s$ of the state rewards whose guards are true
must be finite. So must the values $\llbracket tr_j\rrbracket_{s,s'}$
of the transition rewards whose guards are true, for each transition from $s$ to $s'$ with action $a_j$.

How rewards are accumulated depends on the model type:

- In a DTMC, state reward $r_S(s)$ is incurred at each step from $s$,
  and transition reward $r_{SAS}(s,a,s')$ is incurred each time an $a$-labelled transition from $s$ to $s'$ is taken.
- In a CTMC, $r_S(s)$ is a *rate*, accumulated for as long as the model stays in $s$,
  and $r_{SAS}(s,a,s')$ is incurred each time an $a$-labelled transition from $s$ to $s'$ occurs.
- In an MDP (or MDP-like model), state reward $r_S(s)$ is incurred at each step from $s$,
  and transition rewards $r_{SA}(s,a)$ and $r_{SAS}(s,a,s')$ are both incurred
  each time a choice with action $a$ in state $s$ is taken and leads to $s'$.

How these are used in particular properties, e.g., cumulative or reachability rewards,
is described in "[Reward-based properties](../PropertySpecification/Reward-basedProperties.md)".

<a name="deadlocks"></a>
## Deadlocks

A reachable state with no outgoing transitions is a **deadlock**.
A command whose update leaves the state unchanged still gives a transition
and is therefore not a deadlock.

By default PRISM fixes each reachable deadlock during model construction,
by adding an unlabelled self-loop: with probability 1 (or the interval $[1,1]$ in an interval model)
in a discrete-time model, with rate 1 in a CTMC, and with no probability in an LTS.
In a PTA, a location with no transitions is instead a possible **timelock** (see "[Real-time models](#real-time-models)"). The built-in label `"deadlock"`
identifies the states that were deadlocked *before* this repair. No transition
reward is assigned to an inserted loop. State rewards continue to apply.
A self-loop leaves the state absorbing, as it was before,
so it does not change the probability of being in, or reaching, any state.
With `-nofixdl`, a reachable deadlock instead causes a model-building error.
The [model-building guide](../RunningPRISM/LoadingAndBuildingAModel.md#deadlocks)
explains these options.

## Real-time models

The [real-time](../ModelTypes/Real-timeModels.md) models supported by PRISM
represent the elapse of time using **clocks**, which are non-negative real-valued variables.
In particular, adding clocks to an MDP gives a **probabilistic timed automaton** (PTA).

The clocks of a model are a subset $V^\mathit{clock}\subseteq V$ of its variables (those of type `clock`).
We write $\mathit{CC}(V^\mathit{clock})$ for the set of [clock constraints](PRISMLanguageSyntax.md#clocks)
over $V^\mathit{clock}$ in which any other variables have been replaced by values.
We describe here how a PRISM model defines a PTA;
for the semantics of a PTA itself, see the [property semantics](PRISMPropertySemantics.md#real-time-models)
and [[KNSW07](References.md#KNSW07)].

A PTA is a tuple $\mathcal{M}=(S,\underline{s},V^\mathit{clock},A,\mathit{inv},\mathit{enab},P)$ where:

- $S$ is a finite set of **locations** and $\underline{s}\in S$ is an initial location
- $V^\mathit{clock}$ is a finite set of clocks
- $A$ is a finite set of actions
- $\mathit{inv}:S\to\mathit{CC}(V^\mathit{clock})$ is an **invariant** condition
- $\mathit{enab}:S\times A\to\mathit{CC}(V^\mathit{clock})$ is an **enabling** condition
- $P:S\times A\to\mathrm{Dist}(2^{V^\mathit{clock}}\times S)$ is a (partial) probabilistic transition function

So, $S$, $\underline{s}$ and $A$ are essentially the same as for an MDP,
but we call the states **locations**, as is the convention for (probabilistic) timed automata.
We write $V^\mathit{loc} = V\setminus V^\mathit{clock}$ for the location (i.e., non-clock) variables of the model.
Then $S=\prod_{v\in V^\mathit{loc}}D_v$ and $\underline{s}$ is defined in the usual way.
The initial value of a clock variable is assumed to be zero, and is not specified in its variable declaration.

The **invariant** $\mathit{inv}(s)$ of a location $s$ is a clock constraint that must hold for time to elapse in $s$.
In a PRISM model, each module $M_i$ can specify an invariant (`true` if omitted),
given as an expression $\mathit{inv}_i$ over both location and clock variables.
This is required to reduce to a clock constraint $\llbracket \mathit{inv}_i\rrbracket_s\in\mathit{CC}(V^\mathit{clock})$ when evaluated in location $s$.
Then $\mathit{inv}(s)$ is the conjunction of $\llbracket \mathit{inv}_i\rrbracket_s$ for the invariants $\mathit{inv}_i$ of all modules.
For example, the invariant `(l=0 => x<=2) & (l=2 => x<=3)` reduces to $x\leq 2$ in a location where `l` is 0,
and to true where `l` is 1.

The **enabling** condition $\mathit{enab}(s,a)$ of an action $a$ in location $s$ is a clock constraint that must hold for $a$ to be enabled in $s$.
The probabilistic transition function $P(s,a)$ gives, like an MDP, the probabilistic outcome of taking action $a$ in location $s$,
but as a distribution over pairs $(Y,s')$ of a set of clocks $Y\subseteq V^\mathit{clock}$ to be reset and a target location $s'$.

The semantics $\llbracket\mathcal{P}\rrbracket_s$ of a PTA PRISM model $\mathcal{P}$
(comprising one or more modules composed in parallel)
is defined in essentially the same way as for an MDP:
we derive a multiset of action-update pairs $(a,u)$ and then combine these to get the transitions in $s$.
However, we also need to construct the enabling conditions,
which are included within the guards of commands.
So, instead of action-update pairs, we use triples $(a,\zeta,u)$, which also store an enabling condition $\zeta$:
the clock constraint that the command's guard reduces to.
Like an invariant, the guard $g$ of a command is required to reduce to a clock constraint
$\llbracket g\rrbracket_s\in\mathit{CC}(V^\mathit{clock})$ in location $s$.
These requirements apply in every reachable location.

The semantics of module $M_i$ in location $s$ is the multiset of triples for the commands whose guards are not false in $s$:

$$\llbracket M_i \rrbracket_s = \{\!\{ (a,\llbracket g\rrbracket_s,u) \mid (a,g,u) \in C(M_i) \text{ and } \llbracket g\rrbracket_s\neq\mathrm{false} \}\!\}$$

[Parallel composition](#parallel-composition) is as described above,
with the enabling conditions of synchronising commands combined by conjunction.
The semantics $\llbracket u \rrbracket_s$ of an update $u$ is also as described [above](#updates),
except that it is a distribution over pairs $(Y,s')$,
where $s'$ gives the new values of the location variables and $Y$ is the set of clocks that are reset.
So, in the definition of $\llbracket u\rrbracket^X_s$, an assignment to a clock $x$ requires that $x\in Y$,
and a clock in $X$ is unchanged if $x\not\in Y$.
Then, if for each action $a$, $\llbracket \mathcal{P} \rrbracket_s$ contains at most one $a$-labelled triple:

$$
\mathit{enab}(s,a)=
\begin{cases}
\zeta & \text{if there is some }(a,\zeta,u) \in \llbracket \mathcal{P} \rrbracket_s ,\\
\mathrm{false} & \text{otherwise.}
\end{cases}
$$

$$
P(s,a)=
\begin{cases}
\llbracket u \rrbracket_s & \text{if there is some }(a,\zeta,u) \in \llbracket \mathcal{P} \rrbracket_s ,\\
\text{undefined} & \text{otherwise.}
\end{cases}
$$

PRISM generalises this definition in two ways:

- as for MDPs (see "[Transition semantics](#transition-semantics)"), PRISM does not check that actions are unique,
  so in general $\mathit{enab}$ and $P$ are replaced by a set of **edges** $(a,\zeta,\llbracket u \rrbracket_s)$
  for each location $s$, one for each element $(a,\zeta,u)$ of $\llbracket \mathcal{P} \rrbracket_s$
- clocks can be reset to any non-negative integer, not just 0,
  so $Y$ is replaced by a partial function $r$ from $V^\mathit{clock}$ to $\mathbb{N}$
  giving the new values of the clocks that are reset: a clock assignment `(x'=c)` sets $r(x)=c$

For PTAs, the **labelling function** $L:S\to 2^{AP}$ is defined on locations.
The **rewards** cannot depend on clocks; state rewards accrue as time passes.
PRISM requires the model to have no timelocks and assumes it is well formed
(the targets of transitions satisfy their invariants) and non-Zeno:
see the [PTA guide](../ModelTypes/Real-timeModels.md#modelling) for details,
and for the checks and engine-dependent restrictions.

## Partially observable models

POMDPs are a generalisation of MDPs in which the current state is not fully visible to a strategy.
Instead, it may use only the history of **observations** and of the actions it has taken, not the states.

A POMDP is a tuple $\mathcal{M}=(S,\underline{s},A,P,Z,O)$ where $(S,\underline{s},A,P)$ is an MDP and:

- $Z$ is a set of **observations**
- $O:S\to Z$ is an **observation function** such that $O(s)=O(s')$ implies $A(s)=A(s')$ for all $s,s'\in S$

In a [POMDP](../ModelTypes/PartiallyObservableModels.md) specified in PRISM,
the MDP part $(S,\underline{s},A,P)$ is defined as described above.
Observations are defined by **observables**, in the same way that states are defined by variables.
We write $\mathit{Obs}$ for the set of observables of the model.
Each observable $o\in\mathit{Obs}$ has a name, a defining expression $e_o$ and a domain $D_o$,
and is declared in one of two ways (see the [syntax reference](PRISMLanguageSyntax.md#model)):

- each variable $v$ listed in an `observables ... endobservables` block is an observable named `"v"`,
  with $e_o=v$ and $D_o=D_v$;
- `observable "o" = e;` is an observable named `"o"`, with $e_o=e$,
  and $D_o$ the set of values of the type of $e$.

An **observation** $z$ is a valuation assigning each $o\in\mathit{Obs}$ a value $z(o)\in D_o$.
The set of all observations and the observation function are:

$$Z=\prod_{o\in\mathit{Obs}}D_o \qquad\qquad O(s)(o)=\llbracket e_o\rrbracket_s \text{ for all } o\in\mathit{Obs}$$

So two states have the same observation if they agree on the values of all observables.
A variable is **observable** if it is an observable (listed in `observables`, or defined as `observable "o" = v;`),
and **unobservable** otherwise,
but an observable expression such as `observable "pos" = l>0;` can also reveal partial information about unobservable variables.

The condition on $O$ in the definition means that states with the same observation must have the same available actions.
Restrictions on initial states and on properties are described in the
[POMDP guide](../ModelTypes/PartiallyObservableModels.md#properties).

A [POPTA](../ModelTypes/PartiallyObservableModels.md#poptas) combines a [PTA](#real-time-models)
with a POMDP-style observation function, defined by observables in the same way.
All clocks must be observable, so the clock values are always visible to a strategy.
The modelling and analysis restrictions for POPTAs are described in the linked guides.

## Uncertain models

In an [uncertain](../ModelTypes/UncertainModels.md) model, transition probabilities are not known exactly.
PRISM uses **intervals** to represent this uncertainty, yielding an interval DTMC (IDTMC) or interval MDP (IMDP).

An IDTMC is a tuple $\mathcal{M}=(S,\underline{s},\check{P},\hat{P})$ where:

- $\check{P},\hat{P}:S\times S\to[0,1]$ give lower and upper bounds on the transition probabilities,
  such that $\check{P}(s,s')\leq\hat{P}(s,s')$ for all $s,s'\in S$ and
  $\sum_{s'\in S}\check{P}(s,s')\leq 1\leq\sum_{s'\in S}\hat{P}(s,s')$ for all $s\in S$

An IMDP is a tuple $\mathcal{M}=(S,\underline{s},A,\check{P},\hat{P})$ where:

- $\check{P},\hat{P}:S\times A\times S\to[0,1]$ are partial functions giving lower and upper bounds on the transition probabilities,
  satisfying the same conditions for each state $s$ and each action $a\in A(s)$ available in $s$,
  where $A(s)$ is now the set of actions $a$ for which $\check{P}(s,a,\cdot)$ and $\hat{P}(s,a,\cdot)$ are defined

The bounds for state $s$ and action $a$ (or just state $s$, omitting $a$, for an IDTMC) define a set of distributions over successor states:

$$
\{\, \mu\in\mathrm{Dist}(S) \mid \check{P}(s,a,s')\leq\mu(s')\leq\hat{P}(s,a,s') \text{ for all } s'\in S \,\}
$$

How a distribution is chosen from this set (in the best or worst case) when checking properties
is described in the [uncertain models guide](../ModelTypes/UncertainModels.md#properties)
and the [property semantics](PRISMPropertySemantics.md#uncertain-models).

In a PRISM model, some weights in updates are closed intervals $[\ell,h]$ instead of probabilities,
and a probability $p$ is treated as the interval $[p,p]$.
So an update $u$ no longer gives a single distribution for each state $s$, but a set $\llbracket u\rrbracket_s$ of them.
Without primed variables, this is defined by the same recursion over whole functions as [above](#updates-without-primed-variables),
except that $\llbracket u\rrbracket^X_s$ is now a set of functions,
and $\llbracket e\rrbracket_s$ is the set of distributions that a value $e$ can represent.
There is one function for each way of choosing from the sets for the parts of an update:

$$
\begin{aligned}
\llbracket v'=e\rrbracket^X_s &= \{\, [v\mapsto\mu]\otimes\mathbf{1}_{X\setminus\{v\}} \mid \mu\in\llbracket e\rrbracket_s \,\}\\
\llbracket u_1\,\&\,u_2\rrbracket^X_s &= \{\, f_1\otimes f_2 \mid f_1\in\llbracket u_1\rrbracket^{X_1}_s,\ f_2\in\llbracket u_2\rrbracket^{X\setminus X_1}_s \,\} \quad\text{where }X_1=\mathit{asg}(u_1)\\
\llbracket [\ell_1,h_1]{:}u_1+\dots+[\ell_n,h_n]{:}u_n\rrbracket^X_s &= \textstyle\big\{\, \sum_{i=1}^{n} p_i\cdot f_i \,\mid\, \llbracket\ell_i\rrbracket_s\leq p_i\leq\llbracket h_i\rrbracket_s,\ \sum_{i=1}^{n}p_i=1,\ f_i\in\llbracket u_i\rrbracket^X_s \,\big\}
\end{aligned}
$$

and similarly for tuple assignments; `true` gives just the set $\{\mathbf{1}_X\}$, and `? :` is as before.
So the probabilities in the two sides of a product, such as the updates of two synchronising modules, are chosen independently.

With primed variables, the parts of an update are evaluated using the new values in each target state, as [above](#semantics-of-updates),
but the choice of probabilities is the same for all target states.
The exception is when the weights of a sum (or of a distribution in a value) themselves refer to primed variables:
then the probabilities $p_i$ are chosen separately for each combination of values of those variables.
For example, in `(x' = 0.5:0 + 0.5:1) & ([0.1+0.2*x',0.3+0.2*x']:(y'=0) + [0.4,0.9]:(y'=1))`,
there is one choice for when the new value of `x` is 0, and another for when it is 1.

PRISM does not represent this set exactly. Instead, it uses a pair of functions
$\llbracket u \rrbracket^\ell_s$ and $\llbracket u \rrbracket^h_s$,
giving lower and upper bounds for each target state $s'$.
Each is defined in the same way as for a single distribution,
using the lower bound $\ell$ of every weight (including those in distributions) for $\llbracket u \rrbracket^\ell_s$,
and the upper bound $h$ for $\llbracket u \rrbracket^h_s$.
So the bounds are added when several terms of a sum lead to the same successor,
and multiplied in products and for nested weights.
For example, for a sum $u = [\ell_1,h_1]{:}u_1 + \dots + [\ell_n,h_n]{:}u_n$ in which each $u_i$ leads to a single state $s[u_i]$:

$$
\llbracket u \rrbracket^\ell_s(s') = \sum_{i:\,s[u_i]=s'} \llbracket \ell_i \rrbracket_s
\qquad\qquad
\llbracket u \rrbracket^h_s(s') = \sum_{i:\,s[u_i]=s'} \llbracket h_i \rrbracket_s
$$

In this case, the distributions within these bounds are exactly those in $\llbracket u\rrbracket_s$.

For an update of a command enabled in a reachable state $s$,
the [conditions on weights](#conditions-on-updates) are replaced by the following,
for each weighted sum and each distribution that is used, with weights $[\ell_1,h_1],\dots,[\ell_n,h_n]$:

- the bounds are non-negative and finite, with $\ell_i\leq h_i$ for each $i$
- the bounds admit at least one distribution: $\sum_i \ell_i \leq 1 \leq \sum_i h_i$

Since a probability is at most 1, the upper bounds of the model are capped at 1: below, we write
$\min(1,\llbracket u \rrbracket^h_s)$ for the function mapping each $s'$ to $\min(1,\llbracket u \rrbracket^h_s(s'))$.

For a product, the bounds are $\llbracket u_1\rrbracket^{\ell}_s\otimes\llbracket u_2\rrbracket^{\ell}_s$
and $\llbracket u_1\rrbracket^{h}_s\otimes\llbracket u_2\rrbracket^{h}_s$ (each with the scopes above).
Every distribution in $\llbracket u\rrbracket_s$ lies within them but, in general, so do others,
so the bounds over-approximate independent uncertainty.
For example, if `x` and `y` are both initially 0, the update:

```prism
([0.4,0.6]:(x'=0) + [0.4,0.6]:(x'=1)) & ([0.4,0.6]:(y'=0) + [0.4,0.6]:(y'=1))
```

gives the bounds $[0.16,0.36]$ for each of the four target states. These allow, for states
$(0,0)$, $(0,1)$, $(1,0)$ and $(1,1)$, the probabilities:

- $0.34, 0.16, 0.16, 0.34$, where the new values of `x` and `y` are correlated;
- $0.36, 0.32, 0.16, 0.16$, where `x` is 0 with probability $0.68$, which is outside its own interval.

The same applies to intervals nested within other weights.

For an IMDP, as for an [MDP](#transition-semantics), if for each action $a$,
$\llbracket \mathcal{P} \rrbracket_s$ contains at most one $a$-labelled pair $(a,u)$, then
$\check{P}(s,a)=\llbracket u \rrbracket^\ell_s$ and $\hat{P}(s,a)=\min(1,\llbracket u \rrbracket^h_s)$,
and these are undefined if there is no such pair.
PRISM does not check that actions are unique, so in general each element of $\llbracket \mathcal{P} \rrbracket_s$
is a separate choice, with its own bounds.

For an IDTMC, each reachable state $s$ must have at most one element $(a,u)$ in $\llbracket \mathcal{P} \rrbracket_s$,
i.e., at most one command enabled (after synchronisation).
Then $\check{P}(s,\cdot)=\llbracket u \rrbracket^\ell_s$ and $\hat{P}(s,\cdot)=\min(1,\llbracket u \rrbracket^h_s)$.

Intervals can also be used in POMDPs, giving an **interval POMDP** (IPOMDP),
which is a tuple $\mathcal{M}=(S,\underline{s},A,\check{P},\hat{P},Z,O)$
where $(S,\underline{s},A,\check{P},\hat{P})$ is an IMDP and $Z$ and $O$ are as for a [POMDP](#partially-observable-models),
including the condition that states with the same observation have the same available actions.
A PRISM model defines these in the same way as for IMDPs and POMDPs.

## Non-probabilistic models

A [labelled transition system](../ModelTypes/Non-probabilisticModels.md) (LTS) is a tuple $\mathcal{M}=(S,\underline{s},A,T)$ where:

- $T \subseteq S\times A\times S$ is a transition relation

A PRISM model is an LTS if it has no model type keyword and none of its updates has a weight or distribution
(see "[PRISM models](#prism-models)").
Then each update $u$ has exactly one successor in each state,
the only state $s'$ with $\llbracket u \rrbracket_s(s')=1$, and the transitions are:

$$
T = \{(s,a,s') \mid s\in S,\ (a,u) \in \llbracket \mathcal{P} \rrbracket_s \text{ and } \llbracket u \rrbracket_s(s')=1 \}
$$

So an LTS is like an MDP in which every choice has a single successor, with no probability.
The same model with the `mdp` keyword is an MDP, with a probability of 1 for each choice.

## System composition

By default, the modules of a model are combined using the parallel composition
$M_1 \parallel \dots \parallel M_m$ described in the "[Parallel composition](#parallel-composition)" section.
Alternatively, the model can include a
[`system ... endsystem`](../ThePRISMLanguage/CompositionAndSynchronisation.md#process-algebra-operators) construct,
containing a **system expression** that specifies how the modules are combined.
In this case, the PRISM model $\mathcal{P}$ is given by that expression.
System expressions take the following forms, where $M_i$ is a module,
$\mathcal{P}_1$ and $\mathcal{P}_2$ are system expressions, and $B$ and $H$ are sets of actions:

- $M_i$: a module
- $\mathcal{P}_1 \parallel \mathcal{P}_2$, written `M1 || M2`: **alphabetised** parallel composition
- $\mathcal{P}_1 \,|||\, \mathcal{P}_2$, written `M1 ||| M2`: **asynchronous** (interleaved) parallel composition
- $\mathcal{P}_1 \,|[B]|\, \mathcal{P}_2$, written `M1 |[a,b,...]| M2`: **generalised** parallel composition, with $B=\{a,b,\dots\}$
- $\mathcal{P} / H$, written `M / {a,b,...}`: **hiding**, with $H=\{a,b,\dots\}$
- $\mathcal{P}\{\rho\}$, written `M {a<-b,c<-d,...}`: action **renaming**

Each module of the model appears exactly once in its system expression
(as required by the [syntax](PRISMLanguageSyntax.md#system)).
If the model has several, named, `system` blocks, which can refer to each other,
these references are expanded first, and $\mathcal{P}$ is the expression of the block
that the [syntax reference](PRISMLanguageSyntax.md#system) identifies as defining the model.

The semantics $\llbracket \mathcal{P} \rrbracket_s$ of a system expression $\mathcal{P}$ in state $s$ is, like that of a module,
a multiset of action-update pairs $(a,u)$.
It is defined recursively, starting from the semantics $\llbracket M_i \rrbracket_s$ of each module,
as described in "[Commands and modules](#commands-and-modules)" above.
As in the "[Parallel composition](#parallel-composition)" section above,
the semantics of a system expression remains symbolic: it describes how updates are combined.
The resulting multiset of action-update pairs is then interpreted according to the model type, as described in "[Transition semantics](#transition-semantics)" above.
This means that the semantics of a system expression defined here is independent of the model type.

We first need the **alphabet** $A(\mathcal{P})$ of each system expression, which is also defined recursively:

$$
\begin{aligned}
A(\mathcal{P}_1 \parallel \mathcal{P}_2) = A(\mathcal{P}_1 \,|||\, \mathcal{P}_2) = A(\mathcal{P}_1 \,|[B]|\, \mathcal{P}_2) &= A(\mathcal{P}_1) \cup A(\mathcal{P}_2)\\
A(\mathcal{P} / H) &= A(\mathcal{P}) \setminus H\\
A(\mathcal{P} \{\rho\}) &= \{\rho(a) \mid a \in A(\mathcal{P})\}
\end{aligned}
$$

where, for a renaming $\rho$ such as `{a<-b,c<-d}`, $\rho(a)$ is the new name of action $a$,
and $\rho(a)=a$ for any action that is not renamed, including $\tau$.
Alphabets are syntactic: they include the actions of commands that are never enabled.

**Generalised parallel composition** $\mathcal{P}_1\,|[B]|\,\mathcal{P}_2$ synchronises on the actions in the set $B$.
An action in $B$ can only occur if both $\mathcal{P}_1$ and $\mathcal{P}_2$ can perform it,
and the two updates are combined using `&`.
Other actions, including the empty action $\tau$, which is never in $B$, are performed by either side independently:

$$
\frac{(a,u_1)\in\llbracket \mathcal{P}_1 \rrbracket_s \qquad (a,u_2)\in \llbracket \mathcal{P}_2 \rrbracket_s\qquad a\in B}
{(a,u_1\,\&\,u_2) \in \llbracket \mathcal{P}_1 \,|[B]|\, \mathcal{P}_2 \rrbracket_s}
$$

$$
\frac{(a,u_1)\in\llbracket \mathcal{P}_1 \rrbracket_s \qquad a\not\in B}
{(a,u_1) \in \llbracket \mathcal{P}_1 \,|[B]|\, \mathcal{P}_2 \rrbracket_s}
\qquad
\frac{(a,u_2)\in\llbracket \mathcal{P}_2 \rrbracket_s \qquad a\not\in B}
{(a,u_2) \in \llbracket \mathcal{P}_1 \,|[B]|\, \mathcal{P}_2 \rrbracket_s}
$$

So, if $\mathcal{P}_2$ cannot perform an action $a\in B$, for example because $a\not\in A(\mathcal{P}_2)$,
then $\mathcal{P}_1$ cannot perform it either.

The other two parallel operators are special cases.
**Alphabetised parallel composition** synchronises on the actions that both sides use,
and **asynchronous parallel composition** synchronises on none:

$$
\mathcal{P}_1 \parallel \mathcal{P}_2 = \mathcal{P}_1 \,|[A(\mathcal{P}_1)\cap A(\mathcal{P}_2)]|\, \mathcal{P}_2
\qquad\qquad
\mathcal{P}_1 \,|||\, \mathcal{P}_2 = \mathcal{P}_1 \,|[\varnothing]|\, \mathcal{P}_2
$$

Both are associative.
The default composition $M_1 \parallel \dots \parallel M_m$ is the same as nested binary `||`:
each action $a$ synchronises all the modules $M_i$ with $i\in I(a)$, as described above.

**Hiding** $\mathcal{P}/H$ replaces the actions in the set $H$ with the empty action,
and **action renaming** $\mathcal{P}\{\rho\}$ renames actions using $\rho$:

$$
\frac{(a,u)\in\llbracket \mathcal{P} \rrbracket_s \qquad a\in H}
{(\tau,u) \in \llbracket \mathcal{P} / H \rrbracket_s}
\qquad
\frac{(a,u)\in\llbracket \mathcal{P} \rrbracket_s \qquad a\not\in H}
{(a,u) \in \llbracket \mathcal{P} / H \rrbracket_s}
\qquad
\frac{(a,u)\in\llbracket \mathcal{P} \rrbracket_s}
{(\rho(a),u) \in \llbracket \mathcal{P}\{\rho\} \rrbracket_s}
$$

Both apply where they occur in the system expression.
For example, in `(M1 / {a}) || M2`, the `a`-labelled commands of `M1` become unlabelled,
so they cannot synchronise with those of `M2`,
and, since `a` is no longer in the alphabet of `M1 / {a}`, the `a`-labelled commands of `M2` are performed independently.

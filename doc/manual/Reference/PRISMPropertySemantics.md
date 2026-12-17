# PRISM property semantics

This page describes the formal semantics of PRISM's [property specification language](../PropertySpecification/README.md).
The grammar for properties is given in the [syntax reference](PRISMLanguageSyntax.md#properties)
and the [expression semantics](PRISMExpressionSemantics.md) page gives a formal definition of PRISM expressions,
on which the property language builds.

The page defines what each property means.
It does not say which properties are supported for each model type, engine or method,
or how they are computed: this is described in the "[Property specification](../PropertySpecification/README.md)" section
and the pages for different [model types](../ModelTypes/README.md).

We give the semantics for **properties** evaluated against:

- discrete-time Markov chains (DTMCs)
- continuous-time Markov chains (CTMCs)
- Markov decision processes (MDPs)
- partially observable Markov decision processes (POMDPs)
- labelled transition systems (LTSs)

Other model types, such as PTAs and [uncertain models](../ModelTypes/UncertainModels.md),
[multi-objective](../PropertySpecification/Multi-objectiveProperties.md) properties,
and the `<<...>>` and `[[...]]` operators are not covered here.

For background on some of these models and their temporal logics, see for example
[[KNP07a](References.md#KNP07a)] (DTMCs and CTMCs), [[FKNP11](References.md#FKNP11)] (MDPs)
and [[NPZ17](References.md#NPZ17)] (POMDPs).

## Notation

We write properties here in the format accepted by PRISM,
e.g., `R{"time"}min=?[C<=t]`, rather than $\mathrm{R}^\mathrm{time}_{\mathrm{min}=?}[\mathrm{C^{\leq t}}]$.
We use the following to stand for parts of a property:

- `prop`, `prop1`, `prop2`: properties; `states`: a Boolean property, identifying a set of states
- `path`, `path1`, `path2`: path formulas (see "[Path formulas](#paths)")
- `rewardprop`: a reward formula (see "[The R operator](#the-r-operator)")
- `bound`: a time bound, or none (see "[Time bounds](#time-bounds)")
- `p`, `q`, `t`: constants, for probabilities, rewards and times, respectively
  (times are integers for discrete-time models and real-valued for CTMCs: see "[Preliminaries](#preliminaries)")
- `~`: any of the comparisons `<`, `<=`, `>=` or `>`

## Preliminaries

**Models.**
Throughout, $\mathcal{M}$ refers to the model against which a property is evaluated,
with (reachable) states $S$, initial state $\underline{s}$ (or initial states $\underline{S}$),
actions $A$ and labelling function $L:S\to 2^{AP}$ over atomic propositions $AP$.
We assume that any [deadlocks](PRISMModelSemantics.md#deadlocks) have been fixed, so every state has at least one outgoing transition.
The notation follows the [model semantics](PRISMModelSemantics.md) page.
The semantics apply to models $\mathcal{M}=\llbracket\mathcal{P}\rrbracket$ built from a PRISM language model $\mathcal{P}$,
and equally to models from other sources, such as those [imported](../RunningPRISM/ImportingAndExportingModels.md) from files.

**Paths.**
For any model, a **path** is a sequence $\pi=s_0a_0s_1a_1s_2\ldots$ of states and actions, connected by transitions of the model:
in each state $s_i$, taking action $a_i$ can lead to $s_{i+1}$,
i.e., with positive probability or, for a CTMC, positive rate. For an LTS, this can be any transition from $s_i$ to $s_{i+1}$ with action $a_i$.
We write $\pi(i)=s_i$ for its $i$th state and $\pi[i\ldots]=s_ia_is_{i+1}\ldots$ for its suffix from that state.
$\mathit{IPaths}_s$ is the set of infinite paths that start in state $s$.
A **finite path** $\rho=s_0a_0s_1\ldots s_k$ is a prefix of a path. Its length $|\rho|=k$ is the number of transitions,
and $\rho(i)$ and $\rho[i\ldots]$ are as for infinite paths, for $i\leq k$.

**Time.**
We use $t$ for time in all models, and write $\pi{@}t$ for the state of path $\pi$ at time $t$:

- For discrete-time models (all those here except CTMCs), time is the number of steps taken,
  so $t\in\mathbb{N}$ and $\pi{@}t=\pi(t)$.
- For CTMCs, time is real-valued, so $t\in\mathbb{R}_{\geq0}$.
  A path $\pi=s_0t_0a_0s_1t_1a_1s_2\ldots$ also records the time $t_i\in\mathbb{R}_{>0}$ spent in each state $s_i$ before the $i$th transition,
  and $\pi{@}t=s_i$ for the smallest $i$ with $t<t_0+\dots+t_i$.
  We only consider paths whose total time $\sum_i t_i$ is infinite, so that this is defined for all $t$; these have probability 1.

**Rewards.**
A [reward structure](PRISMModelSemantics.md#rewards) $r$ gives a state reward $r_S(s)$ for each state $s$
and transition rewards. We write $r_T(s,a,s')$ for the total transition reward when action $a$ is taken in state $s$ and leads to $s'$:
this is $r_{SAS}(s,a,s')$ for a DTMC or CTMC, and $r_{SA}(s,a)+r_{SAS}(s,a,s')$ for an MDP or POMDP.

**Probabilities.**
For a DTMC or CTMC, $\mathrm{Pr}_s$ is the probability measure over the paths $\mathit{IPaths}_s$ from state $s$,
and $\mathbb{E}_s(X)$ is the expected value of a random variable $X$ over these paths.
See, for example, [[KNP07a](References.md#KNP07a)] for how these are defined.

**Strategies.**
For an MDP or POMDP, nondeterminism is resolved by a **strategy** $\sigma$ (also called a policy or adversary):
a function from finite paths to probability distributions over the choices available in the path's last state.
For a POMDP, strategies must respect the observations: a strategy makes the same choice
after any two finite paths with the same sequence of observations and actions [[NPZ17](References.md#NPZ17)].

Properties are defined with respect to a set $\Sigma$ of strategies. By default, $\Sigma$ contains all strategies of the model.
It can also be a smaller set, which can change the values of properties but not how they are defined.
With [fairness](../ConfiguringPRISM/OtherOptions.md#fairness), $\Sigma$ contains only the **fair** strategies
[[BK98](References.md#BK98)], [[Bai98](References.md#Bai98)]:
those under which, with probability 1, every choice of a state that is visited infinitely often is taken infinitely often.
This applies only to the `P` operator, not to `R`, `A` or `E`.

Under a strategy $\sigma$, the behaviour from state $s$ is fully probabilistic,
and we write $\mathrm{Pr}^\sigma_s$ and $\mathbb{E}^\sigma_s$ for the probability measure and expected values
[[FKNP11](References.md#FKNP11)].

## Properties and their values

Properties generalise [expressions](PRISMLanguageSyntax.md#expressions), which are evaluated in states of a model,
and whose atoms can be literals or references to variables/constants.
The atoms in properties can also be
references to labels, observables or other properties,
and instances of the operators `P`, `R`, `S`, `A` or `E`.
The function `filter(...)` also has a particular meaning in properties, as described below.

This page defines the **value** of a property `prop` in state $s$,
extending the semantics $\llbracket e\rrbracket_s$ of an expression $e$,
as defined in the [expression semantics](PRISMExpressionSemantics.md) reference.
Expressions can be used in various places in properties,
e.g., `P=? [ F x=max(m,n) ]`, where the Boolean-valued expression `x=max(m,n)` identifies a set of target states,
or `1-P=?[F ("a"&"b")]/P=?[F "b"]`, which uses the values of two properties to compute a conditional probability.

For atoms in properties:

- A label `"l"` is true in $s$ if `l` $\in L(s)$, including the built-in labels `"init"` and `"deadlock"`
  (see the [model semantics](PRISMModelSemantics.md#labels)).
  A [properties file](PRISMLanguageSyntax.md#properties) can add further labels which are true in the states that satisfy their expressions.
- An observable `"o"` of a POMDP has the value of its expression in $s$.
- A reference `"name"` to a named property has the value of that property in $s$.
- The `P`, `R`, `S`, `A` and `E` operators are discussed below.

The **type** of a property's value is as given on the [expression semantics](PRISMExpressionSemantics.md#types) page:
for example, `P>=0.5 [ F "goal" ]` is Boolean and `P=? [ F "goal" ]` is a `double`.
For a Boolean property, we write $s\models$ `prop` if `prop` is true in $s$.
Values can be infinite (for example, expected rewards), as described on the [expression semantics](PRISMExpressionSemantics.md#floating-point) page.
In [exact](PRISMExpressionSemantics.md#exact) and [parametric](../RunningPRISM/ParametricModelChecking.md) model checking,
the values defined below are exact rational numbers, or functions of the parameters.

The **result** of checking a property in PRISM is, by default,
the value of the property in the initial state $\underline{s}$.
With several initial states, PRISM combines the values in those states, as described in "[Filters](#filters)" below.

<a id="paths"></a>
## Path formulas

The `P` (probabilistic), `A` (for all) and `E` (there exists) operators, and some forms of the `R` operator,
contain a [path formula](PRISMLanguageSyntax.md#paths) `path`,
which is true or false for each path $\pi$: we write $\pi\models$ `path` when it is true.

We first consider path formulas with a single temporal operator, applied to Boolean properties and, except for `X`, optionally with a time bound.
Path formulas that combine temporal operators, which cannot have time bounds, are covered in "[LTL formulas](#ltl)" below.

For a path $\pi$, the semantics of the `X` ("next") and `U` ("until") operators are:

- $\pi\models$ `X prop` if $\pi(1)\models$ `prop`.
- $\pi\models$ `prop1 U bound prop2` if there is some $t\in I(\mathtt{bound})$ such that $\pi{@}t\models$ `prop2`
  and $\pi{@}t'\models$ `prop1` for all $t'<t$,
  where $I(\mathtt{bound})$ is the set of times given by the [time bound](#time-bounds).

The other temporal operators are defined from `U`, with the same `bound`:

| Formula | Equivalent to | Meaning                                                                                                           |
|---|---|-------------------------------------------------------------------------------------------------------------------|
| `F bound prop` | `true U bound prop` | "eventually": `prop` is true at some time in $I(\mathtt{bound})$                                                  |
| `G bound prop` | `!(F bound !prop)` | "always": `prop` is true at all times in $I(\mathtt{bound})$                                                      |
| `prop1 W bound prop2` | `prop1 U bound prop2`, or `prop1` is true at all times up to the end of $I(\mathtt{bound})$ | "weak until": as for `U`, but `prop2` need not become true                                                        |
| `prop1 R bound prop2` | `!(!prop1 U bound !prop2)` | "release": `prop2` is true at all times in $I(\mathtt{bound})$ up to and including the first time `prop1` is true |

For `W`, the times up to the end of $I(\mathtt{bound})$ start from 0, so they include any before $I(\mathtt{bound})$,
and they are all times if `bound` has no upper limit.
So, as for `U`, `prop1` must be true at all times before $I(\mathtt{bound})$.
Any of these formulas can also be negated: $\pi\models$ `!path` if $\pi\not\models$ `path`.

<a id="time-bounds"></a>
### Time bounds

A [time bound](../PropertySpecification/ThePOperator.md#bounded) `bound` gives a set $I(\mathtt{bound})$ of times:

| `bound` | none | `<=t` | `<t` | `>=t` | `>t` | `=t` | `[t1,t2]` |
|---|---|---|---|---|---|---|---|
| $I(\mathtt{bound})$ | $[0,\infty)$ | $[0,t]$ | $[0,t)$ | $[t,\infty)$ | $(t,\infty)$ | $\{t\}$ | $[t_1,t_2]$ |

For discrete-time models, $I(\mathtt{bound})$ contains only the integers in these sets, so,
for example, `<2` gives the steps $\{0,1\}$ and `>1` gives the steps $\{2,3,\ldots\}$.
On a path whose states satisfy `a` at steps 0 to 3 only, `G<=3 a` and `G<4 a` are true but `G<=4 a` is false,
and `G>=2 a` is false.

For CTMCs, `prop1 U bound prop2` is the time-bounded until of the logic CSL [[KNP07a](References.md#KNP07a)]:
`prop2` holds at some time in $I(\mathtt{bound})$, and `prop1` holds at all earlier times.

<a id="ltl"></a>
### LTL formulas

More generally, a path formula without time bounds can be any formula of linear temporal logic (LTL),
in which temporal operators can be nested and combined with Boolean operators, e.g., `G F "a"` or `(F "a") & (G !"b")`.
The operands `path`, `path1` and `path2` are then themselves path formulas,
evaluated on suffixes $\pi[i\ldots]$ of the path $\pi$:

- $\pi\models$ `prop`, for a Boolean property `prop`, if $\pi(0)\models$ `prop`.
- The Boolean operators (`!`, `&`, `|`, `=>`, `<=>`) have their usual meanings.
- $\pi\models$ `X path` if $\pi[1\ldots]\models$ `path`.
- $\pi\models$ `path1 U path2` if there is some $i\geq0$ such that $\pi[i\ldots]\models$ `path2`
  and $\pi[j\ldots]\models$ `path1` for all $j<i$.

The operators `F`, `G`, `W` and `R` are defined from `U` as above.
For formulas with a single temporal operator and no time bound, this agrees with the definitions above.

For a CTMC, an LTL formula depends only on the sequence of states that the path visits, not on the times,
so its probability is the same as in the CTMC's embedded DTMC, in which each transition's probability is proportional to its rate.

<a id="cosafe"></a>
### Co-safe LTL formulas

[Rewards](#the-r-operator) can be accumulated until a path formula is satisfied,
so we need to know *when* this happens, not just whether it does.
This is defined for the (syntactically) **co-safe** LTL formulas:
those that contain only the temporal operators `X`, `F` and `U` once `=>` and `<=>` have been expanded and all negations moved inwards, to apply only to Boolean properties.
For example, `F ("a" & (F "b"))` and `!(G "a")`, which is `F !"a"`, are co-safe, but `G "a"` and `G F "a"` are not.

A path satisfies a co-safe formula if and only if one of its finite prefixes does.
For a formula rewritten in this way and a finite path $\rho$:

- $\rho\models$ `prop`, for a Boolean property `prop`, if $\rho(0)\models$ `prop`.
- The Boolean operators `&` and `|` have their usual meanings.
- $\rho\models$ `X path` if $|\rho|\geq1$ and $\rho[1\ldots]\models$ `path`.
- $\rho\models$ `path1 U path2` if there is some $i\leq|\rho|$ such that $\rho[i\ldots]\models$ `path2`
  and $\rho[j\ldots]\models$ `path1` for all $j<i$.

As above, `F path` is `true U path`.
If a finite path satisfies a co-safe formula, then so do all its extensions.
We write $k_\mathtt{path}(\pi)$ for the length of the shortest prefix of $\pi$ that satisfies `path`, or $\infty$ if there is none.
For example, for `F prop`, $k_\mathtt{path}(\pi)$ is the index of the first state of $\pi$ that satisfies `prop`;
for `F ("a" & (X "b"))`, it is the index of the first state satisfying `"b"` whose predecessor satisfies `"a"`.
Every `X` takes a step, so this can be later than the point where the formula is certain to hold (its shortest *good prefix*):
for `X true`, $k_\mathtt{path}(\pi)$ is 1, not 0.

<a id="the-p-operator"></a>
## The P operator

The `P` operator gives the probability that a path formula is true.

**Models without nondeterminism.**
For a DTMC or CTMC, let:

$$\mathrm{Pr}_s(\mathtt{path})=\mathrm{Pr}_s\{\pi\in\mathit{IPaths}_s\mid\pi\models\mathtt{path}\}$$

Then:

| Property | Value in state $s$ |
|---|---|
| `P=? [ path ]` | $\mathrm{Pr}_s(\mathtt{path})$ |
| `P~p [ path ]` | true if $\mathrm{Pr}_s(\mathtt{path})\sim p$ |

`Pmin=?` and `Pmax=?` can also be used, and give the same value as `P=?`.

**Models with nondeterminism.**
For an MDP or POMDP, the probability depends on the [strategy](#preliminaries) $\sigma$:

$$\mathrm{Pr}^\sigma_s(\mathtt{path})=\mathrm{Pr}^\sigma_s\{\pi\in\mathit{IPaths}_s\mid\pi\models\mathtt{path}\}$$

The minimum and maximum probabilities, over the set of strategies $\Sigma$, are:

$$
\mathrm{Pr}^{\min}_s(\mathtt{path})=\inf_{\sigma\in\Sigma}\mathrm{Pr}^\sigma_s(\mathtt{path})
\qquad
\mathrm{Pr}^{\max}_s(\mathtt{path})=\sup_{\sigma\in\Sigma}\mathrm{Pr}^\sigma_s(\mathtt{path})
$$

Then:

| Property | Value in state $s$ |
|---|---|
| `Pmin=? [ path ]` | $\mathrm{Pr}^{\min}_s(\mathtt{path})$ |
| `Pmax=? [ path ]` | $\mathrm{Pr}^{\max}_s(\mathtt{path})$ |
| `P~p [ path ]` | true if $\mathrm{Pr}^\sigma_s(\mathtt{path})\sim p$ for all strategies $\sigma\in\Sigma$ |

A numerical query must say whether the minimum or maximum is wanted, so `P=?` is not allowed.
A bound must hold for every strategy in $\Sigma$, so `P>=p [ path ]` is true if $\mathrm{Pr}^{\min}_s(\mathtt{path})\geq p$,
and `P<=p [ path ]` is true if $\mathrm{Pr}^{\max}_s(\mathtt{path})\leq p$ (similarly for `>` and `<`).
For an MDP and all its strategies, this holds for strict bounds too, since for these path formulas, the infimum and supremum are attained by some strategy.

Each `P` operator quantifies over strategies separately.
So in a nested property such as `P>=1 [ F P>=0.5 [ G "safe" ] ]`, the value of the inner property in each state
is defined using all strategies in $\Sigma$ from that state, independently of the strategy for the outer operator.

<a id="the-s-operator"></a>
## The S operator

The `S` operator gives the long-run probability of being in the states that satisfy a Boolean property `prop`.
For a DTMC, the value of `S=? [ prop ]` in a state $s$ is the long-run average of the probability of being in such a state at each step:

$$
\lim_{n\to\infty}\frac{1}{n}\sum_{i=0}^{n-1}\mathrm{Pr}_s\{\pi\in\mathit{IPaths}_s\mid\pi(i)\models\mathtt{prop}\}
$$

The limit always exists. If the DTMC is aperiodic, it is the same as the limit of the probability of being in such a state at step $n$,
but in general that limit need not exist: for a DTMC that alternates between two states, the value for each of them is 0.5.
For a CTMC, the value is the limit of the probability of being in such a state at time $t$, which always exists:

$$
\lim_{t\to\infty}\mathrm{Pr}_s\{\pi\in\mathit{IPaths}_s\mid\pi{@}t\models\mathtt{prop}\}
$$

In both cases, the value can depend on $s$ if the model has more than one bottom strongly connected component (BSCC).
`S~p [ prop ]` is true in $s$ if the value $v$ of `S=? [ prop ]` in $s$ satisfies $v\sim p$.

The `S` operator is defined for DTMCs and CTMCs.

<a id="the-r-operator"></a>
## The R operator

The `R` operator gives the expected value of a reward, accumulated along a path in a way given by a **reward formula** `rewardprop`.
The reward structure $r$ used is selected by the operator's [reward index](PRISMLanguageSyntax.md#properties),
for example using its name, `R{"time"}=? [ ... ]`, or index `R{i}=? [ ... ]`
(where `i` is an expression evaluating to an integer between 1 and the number of available reward structures).
If omitted, as in `R=? [ ... ]`, the first available reward structure is used.

For each form of `rewardprop`, its definition is given below in terms of a random variable $X$ over paths,
i.e., we give the reward $X(\pi)$ of each path $\pi$, which, where defined, is a real number or $\pm\infty$.

**Models without nondeterminism.**
For a DTMC or CTMC:

| Property | Value in state $s$ |
|---|---|
| `R=? [ rewardprop ]` | $\mathbb{E}_s(X)$ |
| `R~q [ rewardprop ]` | true if $\mathbb{E}_s(X)\sim q$ |

As for `P`, `Rmin=?` and `Rmax=?` give the same value as `R=?`.

**Models with nondeterminism.**
For an MDP or POMDP, the minimum and maximum expected rewards, over the set of [strategies](#preliminaries) $\Sigma$, are:

$$
\mathbb{E}^{\min}_s(X)=\inf_{\sigma\in\Sigma}\mathbb{E}^\sigma_s(X)
\qquad
\mathbb{E}^{\max}_s(X)=\sup_{\sigma\in\Sigma}\mathbb{E}^\sigma_s(X)
$$

Then:

| Property | Value in state $s$ |
|---|---|
| `Rmin=? [ rewardprop ]` | $\mathbb{E}^{\min}_s(X)$ |
| `Rmax=? [ rewardprop ]` | $\mathbb{E}^{\max}_s(X)$ |
| `R~q [ rewardprop ]` | true if $\mathbb{E}^\sigma_s(X)\sim q$ for all strategies $\sigma\in\Sigma$ |

As for `P`, a bound must hold for every strategy in $\Sigma$, so `R>=q [ rewardprop ]` is true if $\mathbb{E}^{\min}_s(X)\geq q$,
and `R<=q [ rewardprop ]` is true if $\mathbb{E}^{\max}_s(X)\leq q$.

For all of these models, negative rewards are only allowed for instantaneous rewards (`I=t`, below).
For any other `rewardprop`, $r_S$ and $r_T$ must be non-negative in all reachable states,
so the expected value is always defined, although it can be $\infty$.

### Discrete time

For a DTMC, MDP or POMDP, the reward for step $i$ of a path $\pi$ is the state reward of its $i$th state plus the reward for the transition taken:

$$
\mathit{rew}(\pi,i)=r_S(\pi(i))+r_T(\pi(i),a_i,\pi(i{+}1))
$$

As [above](#preliminaries), $r_T(s,a,s')$ is $r_{SAS}(s,a,s')$ for a DTMC, and $r_{SA}(s,a)+r_{SAS}(s,a,s')$ for an MDP or POMDP.

For a Boolean property `prop`, let $k_\mathtt{prop}(\pi)$ be the number of steps until `prop` is first true,
i.e., the smallest $i$ such that $\pi(i)\models$ `prop`, or $\infty$ if there is none.
The reward formulas are:

| `rewardprop` | $X(\pi)$ | Description |
|---|---|---|
| `I=t` | $r_S(\pi{@}t)$ | instantaneous: the state reward at step $t$ |
| `C<=t` | $\sum_{i=0}^{t-1}\mathit{rew}(\pi,i)$ | cumulative: the reward of the first $t$ steps |
| `C` | $\sum_{i=0}^{\infty}\mathit{rew}(\pi,i)$ | total: the reward of the whole path |
| `F prop` | $\sum_{i=0}^{k_\mathtt{prop}(\pi)-1}\mathit{rew}(\pi,i)$ if $k_\mathtt{prop}(\pi)<\infty$, otherwise $\infty$ | reachability: the reward until `prop` is first true |
| `S` | $\lim_{n\to\infty}\frac{1}{n}\sum_{i=0}^{n-1}\mathit{rew}(\pi,i)$ | long-run average: the reward per step |

So the reward for reaching a target, `F prop`, is 0 if the path starts in a state satisfying `prop`,
does not include the state reward of the target state, and is $\infty$ if the path never reaches the target.
Thus `Rmin=? [ F prop ]` is $\infty$ unless some strategy reaches `prop` with probability 1.
`C<=0` is 0, and the total reward `C` can be infinite.
The long-run average `S` is defined for DTMCs, where the limit exists with probability 1.

With a [discount factor](../PropertySpecification/Reward-basedProperties.md#discounts) `d`, where $0\leq d<1$,
the reward for step $i$ is multiplied by $d^i$ (with $0^0=1$):

| `rewardprop` | $X(\pi)$ |
|---|---|
| `C{discount=d}<=t` | $\sum_{i=0}^{t-1}d^i\,\mathit{rew}(\pi,i)$ |
| `C{discount=d}` | $\sum_{i=0}^{\infty}d^i\,\mathit{rew}(\pi,i)$ |
| `F{discount=d} prop` | $\sum_{i=0}^{k_\mathtt{prop}(\pi)-1}d^i\,\mathit{rew}(\pi,i)$ |

Unlike the undiscounted reachability reward, the discounted one is not $\infty$ if `prop` is never true:
it is then the discounted reward of the whole path.
A discount factor of 1 means no discounting.

**Co-safe LTL.**
More generally than `F prop`, `rewardprop` can be any [co-safe LTL formula](#cosafe) `path`, such as `F ("a" & (F "b"))`.
The reward is accumulated until the formula is satisfied, which takes $k_\mathtt{path}(\pi)$ steps:

$$
X(\pi)=\begin{cases}
\sum_{i=0}^{k_\mathtt{path}(\pi)-1}\mathit{rew}(\pi,i) & \text{if } k_\mathtt{path}(\pi)<\infty\\
\infty & \text{otherwise}
\end{cases}
$$

For `F prop`, this is the same as above. Discounting, for `F{discount=d} path`, also works in the same way as for `F prop`.

### Continuous time

For a CTMC, a state reward $r_S(s)$ is a rate, accumulated over the time spent in $s$,
and a transition reward $r_T(s,a,s')$ is obtained each time an $a$-labelled transition is taken from $s$ to $s'$.
So the reward for step $i$ of a path $\pi=s_0t_0a_0s_1\ldots$ is $\mathit{rew}(\pi,i)=t_i\,r_S(s_i)+r_T(s_i,a_i,s_{i+1})$,
and the reward accumulated up to time $t$ is

$$
\mathit{rew}_{\leq t}(\pi)=\int_0^t r_S(\pi{@}u)\,du+\sum_{i:\ t_0+\dots+t_i\leq t}r_T(s_i,a_i,s_{i+1})
$$

The reward formulas are:

| `rewardprop` | $X(\pi)$ |
|---|---|
| `I=t` | $r_S(\pi{@}t)$ |
| `C<=t` | $\mathit{rew}_{\leq t}(\pi)$ |
| `C` | $\sum_{i=0}^{\infty}\mathit{rew}(\pi,i)$ |
| `F prop` | $\sum_{i=0}^{k_\mathtt{prop}(\pi)-1}\mathit{rew}(\pi,i)$ if $k_\mathtt{prop}(\pi)<\infty$, otherwise $\infty$ |
| `S` | $\lim_{t\to\infty}\frac{1}{t}\,\mathit{rew}_{\leq t}(\pi)$ |

where $k_\mathtt{prop}(\pi)$ is as for discrete time: a number of steps, not a time.
The long-run average `S` is the reward per unit of time.

**Co-safe LTL.**
As for discrete time, `rewardprop` can also be any [co-safe LTL formula](#cosafe) `path`.
Again, $X(\pi)$ is defined as for `F prop`, but with $k_\mathtt{path}(\pi)$ instead of $k_\mathtt{prop}(\pi)$.

<a id="a-and-e"></a>
## The A and E operators

The `A` and `E` operators quantify over the paths from a state, ignoring probabilities:

| Property | Value in state $s$ |
|---|---|
| `A [ path ]` | true if $\pi\models$ `path` for every path $\pi\in\mathit{IPaths}_s$ |
| `E [ path ]` | true if $\pi\models$ `path` for some path $\pi\in\mathit{IPaths}_s$ |

The paths are [those defined above](#preliminaries), which only take transitions that are possible in the model,
but include paths of probability 0, such as one that stays in a loop forever when it could leave it.
These are the only operators that apply to an LTS.
See "[Non-probabilistic properties](../PropertySpecification/Non-probabilisticProperties.md)".

<a id="filters"></a>
## Filters

A [filter](../PropertySpecification/Filters.md) `filter(op, prop, states)`
combines the values of `prop` in the set $T$ of states that satisfy `states`
(all states if `states` is omitted).
For most operators `op`, the result does not depend on the state where the filter is evaluated:

| `op` | Value |
|---|---|
| `min`, `max` | the minimum or maximum of the values of `prop` in the states of $T$ |
| `sum` (or `+`), `avg` | the sum of the values of `prop` in the states of $T$, or that sum divided by the number of states in $T$ |
| `count` | the number of states in $T$ that satisfy `prop` |
| `forall` (or `&`), `exists` (or `\|`) | true if every state, or some state, of $T$ satisfies `prop` |
| `range` | the interval from the minimum to the maximum of the values of `prop` in the states of $T$ |
| `first` | the value of `prop` in the first state of $T$, in the order in which PRISM numbers the states |
| `state` | the value of `prop` in the only state of $T$ (if $T$ does not have exactly one state, there is no value) |

The others give a value in each state $s$:

| `op` | Value in state $s$ |
|---|---|
| `argmin`, `argmax` | true if $s$ is in $T$ and the value of `prop` in $s$ is the minimum (or maximum) in the states of $T$ |
| `print`, `printall` | the value of `prop` in $s$ (and the values are printed) |

If $T$ is empty, a filter has no value.

The result that PRISM reports for a property `prop` is its value in the initial state $\underline{s}$.
With several initial states $\underline{S}$, a property that does not refer to the current state,
i.e., one built only from constants and filters that give a single value (those in the first table above), has that value as its result.
For any other property `prop`, the result is `filter(forall, prop, "init")` if `prop` is Boolean, and `filter(range, prop, "init")` otherwise.
So, for example, `filter(max, P=? [ F "goal" ])` gives a number,
but `P=? [ F "goal" ]` gives an interval, even if its value is the same in all initial states.

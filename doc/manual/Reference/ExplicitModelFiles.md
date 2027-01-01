# Explicit model files

This page details the plain text file formats used by PRISM for [exporting](../RunningPRISM/ImportingAndExportingModels.md#exporting) and [importing](../RunningPRISM/ImportingAndExportingModels.md#importing) models that have already been constructed, i.e., they comprise an explicit list of states, transitions, etc. making up the model, rather than a high-level model description in the [PRISM modelling language](../ThePRISMLanguage/README.md).
Below, we describe:

- [PRISM explicit (.pexp) files](#pexp)
- [Transitions (.tra) files](#tra)
- [Transitions (.tra) files (row form)](#trarows)
- [Labels (.lab) files](#lab)
- [State rewards (.srew) files](#srew)
- [Transition rewards (.trew) files](#trew)
- [State (.sta) files](#sta)

and the formats used to export information about the states of a model:

- [Vectors of values for states](#vectors)
- [Strongly connected components and end components](#components)

The examples are exported from four small PRISM models, which are shown, with diagrams, in the last section, [Source PRISM files](#source).

<a id="pexp"></a>
## PRISM explicit (.pexp) files

The default for exporting models in textual format from PRISM
is to do so in a combined .pexp file, that includes all parts of the model,
as described individually in more detail below.

Here is an example, for the (DTMC) PRISM model [dtmc.prism](#dtmc):

```text
# Transitions (DTMC)
6 9
0 1 0.5
0 3 0.5
1 0 0.5
1 2 0.25
1 4 0.25
2 5 1
3 3 1
4 4 1
5 2 1

# States
(s)
0:(0)
1:(1)
2:(2)
3:(3)
4:(4)
5:(5)

# Labels
0="init" 1="deadlock"
0: 0

# Reward structure "r"
# State rewards
6 3
0 2
4 1
5 1

# Reward structure "r"
# Transition rewards
6 4
1 0 1
1 2 1
1 4 1
2 5 2
```

See below for the format of the constituent parts.

<a id="tra"></a>
## Transitions (.tra) files

These contain an explicit list of the transitions making up a probabilistic model, i.e. they are essentially a sparse matrix representation of the transition probability/rate matrix. After an (optional) header line containing the word `Transitions` and the model type, the first line of the file contains information about the size of the model, then the remaining lines contain information about transitions, one per line.

**DTMCs and CTMCs**

For Markov chains the initial line takes the form "`n m`", giving the number of states (`n`) and the number of transitions (`m`). The remaining lines are of the form "`i j x`" or "`i j x a`", where `i` and `j` are the indices of the source state (row) and destination state (column) of the transition, and `x` is the probability (for a DTMC) or rate (for a CTMC) of the transition. State indices are zero-indexed (i.e. between `0` and `n-1`). Probability/rate values are written as (non-negative) floating point numbers (examples: `0.5`, `.5`, `5.6e-6`, `1`) or fractions (example: `1/3`). `a` is optional and gives the action label for the transition. Action labels can be present for some, all or no transitions.

It is assumed that source states (rows) are in ascending order, but there is no assumption about the ordering of destination states (columns) within the transitions for each source state.

For a DTMC, the probabilities for the outgoing transitions of each state should sum to 1 (see [below](#tra-checks)).
A state that has no transitions is a [deadlock](../RunningPRISM/LoadingAndBuildingAModel.md#deadlocks).

Here is an example, for the (DTMC) PRISM model [dtmc.prism](#dtmc):

```text
# Transitions (DTMC)
6 9
0 1 0.5
0 3 0.5
1 0 0.5
1 2 0.25
1 4 0.25
2 5 1
3 3 1
4 4 1
5 2 1
```

and here is one for the (CTMC) PRISM model [poll2.prism](#poll2):

```text
# Transitions (CTMC)
12 22
0 1 0.5
0 2 0.5
0 6 200 loop1a
1 3 0.5
1 7 200 loop1a
2 3 0.5
2 4 200 loop1b
3 5 200 loop1b
4 5 0.5
4 6 1 serve1
5 7 1 serve1
6 7 0.5
6 8 0.5
6 0 200 loop2a
7 9 0.5
7 10 200 loop2b
8 9 0.5
8 2 200 loop2a
9 11 200 loop2b
10 11 0.5
10 0 1 serve2
11 2 1 serve2
```

**MDPs (or PAs)**

For MDPs, the format is an extension of the above
To clarify terminology: each *state* of the MDP contains (nondeterministic) *choices*, each of which is essentially a probability distribution over successor states that we can view as a set of *transitions*. Optionally, each choice can be labelled with an *action*.

The first (non-header) line of the file take the form "`n c m`", giving the number of states (`n`), the total number of choices (`c`) and the total number of transitions (`m`). The remaining lines are of the form "`i k j x`" or "`i k j x a`", where `i` and `j` are the indices of the source state (row) and destination state (column) of the transition, `k` is the index of the choice that it belongs to, and `x` is the probability of the transition. `a` is optional and gives the action label for the choice of the transition. Action labels can be present for some, all or no states but, in slightly redundant fashion, the action labels, if present, must be the same for all transitions belonging to the same choice.

State indices and choice indices are all zero-indexed. Probability values are written as above and should sum to 1 for each choice. The choices of each state are numbered from 0, without gaps, and each has at least one transition.
It is assumed that source states (rows) and choices within states are in ascending order, but there is no assumption about the ordering of destination states (columns) within the transitions for each choice.

Here is an example, for the (MDP) PRISM model [mdp.prism](#mdp), exported without its actions
(`-exportmodel mdp.tra:actions=false`):

```text
# Transitions (MDP)
4 5 7
0 0 1 1
1 0 2 0.5
1 0 3 0.5
1 1 0 0.7
1 1 1 0.3
2 0 2 1
3 0 3 1
```

and here is the same model exported with its actions:

```text
# Transitions (MDP)
4 5 7
0 0 1 1 a
1 0 2 0.5 c
1 0 3 0.5 c
1 1 0 0.7 b
1 1 1 0.3 b
2 0 2 1 a
3 0 3 1 a
```

<a id="lts"></a>
**LTSs**

For LTSs (labelled transition systems), the format is the same as for MDPs,
except that there are no probabilities, so each choice comprises a single transition.
The remaining lines are of the form "`i k j`" or "`i k j a`".
Here is the start of the file for the LTS
in [Non-probabilistic models](../ModelTypes/Non-probabilisticModels.md#modelling):

```text
# Transitions (LTS)
8 14 14
0 0 3 try1
0 1 1 try2
1 0 4 try1
1 1 2 enter2
...
```

**POMDPs**

The format of a `.tra` file for a POMDP is similar to an MDP,
but also contains information about observations.

The initial line of the file takes the form "`n c m o`", where `n`, `c` and `m` are, as for MDPs, the numbers of states, choices and transitions,
and `o` is the number of observations.
The lines that list transitions contain an additional integer after the transition probability
(and before the action, if present), giving the (deterministic) observation that is made
when entering the target state of that transition.
It is assumed that these are consistent for all states.

In order to also specify the observation for the initial state,
a dummy transition line of the form `- - s - o` is used,
giving both the initial state `s` and its observation `o`.

An example file is:

```text
# Transitions (POMDP)
10 16 18 4
- - 0 - 0
0 0 1 0.1 1 toss
0 0 2 0.3 1 toss
0 0 3 0.6 1 toss
1 0 4 1 2 guess1
1 1 7 1 3 guess2
1 2 7 1 3 guess3
2 0 8 1 3 guess1
2 1 5 1 2 guess2
2 2 8 1 3 guess3
3 0 9 1 3 guess1
3 1 9 1 3 guess2
3 2 6 1 2 guess3
4 0 4 1 2 loop
5 0 5 1 2 loop
6 0 6 1 2 loop
7 0 7 1 3
8 0 8 1 3
9 0 9 1 3
```

<a id="tra-checks"></a>
**Repeated transitions and checks**

If a transition appears more than once, i.e., with the same source, destination, action and (for MDPs) choice, the probabilities or rates are added up. Any transitions with probability or rate 0 are ignored.

PRISM reports an error when importing a file that is not valid, e.g., if there are indices that are out of range, if the numbers of choices or transitions differ from those given in the first line,
or if probabilities or rates are negative, infinite or not numbers.
It also checks that the probabilities of each DTMC state or MDP choice sum to 1 (so a DTMC state whose transitions all have probability 0 is an error, not a deadlock).
Since they may have been rounded, a difference of up to 1e-5 is allowed;
see [Probability/rate checks](../ConfiguringPRISM/OtherOptions.md#probchecks) for how to change this or to disable the check.

<a id="trarows"></a>
## Transitions (.tra) files (row form)

There is an alternative format for transition matrices (see the [rows](../RunningPRISM/ImportingAndExportingModels.md#other) option for `-exportmodel`) where transitions for each state/choice are collated on a single line.

Here is the result for the [dtmc.prism](#dtmc) example from above (a DTMC):

```text
# Transitions (DTMC)
6 9
0 0.5:1 0.5:3
1 0.5:0 0.25:2 0.25:4
2 1:5
3 1:3
4 1:4
5 1:2
```

for the [mdp.prism](#mdp) example (an MDP), without its actions:

```text
# Transitions (MDP)
4 5 7
0 1:1
1 0.5:2 0.5:3
1 0.7:0 0.3:1
2 1:2
3 1:3
```

and with them:

```text
# Transitions (MDP)
4 5 7
0 1:1 a
1 0.5:2 0.5:3 c
1 0.7:0 0.3:1 b
2 1:2 a
3 1:3 a
```

<a id="lab"></a>
## Labels (.lab) files

These contain an explicit list of which [labels](../ThePRISMLanguage/ConstantsLabelsAndFormulas.md#labels) are satisfied in each state.
After a header, showing `Labels`,
the first line lists the labels, assigning each one an index.
The remaining lines list indices of all states satisfying one or more labels,
followed by a list of the indices of labels that are satisfied in it.
This includes the built-in labels `"init"` (initial states) and `deadlock` (deadlock states).
An example is shown below, for [mdp.prism](#mdp), where, for example, both `"heads"` and `"end"` are satisfied in state 2.

```text
# Labels
0="init" 1="deadlock" 2="heads" 3="tails" 4="end"
0: 0
2: 2 4
3: 3 4
```

<a id="srew"></a>
## State rewards (.srew) files

For reward files, the header, gives the name of the reward structure that generated it
and the type of rewards (state or transitions) stored in the file.
For state rewards, the information following this header is an explicit list of the (non-zero) state rewards.
The first line is of the form `n m` where `n` is the number of states in the model and `m` is the number of non-zero state rewards.
The following `m` lines are of the form `i r`, denoting that the state reward for state `i` is `r`.

For the [dtmc.prism](#dtmc) (6-state) DTMC example from above, we get rewards in 3 states (0, 4 and 5):

```text
# Reward structure "r"
# State rewards
6 3
0 2
4 1
5 1
```

<a id="trew"></a>
## Transition rewards (.trew) files

Files containing transition rewards, like those for state rewards, start with a header.
The rest of the file is similar to a transitions file (see [above](#tra)), but without any actions or observations.
The first line is of the form `n m` for Markov chains, or `n c m` for models with nondeterministic choices (e.g. MDPs),
where `n` is the number of states, `c` is the number of choices and `m` is the number of non-zero transition rewards.
The following `m` lines are of the form `i j r` or `i k j r`, respectively,
denoting that the reward for the transition from state `i` to state `j` (in choice `k` of state `i`) is `r`.

When importing `.srew` or `.trew` files, it is an error if the first line is missing or its numbers do not match the model and the rest of the file.

For the [dtmc.prism](#dtmc) (6-state) DTMC example from above, we get non-zero transition rewards on 4 transitions:

```text
# Reward structure "r"
# Transition rewards
6 4
1 0 1
1 2 1
1 4 1
2 5 2
```

And for the [mdp.prism](#mdp) (4-state) MDP example, we get non-zero transition rewards on 4 transitions:

```text
# Reward structure "r"
# Transition rewards
4 5 4
1 0 2 6
1 0 3 6
1 1 0 5
1 1 1 5
```

Each line should match a transition of the model: a non-zero reward for one that does not exist is an error.
Lines for transitions listed in the `.tra` file with probability or rate zero are ignored.

For Markov chains, each line gives the reward for all transitions between a pair of states,
so there can be at most one line for each pair.
If a state has several transitions to the same state (e.g. with different actions) and their rewards differ,
PRISM exports the average, weighted by probability (or rate), which preserves expected rewards.
[UMB files](../RunningPRISM/ImportingAndExportingModels.md) keep the rewards separate.
For interval models, there is no such average, so exporting these rewards to a `.trew` file is an error.

For models with nondeterministic choices between probability distributions (e.g. MDPs),
each line gives the reward for taking a choice and moving to one of its successors,
and a missing line means a reward of zero.
In the example above, every successor of each rewarded choice has the same reward,
so these are simply rewards for the choices (state-action rewards).
If the values for a choice differ, or some of its successors are not listed,
the rewards depend on the successor too (state-action-state rewards):
for example, a file containing just the line `1 0 2 6` would give a reward of 6
only when choice 0 in state 1 moves to state 2.
If a model has both kinds of reward for a choice, PRISM exports their total for each successor.
When the file is imported again, these are all state-action-state rewards, but the total for each transition is the same.
[UMB files](../RunningPRISM/ImportingAndExportingModels.md) keep the two kinds separate.

<a id="sta"></a>
## States (.sta) files

These contain an explicit list of the reachable states of a model. The first (non-header) line is of the form `(v1,...,vn)`, listing the names of all the variables in the model in the order that they appear in the PRISM model. Subsequent lines list the values of the `n` variables in each state of the model. Each line is of the form `i:(x1,...,xn)`, where `i` is the index of the state (starting from 0) and `x1,...,xn` are the values of each variable in the state. States are ordered by their index (and, therefore, given PRISM's default behaviour, lexicographically according to the tuple of variable values).

For the example PRISM model [poll2.prism](#poll2), the states file looks like:

```text
# States
(s,a,s1,s2)
0:(1,0,0,0)
1:(1,0,0,1)
2:(1,0,1,0)
3:(1,0,1,1)
4:(1,1,1,0)
5:(1,1,1,1)
6:(2,0,0,0)
7:(2,0,0,1)
8:(2,0,1,0)
9:(2,0,1,1)
10:(2,1,0,1)
11:(2,1,1,1)
```

<a id="vectors"></a>
## Vectors of values for states

PRISM can also export a vector of values, one for each state of a model:
[steady-state or transient probabilities](../RunningPRISM/ComputingSteady-stateAndTransientProbabilities.md) (`-exportsteadystate` and `-exporttransient`)
or the [results of model checking](../RunningPRISM/Experiments.md) for all states (`-exportvector`).
The formats are the same for all of these, and there is no fixed file extension.

By default, a file contains just the values, one on each line, in order of the (indices of the) states.
For example, the transient probabilities for [dtmc.prism](#dtmc) at time 2 (`-tr 2 -exporttransient dtmc.txt`) are:

```text
0.25
0.0
0.125
0.5
0.125
0.0
```

[Options](../RunningPRISM/ComputingSteady-stateAndTransientProbabilities.md#export-options) for the switches change what is shown.
With `indices`, each line is of the form `i=x`, where `i` is the index of the state (starting from 0) and `x` is the value.
With `states`, it is `(x1,...,xn)=x`, where `x1,...,xn` are the values of each variable in the state, like in a [states file](#sta).
With `indices` and `states`, it is `i:(x1,...,xn)=x`:

```text
0:(0)=0.25
1:(1)=0.0
2:(2)=0.125
3:(3)=0.5
4:(4)=0.125
5:(5)=0.0
```

With `zeros=false`, states whose value is zero (or false) are omitted:

```text
0=0.25
2=0.125
3=0.5
4=0.125
```

Values can also be integers or Booleans (`true` or `false`), when exporting results of model checking.
For Booleans, `zeros=false` shows just the states for which the value is true, e.g., `3:(3)`, without the value.

What is shown by default depends on whether you export to a file, or to the screen or log:

| Option | File | Screen/log |
| --- | --- | --- |
| `zeros` | `true` | `false` |
| `indices` | `false` (but `true` with `zeros=false`) | `true` |
| `states` | `false` | `true` |
| `precision` | in full | in full |

The exception is transient probabilities computed using [fast adaptive uniformisation](../ConfiguringPRISM/SolutionMethodsAndOptions.md#fau),
which does not construct the whole model: states are always shown by default, and their indices are not available.

<a id="components"></a>
## Strongly connected components and end components

The [(bottom) strongly connected components](../RunningPRISM/ImportingAndExportingModels.md#scc) (SCCs or BSCCs) of a model,
or the maximal end components (MECs) of an MDP, are exported as a list of the states in each one.
The first line lists the names of all the variables in the model. Then, each component has a header, with its number and the total number of components,
followed by one line for each state, of the form `i:(x1,...,xn)`, as in a [states file](#sta).

For example, the SCCs of [dtmc.prism](#dtmc) (`-exportsccs`) are:

```text
Variables: (s)

SCC 1/4:
0:(0)
1:(1)

SCC 2/4:
2:(2)
5:(5)

SCC 3/4:
3:(3)

SCC 4/4:
4:(4)
```

The components can be in any order (this may differ between PRISM's [computation engines](../ConfiguringPRISM/ComputationEngines.md)).
SCCs that are trivial, i.e., a single state with no transition to itself, are not included.

The default is the same for files and for the screen. [Options](../RunningPRISM/ImportingAndExportingModels.md#scc) for the switches
can omit the indices of states (`indices=false`), the values of variables (`states=false`) or the headers (`headers=false`).
Without headers, components are still separated by a blank line.
For example, the MECs of [mdp.prism](#mdp), exported with `-exportmecs mecs.txt:states=false,headers=false`, are:

```text
3

2

0
1
```

<a id="source"></a>
## Source PRISM files

The examples above were exported by PRISM from the following models.
Each is shown with a diagram of the resulting model, in which states are labelled with their indices, as used in the files above.

<a id="dtmc"></a>
### dtmc.prism

A DTMC with 6 states and a reward structure `"r"`:

[dtmc.prism](../files/dtmc.prism "include")

![The DTMC for dtmc.prism, with states 0 to 5: from 0, to 1 or 3 with probability 0.5 each; from 1, to 0 with probability 0.5 and to 2 or 4 with 0.25 each; 2 goes to 5 and 5 back to 2; 3 and 4 loop.](../files/dtmc.svg)

<a id="mdp"></a>
### mdp.prism

An MDP with 4 states and 5 choices, labelled with actions, with labels `"heads"`, `"tails"` and `"end"`,
and a reward structure `"r"` on actions `b` and `c`:

[mdp.prism](../files/mdp.prism "include")

![The MDP for mdp.prism: state 0 has one choice, labelled a, to 1; state 1 has two choices, b back to 0 (probability 0.7) or staying in 1 (0.3), and c to 2 or 3 (0.5 each); states 2 and 3 loop, with action a.](../files/mdp.svg)

<a id="poll2"></a>
### poll2.prism

A CTMC with 12 states: a polling system with two stations (the same as `poll2.prism` in the `prism-examples/ctmcs/polling` directory).
The values of its variables in each state are listed in the [states file](#sta) above:
states 0 to 5 have the server at station 1 (`s=1`), on the left, and states 6 to 11 at station 2, on the right.

[poll2.prism](../files/poll2.prism "include")

![The CTMC for poll2.prism, with 12 states and 22 transitions: arrivals at the stations have rate 0.5, the server moves on or starts serving at rate 200, and serving takes rate 1.](../files/poll2.svg)

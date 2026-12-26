# Other options

This page describes some further options, not covered elsewhere in this section.
All the options available from the command line are listed in "[Command-line switches](../Reference/CommandLineSwitches.md)".

<a id="output"></a>
## Output and logging

From the command line, the log can be written to a file instead of the screen with [`-mainlog <file>`](../Reference/CommandLineSwitches.md#mainlog);
add `:append` (e.g. `-mainlog log.txt:append`) to add to the end of an existing file rather than overwrite it.

To increase the amount of information displayed by PRISM (in particular, to display lists of states and probability vectors), you can use the "Verbose output" option (activated with command-line switch [`-verbose`](../Reference/CommandLineSwitches.md#verbose) or `-v`). To display additional statistics about MTBDDs after model construction, use the "Extra MTBDD information" option (switch [`-extraddinfo`](../Reference/CommandLineSwitches.md#extraddinfo)) and, to view MTBDD sizes during the process of reachability, use option "Extra reachability information" (switch [`-extrareachinfo`](../Reference/CommandLineSwitches.md#extrareachinfo)).

To see how iterative numerical methods progress, the switch [`-exportiterations`](../Reference/CommandLineSwitches.md#exportiterations)
(or GUI option "Export iterations (debug/visualisation)") writes the solution vector at each iteration to the file `iterations.html`, for debugging or visualisation.

<a id="construction"></a>
## Model construction

<a id="probchecks"></a>
### Probability/rate checks

By default, when constructing a model, PRISM checks that all probabilities and rates are within acceptable ranges (i.e. are between 0 and 1, or are non-negative, respectively). For DTMCs and MDPs, it also checks that the probabilities sum up to one for each command. These checks are often very useful for highlighting user modelling errors and it is strongly recommended that you keep them enabled, however if you need to disable them you can do so via option "do prob checks?" in the GUI or command-line switch [`-noprobchecks`](../Reference/CommandLineSwitches.md#noprobchecks).

Similar checks are made when [importing a model](../RunningPRISM/ImportingAndExportingModels.md#importing). Since the probabilities in a file may have been rounded, their sums are allowed to differ from 1 by up to 1e-5. You can change this using the option "Probability sum threshold" (or command-line switch [`-sumroundoff`](../Reference/CommandLineSwitches.md#sumroundoff)), e.g., `-sumroundoff 1e-3` for probabilities with only 4 digits. This does not affect the checks for models in the PRISM language, where sums can differ from 1 by at most 1e-12.
For interval models, the lower bounds should sum to at most 1 and the upper bounds to at least 1. For CTMCs, this check only applies to UMB files, which store probabilities and exit rates separately.
Disabling the checks, as above, means that the probabilities in imported models can have any sum. Other problems, such as negative probabilities, are still reported as errors.

In [exact mode](ComputationEngines.md#exact), PRISM also displays a warning if the probabilities in an imported model do not sum to *exactly* 1, since results may then be wrong. To avoid this, export the model in exact mode too.

<a id="model-checking"></a>
## Model checking

<a id="precomputation"></a>
### Precomputation

By default, PRISM's probabilistic model checking algorithms use an initial *precomputation* step which uses graph-based techniques to efficiently detect trivial cases where probabilities are 0 or 1. This can often result in improved performance and also reduce round-off errors. Occasionally, though, you may want to disable this step for efficiency (e.g. if you know that there are no/few such states and the precomputation process is slow). This can be done with the [`-nopre`](../Reference/CommandLineSwitches.md#nopre) switch. You can also disable the individual algorithms for probability 0/1 using switches [`-noprob0`](../Reference/CommandLineSwitches.md#noprob0) and [`-noprob1`](../Reference/CommandLineSwitches.md#noprob1).

The explicit engine speeds up precomputation (and some other graph algorithms) by first computing the predecessor relation of the model;
[`-noprerel`](../Reference/CommandLineSwitches.md#noprerel) switches this off, saving the memory it needs.

<a id="fairness"></a>
### Fairness

Sometimes, model checking of properties for MDPs requires fairness constraints to be taken into account.
See e.g. [[BK98](../Reference/References.md#BK98)],[[Bai98](../Reference/References.md#Bai98)] for more information.
To enable the use of fairness constraints (for [`P` operator](../PropertySpecification/ThePOperator.md#nondeterminism) properties), use the [`-fair`](../Reference/CommandLineSwitches.md#fair) switch.

<a id="pmaxquotient"></a>
### End components

For maximum probabilities in MDPs, the switch [`-pmaxquotient`](../Reference/CommandLineSwitches.md#pmaxquotient)
makes PRISM first collapse each maximal end component (MEC) of the model into a single state, and compute in this quotient model.

<a id="sccmethod"></a>
### SCC decomposition

Some algorithms, e.g. for steady-state probabilities and LTL model checking, decompose the model into strongly connected components (SCCs).
For the symbolic engines, the algorithm used for this can be chosen with [`-sccmethod <name>`](../Reference/CommandLineSwitches.md#sccmethod)
(or the GUI option "SCC decomposition method"): `xiebeerel`, `lockstep` (the default) or `sccfind`.

<a id="timeouts"></a>
## Time-outs

The command-line version of PRISM has a time-out option, specified using the switch [`-timeout <n>`](../Reference/CommandLineSwitches.md#timeout).
This causes the program to exit after `<n>` seconds if it has not already terminated by that point.
This is particularly useful for benchmarking scenarios where you wish to ignore runs of PRISM that exceed a certain length of time.

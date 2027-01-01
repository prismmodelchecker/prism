# Transient and steady-state probabilities

If the model is a CTMC or DTMC, it is possible to compute corresponding vectors of
steady-state or transient probabilities directly
(rather than indirectly by analysing a property which requires their computation).
From the GUI, select an option from the "Model | Compute" menu.
For transient probabilities, you will be asked to supply the
time value for which you wish to compute probabilities.
From the command-line, add the `-steadystate` (or `-ss`) switch for steady-state probabilities
or the `-transient` (or `-tr`) switch for transient probabilities, again specifying a time value in the latter case:

```shell
prism poll2.prism -ss
prism poll2.prism -tr 2.0
```

Here, [`poll2.prism`](../files/poll2.prism) is a CTMC model of a simple polling system (also shown, with a diagram, in "[Explicit model files](../Reference/ExplicitModelFiles.md#poll2)").
The probabilities are computed for all states of the model and displayed,
either on the screen (from the command-line) or in the log (from the GUI).

To instead export the vector of computed probabilities to a file, use the "Model | Compute/export" option from the GUI, or the [`-exportsteadystate`](../Reference/CommandLineSwitches.md#exportsteadystate) and [`-exporttransient`](../Reference/CommandLineSwitches.md#exporttransient) switches from the command-line:

```shell
prism poll2.prism -ss -exportsteadystate poll2-ss.txt
prism poll2.prism -tr 2.0 -exporttransient poll2-tr2.txt
```

By default, the file contains just the probabilities, one on each line, for all states of the model, in order of their indices.
In the log, only states whose probability is not zero are shown, with their indices and the values of their variables.

<a id="export-options"></a>
From the command-line, you can add options after the file name, e.g., to use Matlab format,
or to only include states whose probability is not zero, showing the values of their variables:

```shell
prism poll2.prism -ss -exportsteadystate poll2_ss.m:format=matlab
prism poll2.prism -ss -exportsteadystate poll2_ss.txt:zeros=false,states
```

The options are:

- `format` (`explicit` or `matlab`): plain text (the default) or Matlab; `matlab` is short for `format=matlab`
- `states` (`true` or `false`): whether to show the values of variables for each state (plain text only)
- `indices` (`true` or `false`): whether to show the index of each state (plain text only)
- `zeros` (`true` or `false`): whether to include states whose value is zero
  (for a plain text file without them, `indices` is then `true` by default, to identify the others)
- `precision` (`<n>`): use `<n>` significant figures (by default, values are shown in full)

The [`-exportmatlab`](../Reference/CommandLineSwitches.md#exportmatlab) switch selects Matlab format for all exports.

See "[Explicit model files](../Reference/ExplicitModelFiles.md#vectors)" for details of the plain text formats, with examples.

## Initial probability distributions

By default, for both steady-state and transient probability computation,
PRISM assumes that the initial probability distribution of the model is
an equiprobable choice over the set of initial states.
You can override this and provide a specific initial distribution. This is done using the `-importinitdist` switch. The format for this imported distribution is the same as the (plain text) one exported by PRISM by default, i.e. simply a list of probabilities for all states separated by new lines. Lines can also include the index of the state, as `i=x`, e.g., when exported with the option `zeros=false`, in which case omitted states have probability zero. For example, this:

```shell
prism poll2.prism -tr 1.0 -exporttransient poll2-tr1.txt
prism poll2.prism -tr 1.0 -importinitdist poll2-tr1.txt -exporttransient poll2-tr2.txt
```

is (essentially) equivalent to this:

```shell
prism poll2.prism -tr 2.0 -exporttransient poll2-tr2.txt
```

## Ranges of time values

Finally, you can compute transient probabilities for a range of time values, e.g.:

```shell
prism poll2.prism -tr 0.1:0.01:0.2
```

which computes transient probabilities for the time points 0.1, 0.11, 0.12, ..., 0.2. In this case, the computation is done incrementally, with probabilities for each time point being computed from the previous point for efficiency.

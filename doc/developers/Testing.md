# Testing

PRISM has a regression test suite, in the [`prism-tests`](../../prism-tests) folder of the repository,
and [JUnit](https://junit.org/junit5/) unit tests for the Java code, in [`prism/unit-tests`](../../prism/unit-tests).
[GitHub](https://github.com/prismmodelchecker/prism/actions/workflows/make-tests.yml) runs both on every pull request.

## Which tests to run

Run these from the `prism` folder, after rebuilding (see [What to rebuild](Building.md#what-to-rebuild)).
While working on a change, use the first few. Run the full suite before submitting it.

| To check | Run |
|---|---|
| that the build works | `make test` |
| one model and its properties | `bin/prism <model> <props> <switches> -test` |
| one test, or one folder of tests | `etc/scripts/prism-auto -t -m <model or folder> -p ./bin/prism` |
| a larger folder of tests | the same, plus `--nailgun --ngprism ./bin/ngprism` (see [below](#nailgun)) |
| the unit tests | `make unittests` |
| one unit test class | `java -Djava.library.path=lib -cp "classes:lib/*" org.junit.platform.console.ConsoleLauncher --select-class <package.TestClass> --details=summary` |
| the full regression test suite | `make tests` |
| the full suite with every engine (slow) | `make testsfull` |

- `make unittests` only recompiles the tests, not the code they test: run `make prism_java` first.
  The command for one class compiles nothing, so run `make unittests` before it if you have changed the tests
  (and on Windows, write `;` instead of `:`).
- Some unit tests need PRISM's native library, and are [skipped without it](#unit-tests):
  check that the summary says `0 tests aborted`.
- Always use `-m` with `prism-auto -t`. Without it, `prism-auto` checks every model against every properties file in a folder,
  and the mismatched pairs give misleading failures (e.g. "Undeclared label").
- Always give `-p ./bin/prism`. Otherwise `prism-auto` runs whatever `prism` is on your `PATH`,
  which may not be the build you meant to test.
- Extra `prism-auto` options can be passed to `make tests` with `TESTS_ARGS=...`.
- In PRISM-games, `make testz3`, `make testyices` and `make testppl` check that its extra libraries work.

**To see whether tests passed:** `prism-auto` ends with a count of successes and failures, and its exit code is 1 if any test failed.
So is that of `prism -test`. But the exit code of `prism -testall` is 0 even if tests fail: look for `Testing result: FAIL` in its output.

Also check that the tests you meant to run did run, i.e. that the number of successes is what you would expect, not 0.
Tests that are skipped, unsupported or stopped by a timeout are counted separately, and don't affect the exit code.
In particular, `make testsfull` has a timeout of one minute for each test and leaves out the tests of exporting,
so it doesn't replace `make tests`.

## Test mode

PRISM has some built-in support for testing.
In particular, the command-line version of the tool has a _test mode_,
enabled by using the `-test` switch.
When in test mode, PRISM looks for the expected result of each property that it is checking,
embedded in a comment immediately before the property.
It then checks that the computed result is correct and reports an error if not.

The specification of an expected result looks like this:

```prism
// RESULT: 0.5
P=? [ F "goal" ]
```

and a run of PRISM in test mode looks like:

```shell
prism model.prism model.props -test
```

For each correctly checked property, PRISM displays a line of the form:

```text
Testing result: PASS
```

after the result of model checking.
If the result is incorrect, PRISM displays an error message

```text
Testing result: FAIL: Wrong result (expected 0.5, ...)
```

and terminates immediately. If you want to see the testing result
for all properties, regardless of correctness, use the switch `-testall` instead:

```shell
prism model.prism model.props -testall
```

## Result specification

The `RESULT` notation illustrated above allows a variety of different types of expected results to be specified, depending on the type and result of the property being checked.

Some typical examples, of varying types, are:

```prism
// RESULT: 0.5
Pmax=? [ F s=2 ];

// RESULT: 1/2
Pmax=? [ F s=2 ];

// RESULT: true
P<0.6 [ F s=2 ];

// RESULT: 2
ceil(Pmax=? [ F s=2 ]) + 1;
```

Notice that you can use rationals (e.g. `1/2` above) if you know the exact result.
Conversely, if the result is only known to fall within some range, an interval can be given:

```prism
// RESULT: [0.43120,0.43122]
Pmax=? [ F s=2 ];
```
If PRISM generates numerical results to a known level of accuracy,
then this is used when checking the result.
If not, a default accuracy of 1e-5 (relative error) is used.

If PRISM _should_ generate an error on a particular property, you can specify this as follows:

```prism
// RESULT: Error
Pmax=? [ F<=(-1) s=2 ];
```

You can also specify that one or more specific words should occur in the error message that results when checking the property:

```prism
// RESULT: Error:bound
Pmax=? [ F<=(-1) s=2 ];

// RESULT: Error:negative,bound
Pmax=? [ F<=(-1) s=2 ];
```

Commas separate the words, and what is between them can also be a phrase (e.g. `Error:Negative bound`). Upper/lower case is ignored.

Other special values are `Infinity`, `NaN` and `?` (don't check this result, which is reported as `NOT TESTED`).
Apart from error messages, a result specification can't contain spaces.

If the result of model checking depends on a constant, you can embed this information in the result too. For example:

```prism
// RESULT (N=1): 0.5
// RESULT (N=2): 0.75
// RESULT (N=3): 0.875
Pmax=? [ F s=2 ];
```

or:

```prism
// RESULT (K=1,N=1): 0.5
// RESULT (K=1,N=2): 0.75
// RESULT (K=2,N=1): 0.4
// RESULT (K=2,N=2): 0.65
Pmax=? [ F s=2 ];
```

Or, you can write the expected result as a PRISM expression in terms of the constant:

```prism
// RESULT: p/(4-2*p)
P=? [ F s=2 ];
```

<a id="strategies"></a>
## Testing strategies

To test the [strategies](../manual/RunningPRISM/Strategies.md) that PRISM generates, as well as its results,
use the switch [`-test:strat`](../manual/Reference/CommandLineSwitches.md#test) in place of `-test`:

```shell
prism mdp.prism mdp.props -test:strat -ex
```

The explicit engine (`-ex`) is the best choice, since strategies from the symbolic engines can't always be tested.
To carry on after a failure, add `-testall` (not `-testall:strat`, which doesn't test strategies).

For each property, PRISM then also generates a strategy and checks the property again
on the model induced by the strategy (essentially the one that `-exportstrat ...:type=induced` would export).
The two results should match:

- For a query such as `Pmax=? [ F "goal" ]`, the strategy should achieve the optimal value.
- For a bound such as `P>=0.5 [ F "goal" ]`, it should be a witness if the property holds and a counterexample if not.
- For POMDPs, whose results are approximate, the strategy's value should be no better than the computed bound.
- For a multi-objective query on an MDP, such as `multi(R{"a"}max=? [ C ], R{"b"}<=5 [ C ])`,
  each objective is checked separately under the strategy:
  the numerical objective, if any, should have the optimal value, and the others should meet their bounds.

Subformulas nested inside the property's operators are checked on the original model, not under the strategy.

The outcome is shown after the usual test result, with an explanation where needed:

| Outcome | Meaning |
|---|---|
| `Testing result: strategy PASS` | The results match. |
| `Testing result: strategy FAIL` | They don't, or there was an error. PRISM then terminates, unless `-testall` is used. |
| `Testing result: strategy UNSUPPORTED` | The strategy can't be generated or applied, e.g. because an action labels several choices in a state. |
| `Testing result: strategy SKIPPED` | There is no strategy to check (e.g. for a DTMC), or the property is not a single `P`, `R`, ... operator (possibly combined or compared with constants), uses a filter other than `state`, or is a Pareto query or an unsatisfiable multi-objective query. |

- Where a strategy leaves a reachable state's choice undefined for an unknown reason,
  the first choice is used (strategy export would report an error), and a warning is shown.
- As with `-exportstrat`, generating strategies may mean that PRISM switches to the explicit engine,
  or changes some settings for other engines, so results are not necessarily computed with the engine requested.

## The regression test suite

The regression test suite, as used by `make tests`, is in the `prism-tests` directory.

Tests are grouped into directories. A test usually comprises a model file (e.g. `model.prism`) and an accompanying properties file (e.g. `model.prism.props`) annotated with expected results. Optionally, there may be a file containing some command-line arguments needed to run the test (e.g. `model.prism.props.args`). Multiple lines in the `.args` file yield multiple tests.

This structure is designed to allow easy automatic testing using the `prism-auto` script, in [`prism/etc/scripts`](../../prism/etc/scripts).
The examples below leave out `-p ./bin/prism`, for brevity. For example:

```shell
prism-auto -m -t model.prism
```

runs PRISM in test mode on a specific test, and:

```shell
prism-auto -m -t .
```

recursively finds all tests in the current directory and runs PRISM in test mode on all of them. The `-m` (or `--matching`) tells `prism-auto` to look for properties files that have names matching each model, as in the example names above. The `-t` (or `--test`) switch enables test mode and also suppresses all output except for the result of testing.

When in test mode, `prism-auto` will also look for exported files (i.e. anything that is an argument of a switch starting `-export...`), and check it against a file containing the expected output, which should be present in the current directory. If you want to run a test that does not need a properties file, create a matching file ending in `.auto`, for example `model.prism.auto` or `model.prism.somename.auto`, containing the required command-line arguments (as in a `.args` file).

For example, to test exporting the transitions of `model.prism`, put the line `-exportmodel model.prism.tra` in `model.prism.export.auto`,
and the expected output in `model.prism.tra`, all in the same directory. `prism-auto` exports to a temporary file (`tmp.model.prism.tra`), compares the two
and displays `Testing export model.prism.tra: PASS`. There are examples in
[`prism-tests/functionality/export`](../../prism-tests/functionality/export).

You can use other features of `prism-auto` too, for example, you can run the tests using a different version of PRISM, using `-p` (or `--prog`):

```shell
prism-auto -m -t -p /my/branch/of/prism .
```

or you can pass additional argument(s) to PRISM using `-x` (or `--extra`), e.g.:

```shell
prism-auto -m -t -x -s .
```

```shell
prism-auto -m -t -x "-s -gs" .
```

You can achieve the same thing by providing a global `.args` file. For example, create a file called `test.args` with one line "`-s -gs`"
and then specify this to `prism-auto` using the `-a` (or `--args`) switch:

```shell
prism-auto -m -t -a test.args .
```

If the global `.args` file contains multiple lines, then prism is executed once for each line.

Use `-e` (or `--echo`) to just echo the test commands to the terminal, rather than execute them:

```shell
prism-auto -m -t -e .
```

or use `--echo-full` for expanded functionality which also prints out additional commands mimicking additional outputs, checks and exports done by `prism-auto`.

Use switch `--test-all` to run PRISM with the `-testall` (rather than `-test`) switch mentioned above:

```shell
prism-auto -m -t --test-all .
```

Type `prism-auto --help` to see more available options.

<a id="nailgun"></a>
## Running tests faster with Nailgun

Starting a new Java virtual machine for each test is slow when there are thousands of small tests.
With `--nailgun`, `prism-auto` runs PRISM in one persistent JVM, through `bin/ngprism`, which is much faster.
`make tests` does this. Each run of `prism-auto` starts its own server (`prism -ng:port=<n>`) on a free port,
so several runs can go in parallel. Use `--ngport` to pick the port instead.

You can also use it by hand: start a server with `bin/prism -ng &`, use `bin/ngprism` in place of `bin/prism`,
and stop the server with `bin/ngprism stop`. Restart the server after recompiling, or it will carry on running the old code.

## Writing tests

- Test what the change is about, and keep each test small and fast.
- When fixing a bug, add a test to [`prism-tests/bugfixes`](../../prism-tests/bugfixes) that failed before the fix.
  Put tests of features in the folder of [`prism-tests/functionality`](../../prism-tests/functionality) that fits best
  (e.g. `verify/mdps`, `language`, `export`; or, in PRISM-games, `verify/smgs` and `verify/csgs`).
- A typical test is three files: `name.prism`, `name.prism.props` (with a `RESULT` comment for each property)
  and, to run it with particular switches or several engines, `name.prism.props.args`.
- Start the model with a comment saying what is being tested.
- Work out the expected result independently of the code being tested if you can, rather than copying PRISM's output,
  and use a fraction (e.g. `1/3`) where the result is known exactly.
- Don't write expected results that depend on one particular optimal strategy (or policy) when there are several:
  PRISM doesn't specify which one it picks. Only test a strategy when it is the only optimal one.
- For code that is easier to test directly, add a [unit test](#unit-tests).

While a feature is being developed, its tests can go in a folder `prism/tests`, which `make tests` also runs
(or `make testslocal` on its own). Move them to `prism-tests` when they are stable.

<a id="unit-tests"></a>
## Unit tests

The JUnit tests are in `prism/unit-tests`, in the same package as the class they test. Class names end in `Test`.

Most are pure Java, and should stay that way: use the explicit engine, the simulator or the classes themselves where you can.
But a test can use PRISM's native library (`lib/libprism`, built by `make`) if what it tests needs it,
i.e. the symbolic engines and anything that uses MTBDDs (`JDD`). Such tests:

- must be skipped, not fail, if the library can't be loaded, so that the others can be run without a full build.
  Call `System.loadLibrary("prism")` first, and turn an `UnsatisfiedLinkError` into a failed assumption
  (see e.g. `symbolic.StateValuesPrintTest`);
- should do this just for the cases that need it, if a test class also covers the explicit engine
  (see e.g. `io.ParallelTransitionRewardsTest`).

`make unittests` tells Java where the library is (`-Djava.library.path=lib`), so no tests should be skipped after a full build.
JUnit counts those that are as "aborted", not as failures.

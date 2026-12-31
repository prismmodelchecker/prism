# Architecture

PRISM is mostly written in Java, with C/C++ code (called through JNI) for its symbolic engines.
This page gives an overview of how the code is organised. For more detail, see the Javadoc
(`make javadoc`) and the comments in the code itself.

## Entry points

- **Command line:** `bin/prism` runs [`prism.PrismCL`](../../prism/src/prism/PrismCL.java).
- **GUI:** `bin/xprism` runs [`userinterface.GUIPrism`](../../prism/src/userinterface/GUIPrism.java).
- **Java API:** other programs can call PRISM through the class [`prism.Prism`](../../prism/src/prism/Prism.java),
  which has methods to load models, build them and check properties. The command-line tool and the GUI use it too.
  See [prism-api](https://github.com/prismmodelchecker/prism-api) for examples.
- **Nailgun:** `bin/ngprism` runs PRISM in a persistent JVM, which is much faster for many short runs,
  e.g. in testing (see [Testing](Testing.md#nailgun)).

## From model to result

A typical run of the command-line tool goes through these steps:

1. **Parsing.** [`prism.PrismCL`](../../prism/src/prism/PrismCL.java) reads the command-line switches
   and calls the [`prism.Prism`](../../prism/src/prism/Prism.java) API, which parses the model
   (into a `parser.ast.ModulesFile`) and the properties (into a `parser.ast.PropertiesFile`),
   using the parser in `parser` (see [Parsers](Building.md#parsers)).
2. **Model building.** The model is explored from its initial states and built in the data structures of the selected engine:
   - for the explicit engine, by [`explicit.ConstructModel`](../../prism/src/explicit/ConstructModel.java),
     which works through the [`prism.ModelGenerator`](../../prism/src/prism/ModelGenerator.java) interface
     (for PRISM language models, `simulator.ModulesFileModelGenerator`);
   - for the symbolic engines, by `symbolic.build.Modules2MTBDD`, as MTBDDs.

   Models can also be imported from files (the `io` package).
3. **Model checking.** Each property is checked by a model checker for the model's type and the engine, e.g.
   `explicit.DTMCModelChecker` or `explicit.MDPModelChecker` (created by `explicit.StateModelChecker.createModelChecker`),
   which works recursively through the property's syntax tree. The result, plus any strategy, comes back as a `prism.Result`.

The `ModelGenerator` and `RewardGenerator` interfaces are also the way to connect a model written in another language
or in code, rather than in the PRISM language, to PRISM's model building and checking.

## Engines

PRISM has four engines (see also [the manual](../manual/ConfiguringPRISM/ComputationEngines.md)):

| Engine | Switch | Implementation |
|---|---|---|
| MTBDD | `-mtbdd` | symbolic, using BDDs and MTBDDs (CUDD, via JNI) |
| Sparse | `-sparse` | MTBDDs for model building, sparse matrices for numerical computation (C++, via JNI) |
| Hybrid | `-hybrid` | MTBDDs and sparse matrices combined (C++, via JNI) |
| Explicit | `-explicit` / `-ex` | explicit-state, in Java |

The explicit engine is the most actively developed, and supports the widest range of model types and properties.
The symbolic engines are described in [Symbolic engines](SymbolicEngines.md).

## Source packages

The Java and C/C++ source is in [`prism/src`](../../prism/src):

| Package | Contents |
|---|---|
| `prism` | the main API (`Prism`), the command-line tool (`PrismCL`), settings (`PrismSettings`), model types and core interfaces |
| `parser` | the PRISM language parser (JavaCC grammar `PrismParser.jj`); the syntax tree classes are in `parser.ast` |
| `explicit` | the explicit engine: model classes (e.g. `DTMCSimple`, `MDPSimple`) and model checkers |
| `symbolic` | the symbolic engines' model building (`symbolic.build`), models (`symbolic.model`) and model checkers (`symbolic.comp`) |
| `mtbdd`, `sparse`, `hybrid` | the numerical and graph algorithms of the symbolic engines, called by `symbolic.comp` (C++, with Java wrappers) |
| `dd`, `jdd`, `odd`, `dv` | MTBDDs: a C++ layer over CUDD (`dd`), its Java wrapper (`jdd`), offset-labelled BDDs and vectors of doubles |
| `simulator` | the simulator and statistical model checking; also `ModulesFileModelGenerator` |
| `param` | parametric model checking (rational functions) |
| `pta` | probabilistic timed automata |
| `automata`, `acceptance`, `jltl2ba`, `jltl2dstar` | LTL to automata translation, and acceptance conditions |
| `strat` | strategies: representation, export and application |
| `solver` | linear programming solvers (lp_solve) |
| `io` | importing and exporting models and results |
| `settings` | setting types and their editors, used in the GUI's options |
| `userinterface` | the GUI (Swing); `GUIPrism` is its main class |
| `common`, `csv`, `cex`, `pepa` | utility classes, reading CSV files, counterexamples, and translation from PEPA |

PRISM-games has the same packages, with its own classes added to them: mostly in `explicit`, for turn-based and
concurrent stochastic games (e.g. `SMG`, `CSG` and their model checkers), and also in `prism` and `strat`.
Games are built and checked with the explicit engine, except that the MTBDD engine has some support for turn-based games
(`GamesModel` and `GamesModelChecker`, in `symbolic`). Some methods use [extra libraries](Building.md#games-libraries):
SMT solvers for equilibria of concurrent games (`CSGModelCheckerEquilibria`), and PPL for multi-objective properties
of turn-based games (`SMGModelChecker`).

[`prism/src/README.txt`](../../prism/src/README.txt) has notes on some other packages.

## Where to make common changes

| To change | Look at |
|---|---|
| a command-line switch | `PrismCL` (its calls to `addSwitch`), or `PrismSettings` for switches that set an option |
| the syntax of models or properties | `PrismParser.jj`, the classes in `parser.ast`, and the checks and transformations in `parser.visitor` |
| a built-in function (e.g. `min`) | `parser.ast.ExpressionFunc` |
| how a property is checked | `ProbModelChecker` and the checkers for each model type, in `explicit` and in `symbolic.comp` |
| the types of model | `prism.ModelType` |
| an import or export format | `io` (e.g. `ModelExportFormat`) |

Most features of the property language are implemented separately for the explicit and the symbolic engines,
so check whether a change is needed in both. If only some engines support a feature,
the others should report that (with a `PrismNotSupportedException`), not give a wrong answer.

<a id="umbj"></a>
## The umbj library

Import and export of models in the UMB format is a standalone library, umbj
([pmc-tools/umbj](https://github.com/pmc-tools/umbj)). Most of its development happens in PRISM,
in `src/io/github/pmctools/umbj`, and is then ported across. Code there must not use any other PRISM classes,
and changes to it go in their own commits (see [Contributing](Contributing.md#commit-messages)).

# Building PRISM

This page has the details of building PRISM from source; for the short version, and how to obtain the code,
see [Getting started](GettingStarted.md). It applies to PRISM-games too, except where noted.

You need GNU make, a C/C++ compiler (e.g. gcc/g++) and a Java Development Kit (version 11 or later).
PRISM-games also needs `patchelf` on Linux. Python 3 is needed for the regression tests.
On Windows, PRISM is built with Cygwin: see [the manual](../manual/GettingStarted/Installing.md#cygwin).

Then, from the top-level folder of the repository:

```shell
cd prism
make
make test
```

If the build worked, `make test` displays `Testing result: PASS`.
Most build, test and run commands are run from the `prism` folder, as in the rest of this guide.

## Build targets

| Command | What it does |
|---|---|
| `make` | full build: CUDD, the native (C/C++) libraries and the Java code |
| `make prism_java` | just the Java code (quicker, after changes only to Java) |
| `make parser` | regenerate the parser with JavaCC, then compile (see [Parsers](#parsers)) |
| `make test` | check a single property, to see that the build worked |
| `make testz3`, `make testyices`, `make testppl` | the same for the extra libraries in PRISM-games |
| `make tests` | run the regression test suite (see [Testing](Testing.md)) |
| `make unittests` | compile and run the JUnit unit tests |
| `make javadoc` | generate Javadoc, in `javadoc/` |
| `make doc` | build the HTML copy of the manual in `../manual` (see [Preparing a release](Releases.md)) |
| `make clean` | remove the compiled Java and native code (not CUDD or the external libraries) |
| `make clean_all` | also clean CUDD and the external libraries |

Run the build you have just made with `bin/prism` (or `bin/xprism` for the GUI), not a `prism` on your `PATH`,
which may be a different installation.

`make binary` packages the compiled code as `lib/prism.jar`, for binary releases.
Don't use it during development: `bin/prism` puts `lib/prism.jar` ahead of `classes/` on the classpath,
so a stale jar silently hides newly compiled code. `make clean_binary` removes it.

## What to rebuild

| After changing | Run |
|---|---|
| branch, or after pulling changes | `make` (or `make prism_java` if only Java code differs; `make clean` first if header files or native methods do) |
| Java code | `make prism_java` |
| Java code, before running unit tests | `make prism_java`, then `make unittests` (which only recompiles the tests) |
| C/C++ source files (`.cc`) | `make` |
| C/C++ header files (`.h`), or the declarations of native methods in Java (from which headers are generated) | `make clean`, then `make` (the build doesn't track which files include them) |
| the grammar, `PrismParser.jj` | `make parser` |
| launch scripts | `make` (edit the originals in `src/bin`: those in `bin` are generated) |

`bin/prism` contains the full path of the folder it was built in. So if you copy or move a build (e.g. to another
git worktree, to save compiling everything again), it still runs the code in the original folder,
until you run `./install.sh silent` in the new one.

## If the build fails

The build detects the operating system (`OSTYPE`), the architecture (`ARCH`) and the location of Java (`JAVA_DIR`).
If it gets one wrong, or you want to use a different version of Java, set them yourself, for example:

```shell
make OSTYPE=linux ARCH=aarch64
make JAVA_DIR=/usr/lib/jvm/java-21-openjdk JAVAC=/usr/lib/jvm/java-21-openjdk/bin/javac
```

`JAVA_DIR` is only used to find the JNI header files: the code is compiled with the `javac` on your `PATH`,
unless you set `JAVAC` too. The manual has more on [compiling](../manual/GettingStarted/Installing.md#source)
and [troubleshooting](../manual/GettingStarted/Troubleshooting.md).

<a id="scripts"></a>
## Scripts for a fresh machine

There are scripts in [`prism/etc/scripts`](../../prism/etc/scripts) to set up a fresh machine or VM:

- `prism-install-ubuntu` and `prism-install-fedora` (for Fedora-based Linux, e.g. Amazon Linux)
  install the packages needed, clone the repository from GitHub, build it and run a test.
- On Windows, `prism-install-windows.bat` installs Java and Cygwin;
  then `prism-install-cygwin`, run in Cygwin, clones, builds and tests.

You don't need a copy of the repository first. For example, on Ubuntu:

```shell
/bin/bash <(curl -fsSL https://raw.githubusercontent.com/prismmodelchecker/prism/master/prism/etc/scripts/prism-install-ubuntu)
```

Add `--nobuild` at the end to stop after cloning. PRISM-games has its own copies of the scripts:
use `prism-games` instead of the first `prism` after `prismmodelchecker` in the URL.

## Layout of the repository

```text
prism/            the code (this is where you run make)
  src/            Java and C/C++ source (see Architecture)
  unit-tests/     JUnit unit tests
  bin/            launch scripts: prism, xprism, ngprism (Nailgun)
  lib/            jar files and the compiled native libraries
  ext/            external libraries built with PRISM (e.g. lp_solve)
  etc/scripts/    utilities: prism-auto, prism-log-extract, install scripts, ...
  etc/tests/      a few models for quick checks (make test)
  classes/, obj/  build output
prism-tests/      the regression test suite
prism-examples/   example models and properties, included in releases
cudd/             the CUDD library (C)
doc/              the manual and this guide (Markdown)
```

## Dependencies

PRISM aims to need as little as possible to be installed, so its libraries are either built from source
along with PRISM or included in binary form for each operating system.

- **CUDD:** PRISM uses a customised version of the [CUDD](https://github.com/ivmai/cudd) library for BDDs and MTBDDs.
  It is in `cudd/` and is compiled by the main build.
  The changes are tracked in the [cudd](https://github.com/prismmodelchecker/cudd) repository.
- **Java libraries:** PRISM's jar files are included, pre-compiled, in `prism/lib`.
  Those from Maven Central are managed with Gradle: see [`prism/etc/jars/README.md`](../../prism/etc/jars/README.md)
  (`gradle -p etc/jars syncLibs` fetches them into `lib`). The others are downloaded from the
  [PRISM website](https://www.prismmodelchecker.org/other-downloads/). [`prism/lib/README.md`](../../prism/lib/README.md) lists them all.
- **External libraries:** those in `prism/ext` are compiled from source, or provided pre-compiled,
  and copied to `lib` by the build: see [`prism/ext/README.md`](../../prism/ext/README.md).
- **lp_solve:** PRISM includes a modified version of [lp_solve](https://lpsolve.sourceforge.net/5.5/) and its Java wrapper,
  in [`prism/ext/lpsolve55`](../../prism/ext/lpsolve55) and [`prism/ext/lp_solve_5.5_java`](../../prism/ext/lp_solve_5.5_java).
  They are compiled by the main build, except on Windows, where pre-compiled binaries are included.

<a id="games-libraries"></a>
PRISM-games also includes, as pre-compiled binaries with their Java interfaces:

- **Z3:** the [Z3](https://github.com/Z3Prover/z3) SMT solver
  (notes: [`ext/z3/README.md`](https://github.com/prismmodelchecker/prism-games/tree/master/prism/ext/z3/README.md));
- **Yices 2:** the [Yices 2](https://yices.csl.sri.com/) SMT solver and its [Java bindings](https://github.com/SRI-CSL/yices2_java_bindings),
  with [GMP](https://gmplib.org/) included statically
  (notes on compiling them: [`ext/yices/README.md`](https://github.com/prismmodelchecker/prism-games/tree/master/prism/ext/yices/README.md));
- **PPL:** the [Parma Polyhedra Library](https://www.bugseng.com/parma-polyhedra-library), also with GMP
  (notes: [`ext/ppl/README.md`](https://github.com/prismmodelchecker/prism-games/tree/master/prism/ext/ppl/README.md);
  a version modified for easier building is in the [ppl](https://github.com/prismmodelchecker/ppl) repository).

## Parsers

The modelling and property languages are parsed by a parser generated with [JavaCC](https://javacc.github.io/javacc/) (version 7),
from [`prism/src/parser/PrismParser.jj`](../../prism/src/parser/PrismParser.jj).
The generated Java code is in the repository, so you only need JavaCC if you change the grammar.
Then run `make parser`, which regenerates the parser and recompiles the Java code.

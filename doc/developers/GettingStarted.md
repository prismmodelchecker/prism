# Getting started

This page is a quick route to a working copy of PRISM or PRISM-games that you can build, run and change.
Everything here applies to both tools; only the names of the repositories differ.
If you use an IDE, see also how to [set it up](#ide).

## Obtaining the code

The source code is on GitHub, where the `master` branch has the latest version:

- [prismmodelchecker/prism](https://github.com/prismmodelchecker/prism): PRISM
- [prismmodelchecker/prism-games](https://github.com/prismmodelchecker/prism-games): PRISM-games, which extends PRISM

Clone the one you need (or your own fork of it, if you plan to [contribute](Contributing.md) changes):

```shell
git clone https://github.com/prismmodelchecker/prism.git
```

```shell
git clone https://github.com/prismmodelchecker/prism-games.git
```

The source code of each release can be downloaded from the website
([PRISM](https://www.prismmodelchecker.org/download/), [PRISM-games](https://www.prismmodelchecker.org/games/download/))
or from GitHub ([PRISM](https://github.com/prismmodelchecker/prism/releases),
[PRISM-games](https://github.com/prismmodelchecker/prism-games/releases)).

For a fresh machine or VM, there are [scripts](Building.md#scripts) that install the packages needed,
get the code from GitHub and build it.

## Building and running

You need GNU make, a C/C++ compiler (e.g. gcc/g++) and a Java Development Kit (version 11 or later).
On Windows, you also need [Cygwin](../manual/GettingStarted/Installing.md#cygwin).
From the top-level folder of the repository:

```shell
cd prism
make
make test
```

The folder is called `prism` in both repositories. If the build worked, `make test` displays `Testing result: PASS`.
Then, still in the `prism` folder, run the command-line tool or the GUI with:

```shell
bin/prism ../prism-examples/simple/dice/dice.prism ../prism-examples/simple/dice/dice.props -const x=6
bin/xprism
```

After changing only Java code, `make prism_java` is a quicker way to rebuild.
See [Building PRISM](Building.md) for the other build targets, dependencies and what to do if the build fails.

## Where next

- To find your way around the code: [Architecture](Architecture.md)
- To check a change: [Testing](Testing.md) and [Debugging](Debugging.md)
- To submit a change: [Contributing](Contributing.md) and [Code style](CodeStyle.md)

<a id="ide"></a>
## Setting up an IDE

The Java code can be developed in any Java IDE. In each case:

- **Build from the command line first**, as above. This builds the C/C++ code, which the IDE won't compile.
- Use the **top-level folder** of the repository as the project, so that the examples and tests are included.
- The Java source is in `prism/src` (and unit tests in `prism/unit-tests`); compiled classes go in `prism/classes`.
- The jar files needed are in `prism/lib`, as are the native libraries, which are loaded through JNI at run time.
- The main class is `prism.PrismCL` for the command-line tool and `userinterface.GUIPrism` for the GUI.

If you see `UnsatisfiedLinkError` when running from the IDE, it can't find the native libraries:
add `-Djava.library.path=prism/lib` to the JVM options (with the path relative to the working directory, or absolute).

To set up the IDE to format code in PRISM's style, see [Code style](CodeStyle.md#formatting).

### Eclipse

- Create a new Java project, using the existing PRISM folder rather than creating a new one
  (untick "Use default location"). Eclipse reads PRISM's `.classpath` file, which lists the jar files in `prism/lib`
  and puts compiled code in `prism/classes`.
- Recompile the Java code in Eclipse ("Project | Clean...") to check that everything works,
  and so that the code is compiled with debugging information.
- To run or debug PRISM, create a "Java Application" run configuration:
  - **Main class:** `prism.PrismCL` or `userinterface.GUIPrism`.
  - **Classpath:** the jar files come from `.classpath`. For the GUI, also add the `prism` folder
    ("Advanced... | Add Folders"), so that its icons and images are found.
  - **Environment:** add a variable `LD_LIBRARY_PATH` (Linux), `DYLD_LIBRARY_PATH` (macOS) or `PATH` (Windows)
    with the value `prism/lib`, and keep "Append environment to native environment" selected.
    This assumes the top-level folder is the working directory; if it's `prism`, use `lib`.
  - **VM arguments:** if you still see `UnsatisfiedLinkError`, add `-Djava.library.path=prism/lib`.

### IntelliJ IDEA

- Open the top-level folder as a project, and set the project SDK to a JDK (version 11 or later)
  with language level 11.
- In "Project Structure":
  - **Modules:** mark `prism/src` as a source folder, `prism/unit-tests` as a test source folder
    and `prism/images` as a resource folder; set the output path (and test output path) to `prism/classes`.
  - **Libraries:** add a Java library for the jar files in `prism/lib` (as a jar directory), and add `prism/lib`
    as its native library location too.
- For a run configuration ("Application"): set the main class (`prism.PrismCL` or `userinterface.GUIPrism`),
  the working directory to `prism`, the program arguments (a model, properties and switches, as for `bin/prism`),
  and the VM options to `-Djava.library.path=$PROJECT_DIR$/prism/lib` (plus, for example, `-Xmx4g` for more memory).

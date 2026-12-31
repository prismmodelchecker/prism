# Debugging

## Java code

The simplest way to debug PRISM's Java code is to run it from an IDE (see [Setting up an IDE](GettingStarted.md#ide)).

To debug a run of `bin/prism` instead, start it with Java's debugging agent, using the
[`-javaparams`](../manual/Reference/CommandLineSwitches.md#javaparams) switch, which passes arguments to Java:

```shell
bin/prism model.prism props.props -javaparams "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=5005"
```

PRISM then waits until a debugger connects on port 5005: in an IDE, use a "Remote JVM Debug" (IntelliJ IDEA)
or "Remote Java Application" (Eclipse) configuration.

The launch script also reads some environment variables that help when debugging:

- `PRISM_MAINCLASS`: run another class's `main` method, with PRISM's classpath and native libraries
  (e.g. `PRISM_MAINCLASS=jdd.DebugJDD bin/prism`);
- `PRISM_JAVA`: the `java` command to use;
- `PRISM_DEBUG` and `PRISM_DEBUG_ARG`: run Java through a debugger, for the C/C++ code (see below).

For problems with MTBDD reference counting, see [Symbolic engines](SymbolicEngines.md#debugging).

## C/C++ code

If C/C++ code crashes, Java prints a message and writes a log file, `hs_err_pid<n>.log`, in the current folder.
It includes the stack at the point of the crash, both C/C++ and Java, which is often enough to find the problem.

To use a debugger, first recompile the C/C++ code with debug symbols:

```shell
make clean
make DEBUG=-g
```

Then run PRISM through it. These instructions use `lldb` on macOS; `gdb` on Linux works in the same way
(with `PRISM_DEBUG=gdb PRISM_DEBUG_ARG=--args`).

```shell
PRISM_JAVA=$(/usr/libexec/java_home)/bin/java PRISM_DEBUG=/usr/bin/lldb PRISM_DEBUG_ARG=-- bin/prism model.prism props.props
```

This makes the launch script run `lldb -- java ...` rather than `java ...`. `PRISM_JAVA` needs to be the Java program itself,
not a script that launches it (as installed by e.g. `jenv`).

In the debugger, first tell it to ignore segmentation faults that Java handles itself, then start PRISM:

```text
(lldb) process launch --stop-at-entry -X false
(lldb) process handle SIGSEGV -n false -p true -s false
(lldb) continue
```

If you are looking for the cause of a segmentation fault in PRISM, leave out the second command.
The debugger then stops at each one: type `c` to skip over those from Java.

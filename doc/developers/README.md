# Developer guide

[PRISM](https://www.prismmodelchecker.org/) and [PRISM-games](https://www.prismmodelchecker.org/games/)
are open source, and we encourage developers to adapt and extend them.
This guide is for anyone working on the code of either tool, or on code that connects to them.
For using PRISM, see the [manual](../manual/README.md).

**PRISM and PRISM-games:** PRISM-games is an extension of PRISM, in its own repository but with the same layout, build and tests.
So everything here applies to both tools unless it says otherwise,
and "PRISM" usually means either: for PRISM-games, use its repository in place of PRISM's.

**People and AI tools:** this guide is written for both developers and AI coding agents.
Extra rules for agents are in [`AGENTS.md`](../../AGENTS.md), in the top-level folder of each repository.
[Claude Code](https://claude.com/claude-code) reads it through `CLAUDE.md`, along with the pages on building and the architecture.
Instructions for particular tasks ("skills") are in `.claude/skills`, with links to them in `.agents/skills`, where Codex and other tools look.

## Contents

- [Getting started](GettingStarted.md): obtaining the code, a quick build, and setting up an IDE
- [Building PRISM](Building.md): build targets, what to rebuild, problems, repository layout and dependencies
- [Architecture](Architecture.md): entry points, engines and source packages
- [Testing](Testing.md): the regression test suite, test mode and unit tests
- [Benchmarking](Benchmarking.md): running many models with `prism-auto` and collating the results
- [Debugging](Debugging.md): the Java and C++ parts of PRISM
- [Contributing](Contributing.md): repositories, branches, pull requests and where to ask
- [Code style](CodeStyle.md): Java version, formatting and conventions
- [Symbolic engines](SymbolicEngines.md): working with MTBDDs and CUDD
- [Preparing a release](Releases.md): for the PRISM team

## Related repositories

- [prism-api](https://github.com/prismmodelchecker/prism-api): examples of using PRISM from Java code
- [prism-benchmarks](https://github.com/prismmodelchecker/prism-benchmarks): the [PRISM benchmark suite](https://www.prismmodelchecker.org/benchmarks/)
- [cudd](https://github.com/prismmodelchecker/cudd) and [ppl](https://github.com/prismmodelchecker/ppl): PRISM's modified versions of these libraries
- [prism-www](https://github.com/prismmodelchecker/prism-www): the website, which also builds the HTML manual and this guide

## Getting help

For questions about developing PRISM or PRISM-games, use the
[PRISM developers forum](https://groups.google.com/g/prismmodelchecker-dev).
To report a bug, open an issue on GitHub, for [PRISM](https://github.com/prismmodelchecker/prism/issues)
or [PRISM-games](https://github.com/prismmodelchecker/prism-games/issues).
For anything else, see the [contact page](https://www.prismmodelchecker.org/contact/).

This guide is kept in the PRISM repository, in [`doc/developers`](.), so that it changes along with the code.

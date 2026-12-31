# AGENTS.md

Rules for AI coding agents working on PRISM (or PRISM-games, whose repository has the same layout).
How to build and test PRISM, and how the code is organised, is in the developer guide,
[`doc/developers`](doc/developers/README.md). Open the pages that the task needs, if they are not already in your context
(paths are from the root of the repository):

| Before | Read |
|---|---|
| changing code | `doc/developers/Architecture.md`: engines, source packages, where to make common changes |
| building | `doc/developers/Building.md`: build targets, what to rebuild after a change |
| running or writing tests | `doc/developers/Testing.md`: which tests to run, and how to tell if they passed |
| adding a regression test | `.claude/skills/prism-add-test/SKILL.md`: step-by-step instructions |
| committing, or opening a pull request | `doc/developers/Contributing.md`: commit messages, what to include |
| debugging C/C++ code or crashes | `doc/developers/Debugging.md` |
| changing the documentation | `doc/README.md`: conventions of the manual and the guide |
| making a release | `.claude/skills/prism-release/SKILL.md`: step-by-step instructions |

## Building, running and testing

- Run build, test and run commands from the `prism` folder, one level below the root of the repository.
- **Never run `make binary`** (or otherwise create `lib/prism.jar`) during development: the jar file silently
  hides newly compiled classes. If `lib/prism.jar` exists and isn't needed, run `make clean_binary`.
- Always run the local build, `./bin/prism`, never a `prism` from the `PATH`.
- Prefer a specific `./bin/prism` command that shows the problem to running large sets of tests.
- To run part of the regression test suite, always use `-t` and `-m` together, and `-p ./bin/prism`:
  `etc/scripts/prism-auto -t -m ../prism-tests/<folder> -p ./bin/prism`.
  For more than a handful of tests, adding `--nailgun --ngprism ./bin/ngprism` is much faster, but it starts
  a local server, which a sandbox may not allow (`PermissionError`): if so, leave it out.
- Check that the tests did run: the number of successes should be what you would expect, not 0.
- `prism -testall` exits with code 0 even if tests fail: check the output for `Testing result: FAIL`.

## Changing the code

- Keep changes small and focused. Don't refactor or reformat unrelated code in the same change.
- Follow the existing style and naming.
- The code must compile with Java 11: don't use features of later versions.
- Don't add new dependencies unless asked to.
- Add or update tests when behaviour changes or a bug is fixed.
- When a change affects something users see (the modelling or property languages, command-line switches, settings,
  the GUI, file formats), update the manual, in `doc/manual`, in the same change. Follow the conventions in
  [`doc/README.md`](doc/README.md). Never edit the generated copy in the top-level `manual` folder.

## Fixing bugs

1. Reproduce the problem with an exact `./bin/prism` command.
2. Make the smallest fix that can be justified.
3. Rebuild, and run the same command again (several times if the behaviour varies between runs).
4. Add a test, and run the related regression tests.

If you can't build or run something (e.g. because of a sandbox), say what has not been checked.
When reporting the fix, give the commands used, whether the problem was reproduced before the fix,
the evidence that it is fixed (exit codes, key output) and any remaining risk.

## Git

- Never discard or overwrite changes that you did not make. If there are uncommitted changes or untracked files
  unrelated to the task, leave them alone.
- Don't use destructive commands (e.g. `git reset --hard`, `git checkout -- <file>`) unless asked to.
- Don't push, open pull requests or merge unless asked to.

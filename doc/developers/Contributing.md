# Contributing

Contributions to PRISM and PRISM-games, such as bug fixes, new features and new examples, are welcome as pull requests on GitHub.
If you plan a larger change, it's worth discussing it first on the
[developers forum](https://groups.google.com/g/prismmodelchecker-dev) or in an issue.

Both are free software, released under the GNU General Public License (GPL), version 2
(see [`COPYING.txt`](../../COPYING.txt)), and contributions are accepted under the same licence.

## Branches and history

The main PRISM repository keeps a linear history: feature branches are rebased onto `master`, not merged,
and merged as a fast-forward. Keep your branch up to date by rebasing it onto `master`.

The [PRISM-games repository](https://github.com/prismmodelchecker/prism-games) is periodically updated
with changes from the main PRISM repository. This is done by merging, not rebasing, since parts of the code
have diverged. Changes that aren't specific to games belong in PRISM, from where they reach PRISM-games.

## Commit messages

The first line is a short sentence saying what the change does (aim for 72 characters or fewer), ending with a full stop.
If more is needed, add a blank line and then a few lines saying what and why.
Start the first line with `Manual: ` for changes to the manual.

Some changes go in their own commits:

- those to the standalone UMB library (`src/io/github/pmctools/umbj`, see [Architecture](Architecture.md#umbj)),
  with first lines starting `umbj: `;
- those to CUDD, which are made first in the [cudd](https://github.com/prismmodelchecker/cudd) repository.
  The changed files are then copied, unchanged, into `cudd/`, in a commit that touches nothing else,
  with the first line `Update cudd (from repo).` and the first lines of the cudd repository's commits
  as a list (`* ...`) below.

## Pull requests

- Fork [prismmodelchecker/prism](https://github.com/prismmodelchecker/prism)
  (or [prismmodelchecker/prism-games](https://github.com/prismmodelchecker/prism-games), for changes specific to games),
  make your changes on a branch of your fork,
  and open a pull request against `master`. For example, with the [GitHub CLI](https://cli.github.com/),
  after pushing the branch to your fork:
  `gh pr create --repo prismmodelchecker/prism --base master --head <user>:<branch>`.
- Keep each pull request to one change, and each commit to one logical step.
  Don't mix in reformatting or refactoring of unrelated code.
- Add or update tests in [`prism-tests`](../../prism-tests) where behaviour changes,
  and add a test for each bug fix (in [`prism-tests/bugfixes`](../../prism-tests/bugfixes)): see [Testing](Testing.md).
- If the change is something users see (the modelling or property languages, command-line switches, settings,
  the GUI, file formats), update the [manual](../manual/README.md) in the same pull request.
  Its conventions are in [`doc/README.md`](../README.md).
- There's no need to edit `CHANGELOG.txt`: the PRISM team does that when changes are merged.
- GitHub runs the build, the unit tests and the regression tests on every pull request (`.github/workflows/make-tests.yml`),
  and checks that the generated parts of the manual are up to date.

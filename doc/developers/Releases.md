# Preparing a release

These notes are for the PRISM team, when building and publishing a release of PRISM or PRISM-games.
The steps are the same for both, in their own repositories; examples are for PRISM.
Commands are run from the repository root unless they say otherwise.
With [Claude Code](https://claude.com/claude-code), the `prism-release` skill (in `.claude/skills`)
works through these steps, asking before each one that can't easily be undone.

Version numbers are `X.Y` for a release with new features, and `X.Y.Z` for a bug-fix release.
Between releases, the version is that of the next bug-fix release, with the suffix `dev`:
after 4.12, it is 4.12.1-dev.

The steps that can't easily be undone are pushing the tag, publishing the GitHub release and pushing the website.
Check each one before you do it.

## Before the release

Work in a checkout of `master` that is up to date with GitHub and has no uncommitted changes to tracked files
(a separate `git worktree` is easiest if your usual checkout is busy).

Build PRISM first (`make`, from `prism`), since some of these checks run it.

1. **Code**
   - Make sure everything for the release is merged into `master` and pushed.
   - Make sure the changes are listed in `CHANGELOG.txt`, under its `Latest changes` heading at the top.
   - Check that `prism/bin/prism -help` is up to date: list the switches added since the last release
     (e.g. `git diff v4.11..master -- prism/src/prism/PrismCL.java | grep addSwitch`, plus new options),
     and look at `prism/bin/prism -help <switch>` for each.
2. **Manual**
   - Check that new features and changes are documented in the manual (`doc/manual`).
     The website already shows it, since it publishes the manual from `master`.
   - Check that its generated parts are up to date: `python3 doc/update-generated.py --check`.
   - In the version history of the modelling language (at the end of `doc/manual/Reference/PRISMLanguageSyntax.md`),
     change the heading `Current codebase`, if there is one, to the new version, e.g. `Version 4.12`.
3. **Tests**
   - Run the unit tests and the full regression test suite locally: `make unittests tests` (from `prism`).
4. **Version**
   - In `CHANGELOG.txt`, replace the `Latest changes (up to ...)` heading with the version and release date,
     e.g. `Version 4.12 (first released 5/12/2026)`. The file has Windows (CRLF) line endings:
     edit it in a way that keeps them (`git diff --stat` shows a whole-file change if not).
   - Set the version in `prism/src/prism/Version.java` (from `prism`): `src/scripts/bump_version.sh 4.12 ""`.
     The script uses macOS `sed`.
   - Commit just these two files, and push:
     `git commit -m "Version info." -- CHANGELOG.txt prism/src/prism/Version.java && git push origin master`.
   - Wait for the GitHub tests to pass on this commit (`gh run list --branch master`), since it is the one
     that will be tagged.
   - Meanwhile, do a dry run of the release workflow on it, which builds and tests the source and binaries
     without publishing anything:
     `gh workflow run release.yml --ref master -f tag_name=master -f do_publish=false`.
     It takes about 10 minutes (`gh run watch <id>` to follow it). This catches build problems
     before there is a tag that would have to be moved.
   - The tests and the dry run only cover the version commit if nothing else has been pushed to `master` meanwhile:
     check that they ran on it (`gh run list` shows the commit's title).

## Publishing the release

1. **GitHub release**
   - Create and push a tag, on the commit that was tested: `git tag v4.12 <commit> && git push origin v4.12`.
   - This starts the [release workflow](https://github.com/prismmodelchecker/prism/actions)
     (`.github/workflows/release.yml`), which builds the HTML manual (`make doc`), the source distribution
     and the binaries for each platform, tests the binaries (except on Windows), and creates a draft
     [GitHub release](https://github.com/prismmodelchecker/prism/releases) with them.
     It takes about 10 minutes.
   - Check that the draft has all six files: the source (`prism-4.12-src.tar.gz`), Linux and macOS binaries
     for x86 and Arm (`prism-4.12-linux64-x86.tar.gz` etc.) and the Windows installer
     (`prism-4.12-win64-x86-installer.exe`): `gh release view v4.12`.
     Optionally, test some of them yourself (see [below](#checking-the-built-files)).
   - Set the release's description to that version's section of `CHANGELOG.txt` (its bulleted list),
     e.g. with `gh release edit v4.12 --notes-file <file>`.
   - Publish it: `gh release edit v4.12 --draft=false --latest`, or from the release's page on GitHub.
2. **Website**
   - Copy the release's files into the website's download folder, `dl/`. It isn't in the
     [website repository](https://github.com/prismmodelchecker/prism-www): it is `~/prism-www-files/dl` on the server
     that builds the site (see the website's `README.md`). Use
     [`prism/etc/scripts/prism-download.sh`](../../prism/etc/scripts/prism-download.sh), run in that folder,
     e.g. from your own checkout:
     `ssh qav 'cd ~/prism-www-files/dl && bash -s prism 4.12' < prism/etc/scripts/prism-download.sh`
     (or `prism-games 3.3`).
   - The script carries on if a download fails. So check that all six files are there, with the same sizes as in the release
     (`gh release view v4.12 --json assets`), before changing the website to refer to them.
   - In the website repository:
     - update `src/_data/releases.js`: the version and release date, and, for a feature release, `previous`
       (the last feature release); the download pages, home page and manual follow from it;
     - update the "What's new" list on the download page, `src/download.md`
       (`src/games/download.md` for PRISM-games), which summarises the changes since `previous`;
     - add a news item to `src/_data/news.yaml`, which is how releases are announced.
   - Build the site (`npm run build`) and check the download page, then push.
     The site rebuilds from GitHub within about five minutes.

## After the release

Set the development version, and commit and push it:

```shell
cd prism
src/scripts/bump_version.sh 4.12.1 dev
git commit src/prism/Version.java -m "Version info (dev)."
git push origin master
```

A new `Latest changes` heading goes at the top of `CHANGELOG.txt` with the first changes after the release.

## If the release workflow fails

If the release workflow fails after the tag is pushed, and the release has not been published:

1. Fix the problem on `master`, push, and wait for the GitHub tests.
2. Do a dry run of the release workflow on `master` (see [Version](#before-the-release)) to check the fix.
3. Move the tag to the fix, which starts the release workflow again:

   ```shell
   git push origin :refs/tags/v4.12
   git tag -f v4.12 <commit>
   git push origin v4.12
   ```

Once a release has been published, don't move its tag: make a new bug-fix release instead.

## Checking the built files

Optionally, test the files that GitHub built. `gh release download v4.12 -p <file>` downloads
a file from the release, including from a draft; once it is published, `wget` works too, as below.

Source distribution (macOS or Linux):

```shell
TOOL=prism
VERSION=4.12
wget https://github.com/prismmodelchecker/${TOOL}/releases/download/v${VERSION}/${TOOL}-${VERSION}-src.tar.gz
tar xfz ${TOOL}-${VERSION}-src.tar.gz
cd ${TOOL}-${VERSION}-src/prism
make && make tests
```

macOS binary:

```shell
TOOL=prism
VERSION=4.12
DISTR=mac64-arm
wget https://github.com/prismmodelchecker/${TOOL}/releases/download/v${VERSION}/${TOOL}-${VERSION}-${DISTR}.tar.gz
tar xfz ${TOOL}-${VERSION}-${DISTR}.tar.gz
cd ${TOOL}-${VERSION}-${DISTR}
./install.sh
xattr -d com.apple.quarantine lib/*lib
etc/tests/run.sh
```

Linux binary (on a clean VM):

```shell
TOOL=prism
VERSION=4.12
DISTR=linux64-x86
sudo apt-get -y update && sudo apt -y install default-jdk
wget https://github.com/prismmodelchecker/${TOOL}/releases/download/v${VERSION}/${TOOL}-${VERSION}-${DISTR}.tar.gz
tar xfz ${TOOL}-${VERSION}-${DISTR}.tar.gz
cd ${TOOL}-${VERSION}-${DISTR}
./install.sh
etc/tests/run.sh
```

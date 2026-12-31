---
name: prism-release
description: >
  Build and publish a release of PRISM (or PRISM-games): version commit, tag, GitHub release,
  website downloads and news, then the development version. Use this skill whenever the user wants
  to make, prepare, publish or check a release, e.g. "do a release", "release 4.13", "tag the release",
  "publish the binaries", "put the release on the website", or asks how releases are done.
---

# Making a PRISM release

The steps are in the developer guide, [`doc/developers/Releases.md`](../../../doc/developers/Releases.md),
from the repository root. Read it first and follow it in order. Don't repeat its steps here, and don't
skip any. This skill only adds how to work through them with the user.

## Before starting

- Ask for the version (`X.Y` or `X.Y.Z`) unless the user gave it, and which tool (PRISM, or PRISM-games in
  its own repository). Read the current version from `prism/src/prism/Version.java` and the last tag
  (`git describe --tags --abbrev=0 --match 'v*'`), and point out anything odd, such as a feature release
  numbered as a bug-fix one.
- Work in a checkout of `master` with no uncommitted changes to tracked files (untracked clutter is fine).
  If the user's checkout is on another branch with changes, use a worktree, unless the user says otherwise.
- Check that local `master` and `origin/master` agree. If local is ahead, the extra commits haven't been
  through CI yet: say so, since they will go out in the release.

## Stop and ask

Get the user's explicit OK, in chat, just before each of these, saying what it will do:

1. pushing to `master` (the version commit, any fix, the dev version commit);
2. pushing the tag (and, if needed, moving it: only while the release is unpublished);
3. setting the release description, and publishing the release;
4. copying files onto the web server (`dl/`), and pushing the website repository.

One OK covers one step. Everything else (builds, tests, dry runs, local commits, drafting text) needs no OK.

## Working through it

- Run long things (`make tests`, `gh run watch <id> --exit-status`, the source build of a smoke test)
  in the background, and carry on with independent steps meanwhile, such as the version commit while the
  local tests run, or the CI run and the release workflow dry run together.
- When editing `CHANGELOG.txt`, keep its CRLF line endings (`sed -i ''` does; check `git diff --stat`).
- Commit only the files a step names (`git commit -- <files>`), never `git commit -a`.
- After the release workflow: list the draft's files (`gh release view vX.Y --json assets`) against the six
  that `prism/etc/scripts/prism-download.sh` expects, and smoke-test at least the binary for this machine
  and the source distribution (`gh release download`, into a scratch folder).
- Draft the release description from the version's `CHANGELOG.txt` section, as it is at the tag
  (`git show vX.Y:CHANGELOG.txt`), and show it to the user.
- For the website, also draft the "What's new" list and the news item from the CHANGELOG, in the style of
  the existing ones, and build the site locally before asking to push. Check afterwards that the live
  download page shows the new version.
- If something fails, stop, find the cause, and explain it with the options before changing anything.

## Afterwards

- Report what was released, with links (release, download page), and anything not checked.
- If anything in `Releases.md` turned out wrong, missing or unclear, propose the change to it
  (and to this skill, if the way of working needs it), so the next release goes more smoothly.

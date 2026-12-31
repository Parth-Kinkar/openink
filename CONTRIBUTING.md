# Contributing to Openink

Thank you for helping! These few rules make sure that nobody builds something twice, or builds something that can't be merged.

## Features and changes

1. **Open an issue first**, one per feature. Say what it should do and why. For something on the [roadmap](https://github.com/users/Parth-Kinkar/projects/5) that already has an issue, leave a comment there instead.
2. **Wait until the issue is assigned to you** before you write code. If it's assigned to someone else, it's taken. You can still share ideas in the issue.
3. **One feature at a time.** You get the next one when your pull request is merged or closed.
4. **Changing how notes are saved?** Agree on a short plan in the issue first: what is saved where, and what an older version of Openink does with it.
5. **Name the issue in your pull request**, for example `Closes #123`, or `Refs #123` if it's only a part.

A pull request for a feature without an assigned issue may be closed, even if the code is good.

## Bug fixes

A small bug fix needs no issue. Tick "Small bug fix" in the pull request and say how to see the bug. If the fix changes how something works or how notes are saved, open an issue first.

## Before you send a pull request

- Keep it to one thing, and start from the current `main`.
- Build it and run the tests: `./gradlew assembleDebug testReleaseTestUnitTest`
- Try it on a tablet if you can, in page notebooks and on the infinite canvas. Say what you tested and what you didn't.
- Notes from older versions must still open, and nothing may get lost.
- Every feature has to work offline and for free.

## Bugs and ideas

[Open an issue](https://github.com/Parth-Kinkar/openink/issues/new). For a bug, add your tablet, its Android version and the Openink version, and the steps that lead to it.

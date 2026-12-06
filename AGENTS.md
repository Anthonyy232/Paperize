# Working on Paperize

An Android app that changes the home and lock screen wallpaper on a schedule: Kotlin, Jetpack Compose, Material 3, Hilt, Room. Users get it from GitHub releases, F-Droid and IzzyOnDroid.

## Building

You need Java 17 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

```bash
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug`. Or open the folder in Android Studio and press Run.

## Code

- Simple and direct. No speculative abstractions, options or extension points.
- Stay in scope; suggest extras instead of adding them.
- Use what the platform, framework, dependencies and this repo already provide before writing a helper.
- Validate only at real boundaries (user input, storage, network, other processes). No checks, fallbacks or try/catch for cases that can't happen.
- One source of truth for each value or rule.
- Delete dead code you find or create.
- Match the surrounding code.
- Fix root causes, and fix the same pattern everywhere it occurs.

## Comments

- Only where the reason isn't clear from the code: a quirk, a race, a non-obvious decision.
- Short fragments, not sentences. Never restate code, narrate, or label sections.
- Delete comments that no longer match.

## Tests

- Behaviour and the edges that can break. No trivial, duplicate, obvious or low-signal tests.
- A regression test fails without its fix.
- Deterministic: fake time and observable events, no sleeps.
- A failing test is a bug until shown otherwise.

## Paperize

- The UI can only be seen on an emulator or device; changes to rendering, scheduling, storage or imports also need the instrumented tests run there.
- Dynamic colour swaps the brand palette for the system one, so a design must work with it on and off.
- English is the source language; translations arrive only through the Crowdin sync's own pull request. Add or reword strings in English only, and remove deleted strings from every locale. A locale fixed by hand must also be uploaded to Crowdin, or the next sync replaces the fix.
- A database schema change needs a migration that keeps user data, never a destructive fallback. Commit the exported schema.
- `metadata/` is the F-Droid and IzzyOnDroid listing, and the site hosts the privacy policy it links to at `#privacy`: keep both true to the app and keep that anchor.
- F-Droid rebuilds every release from source and compares it with the GitHub APK, so the build must stay reproducible. Its recipe strips the foojay plugin line from the Gradle settings: keep that plugin on one line, and keep dependency info out of the APK.
- F-Droid pins the commit of every version: never rewrite a released commit or move a tag. `crowdin-translations` and `media` are live branches, not stale ones.
- The lint baseline holds only deliberate exceptions; fix new warnings instead of adding them to it.

## Done means

- Diff reviewed against this file.
- `./gradlew testDebugUnitTest lintDebug` passes with zero warnings.
- UI changes seen in the running app, light and dark. Docs and metadata changes need no end-to-end run.
- README updated for anything users will notice; behaviour changes called out.

## Docs

- README is for users: what it does, how to get it, how to use it. No building, contributing, internals or agent instructions; those live here.
- The website in `site/` says what the README says; keep them in step.
- This file is for developers and agents: how to build, and what can't be found quickly in the code.
- Each project stands alone: never mention, link or depend on the owner's other projects except as an ordinary published package.
- No meta docs in the repo (notes, audits, plans, reports).
- Generated images are built from the orphan `media` branch; its README has the steps.

## Git

- `type: summary` or `type(scope): summary`: lowercase, imperative, no full stop, about 70 characters at most. Types: `feat` `fix` `refactor` `perf` `test` `docs` `style` `build` `ci` `chore`.
- Body only to say why. `Fixes #123` closes an issue.
- One logical change per commit. Squash fix-ups before merging.
- Branch off `master`. A single commit fast-forwards; several merge with `merge: <summary>`.
- No AI attribution in commits, branches, PRs or releases.
- One maintainer: amending and force-pushing to tidy history is fine. Keep contributors as authors. Delete stale branches.

## Pull requests

- Title in commit format. Body: what changed, why, how it was checked. Short.

## Releases

- Bump commit `chore: release vX.Y.Z`; tag `vX.Y.Z`.
- Title `Paperize X.Y.Z`.
- Notes: banner image first, then `### New`, `### Improved`, `### Fixed` (only those that apply). One line per change, written for users; no internals, dependency lists or test counts. End with the install links (APK, F-Droid, IzzyOnDroid) and the full changelog link.
- Banner: built and hosted on the `media` branch; reference its raw URL.
- A pushed `v*` tag is the store submission: F-Droid builds it straight away and compares it with the release APK. CI attaches the signed APK to the tag's draft release, which isn't public until published: publish it as soon as the APK is attached, or the F-Droid comparison fails. Never rename a tag or asset.

## Agents

- Pushing, amending and force-pushing are allowed. Ask before publishing a release or submitting to a store.
- Leave changes you didn't make alone. Clean up scratch files, processes and emulators.
- Say what was checked and how, and what wasn't.
- Short replies; one recommendation, not a list of options.

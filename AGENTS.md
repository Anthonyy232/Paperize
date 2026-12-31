# Working on Paperize

An Android app that changes the home and lock screen wallpaper on a schedule. `./gradlew testDebugUnitTest lintDebug` needs Java 17 and the Android SDK, and must pass with zero warnings.

- Run `prek run --all-files` to check tracked files and run Ruff. Use `./gradlew spotlessApply` for Kotlin and Gradle scripts. Run `./gradlew spotlessCheck` to verify formatting.
- Run `prek run actionlint --all-files` to check workflow syntax and expressions. Run `ruby .github/check-workflows.rb` to check job timeouts and action pins.
- In a clone without custom Git hooks, `git config --local core.hooksPath .githooks` enables commit message checks.
- Pushing, amending and force-pushing are allowed. Ask before publishing a release or submitting to a store.
- The README is for users: update it only for a feature big enough that they would care.
- F-Droid pins the commit of every version: never rewrite a released commit, move or rename a tag, or rename a release asset. `crowdin-translations` and `media` are live branches, not stale ones.
- A pushed `v*` tag is the store submission: F-Droid builds it straight away and compares it with the release APK. CI attaches the signed APK to a draft release: publish it as soon as the APK is attached, or the F-Droid comparison fails.
- Translations arrive only through the Crowdin sync's own pull request. A locale fixed by hand must also be uploaded to Crowdin, or the next sync replaces the fix.

## Release notes

Write the current highlights in `app/src/main/res/values/strings.xml` using versioned keys such as `release_5_0_0_new`. Replace the previous version’s keys and point the `highlights_*` aliases in the same file at them. Leave the alias empty for an omitted section. Separate changes with `\n`. Run `python .github/release-notes.py` to preview the GitHub draft sections.

Open with the release banner. If users need to act before updating, put a bold **Before updating** notice immediately below it with the steps and what happens if they skip them.

Use only the sections `### New`, `### Improved` and `### Fixed` that have changes. Write one line per change from the user's perspective. Finish with install links and a **Full changelog** comparison with the previous release.

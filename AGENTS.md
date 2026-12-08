# Working on Paperize

An Android app that changes the home and lock screen wallpaper on a schedule: Kotlin, Jetpack Compose, Material 3, Hilt, Room.

Build with Java 17 and the Android SDK: `./gradlew assembleDebug`.

Done means `./gradlew testDebugUnitTest lintDebug` passes with zero warnings.

## Cannot be undone

- F-Droid pins the commit of every version: never rewrite a released commit, move or rename a tag, or rename a release asset. `crowdin-translations` and `media` are live branches, not stale ones.
- Translations arrive only through the Crowdin sync's own pull request. A locale fixed by hand must also be uploaded to Crowdin, or the next sync replaces the fix.
- Pushing, amending and force-pushing are allowed. Ask before publishing a release or submitting to a store.

## Releases

- Bump commit `chore: release vX.Y.Z`; tag `vX.Y.Z`, the version being built.
- Title `Paperize X.Y.Z`.
- Notes: banner image first, then `### New`, `### Improved`, `### Fixed` (only those that apply). One line per change, written for users; no internals, dependency lists or test counts. End with the install links (APK, F-Droid, IzzyOnDroid) and the full changelog link.
- Banner: built and hosted on the `media` branch; reference its raw URL.
- A pushed `v*` tag is the store submission: F-Droid builds it straight away and compares it with the release APK. CI attaches the signed APK to the tag's draft release, which isn't public until published: publish it as soon as the APK is attached, or the F-Droid comparison fails.

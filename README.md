# Paperize media

Generated images for [Paperize](https://github.com/Anthonyy232/Paperize), kept off `main` so it stays light: the README hero and feature panels, the website screenshots, the F-Droid and IzzyOnDroid listing art, the GitHub social preview, and the release banners. Every script takes the path of a Paperize checkout of `main`, reads the logo from its `assets/logo.svg`, and needs no network.

| Path | What |
| --- | --- |
| `lib.cjs` | Fonts and rendering shared by the scripts |
| `fonts/` | Figtree, under the SIL Open Font License (`fonts/OFL.txt`) |
| `readme/wallpapers.cjs` | Writes the two demo albums, Paper and Dusk, into `readme/wallpapers/` (abstract shapes, six 1080x2400 JPEGs each) |
| `readme/DemoMode.kt` | An instrumentation "test" that puts the emulator's status bar in demo mode: clock 12:00, full battery, Wi-Fi only, no notification icons |
| `readme/inputs/` | The raw emulator screenshots, 1080x2400, light and dark |
| `readme/build.cjs` | Writes `.github/readme/*.png`, `site/img/*.webp` and `metadata/en-US/images/` (`icon.png`, `featureGraphic.png`, `phoneScreenshots/1-5.png`) in the checkout from `readme/inputs/`, and `social-preview.png` here |
| `social-preview.png` | The 1280x640 GitHub social preview, also written to `site/img/social.png` in the app checkout |
| `releases/banner.cjs` | Writes `releases/<tag>.png` from `releases/highlights.json` |

## Setup

From a Paperize checkout of `main`:

```bash
git worktree add ../paperize-media media
cd ../paperize-media
npm ci && npx playwright install --only-shell chromium
```

The commands below use [OxiPNG](https://github.com/oxipng/oxipng/releases/tag/v10.2.1) for lossless compression. The bundled Latin font comes from `@fontsource-variable/figtree` 6.0.0 and matches `site/fonts/figtree-latin.woff2` in the app checkout.

## README, site and store images

```bash
node readme/build.cjs ../Paperize
oxipng -o 4 ../Paperize/.github/readme/*.png social-preview.png ../Paperize/site/img/social.png ../Paperize/metadata/en-US/images/featureGraphic.png
```

Commit the changed images on `main`, and `social-preview.png` here. GitHub has no API for the social preview: upload `social-preview.png` in the repository settings under Social preview. Re-capture the inputs first when the screens they show have changed.

## Capturing the screenshots

The app can only be seen on a device, so the inputs are captured by hand on the `paperize_api37` emulator (Pixel-sized, 1080x2400 at the default 420 dpi, API 37), driven from the T3 Code device tools (`agent-device`); `adb` is used only to install the app, push the wallpapers, run `DemoMode.kt` and snooze a system notification.

1. Build and install the debug app from the checkout: `./gradlew assembleDebug`, then `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
2. Make the demo albums and push them: `node readme/wallpapers.cjs`, then `adb push readme/wallpapers/Paper /sdcard/Pictures/` and the same for `Dusk`.
3. Clear the app's data, set the system to light mode, and open the app. Agree to the privacy notice, choose **Static Mode**, and skip the notification permission.
4. Library: add an album **Dusk**, open it, **Add wallpapers**, go to `Pictures/Dusk`, long-press `dusk-1.jpg`, tap the other five and **Select** (a plain tap on the first file adds only that one). Then add an album **Paper** the same way from `Pictures/Paper`. Paper is created second so the library lists it first.
5. Open `dusk-5.jpg` in Dusk, **Set wallpaper**, **Home Screen**; open `paper-3.jpg` in Paper, **Set wallpaper**, **Lock Screen**. Leave **Continue rotation from here** unchecked.
6. Wallpaper tab: turn on **Lock** and **Home**, pick **Paper** as the lock album and **Dusk** as the home album (close each album sheet after picking), and turn on **Wallpaper changing** (this applies the first wallpaper of each album: do step 5 after this step so lock shows `paper-3` and home `dusk-5`). Keep the interval at 1 hour, shuffle and individual scheduling off, scaling **Fill**. Under Visual Effects turn on **Blur Effect** for **Home** and tap its slider at 44%. Everything else stays at its default, including dynamic colour off.
7. Put the status bar in demo mode. Setting a wallpaper re-themes the system UI and drops demo mode, so do this after the last wallpaper change. Copy `readme/DemoMode.kt` to `app/src/androidTest/java/com/anthonyla/paperize/` in the checkout, run `./gradlew installDebugAndroidTest`, and delete the copy. End the `agent-device` session with `agent-device close` (its helper holds the UI automation the test needs), then run `adb shell am instrument -w -e class com.anthonyla.paperize.DemoMode com.anthonyla.paperize.test/androidx.test.runner.AndroidJUnitRunner` and reopen the app. Not `connectedDebugAndroidTest`: it uninstalls the app. Demo mode does not hide the Safety Center "no screen lock" shield: snooze it with `adb shell cmd notification snooze --for 36000000 '<key>'`, the key from `adb shell dumpsys notification --noredact` (`0|android|2345|...`).
8. Take each screenshot with `agent-device screenshot readme/inputs/<scheme>-<screen>.png`, positioning the Wallpaper tab by the label positions from `agent-device snapshot --raw` (y is the label's centre on the 2400 px screen). Each scrolled screen starts at a card or heading edge, so nothing is cut under the tabs:

   | Screen | What is on screen |
   | --- | --- |
   | `home` | Wallpaper tab, scrolled to the top |
   | `albums` | Wallpaper tab, the **Paper** album row label at y 629 (album rows just under the tabs, **Change wallpaper now** near the bottom) |
   | `schedule` | Wallpaper tab, **Individual Scheduling** at y 565 (**Horizontal scrolling** and **Visual Effects** at the bottom) |
   | `scaling` | Wallpaper tab, the **Scaling** heading at y 578 |
   | `effects` | Wallpaper tab, **Blur Effect** at y 612 (Blur, Vignette and Gray Filter cards) |
   | `library` | Library tab |
   | `album` | Library, the Dusk album open |

   Slow `agent-device gesture pan` drags scroll by close to their length (short ones lose about 20 px to touch slop). From the top, these reach each screen in order: `pan 540 2100 0 -1240 1500` then `pan 540 1200 0 110 800` (albums); `pan 540 2000 0 -600 1200` then `pan 540 1500 0 -150 800` (schedule); `pan 540 2100 0 -1050 1500` then `pan 540 1200 0 90 800` (scaling); `pan 540 2150 0 -1300 1800` then `pan 540 1200 0 80 800` (effects). Check each with `device_screenshot` before saving it.
9. Switch to dark mode with `agent-device settings appearance dark` (demo mode survives it), scroll the Wallpaper tab back to the top, and take the same seven screens.
10. Afterwards: `agent-device settings appearance light`, `adb shell am broadcast -a com.android.systemui.demo -e command exit`, `adb uninstall com.anthonyla.paperize.test`.

Demo mode fixes the status bar at 12:00 in every capture. If a capture shows another time, repeat step 7.

## Layout

Every image follows the shared layout: a 1280 CSS px card at scale 1.6 with 28 px corners, a stage with 20 px corners inset 28 px from every edge it faces, and whole phones with at least 40 px clear inside the stage. Feature panels are 1280x560 (`1fr 640px`, two phones 424 px tall); the hero is 1280x1064 with three phones 488 px tall; the social preview and the store feature graphic put the headline beside two phones; the store screenshots keep 108 px clear around the phone.

## Release banners

```bash
node releases/banner.cjs ../Paperize v4.3.0 "One short highlight"
oxipng -o 4 releases/v4.3.0.png
```

That records the highlight in `releases/highlights.json` and writes `releases/v4.3.0.png` (1280x640 at 2x). Without a tag it redraws every banner. Commit, push, and use the raw URL in the release notes:

`https://raw.githubusercontent.com/Anthonyy232/Paperize/media/releases/v4.3.0.png`

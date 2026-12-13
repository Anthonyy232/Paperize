<picture>
  <source media="(prefers-color-scheme: dark)" srcset=".github/readme/hero-dark.png">
  <img src=".github/readme/hero-light.png" alt="Paperize: a fresh wallpaper, right on time. Three phones show the album library, the wallpaper tab and the effects.">
</picture>

<p align="center">
  <a href="https://github.com/Anthonyy232/Paperize/releases/latest"><img src="https://img.shields.io/github/v/release/Anthonyy232/Paperize?style=flat-square" alt="Latest release"></a>
  <a href="https://github.com/Anthonyy232/Paperize/releases"><img src="https://img.shields.io/github/downloads/Anthonyy232/Paperize/total?style=flat-square" alt="Total downloads"></a>
  <a href="https://github.com/Anthonyy232/Paperize/actions/workflows/checks.yml"><img src="https://img.shields.io/github/actions/workflow/status/Anthonyy232/Paperize/checks.yml?style=flat-square&label=CI" alt="CI"></a>
  <a href="https://crowdin.com/project/paperize"><img src="https://badges.crowdin.net/paperize/localized.svg" alt="Translated on Crowdin"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/Anthonyy232/Paperize?style=flat-square" alt="License"></a>
</p>

<p align="center">
  <a href="https://f-droid.org/en/packages/com.anthonyla.paperize/"><img src="https://img.shields.io/badge/F--Droid-111111?style=for-the-badge&logo=fdroid&logoColor=white" alt="F-Droid"></a>
  <a href="https://apt.izzysoft.de/fdroid/index/apk/com.anthonyla.paperize"><img src="https://img.shields.io/badge/IzzyOnDroid-111111?style=for-the-badge&logo=fdroid&logoColor=white" alt="IzzyOnDroid"></a>
  <a href="https://github.com/Anthonyy232/Paperize/releases/latest"><img src="https://img.shields.io/badge/GitHub%20Releases-111111?style=for-the-badge&logo=github&logoColor=white" alt="GitHub Releases"></a>
  <a href="https://anthonyy232.github.io/Paperize/"><img src="https://img.shields.io/badge/Website-111111?style=for-the-badge" alt="Website"></a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset=".github/readme/feature-albums-dark.png">
  <img src=".github/readme/feature-albums-light.png" alt="01. Albums, on rotation. The library with two albums, and an album open showing its wallpapers.">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset=".github/readme/feature-schedule-dark.png">
  <img src=".github/readme/feature-schedule-light.png" alt="02. Home and lock, your call. The wallpaper tab with the current lock and home wallpapers and an album for each, and the time interval and shuffle settings.">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset=".github/readme/feature-effects-dark.png">
  <img src=".github/readme/feature-effects-light.png" alt="03. Effects, to taste. The scaling options, and brightness, blur, vignette and gray filter, each with a switch for home and lock.">
</picture>

## Getting started

Paperize is an Android app that changes your home and lock screen wallpaper on a schedule, from albums you build out of your own images and folders. It works offline: albums and settings stay on your device, and Paperize has no internet permission ([privacy policy](https://anthonyy232.github.io/Paperize/#privacy)).

1. On first launch, choose **Static Mode** or **Live Wallpaper Mode**.
2. In **Library**, tap **+** to create an album, then add images or a folder to it. To start from a folder of folders, tap **+** and choose **Add subfolders as albums** instead: each folder directly inside the one you pick becomes its own album. Paperize reads JPG, PNG, WEBP, AVIF, HEIC/HEIF, BMP, GIF and TIFF.
3. In **Wallpaper**, turn on **Lock**, **Home** or both, pick an album for each, and set the time interval: from 15 minutes to 30 days, one for both screens or one each with **Individual Scheduling**. Wallpapers go in order unless **Shuffle** is on.
4. Leave the rest to Paperize. **Wallpaper changing** pauses and resumes the schedule without clearing your albums. If changes arrive late, exempt Paperize from **Battery Optimization** in Settings.

To skip ahead, use **Change wallpaper now** in the app, the Quick Settings tile, or the shortcut you get by long-pressing the app icon. Tap the bin under a wallpaper in **Current Wallpapers** to take it out of its album and move on.

## Albums and effects

**Add subfolders as albums** names each album after its folder; anything nested deeper stays in that album. It skips subfolders with no images, subfolders already in your library and any whose name an album already has, and it leaves out images sitting beside the subfolders. Pick the folder again to bring in subfolders added later.

Folders in an album are rescanned on their own, so new files join the rotation and deleted ones leave it; **Refresh folder** rescans one straight away. Images taken out of a folder stay out until you restore them under **Removed**. Removing something from an album never touches the file on your device.

Brightness, blur, vignette and a gray filter each have a strength slider and separate switches for home and lock. **Adaptive Brightness** follows the system's light or dark mode. Scaling is Fill, Fit, Stretch or None; **Blurred background** fills the space around a Fit wallpaper with a blurred copy, and **Horizontal scrolling** lets a wide Fill wallpaper move between home-screen pages.

## Static and live modes

**Static mode** sets ordinary wallpapers through the system, which is simple and light on the battery. You can also open any image in an album and set it yourself.

**Live wallpaper mode** runs Paperize as a live wallpaper showing one album on both screens, with a crossfade between wallpapers, **Double-Tap to Change**, **Change on Screen Off**, a **Parallax Effect** if your launcher supports it, and intervals down to 1 minute (under 15 minutes only while the wallpaper is visible).

Switching modes in Settings resets your albums, wallpapers and settings.

## Install

Paperize needs Android 12 or newer. Get it from [F-Droid](https://f-droid.org/en/packages/com.anthonyla.paperize/) or [IzzyOnDroid](https://apt.izzysoft.de/fdroid/index/apk/com.anthonyla.paperize), or download the APK from the [latest release](https://github.com/Anthonyy232/Paperize/releases/latest).

## Translations

Paperize ships in more than 35 languages. To add or improve a language, translate it on [Crowdin](https://crowdin.com/project/paperize). Translations are reviewed there before they reach the app, and a new language is added once 90% of it has been reviewed.

## Feedback

Report bugs in [issues](https://github.com/Anthonyy232/Paperize/issues) and suggest features in [Discussions](https://github.com/Anthonyy232/Paperize/discussions).

## License

Copyright (c) 2023-2026 Anthony La.

Paperize is free software, licensed under the [GNU General Public License v3.0](LICENSE) only, and comes with no warranty.

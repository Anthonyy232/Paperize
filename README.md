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
2. In **Library**, tap **+** to create an album, then add images or a folder to it. Paperize reads JPG, PNG, WEBP, AVIF, HEIC/HEIF, BMP, GIF and TIFF.
3. In **Wallpaper**, turn on **Lock**, **Home** or both, pick an album for each, and choose an interval from 15 minutes to 30 days. Use **Individual Scheduling** to set a different interval for each screen. With **Shuffle** off, use **Sort** to rotate by name, date added or date modified. The library keeps its own sort order.
4. Leave the rest to Paperize. **Wallpaper changing** pauses and resumes the schedule without clearing your albums. If changes arrive late, exempt Paperize from **Battery Optimization** in Settings.

You can also select one or more images in your gallery, tap **Share**, choose **Paperize** and pick an existing album. Paperize saves a private copy of each shared image (up to 128 MiB each) so it can keep using it if you move or delete the original.

To turn several folders into albums, open **Library**, tap **+**, choose **Add folder**, pick the parent folder and review the names before saving. Each direct subfolder with images becomes an album, including images nested inside it. Paperize skips existing folders and album names. Cancelling keeps completed albums.

An album with one folder and no individual images opens directly to its images. Tap the folder icon at the top to manage the album.

To skip ahead, use **Change wallpaper now** in the app, the Quick Settings tile, or the shortcut you get by long-pressing the app icon. Use the **Wallpaper changing** tile to pause or resume automatic changes. Tap a preview in **Current Wallpapers** to see the full image and filename, or tap the bin to take it out of its album and move on.

## Albums and effects

Folders in an album are rescanned on their own, so new files join the rotation and deleted ones leave it; **Refresh folder** rescans one straight away. Images taken out of a folder stay out until you restore them under **Removed**. Removing something from an album never touches the file on your device.

Brightness, blur, vignette and a gray filter each have a strength slider and separate switches for home and lock. **Adaptive Brightness** follows the system's light or dark mode. Scaling is Fill, Fit, Stretch or None; **Blurred background** fills the space around a Fit wallpaper with a blurred copy, and **Horizontal scrolling** lets a wide Fill wallpaper move between home-screen pages.

## Static and live modes

In either mode, tap the current wallpaper to see the image and copy its filename. To adjust framing, open an image in an album and tap **Set wallpaper**. With **Fill**, pinch to zoom and drag to position the photo. Paperize remembers the framing when you apply it. Tap **Reset to default** to center it at its original zoom.

**Static mode** sets ordinary wallpapers through the system, which is simple and light on the battery. A scrolling home screen keeps the full width.

**Live wallpaper mode** runs Paperize as a live wallpaper showing one album on both screens, with a crossfade between wallpapers, **Double-Tap to Change**, **Change on Screen Off**, a **Parallax Effect** if your launcher supports it, and intervals down to 1 minute (under 15 minutes only while the wallpaper is visible).

In either mode, open a photo in **Library** and tap **Set wallpaper**. With shuffle off, choose **Continue rotation from here** to resume album order from that photo, or leave it unchecked to keep your place. In live mode, Paperize asks before switching albums. If rotation is paused, it stays paused.

Switching modes in Settings resets your albums, wallpapers and settings.

## Install

Paperize needs Android 12 or newer. Get it from [F-Droid](https://f-droid.org/en/packages/com.anthonyla.paperize/) or [IzzyOnDroid](https://apt.izzysoft.de/fdroid/index/apk/com.anthonyla.paperize), or download the APK from the [latest release](https://github.com/Anthonyy232/Paperize/releases/latest).

**Before updating from Paperize 4 to 5**, note your albums, schedules and effects. Paperize 5 starts with an empty library and default settings. It leaves your photos and v4 data untouched but can’t import your old setup. Choose a mode, add your images or folders again and turn on **Wallpaper changing**. If Paperize is your live wallpaper, it may appear blank until you select an album again.

## Translations

Paperize ships in more than 35 languages. To add or improve a language, translate it on [Crowdin](https://crowdin.com/project/paperize). Translations are reviewed there before they reach the app, and a new language is added once 90% of it has been reviewed.

## Feedback

Report bugs in [issues](https://github.com/Anthonyy232/Paperize/issues) and suggest features in [Discussions](https://github.com/Anthonyy232/Paperize/discussions).

## License

Copyright (c) 2023-2026 Anthony La.

Paperize is free software, licensed under the [GNU General Public License v3.0](LICENSE) only, and comes with no warranty.

<p align="center">
  <img src="android/artwork/pink-paw-logo.svg" alt="" width="96">
</p>

<h1 align="center">Paworama</h1>
<p align="center">An Android wallpaper library with live previews, playlists, and local desktop transfer.</p>

## Screenshots

<p align="center">
  <img src="docs/screenshots/playlist-editor.png" alt="Playlist editor showing rotation timing, fades, and shuffle" width="230">
  <img src="docs/screenshots/project-import.png" alt="Devices screen with project ZIP and folder import actions" width="230">
  <img src="docs/screenshots/settings.png" alt="Appearance, playback and storage settings" width="230">
</p>

## Contents

- [Install](#install)
- [What you can do](#what-you-can-do)
- [Live wallpapers at startup](#live-wallpapers-at-startup)
- [Smarty](#smarty)
- [Build and test](#build-and-test)
- [Backups](#backups)
- [Desktop transfer](#desktop-transfer)
- [GitHub Releases](#github-releases)
- [Changelog](CHANGELOG.md)
- [Contributing](CONTRIBUTING.md)
- [License](#license)

## Install

Download `Paworama.apk` from the [latest GitHub release](https://github.com/huhnuh228/paworama/releases/latest) and open it on a phone running Android 8.0 or later. On first launch, the [welcome screen](docs/screenshots/welcome.png) can take you straight to a phone import or desktop pairing.

If you installed a debug build, export a `.paws` backup and save your original wallpapers before switching signing keys. The first public build needs a fresh install in that case.

## What you can do

- **Adjust** changes saturation, contrast, warmth, dimming and horizontal mirroring for each wallpaper or playlist entry. In Fill mode, wide wallpapers offer **Scroll with Home screens**. Drag the handles to set the first and last Home pages, then use **Swipe preview** to drag the preview without moving your saved frame. The launcher supplies the swipe progress. Launchers without page offsets keep the chosen position.
- **Preload video previews** plays the first encoded fragments while creating local copies up to 960 pixels on the long side for videos over 5.76 megapixels and up to three minutes long. Seeking becomes available when the copy finishes. The 256 MiB cache is cleared in Storage. Battery Saver skips conversion. While charging with the wallpaper hidden, Paworama can prepare a silent 2560px recovery copy of the active video even if Library preloading is disabled. This copy lives in private app storage outside the Android cache and backups. Clear it from Paworama’s Storage screen. If Android releases the decoder, playback can use this copy for up to five seconds until the next keyframe, then continue with the original. The 960px preview is a fallback while the recovery copy is unavailable. Both copies share the same cache limit.


- **Library** imports images, GIFs, videos, and wallpaper projects into local storage. Long-press a cover to select several items. Favorite, archive, add them to a playlist or delete the local copies after confirmation. Search by title or tag, or type `#nature` to search tags alone. Sort by name, size, type or import order.
- **Live scrubbing** in wallpaper details shows nearby frames and the target time as you drag. Paworama caches up to 64 small frames in memory while the preview is open. Above 5.76 megapixels, scrubbing uses the main player alone to conserve decoder memory. Turn off **Preload video previews** to disable this. Hold still for a precise frame. Release to continue playing or stay paused at the selected point.
- Enable **Autoplay thumbnails** to preview visible videos silently one at a time after scrolling stops. Videos above 4K pixel count use normal speed. Other thumbnails play at 1.5×. They pause during Battery Saver. Turn them off independently of detail playback in **Settings → Library and previews**.
- **Playlists** rotate on a timer, on screen wake, at the end of a video or with the Previous and Next buttons. Enable fades per playlist. Use **Adjust** beside a selected wallpaper to override its framing and playback settings for that playlist. Schedule day and night rotations in the playlist editor.
- **Devices** brings in project folders and ZIPs or receives them directly from a paired desktop. Tap **Open wallpaper** on a completed import in Devices or Transfer activity to see its details.
- **Settings** keeps theme previews and wallpaper colors on the overview. Open **Playback** for Battery Saver and startup options, **Storage** for cleanup, or **Backups** for portable exports. Battery Saver can hold rotation and display a dimmed grayscale still. When it ends, videos resume from the chosen moment as brightness and color return together over 600 ms. With system animations off, both return immediately.

Paworama plays images, GIFs, and videos. It can preserve other project formats such as scenes, web wallpapers, and MPKG files for export when supported.

Paworama is built with Kotlin, Jetpack Compose, Material 3, Media3, and Room. Its Android package ID is `dev.pawllpaper.app`. Some parts were written with AI assistance.

## Live wallpapers at startup

Apply a video or GIF as your live wallpaper. Choose Lock or both screens in Android’s preview to see it before the first unlock. In **Settings → Playback → After a restart**, enable **Play before first unlock**. Keep the app open until it confirms the startup copy is ready.

This option keeps the active media and its placement in device-encrypted storage, available before your first PIN entry. Different Home and Lock wallpapers may need two extra copies. Turning the option off removes the copies. This permission stays local to the phone. Playlists and schedules resume after unlock. If Android replaces the live wallpaper, use **Reapply last live wallpaper** to reopen its picker.

Open **Settings → Quick Settings tiles** to add **Previous**, **Pause or Resume**, **Next** or **Random wallpaper**. Random picks a different entry without changing the playlist order. Pause stops rotation while the video keeps playing. Choose Home, Lock or both on supported phones. With no eligible playlist, tapping a tile opens Playlists. Long-press a tile to return to its [settings](docs/screenshots/quick-settings.png).

## Smarty

Smarty is off by default. Enable it under **Settings → Library and previews → Smarty**. Manual framing and still selection work without it.


- **Create playlist → Pick wallpapers → Find similar wallpapers** compares selected items using MobileNet V3 Small. Switch between Loose, Normal and Strict without rescanning. Tap **Add group** or **Use all selected** to add items to your draft. Your title, existing picks and schedule stay in place.
- **Wallpaper details → Adjust → Framing suggestions → Smarty · Suggest framing** compares your placement with a crop based on image contrast. Drag or pinch the suggested preview and choose how it fits. Tap **Try framing** to adjust it further with the sliders. Save or apply when ready.
- **Video details → Battery Saver frame → Smarty · Pick a still** ranks distinct samples from five moments in the video. Tap **Adjust on timeline** to refine a suggestion. You can also skip analysis and pause the video anywhere. Use the millisecond buttons to fine-tune the position, then tap **Use current frame for Battery Saver**. Enable Battery Saver stills in Settings.

Analysis runs locally on demand. A first pass through a long video can take several seconds. Change the batch limit in **Settings → Library and previews**. Storage Manager can clear cached analysis without removing accepted edits. Portable backups include the selected still time and saved placement.

## Build and test

Install JDK 17 or newer, Android SDK Platform 37.2, and Android Build Tools 36.0.0. Set `ANDROID_HOME` or put `sdk.dir` in `android/local.properties`.

```sh
cd android
./gradlew :app:assembleDebug :app:lintDebug :core:model:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest :core:engine:connectedDebugAndroidTest
```

The second command needs a connected device or emulator. The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk` relative to the project root.

## Backups

Use **Settings → Backups** to save settings and playlists together, or **Playlists → Playlist backup** to transfer just your playlists. Both export `.paws` files. They use standard ZIP archives, so you can rename one to `.zip` to inspect its JSON or restore it in Paworama. Settings can also restore older JSON backups.

By default, backups store references to your wallpapers. Turn on **Include wallpapers** before exporting to a new phone. A settings backup can include your whole Library. A playlist backup includes manual entries and the current matches for smart playlists. Check the estimated size before choosing a destination.

Open the backup on the other phone and review the restore. Paworama merges playlists by ID, preserves entry order and adjustments, and reuses matching local files. For missing references, import the original media or project ZIP. Renaming a different file will not reconnect it.

For help with storage, pairing, restore or updates, open **Settings → Help**. You can preview and copy a summary of app and Android versions, Library and playlist counts, and recent transfer totals. Nothing is sent automatically.

## Desktop transfer

On the same local network as your phone, run the desktop helper with Python 3 and OpenSSL.

```sh
python3 desktop/phone_transfer.py serve /path/to/project
```

Enter the helper’s four-digit code in **Devices** for a new pairing. The code expires after five minutes and can enroll one phone. After five failed attempts from the same address within a minute, wait for the attempt window to clear. Start a new helper session for a fresh code. Tap a row under **Remembered desktops** to reconnect. Use the unlink icon to forget the desktop on this phone.

Android 17 prompts for local network access when you start discovery or pairing. The helper also supports ADB, KDE Connect, and folder copies. For standalone archive packaging or ZIP transfer, use `desktop/pawllpaper_transfer.py --help`.

## GitHub Releases

**Settings → Updates** checks a public GitHub repository only when requested. A release build needs a repository, version, and version code. The default update channel is [huhnuh228/paworama](https://github.com/huhnuh228/paworama).

```sh
cd android
./gradlew :app:assembleRelease \
  -PpaworamaVersionName=1.0.0 \
  -PpaworamaVersionCode=53
```

1. Sign the release APK with your release keystore. Keep the keystore and its credentials outside the project. Android Studio's **Generate Signed Bundle / APK** or the Android SDK's `apksigner` can sign the APK.
2. Publish a stable GitHub Release tagged `v1.0.0` for version `1.0.0`. Attach the signed APK as `Paworama.apk`. GitHub must report the asset's SHA-256 digest.
3. For each later release, increase both the version and version code. Continue using the same application ID and signing certificate.
4. On an installed build with the channel configured, open **Settings → Updates**, download the update, then confirm installation through Android.

Debug APKs use a debug certificate. Android requires the installed build and its update to have matching signing identities. The updater also checks the download digest, package ID, version, and signing certificate before offering installation. See [GitHub Releases API](https://docs.github.com/en/rest/releases/releases#get-the-latest-release) and [Android app signing](https://developer.android.com/studio/publish/app-signing).

## License

Original Paworama source code is licensed under [Apache-2.0](LICENSE). The bundled MediaPipe model retains its [license](android/feature/playlists/src/main/assets/vision/LICENSE) and [upstream notice](android/feature/playlists/src/main/assets/vision/NOTICE.txt). The README structure uses the [Awesome README Template](https://github.com/Louis3797/awesome-readme-template).

Navigation and action icons are [Google Material Symbols](https://fonts.google.com/icons), distributed under Apache-2.0. [Upstream source and license](https://github.com/google/material-design-icons).

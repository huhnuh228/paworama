<p align="center">
  <img src="https://githubusercontent.com/huhnuh228/paworama/blob/main/docs/screenshots/pink-paw-logo.gif" width="40" height="40" />
</p>

<h1 align="center">Paworama</h1>
<p align="center">An Android wallpaper library with live previews, playlists, and local desktop transfer.</p>

## Screenshots

<p align="center">
  <img src="docs/screenshots/playlist-editor.png" alt="Playlist editor showing rotation timing, fades, and shuffle" width="230">
  <img src="docs/screenshots/project-import.png" alt="Devices screen with project ZIP and folder import actions" width="230">
  <img src="docs/screenshots/settings.png" alt="Settings showing appearance, Battery Saver, and backup controls" width="230">
</p>

## Contents

- [About](#about)
- [Build and test](#build-and-test)
- [Backups](#backups)
- [Desktop transfer](#desktop-transfer)
- [GitHub Releases](#github-releases)
- [License](#license)

## About

Paworama imports images, GIFs, videos, and complete wallpaper projects into a local library. Preview a wallpaper, adjust its framing, and apply it through Android's wallpaper picker. Playlists can change on a timer, when the phone wakes, or manually. Each playlist can fade between wallpapers. In a playlist editor, use **Adjust** beside any selected wallpaper to change its framing or playback settings. Saved controls follow that wallpaper across the library and playlists. Settings include a Battery Saver option for animated wallpapers.

**Devices** has Connect and Import tabs. Completed transfers appear under Connect. Supported images, GIFs, and videos can play as wallpapers. Scene, web, application, and MPKG files can be transferred or preserved where supported, but Paworama has no renderer for those formats.

The Android app uses Kotlin, Jetpack Compose, Material 3, Media3, and Room. Its application ID is `dev.pawllpaper.app` and it supports Android 8.0 and up.

Some parts of Paworama were written with AI assistance.

## Build and test

Install JDK 17 or newer, Android SDK Platform 37.2, and Android Build Tools 36.0.0. Set `ANDROID_HOME` or put `sdk.dir` in `android/local.properties`.

```sh
cd android
./gradlew :app:assembleDebug :app:lintDebug :core:model:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest :core:engine:connectedDebugAndroidTest
```

The second command needs a connected device or emulator. The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk` relative to the project root.

## Backups

Use **Settings → Backup and restore** to save settings and playlists together, or **Playlists → Playlist backup** to transfer just your playlists. Both export `.paws` files. They use standard ZIP archives, so you can rename one to `.zip` to inspect its JSON or restore it in Paworama. Settings can also restore older JSON backups.

Restore merges playlists by ID and keeps wallpapers as references. Import the original wallpaper files separately to reconnect a playlist on another device.

## Desktop transfer

On the same local network as your phone, run the desktop helper with Python 3 and OpenSSL.

```sh
python3 desktop/phone_transfer.py serve /path/to/project
```

In Paworama, open **Devices → Connect**, choose the desktop or enter its address, then enter the four-digit PIN printed by the helper. Android 17 prompts for local network access when you start discovery or pairing. The helper also supports ADB, KDE Connect, and folder copies. For standalone archive packaging or ZIP transfer, use `desktop/pawllpaper_transfer.py --help`.

## GitHub Releases

**Settings → App updates** checks a public GitHub repository only when requested. A release build needs a repository, version, and version code. The default update channel is [huhnuh228/paworama](https://github.com/huhnuh228/paworama).

```sh
cd android
./gradlew :app:assembleRelease \
  -PpaworamaVersionName=0.1.0 \
  -PpaworamaVersionCode=1
```

1. Sign the release APK with your release keystore. Keep the keystore and its credentials outside the project. Android Studio's **Generate Signed Bundle / APK** or the Android SDK's `apksigner` can sign the APK.
2. Publish a stable GitHub Release tagged `v0.1.0` for version `0.1.0`. Attach the signed APK as `Paworama.apk`. GitHub must report the asset's SHA-256 digest.
3. For each later release, increase both the version and version code. Continue using the same application ID and signing certificate.
4. On an installed build with the channel configured, open **Settings → App updates**, download the update, then confirm installation through Android.

Debug APKs use a debug certificate. Android requires the installed build and its update to have matching signing identities. The updater also checks the download digest, package ID, version, and signing certificate before offering installation. See [GitHub Releases API](https://docs.github.com/en/rest/releases/releases#get-the-latest-release) and [Android app signing](https://developer.android.com/studio/publish/app-signing).

## License

Original Paworama source code is licensed under [Apache-2.0](LICENSE). The bundled MediaPipe model retains its [license](android/feature/playlists/src/main/assets/vision/LICENSE) and [upstream notice](android/feature/playlists/src/main/assets/vision/NOTICE.txt). The README structure uses the [Awesome README Template](https://github.com/Louis3797/awesome-readme-template).

Navigation and action icons are [Google Material Symbols](https://fonts.google.com/icons), distributed under Apache-2.0. [Upstream source and license](https://github.com/google/material-design-icons).

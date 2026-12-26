# Paworama 1.0.0

This release brings together the changes since [0.1.3](https://github.com/huhnuh228/paworama/releases/tag/v0.1.3). You can now move a playlist and its wallpapers between phones, schedule different collections for Home and Lock, and fine-tune how each wallpaper moves as you swipe.

### Updating from 0.1.3

Install `Paworama.apk` over the previous public release. You can also check for the update in Settings. Keep the existing installation to preserve your Library. Before changing phones or switching from a debug build, export a portable backup with **Include wallpapers** enabled.

## Library and setup

- The welcome guide lets you try framing a landscape, import a file or pair a desktop. The animated paw appears only when loading takes longer than 300 ms.
- The redesigned Library offers a compact grid, clearer selection states and layouts that adapt to larger screens and text sizes.
- Search titles and tags together, or start a query with `#` to search tags alone. Sort by name, import order, file size or media type.
- Long-press a wallpaper or tap **Select** to favorite, archive, delete or add several items to a playlist. **Select all shown** follows your filters. **Clear shown** preserves selections outside the current view.
- Undo an archive. Permanent deletion asks for confirmation, protects active wallpapers and open system previews, and reports skipped or failed items.
- Stored projects now explain playback limitations and how to export the original assets. Paworama plays images, GIFs and videos.
- **Autoplay thumbnails** plays one short, muted preview at a time after scrolling stops. It pauses during scrolling and Battery Saver and works independently of autoplay in Details.

## Wallpaper details and Adjust

- Switch between Preview, Adjust and file information. Compare the screen crop with the original, or open a full-screen preview. On taller displays, the preview stays visible as you scroll through Adjust.
- Pinch to zoom, drag to reposition and center the image without resetting zoom. Adjust saturation, contrast, warmth, dimming and horizontal mirroring.
- In Fill mode, wide wallpapers can follow Home screen swipes. Drag the handles to set the start and end of the range. Try **Swipe preview** before applying. Launchers that do not report page offsets keep the chosen position.
- Drag the video timeline to preview frames silently. Releasing it restores the previous playing or paused state. Cached frames smooth out scrubbing between widely spaced keyframes and are reused when switching tabs.
- Save a Battery Saver frame from the timeline. Step through nearby frames to refine the timestamp. Paworama reads the still from the original video.

## Playlists, schedules and Quick Settings

- Create manual and smart playlists in one editor. Filter smart playlists by favorites, tags, media type, orientation or recency and review matching items.
- Playlist entries inherit Library settings. Override framing, dimming and video speed for an individual entry, or reset it to follow the Library again.
- Reorder items, shuffle playback and choose whether wallpaper changes fade. Rotate on a timer, when the screen wakes, at the end of a video or manually. Completion-based rotation supports a duration for images and GIFs.
- Set day, night and fallback playlists in the playlist editor. Home and Lock can follow separate schedules where Android supports independent live wallpapers.
- Now Playing shows the active wallpaper, playback controls and the next change time when available. Undo playlist deletion to recover the playlist and unchanged schedule assignments.
- Quick Settings tiles support Previous, Pause or Resume, Next and Random. Choose Home, Lock or both where supported. Tiles show playback or Battery Saver status. Long-press a tile to open its settings.

## Playback, power and startup

- Videos resume from their paused position when returning Home. Brief app switches and light memory pressure can reuse a paused decoder. Paworama releases it when memory runs low.
- Large videos can start previewing while a smaller copy is being prepared. Library and Details use previews up to 960 pixels on the long side. The original remains available at full quality.
- After Android releases the decoder, a silent 2560px recovery copy can cover an expensive seek until the next keyframe, for up to five seconds. The smaller preview can fill in while recovery is unavailable.
- Recovery copies are prepared while charging with the wallpaper hidden, including when the lock screen is dozing. They survive Android temporary cache cleanup. Both sizes share a 256 MiB budget and can be cleared in Storage.
- The renderer rechecks the drawing area on wake and resize to prevent exposed black borders. It also smooths uneven launcher offsets, keeps the crop stable across resolution changes and limits video read-ahead.
- Improved handling of large files, temporary decoder failures and the handoff from Android’s wallpaper picker. Thumbnail previews release the previous player before opening another video.
- Battery Saver can hold rotation and show a dimmed grayscale still. When it ends, playback resumes from the chosen frame as color and brightness return over 600 ms. Disabling system animations makes the change immediate.
- **Settings → Playback → After a restart → Play before first unlock** can display the last active wallpaper during startup. Apply Paworama to Lock to see it there. Schedules, rotation and Battery Saver rules resume after unlocking.
- Pre-unlock playback starts off. It stores a device-encrypted copy of the active media for each screen. Turning it off deletes the copies. Restoring a backup keeps this option off on the receiving phone.
- Toggle the startup fade or use **Reapply last live wallpaper** to reopen Android’s picker.

## Smarty

- Smarty is optional and disabled by default. Enable it in **Settings → Library and previews**. Analysis runs on the device and suggestions require your approval.
- **Find similar wallpapers** in the playlist editor compares selected media. Change the match strength without rescanning, then add a group to the draft.
- The **Framing suggestions** tool in Adjust considers several moments in a video. Compare crops and adjust the result by hand. You can also review suggested Battery Saver frames.
- Choose a scan limit and clear saved analysis in Storage.

## Backups, sharing and desktop transfers

- Export settings or playlists as ZIP-compatible `.paws` files. **Include wallpapers** packs original media, project assets, playlist order and per-entry adjustments. Smart playlist exports can include current matches.
- Review a restore before applying it. Paworama checks media integrity, reuses matching originals and lists missing references. Older JSON backups remain readable.
- Share media, projects and backups through Android’s share menu, including Quick Share where available. Open shared backups directly in Paworama.
- Import project folders and ZIPs or receive projects over the local network. Review remembered desktops and forget old connections. The bundled helper supports expiring pairing codes.
- Transfer activity keeps recent attempts and supports retry. Open individual imports directly from Devices or Transfer activity. Batches and older records can take you back to the Library.
- Storage Manager scans on demand and separates media, thumbnails, temporary files, downloads and retained desktop packages. Save, reimport or remove packages individually. Cache cleanup preserves Library originals.

## Settings and updates

- Preview System, Light and Dark themes. Choose wallpaper-derived colors or the rose, plum and amber palette.
- Dedicated pages organize Playback, Library and previews, Quick Settings tiles, Storage, Backups, Updates and Help. Back navigation preserves your place.
- Troubleshooting includes a diagnostic preview that omits names, paths, network addresses and pairing codes.
- GitHub update checks work without signing in. The updater accepts either capitalization of `Paworama.apk` and verifies the download digest, package, version and signing certificate.

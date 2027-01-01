[English](README.md) | [繁體中文](README.zh-TW.md)

# MusicCabin

MusicCabin is a customized Android head-unit- and TV-oriented fork of [Metrolist](https://github.com/MetrolistGroup/Metrolist), an open-source YouTube Music client for Android.

## Highlights

What this fork adds on top of Metrolist. Full version history lives in [`changelog.md`](changelog.md); this page describes current features only.

- **Photo frame KTV**:
  - Full-screen local/USB photo slideshow with clock, song info, music and photo controls, and in-frame settings.
  - Playback interval slider (5/10/15/30/60 s).
  - Fit to screen / crop to fill.
  - Shows the current song's cover when no photo is available (nothing imported, all photos unreadable, or no cloud photo yet).
  - Mismatched-orientation photos pair up on the same interval.
  - Show lyrics toggle and Simplified-to-Traditional lyrics toggle.
  - Vocal reduction toggle: reduces centre-panned vocals for easier sing-along via an in-frame Original / Accompaniment quick toggle or the frame settings panel, turning off automatically when leaving the frame or clearing the app task (available in photo frame KTV, KTV 2, and the TV frame; local stereo playback only).
  - Lyrics at the bottom of the screen show the previous, current and next line together, sliding with the playback direction and sweeping word by word.
  - Photo slideshow / MV playback toggle: a toolbar icon beside Vocal Reduction across Photo frame KTV, KTV 2, and TV frame switches between Photo slideshow (default) and fullscreen MV playback with `480p` / `720p` / `1080p` resolution switching (falling back to cover art on audio-only tracks), and remembers the last selected mode when leaving and returning.
  - Bottom playback progress bar across Photo frame KTV, KTV 2, and TV frame: expands into an interactive seek bar with live lyrics preview while controls are visible (supporting touch drag, mouse drag, and TV D-pad / media keys), and collapses to an ultra-thin read-only line when controls are hidden.
  - One-tap lyrics-source switch in the control row.
  - Lyrics-offset −/+ buttons in the control row, 50 ms per tap.
  - Mobile word-timing lyrics editor: edit per-word timestamps, generate a timing skeleton for line-synced lyrics, and save the result as manual lyrics.
    Saving rewrites the edited lyrics as enhanced LRC and may remove unsupported metadata lines.
  - Optional: open straight into the photo frame when the app starts (Settings → Player and audio → Misc on phone; the TV frame's Display settings on TV). Photo frame KTV on FOSS builds, Photo frame KTV 2 on GMS builds.
  - The head unit shows a QR code; scanning it with a phone opens the page (over a phone hotspot on the same local network). Pick photos on the phone, which compresses them and sends them straight to the frame with no USB drive. The same phone page has a "Song requests" tab: search songs, play next, add to the end of the queue, reorder or remove queued songs, and watch the now playing and upcoming queue refresh every 10 seconds.
  - GMS builds can be compiled with your own Google OAuth settings to read photos directly from your personal Drive; see the [Google Drive test guide](docs/photo-frame-google-drive-testing.zh-TW.md).

- **Wireless microphone (App-to-App LAN)**:
  - Works between two phones (including tablet-style Android car head units running the phone UI) as well as phone-to-Android TV on the same Wi-Fi or hotspot—no extra hardware or HTTPS certificates required.
  - Host mode (Settings → Wireless microphone, Photo frame KTV / KTV 2 settings, TV sidebar, or TV frame settings) displays a QR code, LAN address, rotatable 6-digit pairing code, and live audio path/output buffer diagnostics (with Bluetooth latency warning), accepts up to 4 simultaneous phones over 5 ms QoS-tagged UDP with a full KeyUp-derived adaptive jitter buffer (Top-2 outlier rejection, PLL clock-drift tracking, WSOLA delay splicing, and periodic waveform PLC), and mixes low-latency stereo audio with off-thread adaptive anti-howling (dynamic notch suppressor + optional +5 Hz frequency shifter), downward-expanded vocal compression/boost, real-time vocal beauty presets (Natural / Studio Vocal / Warm Magnetic / Bright Clear with multi-band EQ, dynamic de-esser, and warm harmonic fullness), selectable studio/KTV reverb & echo effects (Off / Studio / Warm Plate / KTV Room / Classic Echo / Concert Hall + intensity), automatic backing music volume balance, master volume, noise gate, and per-singer volume/mute/remove controls.
  - Mic mode on passenger phones discovers nearby hosts automatically on LAN (or joins via QR deep link / manual address + 6-digit code) and keeps singing active with the screen locked via a foreground microphone service.

- **TV remote experience** (Google TV/Android TV):
  - A dedicated TV interface.
  - Like (heart button or long-press) and add-to-playlist from song rows (including the Queue) with the remote, plus a heart button on the now-playing bar.
  - Sidebar Library (liked songs plus saved playlists).
  - Playlist detail with Play all, Save, and local playlist editing.
  - Screen off keeps playing; Stop and exit ends playback and the service while Back keeps background playback.
  - The TV photo frame offers remote slideshow, settings, lyrics switching, and a toolbar toggle next to vocal reduction to switch between **Photo slideshow** (default) and **MV playback** (remembered across visits) with `480p` / `720p` / `1080p` resolution switching.
  - The sidebar Account page shows a QR code, TV address, and 6-digit pairing code while logged out; authorize from the phone account menu on the same Wi-Fi to log in.
  - After login, YouTube playlists and likes sync to the TV.

- **Car UI**:
  - MiniPlayer and frame text scale from the phone-size 1× baseline with the screen short edge up to the auto-scale cap (default 2×, up to 3×; Settings → Appearance, or TV frame Display settings).
  - Home shows category chips, 12 quick-access items, and account playlists.
  - Independent music volume, which can be lowered so music does not drown out navigation guidance. On the song page, tap the three dots at the bottom right to open volume adjustment and EQ settings.

- **MusicCabin suits these scenarios**:

  - Passengers who want to sing along can switch to the photo frame KTV or the song lyrics page.
  - Families singing together on the TV, with travel, landscape, or other personal photos in the background, enjoying memories of good times while singing.
  - Friends and family gathering at home: basic KTV features without buying professional KTV gear, and every guest can upload photos to join in.

- **Liked songs custom ordering**: pick "Custom order" in the liked songs sort menu to press and hold the drag handle and arrange songs yourself; the order is stored locally (not synced to YouTube Music) and is also followed when browsing liked songs on Android Auto.

- **Offline browsing of saved playlists on Android Auto**: the "Mixes" (YouTube suggested playlists) list keeps the last successfully loaded result and stays browsable without a network connection; saved playlists that never finished syncing are fetched live once when browsing or playing online, with a hint shown when offline.

- **Pinned playlists and queue controls on Android Auto**: playlists pinned in the app UI (speed dial) appear under a "Pinned playlists" car section (up to 10, toggleable and reorderable in settings); local and saved remote playlists stay browsable offline, while unsaved remote ones load online. The car's per-song "Play next" and "Add to queue" actions now work (insertion position decided by Android Auto).
- **Content filters**: optionally hide podcasts, block suspected AI-generated artists, and hide selected YouTube artists from Home and Search results. Hidden artists can be added from the YouTube artist menu or directly in Content Settings with a channel ID.

- **Music video playback & Fullscreen MV KTV**: enable it in Settings → Playback and audio (off by default) and choose your target video resolution (`480p` / `720p` / `1080p`, default `480p`; your selection is persisted for all subsequent MVs). Music videos use Media3 `MergingMediaSource` for zero-transcode real-time video+audio playback (prioritizing H.264 hardware decoding and 30fps for smooth head-unit performance) while keeping high-quality audio, EQ, and vocal reduction intact. On the player page, top-left buttons toggle audio-only mode (disabling video decoding to save power), Fit/Fill (crop), and **Fullscreen MV KTV** — an immersive fullscreen KTV view over the MV video with overlaid synced/word-level lyrics (sharing the **Convert Chinese lyrics to Traditional** toggle under Settings → Content → Lyrics with Photo Frame KTV, on by default), lyrics source switching, `±50ms` timing offset, vocal reduction (original/accompaniment), quick 480p–1080p resolution switching, seek bar with live lyrics preview, and 5-second auto-hiding controls (falling back smoothly to album art on audio-only tracks). While MV playback is on, video songs stay visible in in-app search and home even when "Hide video songs" is enabled. Video streaming requires internet; when unavailable or offline, playback falls back cleanly to audio so downloaded songs keep working. Android TV stays audio-only outside TV Photo Frame KTV's MV playback mode, and Android Auto projection remains audio-only.

- **Branding and variants**: `MusicCabin` name with the black music-car logo across launcher, About, notifications, and store artwork. FOSS (`com.jajafu.musiccabin`) and GMS (`com.jajafu.musiccabin.gms`) install side by side with independent data; FOSS updates in-app from public GitHub Releases, while GMS updates manually unless built with private updater secrets.

## Features

Baseline music features inherited from upstream:

- Stream music from YouTube Music.
- Background playback and offline downloads.
- Skip silence, sleep timer, audio normalization, tempo and pitch control.
- Synced lyrics and lyrics translation, with a "Switch lyrics source" action in the lyrics menu.
- Search for songs, albums, artists and playlists.
- Library, local playlist and account synchronization.
- Material 3 interface with light, dark, black, dynamic and preset color themes.
- Android Auto-focused layout and playback controls.

## Build and updates

Build the FOSS release variant locally with:

```bash
./gradlew :app:assembleFossRelease
```

Build the separately installable GMS release variant locally with `./gradlew :app:assembleGmsRelease`. Its launcher name is `MusicCabin GMS`.

GitHub Actions workflows run manually. The release workflow builds the FOSS Release APK and publishes `MusicCabin-v<version>-car.apk` to this repository's GitHub Releases, and can optionally build and publish a separately signed GMS Release APK (`MusicCabin-v<version>-car-gms.apk`) to a private release repository configured via GitHub Secrets. Release notes use the matching version entry in `changelog.md`.

The in-app updater is enabled by default in FOSS builds, checking [this repository's releases](https://github.com/jajafu/MusicCabin/releases), downloading the matching APK in-app with progress, and opening the system installer (Android still requires user approval). GMS builds enable the in-app updater only when a private release API endpoint is injected at build time via `GMS_UPDATER_API_BASE` (and optional `GMS_UPDATER_TOKEN`), keeping no private URLs in source code; otherwise GMS builds update manually. FOSS and GMS declare `REQUEST_INSTALL_PACKAGES` for this flow; IzzyOnDroid builds do not.

FOSS uses `com.jajafu.musiccabin` and GMS uses `com.jajafu.musiccabin.gms` (Debug appends `.debug` / `.gms.debug`), so the two Release variants install side by side with independent settings, login, downloads, database, and permissions. A GMS installation under an older package ID does not upgrade or migrate data; register its actual package ID plus signing SHA-1 as a separate Android OAuth client before reconnecting Drive. The database schema is unchanged, so later releases with the same variant package ID and signing key update in place.

## Original project and acknowledgements

This project is a modified version of [Metrolist](https://github.com/MetrolistGroup/Metrolist). The original authors, contributors and copyright notices remain acknowledged in the source tree and [`LICENSE`](LICENSE).

Metrolist also builds on work from projects including [InnerTune](https://github.com/z-huang/InnerTune), [OuterTune](https://github.com/DD3Boh/OuterTune), [Better Lyrics](https://better-lyrics.boidu.dev), [metroserver](https://github.com/MetrolistGroup/metroserver), [MusicRecognizer](https://github.com/aleksey-saenko/MusicRecognizer), and [zemer-cipher](https://github.com/ZemerTeam/zemer-cipher).

## GPLv3 notices for modified distributions

This project is licensed under the [GNU General Public License v3.0](LICENSE).

When distributing this modified project or an APK based on it:

- Keep the original copyright, attribution, license and disclaimer notices.
- Clearly identify that this is a modified version and describe the changes.
- Provide the corresponding source code and the scripts or instructions needed to build the distributed version.
- Distribute covered derivative works under GPLv3 and do not add restrictions that conflict with the license.
- Include a copy of the GPLv3 license with the distribution.

Copyright in the original work remains with its original authors. Copyright in new contributions remains with their respective contributors.

## Disclaimer

This project is not affiliated with, funded, authorized, endorsed by, or associated with YouTube, Google LLC, Metrolist Group LLC, or their affiliates and subsidiaries.

All trademarks, service marks and other intellectual property referenced in this project belong to their respective owners.

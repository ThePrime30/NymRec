# NymRec

**NymRec: high-refresh-rate screen recorder for Android.**

**Website:** https://theprime30.github.io/NymRec/ · [Download the latest APK](https://github.com/ThePrime30/NymRec/releases/latest) · Feedback & support: [Telegram](https://t.me/NymBrows) · Instagram [@_vexo69](https://www.instagram.com/_vexo69/) · X [@xos71](https://x.com/xos71) · Email xos71@hotmail.com

**Topics:** `android` `screen-recorder` `shizuku` `high-fps` `open-source` `kotlin` `jetpack-compose`

## Overview

NymRec is a screen recorder for Android 8.0 and newer that records at **30, 60, 90, 120 or 144 fps, or a custom rate**, up to what your display and encoder can do.

Android's normal screen-capture API is limited, so NymRec runs a scrcpy-style capture server with **shell or root** identity, started through Shizuku, root or a one-time ADB command. Without any of those, a standard mode records through Android's MediaProjection at up to 60 fps.

It has a frosted-glass Material 3 interface, saves MP4 files to `Movies/NymRec` where every gallery app sees them, and is free and open source under GPL-3.0.

## Screenshots

<!-- Put screenshots in docs/screenshots/ and reference them here, e.g.
<img src="docs/screenshots/home.png" width="240" alt="Home screen"> -->
_Screenshots coming soon._

## How it works

### Capture modes

| Mode | Runs as | How it starts | Max fps |
|---|---|---|---|
| **Shizuku** | shell or root (Shizuku) | Shizuku starts NymRec's capture service in its own process | display / encoder limit |
| **Root** | root | NymRec runs `su -c` and starts the server with `app_process` | display / encoder limit |
| **ADB** | shell | you start the server once with `adb shell` (USB or wireless debugging) | display / encoder limit |
| **Standard** | the app | MediaProjection consent dialog | 60 |

### Shizuku mode

- Install and start Shizuku (on Android 11+ through Wireless debugging › Pair, or "Start (root)" on rooted phones), choose Shizuku in NymRec and grant permission.
- NymRec binds a Shizuku *UserService*: Shizuku starts NymRec's capture code in a separate process (`…:capture`) with shell (or root) identity, and the app controls it over Binder.
- Shizuku started through wireless debugging stops when the phone reboots; start it again after each reboot.

### Root mode

- Needs Magisk, KernelSU or APatch with `su`. NymRec runs `su -c` to start the capture server with `app_process` under the name `nymrec_server`; it logs to `/data/local/tmp/nymrec.log` and can be stopped from Settings.
- As root, the capture can include secure (FLAG_SECURE) windows on Android 12+; shell cannot.

### ADB mode

- No root and no Shizuku: turn on USB debugging (or wireless debugging on Android 11+) and run the command shown in the app's ADB guide once:

```sh
adb shell 'CLASSPATH=$(pm path com.nymrec.recorder | cut -d: -f2) nohup app_process /system/bin --nice-name=nymrec_server com.nymrec.recorder.server.Server > /data/local/tmp/nymrec.log 2>&1 &'
```

- The server keeps running after you unplug, until the phone reboots or NymRec is updated.
- Because SELinux on many phones blocks sockets between apps and the shell, the server hands its Binder to NymRec through the app's content provider. It re-sends it when the NymRec process restarts, accepts calls only from NymRec (plus shell and root), and receives the output file descriptor over Binder, so it never needs storage access.

### Standard mode (MediaProjection)

- No privileges: Android shows its screen-capture consent dialog, NymRec records a MediaProjection virtual display in its own process, and internal audio uses AudioPlaybackCapture (Android 10+; apps can opt out). Capped at 60 fps.

### How a privileged recording works

- **Display:** on Android 14+ the hidden `DisplayManager.createVirtualDisplay(…, displayIdToMirror, surface)`; on older versions (or as a fallback) `SurfaceControl.createDisplay` with display surface, projection and layer stack set in one transaction. The projection is re-applied when the phone rotates. Hidden-API limits are lifted with HiddenApiBypass.
- **Encoder:** a hardware H.264, HEVC or AV1 encoder (AV1 only when the phone has a hardware AV1 encoder). Frame rate and operating rate are set to your fps, with realtime priority, max-fps-to-encoder (Android 10+) and repeat-previous-frame so still screens keep their cadence. If the encoder rejects these hints NymRec retries without them; the size is aligned to 16 and reduced until the encoder accepts it; the bitrate is clamped to the codec's range.
- **High refresh:** while recording, the display's peak and minimum refresh rate are set to the matching mode (and Show touches if enabled); both are restored afterwards.
- **Audio:** AAC-LC, 48 kHz stereo. Android 13+: an AudioPolicy loop-back of app playback, so sound keeps playing. Android 11–12: remote submix through shell's capture permission (the speaker may go quiet). Microphone through `AudioSource.MIC`. **Both** mixes the two sources sample by sample on the recording clock, so gaps become silence and audio stays in sync.
- **Pause / resume:** the encoder input is suspended, paused time is cut from the timeline and recording resumes on a fresh key frame.
- **Output:** MP4 via MediaMuxer, saved through MediaStore to `Movies/NymRec`.

## Features

### Recording

- 30 / 60 / 90 / 120 / 144 fps or a custom rate (Standard mode up to 60)
- Resolution: native, 1440p, 1080p, 720p or a custom short side
- Bitrate presets and custom Mbps
- H.264, HEVC and AV1 (hardware AV1 only)
- Orientation: auto, portrait, landscape
- Audio: none, internal, microphone, or both mixed
- Show touches, force high refresh rate while recording

### Controls

- Start, stop, pause and resume
- Floating draggable bubble with timer, pause and stop
- Notification actions
- Quick Settings tile and launcher shortcut for one-tap recording
- Countdown: off, 3, 5 or 10 seconds
- Optional stop when the screen turns off

### Device capability card

- Supported display refresh rates
- Encoder name (hardware or software), declared max fps, vendor-measured fps and max bitrate
- Warnings when the chosen fps is above the panel or encoder limit

### Library

- Thumbnails, duration, size, resolution, target and measured average fps
- Play, share, rename and delete (with the system consent dialog for files NymRec no longer owns)

### Settings and look

- Default capture mode and file-name template (`{yyyy} {MM} {dd} {HH} {mm} {ss} {res} {fps} {mode} {codec}`)
- Storage information
- Light, dark or system theme, Material You colours or an accent colour, AMOLED black, glass intensity
- Built-in update checker with signature-verified installs
- Community & contact links (Telegram feedback & support, Instagram, X, email) in Settings

## Requirements and permissions

- Android 8.0 (API 26) or newer

### Permissions

| Permission | Why |
|---|---|
| Record audio | Record the microphone when you choose Mic or Both. |
| Display over other apps | The floating control bubble and the countdown. |
| Notifications | The recording notification with its controls. |
| Foreground service (media projection, microphone, special use) | Keep the recording running; "special use" covers controlling the privileged capture process on Android 14+. |
| Read videos / storage (Android 12 and older), write storage (Android 9 and older) | Show and manage your recordings in the library and save them. |
| Internet, network state | Only for the update check and the update download. Recordings never leave the phone. |
| Request install packages | Install a NymRec update after you tap Update now and confirm. |
| Shizuku permission (in the Shizuku app) | Only in Shizuku mode, to start the capture service. |

## Install

1. Open the [latest release](https://github.com/ThePrime30/NymRec/releases/latest) on GitHub.
2. Under **Assets**, download `NymRec-v1.2.1.apk`.
3. Open the file on your phone. If Android asks, allow your browser or file manager to install apps.
4. Open NymRec. Later versions arrive through the built-in update checker.

## Updates

- Once a day, when the app starts and a network is available, it makes one unauthenticated request to `api.github.com/repos/ThePrime30/NymRec/releases/latest`. You can turn this off in Settings (**Auto-check for updates**) and check by hand with **Check for updates**.
- If the release is newer than the installed version, a dialog shows the version and the release notes with **Update now**, **Later** and **Skip this version**.
- **Update now** downloads the release's `.apk` with a progress bar. Before anything is installed, the app reads the downloaded file's signing certificate and compares it with its own. A file signed with any other key is deleted and refused.
- The verified APK is handed to Android's package installer. If Android asks, allow **Install unknown apps** for the app; when you come back, the installation continues. Your data is kept.
- Offline, or when GitHub limits requests, the automatic check stays silent and tries again on a later launch.

### Publishing a release (maintainers)

Tag releases `vX.Y.Z`, attach the signed `.apk` as a release asset, and optionally add these lines to the release notes:

- `versionCode: N`: a rebuilt release with the same version name counts as newer.
- `[critical]`: the update dialog cannot be dismissed.
- `min-supported: X.Y.Z`: installs older than X.Y.Z must update; newer installs may skip.

## Privacy

NymRec has **no analytics, no advertising SDK, no account and no server**. Recordings are saved only on your phone and are never uploaded.

Its only network access is the update check:

- `api.github.com` once a day when the app starts (can be turned off), and GitHub for the APK when you tap Update now.

## FAQ

**Do I need root?**  
No. Use Shizuku or the one-time ADB command for high frame rates, or Standard mode with no setup at up to 60 fps.

**Why can't I get 144 fps?**  
The real frame rate depends on your display's refresh rate and the encoder. Frames beyond the panel's rate are duplicates; the device card shows your limits.

**Why are some apps black in the recording?**  
Apps can mark windows as secure (FLAG_SECURE). Under shell they are black on Android 12+; root mode can capture them.

**Why is there no internal audio?**  
In privileged modes internal audio needs Android 11+; on some Android 11 ROMs the needed workarounds fail and recording continues without audio (a warning is shown). In Standard mode apps can opt out of capture.

**ADB mode stopped working after an update or reboot.**  
The ADB server stops on reboot and when NymRec is updated. Run the command again.

**Where are my recordings?**  
In `Movies/NymRec`, visible in your gallery.

**Is NymRec on the Play Store?**  
No. Official builds are on GitHub Releases.

## Building from source

Requirements: JDK 17 and the Android SDK (platform 35). The Gradle wrapper downloads Gradle 8.11.1.

```sh
git clone https://github.com/ThePrime30/NymRec.git
cd NymRec
./gradlew assembleDebug            # debug APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest        # JVM unit tests
./gradlew lintRelease              # Android lint (NewApi is an error)
./gradlew assembleRelease          # release APK (unsigned unless you add your own key)
```

**Release signing keys are private and are not in this repository.** An APK you build is signed with your own key
(or the debug key), so it cannot update an official install: uninstall the official app first. To sign release builds
with your own key, create `keystore.properties` in the project root (it is git-ignored):

```properties
storeFile=/absolute/path/to/your-release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

or set `SIGNING_STORE_FILE`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`.
Without them, `assembleRelease` produces an unsigned APK.

On aarch64 Linux hosts, set `android.aapt2FromMavenOverride` to an arm64 `aapt2` in `~/.gradle/gradle.properties`.
GitHub Actions (`.github/workflows/build.yml`) runs the unit tests and builds a debug APK on every push.

## Contact

- Feedback & support: [Telegram](https://t.me/NymBrows)
- Instagram: [@_vexo69](https://www.instagram.com/_vexo69/) for questions, feedback and bug reports
- X: [@xos71](https://x.com/xos71)
- Email: [xos71@hotmail.com](mailto:xos71@hotmail.com)
- Bug reports and feature requests: [GitHub Issues](https://github.com/ThePrime30/NymRec/issues)
- Website (source in `docs/`): https://theprime30.github.io/NymRec/

## License

NymRec is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License v3.0 as published by the Free Software Foundation. See [LICENSE](LICENSE). Copyright © 2026 ThePrime30.

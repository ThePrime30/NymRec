# Changelog

All notable changes to NymRec. Versions follow `MAJOR.MINOR.PATCH`; tags are `vX.Y.Z`.

## [1.2.1] - 2026-12-28 (versionCode 4)
### Added
- Settings › Community & contact: links to Feedback & support on Telegram (t.me/NymBrows), Instagram @_vexo69,
  X @xos71 and email (xos71@hotmail.com). Links open in the matching app or browser; email opens your mail app.
  If no app can open a link, the address is copied to the clipboard and a short message explains why.
- Telegram feedback & support link on the website and in the README.

## [1.2] - 2026-12-28 (versionCode 3)
### Added
- Update checker: once a day on launch (only when online), NymRec asks GitHub for the latest release and offers
  it with the release notes. "Update now" downloads the APK with progress, verifies that it is signed with the same
  certificate as the installed app, then opens the system installer (asks for "Install unknown apps" if needed and
  continues when you come back). "Later" and "Skip this version"; releases marked `[critical]` or below
  `min-supported` cannot be dismissed.
- Settings › Permissions & about: "Check for updates" and an "Auto-check for updates" switch (on by default).
### Changed
- Open-source release under GPL-3.0. Release signing is read from `keystore.properties` or environment variables;
  a plain clone builds unsigned / debug APKs.
- New permissions: `INTERNET` and `ACCESS_NETWORK_STATE` (used only by the update check and download) and
  `REQUEST_INSTALL_PACKAGES` (only to install NymRec updates you confirm). Recordings never leave the device.
- Lint now runs on release builds with NewApi as an error.

## [1.1] (versionCode 2)
- Text and icons follow the theme's content colour (fixes low-contrast text on some screens).

## [1.0] (versionCode 1)
- First release: Shizuku / Root / ADB / Standard capture, up to 144 fps, H.264 / HEVC / AV1, internal + mic
  audio, floating bubble, Quick Settings tile, library.

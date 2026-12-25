# HiOne

HiOne is an Android media app that puts your videos, music and a web browser in one place.

Package: `com.hiOne.og` · Android 7.0 (API 24) and newer · arm64 builds

## Features

- **Video player.** Plays local and network video, including 4K and HDR, using Media3 with a VLC fallback. It has picture presets ("HDR" mode) with a customizer, brightness up to 200%, resume from where you stopped, and gestures: double-tap to seek, and swipe for brightness and volume. It also has screen-size presets, an equalizer with presets, playback speed, picture-in-picture and play-as-audio.
- **Subtitles.** Loads embedded tracks or a subtitle file. A same-named `.srt` next to a video is picked up automatically. You can search for open captions, adjust the subtitle style and change its timing.
- **Music.** Plays in the background with a media notification. It has a library of songs, folders, playlists, albums and artists, synced lyrics, and an equalizer.
- **HiBrowser.** A tabbed browser built on GeckoView, with a WebView fallback. It can download files and detect videos on web pages, and it supports Firefox add-ons. Website sign-in stays on the website's own pages; HiOne never sees or stores website passwords.
- **Downloads.** Downloads can be paused and resumed, and they continue by themselves after a dropped connection. When a single file finishes, the notification has a Play button.
- **Archives.** Downloaded ZIP, RAR (including RAR5), 7z and TAR archives can be extracted, including split and password-protected ones. Extraction keeps running in the background.
- **Recycle Bin.** Removed videos and songs are kept in Settings → Recycle Bin. Restore them to the folder they came from, or delete them permanently.
- **Account and Drive.** Optional Google sign-in uses Credential Manager and Firebase Authentication. Google Drive access is read-only, and HiOne asks for it only when you open your Drive.

## Building

Requirements: JDK 21, Gradle 9.3.1 and Android SDK 36. The repository has no Gradle wrapper, so use an installed Gradle.

```sh
python3 tools/prepare_gecko_overlay.py   # generate the GeckoView browser sources
gradle :app:assembleDebug
```

Optional settings can be passed as Gradle properties or environment variables. Without them, the related feature shows as "setup required" in the app; it is never faked.

| Setting | Used for |
|---|---|
| `HI_PLAYER_GOOGLE_WEB_CLIENT_ID` | Google sign-in (otherwise taken from `google-services.json`) |
| `HI_PLAYER_DRIVE_ENABLED` | Google Drive browsing |
| `HI_PLAYER_ONEDRIVE_CLIENT_ID`, `HI_PLAYER_DROPBOX_APP_KEY` | Cloud storage connections |
| `HI_PLAYER_ACOUSTID_KEY` | Recognizing songs by their sound |

Release signing reads `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.

### CI builds

GitHub Actions workflows in `.github/workflows` build the test-signed arm64 APK and app bundle (`build.yml`, `test-release.yml`) and run the GeckoView and device checks. Test builds are published as releases named `v<version>-test`.

## Documentation

- [Privacy policy](docs/privacy.md)
- [Deleting your account](docs/delete-account.md)
- Design notes and validation reports are in [`docs/`](docs).

## License

Apache License 2.0. See [LICENSE](LICENSE). Bundled third-party libraries keep their own licenses.

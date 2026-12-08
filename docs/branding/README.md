# HiOne — Brand Mark

"Play folder" (concept C picked by Khan): a folder with a play button cut out of it, deep teal `#003E4D` on light cyan `#8CE4F0`. It stands for the player and the file manager in one shape. This is an original drawing, not a trademark clearance.

## Master and generation

`tools/generate_app_icon.py` writes every icon file from one 108-unit shape (folder at x 22–86, y 30–82, play button as an even-odd hole). Python 3 only; no Gradle or APK build.

- `ic_launcher_background.xml`: solid light cyan.
- `ic_launcher_foreground.xml` / `hi_player_monochrome.xml`: the folder scaled by 72/108 around the centre, so it sits inside the 66dp safe circle and matches the full-tile look.
- `hi_player_brand_mark.xml`: full cyan square with the folder, used by `rememberHiPlayerLogoPainter()` / `HiPlayerLogoBadge`.
- `hi_player_notification.xml`: white folder cropped to fill the 24dp status-bar slot (also tinted by `MediaArtwork`).
- `mipmap-anydpi/ic_launcher*.xml`: API 24–25 rounded-square and round tiles.
- `docs/branding/hi-player-icon.svg`: 512px preview.
- The system splash uses the adaptive foreground on a light cyan icon background (`windowSplashScreenIconBackgroundColor`).

## Not yet runtime-verified

Generated XML was parsed for well-formedness only. No Gradle, compile, lint, device or APK check ran for this source-only change. The next approved build must check launcher masks, themed icons, splash and notifications on a device. Launchers may cache the old icon until the app updates.

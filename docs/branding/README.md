# HiOne — Brand Mark

The letters "hi" in one stroke, with a play symbol for the dot of the i: the app's name and what it does (video, music and HiBrowser). Red `#E53935` on white `#FFFFFF`. It replaced the "Play folder" mark after the file manager was removed. This is an original drawing, not a trademark clearance.

## Master and generation

`tools/generate_app_icon.py` writes every icon file from one 108-unit shape (x 26–82, y 18–90). Python 3 only; no Gradle or APK build.

- `ic_launcher_background.xml`: solid white.
- `ic_launcher_foreground.xml` / `hi_player_monochrome.xml`: the mark scaled by 72/108 around the centre, so it sits inside the 66dp safe circle and matches the full-tile look.
- `hi_one_logo_glyph.xml`: the mark alone, used inside the app by `rememberHiPlayerLogoPainter()` / `HiPlayerLogoBadge` and tinted to the theme's colour.
- `hi_player_brand_mark.xml`: full white square with the mark.
- `hi_player_notification.xml`: white mark cropped to fill the 24dp status-bar slot (also tinted by `MediaArtwork`).
- `tv_banner.xml`: white mark on dark for the Android TV home screen.
- `mipmap-anydpi/ic_launcher*.xml`: API 24–25 rounded-square and round tiles.
- `docs/branding/hi-player-icon.svg`: 512px preview.
- The system splash uses the adaptive foreground on a white icon background (`windowSplashScreenIconBackgroundColor`).
- The dots in the first-launch welcome (`SplashScreen.kt`) gather into the mark; move their targets if the shape changes.

## Not yet runtime-verified

The generated files were drawn in a desktop browser at launcher, header and status-bar sizes. No Gradle, compile, lint, device or APK check ran for this source-only change. The next approved build must check launcher masks, themed icons, splash and notifications on a device. Launchers may cache the old icon until the app updates.

#!/usr/bin/env python3
"""Generate the HiOne "Play folder" icon as SVG and Android vectors; no Gradle or APK tasks.

Concept C picked by Khan: a folder with a play button cut out of it, deep teal
on light cyan. One 108-unit master shape is reused for every surface.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / 'app/src/main/res'

BACKGROUND = '#8CE4F0'   # light cyan tile
MARK = '#003E4D'         # deep teal folder
# Folder (x 22..86, y 30..82) with the play button as an even-odd hole.
FOLDER = ('M22,38a8,8 0 0 1 8,-8h16l7,7h25a8,8 0 0 1 8,8v29a8,8 0 0 1 -8,8H30a8,8 0 0 1 -8,-8Z'
          'M48,49v20c0,1.6 1.7,2.5 3,1.7l15,-10c1.2,-0.8 1.2,-2.6 0,-3.4l-15,-10c-1.3,-0.8 -3,0.1 -3,1.7Z')
SQUIRCLE = 'M26,0H82A26,26 0 0 1 108,26V82A26,26 0 0 1 82,108H26A26,26 0 0 1 0,82V26A26,26 0 0 1 26,0Z'
CIRCLE = 'M54,0A54,54 0 1 1 54,108A54,54 0 1 1 54,0Z'
FULL = 'M0,0H108V108H0Z'


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text + '\n')


def vector(size, viewport=108, back=None, color=MARK, scale=1.0, tx=0.0, ty=0.0):
    p = ['<?xml version="1.0" encoding="utf-8"?>',
         '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
         f'    android:width="{size}dp" android:height="{size}dp"'
         f' android:viewportWidth="{viewport}" android:viewportHeight="{viewport}">']
    if back:
        p.append(f'    <path android:fillColor="{BACKGROUND}" android:pathData="{back}" />')
    p.append(f'    <group android:scaleX="{scale:g}" android:scaleY="{scale:g}"'
             f' android:translateX="{tx:g}" android:translateY="{ty:g}">')
    p.append(f'        <path android:fillColor="{color}" android:fillType="evenOdd" android:pathData="{FOLDER}" />')
    p += ['    </group>', '</vector>']
    return '\n'.join(p)


# The launcher shows the middle 72 of the 108dp adaptive canvas, so the
# adaptive layers shrink the master by 72/108 around the centre to match the
# full-tile look; the folder then sits well inside the 66dp safe circle.
ADAPTIVE = dict(scale=2 / 3, tx=18, ty=18)

write(RES / 'drawable/ic_launcher_background.xml',
      '<?xml version="1.0" encoding="utf-8"?>\n'
      '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
      f'    <solid android:color="{BACKGROUND}" />\n'
      '</shape>')
write(RES / 'drawable/ic_launcher_foreground.xml', vector(108, **ADAPTIVE))
write(RES / 'drawable/hi_player_monochrome.xml', vector(108, color='#FFFFFFFF', **ADAPTIVE))
write(RES / 'drawable/hi_player_brand_mark.xml', vector(48, back=FULL))
# Status bar / notification: white, cropped to the folder so it fills the slot.
write(RES / 'drawable/hi_player_notification.xml',
      vector(24, viewport=68, color='#FFFFFFFF', tx=-20, ty=-22))
write(RES / 'mipmap-anydpi/ic_launcher.xml', vector(48, back=SQUIRCLE))
write(RES / 'mipmap-anydpi/ic_launcher_round.xml', vector(48, back=CIRCLE))
write(ROOT / 'docs/branding/hi-player-icon.svg',
      '<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 108 108">\n'
      f'<path fill="{BACKGROUND}" d="{SQUIRCLE}"/>\n'
      f'<path fill="{MARK}" fill-rule="evenodd" d="{FOLDER}"/>\n'
      '</svg>')

if __name__ == '__main__':
    print('Generated the Play folder icon; version and signing unchanged.')

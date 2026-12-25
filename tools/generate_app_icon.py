#!/usr/bin/env python3
"""Generate the HiOne "hi" icon as SVG and Android vectors; no Gradle or APK tasks.

The letters h and i in one stroke, with a play symbol for the dot of the i: the
app's name and what it does. Red on white. One 108-unit master shape is reused
for every surface.
"""
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / 'app/src/main/res'

BACKGROUND = '#FFFFFF'   # white tile
MARK = '#E53935'         # red mark


def letters(left=25.7, top=18, bottom=90, stroke=16, arch=27, middle=74):
    """An h with round ends: the stem, then an arch into the right leg."""
    end, inner = stroke / 2, arch - stroke
    # Where the outer arch leaves the stem.
    join = middle - math.sqrt(arch ** 2 - (arch - stroke) ** 2)
    return (f'M{left},{top + end:g}a{end:g},{end:g} 0 0 1 {stroke},0V{join:.2f}'
            f'A{arch},{arch} 0 0 1 {left + 2 * arch:g},{middle}V{bottom - end:g}'
            f'a{end:g},{end:g} 0 0 1 {-stroke},0V{middle}a{inner:g},{inner:g} 0 0 0 {-2 * inner:g},0'
            f'V{bottom - end:g}a{end:g},{end:g} 0 0 1 {-stroke},0Z')


def play(left=62.2, top=16.5, width=24, height=24, corner=3.2):
    """A play triangle with rounded corners."""
    points = [(left, top), (left + width, top + height / 2), (left, top + height)]
    path = ''
    for i, (x, y) in enumerate(points):
        legs = []
        for ox, oy in (points[i - 1], points[(i + 1) % 3]):
            length = math.hypot(ox - x, oy - y)
            legs.append(((ox - x) / length, (oy - y) / length))
        (ax, ay), (bx, by) = legs
        cut = corner / math.tan(math.acos(ax * bx + ay * by) / 2)
        path += (f'{"L" if i else "M"}{x + ax * cut:.2f},{y + ay * cut:.2f}'
                 f'A{corner},{corner} 0 0 1 {x + bx * cut:.2f},{y + by * cut:.2f}')
    return path + 'Z'


# The mark fills x 26..82, y 18..90: centred, and well inside the launcher's safe circle.
SHAPE = letters() + play()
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
    p.append(f'        <path android:fillColor="{color}" android:fillType="evenOdd" android:pathData="{SHAPE}" />')
    p += ['    </group>', '</vector>']
    return '\n'.join(p)


# The launcher shows the middle 72 of the 108dp adaptive canvas, so the
# adaptive layers shrink the master by 72/108 around the centre to match the
# full-tile look; the mark then sits well inside the 66dp safe circle.
ADAPTIVE = dict(scale=2 / 3, tx=18, ty=18)

write(RES / 'drawable/ic_launcher_background.xml',
      '<?xml version="1.0" encoding="utf-8"?>\n'
      '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
      f'    <solid android:color="{BACKGROUND}" />\n'
      '</shape>')
write(RES / 'drawable/ic_launcher_foreground.xml', vector(108, **ADAPTIVE))
write(RES / 'drawable/hi_player_monochrome.xml', vector(108, color='#FFFFFFFF', **ADAPTIVE))
write(RES / 'drawable/hi_player_brand_mark.xml', vector(48, back=FULL))
# Status bar / notification: white, cropped to the mark so it fills the slot.
write(RES / 'drawable/hi_player_notification.xml',
      vector(24, viewport=80, color='#FFFFFFFF', tx=-14, ty=-14))
# Inside the app: the mark alone, drawn black and tinted to the current theme in code.
write(RES / 'drawable/hi_one_logo_glyph.xml',
      vector(48, viewport=80, color='#FF000000', tx=-14, ty=-14))
# Android TV home-screen banner (320 x 180 dp): the mark on dark.
write(RES / 'drawable/tv_banner.xml',
      '<?xml version="1.0" encoding="utf-8"?>\n'
      '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
      '    android:width="320dp" android:height="180dp" android:viewportWidth="320" android:viewportHeight="180">\n'
      '    <path android:fillColor="#FF121212" android:pathData="M0,0h320v180h-320z" />\n'
      '    <group android:translateX="79" android:translateY="9" android:scaleX="1.5" android:scaleY="1.5">\n'
      f'        <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="{SHAPE}" />\n'
      '    </group>\n'
      '</vector>')
write(RES / 'mipmap-anydpi/ic_launcher.xml', vector(48, back=SQUIRCLE))
write(RES / 'mipmap-anydpi/ic_launcher_round.xml', vector(48, back=CIRCLE))
write(ROOT / 'docs/branding/hi-player-icon.svg',
      '<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 108 108">\n'
      f'<path fill="{BACKGROUND}" d="{SQUIRCLE}"/>\n'
      f'<path fill="{MARK}" fill-rule="evenodd" d="{SHAPE}"/>\n'
      '</svg>')

if __name__ == '__main__':
    print('Generated the hi icon; version and signing unchanged.')

#!/usr/bin/env python3
"""Gray-bar test clips for picture checks on a CI emulator.

ramp_sdr.mp4   H.264, BT.709 limited range, 12 bars at fixed signal levels.
ramp_hdr10.mp4 HEVC Main10, BT.2020 PQ (HDR10), 12 bars at fixed brightness levels in nits.
levels.json    The level of every bar, left to right, for reading screenshots back.
"""
import json
import os
import subprocess
import sys

import numpy
from PIL import Image

W, H = 1920, 1080
SDR_LEVELS = [0.0, 0.05, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 1.0]
HDR_NITS = [0, 1, 5, 10, 25, 50, 100, 203, 400, 600, 1000, 4000]


def pq(nits):
    y = (nits / 10000.0) ** 0.1593017578125
    return ((0.8359375 + 18.8515625 * y) / (1 + 18.6875 * y)) ** 78.84375


def bars(values, sixteen_bit, path):
    top = 65535 if sixteen_bit else 255
    row = numpy.zeros(W, dtype=numpy.uint16 if sixteen_bit else numpy.uint8)
    step = W // len(values)
    for index, value in enumerate(values):
        right = W if index == len(values) - 1 else (index + 1) * step
        row[index * step:right] = int(round(max(0.0, min(1.0, value)) * top))
    # Pillow fills 16-bit images wrongly from a plain int; build the pixels as an array.
    Image.fromarray(numpy.ascontiguousarray(numpy.tile(row, (H, 1)))).save(path)


def run(*args):
    print(" ".join(args), flush=True)
    subprocess.run(args, check=True)


def main():
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    sdr_png = os.path.join(out, "ramp_sdr.png")
    hdr_png = os.path.join(out, "ramp_hdr10.png")
    bars(SDR_LEVELS, False, sdr_png)
    bars([pq(n) for n in HDR_NITS], True, hdr_png)
    run("ffmpeg", "-v", "error", "-y", "-loop", "1", "-framerate", "30", "-t", "40", "-i", sdr_png,
        "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p",
        "-c:v", "libx264", "-preset", "veryfast", "-crf", "10",
        "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709", "-color_range", "tv",
        "-movflags", "+faststart", os.path.join(out, "ramp_sdr.mp4"))
    run("ffmpeg", "-v", "error", "-y", "-loop", "1", "-framerate", "24", "-t", "40", "-i", hdr_png,
        "-vf", "scale=out_color_matrix=bt2020nc:out_range=tv,format=yuv420p10le",
        "-c:v", "libx265", "-preset", "fast", "-crf", "12", "-tag:v", "hvc1",
        "-color_primaries", "bt2020", "-color_trc", "smpte2084", "-colorspace", "bt2020nc", "-color_range", "tv",
        "-x265-params", "log-level=error:hdr10=1:repeat-headers=1:colorprim=bt2020:transfer=smpte2084:"
                        "colormatrix=bt2020nc:range=limited:"
                        "master-display=G(13250,34500)B(7500,3000)R(34000,16000)WP(15635,16450)L(10000000,1):"
                        "max-cll=1000,400",
        "-movflags", "+faststart", os.path.join(out, "ramp_hdr10.mp4"))
    with open(os.path.join(out, "levels.json"), "w") as handle:
        json.dump({"sdr_signal": SDR_LEVELS, "hdr_nits": HDR_NITS}, handle)


if __name__ == "__main__":
    main()

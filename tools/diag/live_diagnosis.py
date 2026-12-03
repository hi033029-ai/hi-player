#!/usr/bin/env python3
"""Live diagnosis of an installed HiOne build on a disposable CI emulator.

Opens real sites in HiOne's own browser, taps posters and download buttons, and plays
generated test clips to check brightness above 100% and the HDR picture modes. Records
screenshots, UI dumps, SurfaceFlinger state and logcat into an output folder.
It never signs in, never submits forms and never downloads files.

usage: live_diagnosis.py OUT_DIR APK MEDIA_DIR
env:   DIAG_TARGETS  JSON {site: movie page URL} from the page probe (optional)
"""
import gzip
import json
import os
import re
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

OUT = os.path.abspath(sys.argv[1])
APK = os.path.abspath(sys.argv[2])
MEDIA = os.path.abspath(sys.argv[3])
SITES = ["https://uhdmovies.ceo/", "https://4khdhub.one/"]
os.makedirs(OUT, exist_ok=True)
STEPS = open(os.path.join(OUT, "steps.txt"), "a", encoding="utf-8")
SUMMARY = {"browser": [], "picture": [], "notes": []}
PKG = "com.hiOne.og"
ACTIVITY = "com.example.MainActivity"


def log(message):
    line = time.strftime("%H:%M:%S ") + message
    print(line, flush=True)
    STEPS.write(line + "\n")
    STEPS.flush()


def adb(*args, timeout=90):
    try:
        result = subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
        return result.stdout.decode("utf-8", "replace").strip()
    except subprocess.TimeoutExpired:
        log("adb timeout: " + " ".join(args)[:200])
        return ""


def mark(text):
    adb("shell", "log", "-t", "HiDiag", "MARK " + text.replace(" ", "_")[:120])
    log("mark " + text)


def shot(name):
    path = os.path.join(OUT, name + ".png")
    with open(path, "wb") as handle:
        try:
            subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=handle, timeout=60)
        except subprocess.TimeoutExpired:
            log("screenshot timeout " + name)
    return path


def screen_size():
    found = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
    return tuple(map(int, found[-1])) if found else (1080, 2400)


def dump(name=None):
    adb("shell", "rm", "-f", "/data/local/tmp/ui.xml")
    adb("shell", "uiautomator", "dump", "/data/local/tmp/ui.xml", timeout=60)
    xml = adb("shell", "cat", "/data/local/tmp/ui.xml", timeout=30)
    start = xml.find("<?xml")
    if start < 0:
        start = xml.find("<hierarchy")
    if name:
        with open(os.path.join(OUT, name + ".xml"), "w", encoding="utf-8") as handle:
            handle.write(xml[start:] if start >= 0 else xml)
    try:
        return ET.fromstring(xml[start:]) if start >= 0 else None
    except ET.ParseError:
        return None


def nodes(root, pattern, keys=("text", "content-desc")):
    if root is None:
        return []
    rx = re.compile(pattern, re.I)
    found = []
    for node in root.iter("node"):
        if any(rx.search(node.get(key, "") or "") for key in keys):
            bounds = [int(n) for n in re.findall(r"-?\d+", node.get("bounds", ""))]
            if len(bounds) == 4 and bounds[2] > bounds[0] and bounds[3] > bounds[1]:
                found.append((bounds, node.get("text", ""), node.get("content-desc", ""), node.get("class", "")))
    return found


def tap(x, y):
    adb("shell", "input", "tap", str(int(x)), str(int(y)))


def tap_label(pattern, wait=20, name=None):
    deadline = time.time() + wait
    while time.time() < deadline:
        found = nodes(dump(name), pattern)
        if found:
            (x1, y1, x2, y2), text, desc, _ = found[0]
            tap((x1 + x2) / 2, (y1 + y2) / 2)
            log(f"tapped {pattern!r}: {text or desc!r} at {(x1 + x2) // 2},{(y1 + y2) // 2}")
            return True
        time.sleep(1.5)
    log(f"not found: {pattern!r}")
    return False


def start(*intent):
    out = adb("shell", "am", "start", "-W", *intent, timeout=120)
    log("am start: " + out.replace("\n", " ")[-300:])
    return out


def open_url(url):
    return start("-a", "android.intent.action.VIEW", "-d", url, "-n", f"{PKG}/{ACTIVITY}")


def section(name, body):
    try:
        body()
    except Exception as error:  # keep going: every section is independent evidence
        log(f"section {name} failed: {type(error).__name__}: {error}")
        SUMMARY["notes"].append(f"{name}: {type(error).__name__}: {error}")


def setup():
    SUMMARY["abilist"] = adb("shell", "getprop", "ro.product.cpu.abilist")
    SUMMARY["sdk"] = adb("shell", "getprop", "ro.build.version.sdk")
    log(f"sdk {SUMMARY['sdk']} abis {SUMMARY['abilist']}")
    for command in (["input", "keyevent", "KEYCODE_WAKEUP"], ["wm", "dismiss-keyguard"], ["svc", "power", "stayon", "true"],
                    ["settings", "put", "system", "show_touches", "1"],
                    ["settings", "put", "secure", "immersive_mode_confirmations", "confirmed"],
                    ["settings", "put", "system", "screen_off_timeout", "1800000"]):
        adb("shell", *command)
    before = set(adb("shell", "pm", "list", "packages").split())
    result = adb("install", "-r", "-g", APK, timeout=900)
    log("install: " + result[-300:])
    SUMMARY["install"] = result[-300:]
    after = set(adb("shell", "pm", "list", "packages").split())
    added = [p.split(":", 1)[1] for p in after - before if p.startswith("package:")]
    global PKG
    if added:
        PKG = added[0]
    SUMMARY["package"] = PKG
    log("package " + PKG)
    if "Success" not in result:
        raise RuntimeError("APK did not install: " + result[-200:])


def first_launch():
    start("-n", f"{PKG}/{ACTIVITY}")
    time.sleep(8)
    shot("00_first_launch")
    if tap_label(r"^Skip setup$", wait=25, name="00_first_launch"):
        time.sleep(3)
    for label in (r"^Not now$", r"^Skip$", r"^Got it$", r"^Continue$"):
        found = nodes(dump(), label)
        if found:
            (x1, y1, x2, y2), *_ = found[0]
            tap((x1 + x2) / 2, (y1 + y2) / 2)
            time.sleep(2)
    shot("01_after_setup")


def page_targets(root, width, height):
    """Poster images and title links the browser exposes, else fixed spots of a 2-column grid."""
    picks = []
    seen = set()
    for (x1, y1, x2, y2), text, desc, cls in nodes(root, r"download .*\(\d{4}\)|\(\d{4}\)"):
        if y1 < height * 0.08 or y2 > height * 0.92:
            continue
        key = (x1 // 40, y1 // 40)
        if key in seen:
            continue
        seen.add(key)
        picks.append(("title", (x1 + x2) // 2, (y1 + y2) // 2, (text or desc)[:60]))
    images = []
    if root is not None:
        for node in root.iter("node"):
            cls = node.get("class", "")
            bounds = [int(n) for n in re.findall(r"-?\d+", node.get("bounds", ""))]
            if "Image" in cls and len(bounds) == 4 and bounds[3] - bounds[1] > height * 0.12 and bounds[1] > height * 0.06 \
                    and bounds[3] < height * 0.95:
                images.append(("image", (bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2,
                               (node.get("content-desc") or node.get("text") or "")[:60]))
    fixed = [("fixed-left", int(width * 0.30), int(height * 0.27), ""), ("fixed-right", int(width * 0.70), int(height * 0.27), "")]
    ordered = images[:2] + picks[:1]
    return ordered if len(ordered) >= 2 else ordered + fixed[: 3 - len(ordered)]


def browse_site(site, index):
    width, height = screen_size()
    tag = f"b{index}_" + re.sub(r"\W+", "_", site.split("//", 1)[1]).strip("_")
    mark("open " + site)
    open_url(site)
    time.sleep(15)
    shot(tag + "_load15")
    time.sleep(15)
    shot(tag + "_load30")
    root = dump(tag + "_load30")
    targets = page_targets(root, width, height)
    log(f"{site}: tap targets {targets}")
    for number, (kind, x, y, label) in enumerate(targets[:3], 1):
        if number > 1:
            open_url(site)
            time.sleep(20)
        name = f"{tag}_tap{number}"
        mark(f"{name} {kind} {x},{y} {label}")
        shot(name + "_before")
        tap(x, y)
        time.sleep(1.5)
        shot(name + "_1s")
        time.sleep(4)
        shot(name + "_5s")
        time.sleep(6)
        shot(name + "_11s")
        dump(name + "_11s")
        SUMMARY["browser"].append({"site": site, "tap": number, "kind": kind, "x": x, "y": y, "label": label})


def browse_movie(site, url, index):
    width, height = screen_size()
    tag = f"m{index}_" + re.sub(r"\W+", "_", site.split("//", 1)[1]).strip("_")
    mark("movie " + url)
    open_url(url)
    time.sleep(25)
    shot(tag + "_load")
    pattern = r"hub ?cloud|hub ?drive|g-?drive|download"
    for scroll in range(6):
        root = dump(f"{tag}_scroll{scroll}")
        buttons = [n for n in nodes(root, pattern) if height * 0.1 < n[0][1] and n[0][3] < height * 0.9 and
                   (n[0][2] - n[0][0]) < width * 0.95]
        if buttons:
            (x1, y1, x2, y2), text, desc, _ = buttons[0]
            name = f"{tag}_button"
            mark(f"{name} {(text or desc)[:40]}")
            shot(name + "_before")
            tap((x1 + x2) / 2, (y1 + y2) / 2)
            time.sleep(1.5)
            shot(name + "_1s")
            time.sleep(5)
            shot(name + "_6s")
            time.sleep(8)
            shot(name + "_14s")
            dump(name + "_14s")
            SUMMARY["browser"].append({"site": site, "movie": url, "button": (text or desc)[:60]})
            return
        adb("shell", "input", "swipe", str(width // 2), str(int(height * 0.75)), str(width // 2), str(int(height * 0.30)), "400")
        time.sleep(2.5)
    SUMMARY["notes"].append(f"{site}: no download button found on {url}")


def sample_bars(path, count=12):
    try:
        from PIL import Image
    except ImportError:
        return None
    image = Image.open(path).convert("RGB")
    width, height = image.size
    if width >= height:
        video_h = height
        video_w = min(width, int(round(height * 16 / 9)))
        left, top = (width - video_w) // 2, 0
    else:
        video_w = width
        video_h = int(round(width * 9 / 16))
        left, top = 0, (height - video_h) // 2
    y = top + int(video_h * 0.62)
    values = []
    for i in range(count):
        x = left + int((i + 0.5) * video_w / count)
        pixels = [image.getpixel((min(width - 1, x + dx), min(height - 1, y + dy))) for dx in (-6, 0, 6) for dy in (-6, 0, 6)]
        values.append(round(sum(sum(p) / 3 for p in pixels) / len(pixels), 1))
    return values


def sf(name):
    text = adb("shell", "dumpsys", "SurfaceFlinger", timeout=60)
    with open(os.path.join(OUT, name + "_surfaceflinger.txt"), "w", encoding="utf-8") as handle:
        handle.write(text)


def picture(clip):
    width, height = screen_size()
    remote = f"/sdcard/Movies/HiDiag/{clip}"
    tag = "p_" + clip.split(".")[0]
    mark("play " + clip)
    start("-a", "android.intent.action.VIEW", "-t", "video/mp4", "-d", "file://" + remote, "-n", f"{PKG}/{ACTIVITY}")
    time.sleep(10)
    first = shot(tag + "_1_direct")
    sf(tag + "_1_direct")
    result = {"clip": clip, "direct": sample_bars(first)}
    image_size = None
    try:
        from PIL import Image
        image_size = Image.open(first).size
    except Exception:
        pass
    w, h = image_size or (width, height)
    # Brightness lives on the left half: three upward swipes take it past 100%.
    for swipe in range(1, 4):
        adb("shell", "input", "swipe", str(int(w * 0.22)), str(int(h * 0.80)), str(int(w * 0.22)), str(int(h * 0.20)), "700")
        time.sleep(2.5)
        shot(f"{tag}_2_brightness_swipe{swipe}")
    time.sleep(4)
    boosted = shot(tag + "_3_boost")
    sf(tag + "_3_boost")
    result["boost"] = sample_bars(boosted)
    tap(w / 2, h * 0.45)
    time.sleep(1.5)
    shot(tag + "_4_controls")
    if tap_label(r"HDR enhancement|^HDR$", wait=12, name=tag + "_4_controls"):
        time.sleep(3)
        shot(tag + "_5_hdr_menu")
        if tap_label(r"^Vivid$", wait=10, name=tag + "_5_hdr_menu"):
            time.sleep(4)
            shot(tag + "_6_vivid_menu")
            time.sleep(6)
            vivid = shot(tag + "_7_vivid")
            sf(tag + "_7_vivid")
            result["vivid"] = sample_bars(vivid)
    SUMMARY["picture"].append(result)
    log(f"{clip}: {json.dumps(result)}")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(2)
    adb("shell", "am", "force-stop", PKG)
    time.sleep(2)


def picture_tests():
    adb("shell", "mkdir", "-p", "/sdcard/Movies/HiDiag")
    for clip in ("ramp_sdr.mp4", "ramp_hdr10.mp4"):
        adb("push", os.path.join(MEDIA, clip), f"/sdcard/Movies/HiDiag/{clip}", timeout=300)
        adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
            "-d", f"file:///sdcard/Movies/HiDiag/{clip}")
    time.sleep(3)
    for clip in ("ramp_sdr.mp4", "ramp_hdr10.mp4"):
        section("picture " + clip, lambda clip=clip: picture(clip))


def finish(logcat):
    if logcat:
        logcat.terminate()
        try:
            logcat.wait(timeout=20)
        except subprocess.TimeoutExpired:
            logcat.kill()
    raw = os.path.join(OUT, "logcat.txt")
    if os.path.exists(raw):
        with open(raw, "rb") as source, gzip.open(raw + ".gz", "wb") as target:
            shutil.copyfileobj(source, target)
        os.remove(raw)
    with open(os.path.join(OUT, "logcat_crash.txt"), "w", encoding="utf-8") as handle:
        handle.write(adb("logcat", "-d", "-b", "crash"))
    with open(os.path.join(OUT, "display.txt"), "w", encoding="utf-8") as handle:
        handle.write(adb("shell", "dumpsys", "display", timeout=60)[:400000])
    try:
        from PIL import Image
        for name in os.listdir(OUT):
            if name.endswith(".png") and not name.startswith("p_"):
                path = os.path.join(OUT, name)
                Image.open(path).convert("RGB").save(path[:-4] + ".jpg", quality=72)
                os.remove(path)
    except Exception as error:
        log("jpeg conversion failed: " + str(error))
    with open(os.path.join(OUT, "summary.json"), "w", encoding="utf-8") as handle:
        json.dump(SUMMARY, handle, indent=1)


def main():
    targets = {}
    try:
        targets = json.loads(os.environ.get("DIAG_TARGETS") or "{}")
    except ValueError:
        pass
    adb("logcat", "-c")
    logcat = subprocess.Popen(["adb", "logcat", "-v", "threadtime"], stdout=open(os.path.join(OUT, "logcat.txt"), "wb"),
                              stderr=subprocess.STDOUT)
    try:
        setup()
        section("first launch", first_launch)
        for index, site in enumerate(SITES):
            section("browse " + site, lambda site=site, index=index: browse_site(site, index))
            movie = targets.get(site)
            if movie:
                section("movie " + site, lambda site=site, movie=movie, index=index: browse_movie(site, movie, index))
        adb("shell", "am", "force-stop", PKG)
        time.sleep(2)
        picture_tests()
    except Exception as error:
        log(f"stopped: {type(error).__name__}: {error}")
        SUMMARY["notes"].append(f"stopped: {error}")
    finally:
        finish(logcat)


if __name__ == "__main__":
    main()

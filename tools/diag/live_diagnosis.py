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


def blobs(path, top_frac=0.08, bottom_frac=0.90, min_w=150, min_h=220, mask=None):
    """Large textured regions (poster images) in a screenshot, top-left first, in screen pixels."""
    import numpy
    from PIL import Image
    image = Image.open(path).convert("RGB")
    width, height = image.size
    scale = 6
    small = image.resize((width // scale, height // scale))
    if mask is None:
        gray = numpy.asarray(small.convert("L"), dtype=float)
        gx = numpy.abs(numpy.diff(gray, axis=1, prepend=gray[:, :1]))
        gy = numpy.abs(numpy.diff(gray, axis=0, prepend=gray[:1, :]))
        cells = (gx + gy) > 10
    else:
        cells = mask(numpy.asarray(small, dtype=int))
    grown = cells.copy()
    grown[1:, :] |= cells[:-1, :]; grown[:-1, :] |= cells[1:, :]
    grown[:, 1:] |= cells[:, :-1]; grown[:, :-1] |= cells[:, 1:]
    rows, cols = grown.shape
    grown[: int(rows * top_frac), :] = False
    grown[int(rows * bottom_frac):, :] = False
    seen = numpy.zeros_like(grown)
    found = []
    for y in range(rows):
        for x in range(cols):
            if not grown[y, x] or seen[y, x]:
                continue
            stack, ys, xs = [(y, x)], [], []
            seen[y, x] = True
            while stack:
                cy, cx = stack.pop()
                ys.append(cy); xs.append(cx)
                for ny, nx in ((cy + 1, cx), (cy - 1, cx), (cy, cx + 1), (cy, cx - 1)):
                    if 0 <= ny < rows and 0 <= nx < cols and grown[ny, nx] and not seen[ny, nx]:
                        seen[ny, nx] = True
                        stack.append((ny, nx))
            x0, x1, y0, y1 = min(xs), max(xs), min(ys), max(ys)
            box_w, box_h = (x1 - x0 + 1) * scale, (y1 - y0 + 1) * scale
            if box_w >= min_w and box_h >= min_h and box_w < width * 0.9:
                found.append((x0 * scale, y0 * scale, box_w, box_h))
    found.sort(key=lambda b: (round(b[1] / 250), b[0]))
    return found


def page_targets(path, width, height):
    """Centres of the first two poster images on screen, else fixed spots of a 2-column grid."""
    picks = []
    try:
        for x, y, w, h in blobs(path)[:2]:
            picks.append(("poster", int(x + w / 2), int(y + h * 0.35), f"{w}x{h}"))
    except Exception as error:
        log("poster search failed: " + str(error))
    fixed = [("fixed-left", int(width * 0.30), int(height * 0.27), ""), ("fixed-right", int(width * 0.70), int(height * 0.27), "")]
    return picks if len(picks) >= 2 else picks + fixed[len(picks):2]


def browse_site(site, index, prefix="b"):
    width, height = screen_size()
    tag = f"{prefix}{index}_" + re.sub(r"\W+", "_", site.split("//", 1)[1]).strip("_")
    adb("shell", "am", "force-stop", PKG)
    time.sleep(2)
    mark("open " + site)
    open_url(site)
    time.sleep(15)
    shot(tag + "_load15")
    time.sleep(15)
    loaded = shot(tag + "_load30")
    targets = page_targets(loaded, width, height)
    log(f"{site}: tap targets {targets}")
    for number, (kind, x, y, label) in enumerate(targets[:2], 1):
        if number > 1:
            # A fresh page load each time: ad scripts act on the first tap of a page.
            adb("shell", "am", "force-stop", PKG)
            time.sleep(2)
            open_url(site)
            time.sleep(30)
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
        SUMMARY["browser"].append({"site": site, "scenario": prefix, "tap": number, "kind": kind, "x": x, "y": y, "label": label})


def set_adblock(enabled):
    """Turn HiOne's ad and tracker blocking on or off (debug build) to copy a phone where the
    filter lists don't know the ad script: the popup blocker and tap handling stay on."""
    adb("shell", "am", "force-stop", PKG)
    time.sleep(1)
    value = "true" if enabled else "false"
    adb("shell", f"run-as {PKG} sed -i 's#<boolean name=\"adblock\" value=\"[a-z]*\" />#"
                 f"<boolean name=\"adblock\" value=\"{value}\" />#' shared_prefs/hibrowser.xml")
    state = adb("shell", f"run-as {PKG} grep -o 'name=\"adblock\" value=\"[a-z]*\"' shared_prefs/hibrowser.xml")
    log(f"adblock set to {value}: {state}")
    SUMMARY.setdefault("adblock", []).append(state)


def serve_pages():
    """Local copies of the two ad hijacks, for the emulator at 10.0.2.2."""
    import functools
    import http.server
    import threading
    root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "pages")
    class Quiet(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *args):
            log("page served: " + (args[1] if len(args) > 1 else ""))
    server = http.server.ThreadingHTTPServer(("0.0.0.0", 8999), functools.partial(Quiet, directory=root))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def browse_movie(site, target, index):
    url = target.get("movie", "") if isinstance(target, dict) else str(target)
    button = target.get("button", "") if isinstance(target, dict) else ""
    if not url:
        return
    width, height = screen_size()
    tag = f"m{index}_" + re.sub(r"\W+", "_", site.split("//", 1)[1]).strip("_")
    adb("shell", "am", "force-stop", PKG)
    time.sleep(2)
    # A text fragment scrolls the page to the button, as a person would.
    fragment = "#:~:text=" + re.sub(r"\s+", "%20", button.strip()) if button else ""
    mark("movie " + url + fragment)
    open_url(url + fragment)
    time.sleep(30)
    loaded = shot(tag + "_load")
    orange = lambda rgb: (rgb[..., 0] > 200) & (rgb[..., 1] > 100) & (rgb[..., 1] < 200) & (rgb[..., 2] < 90)
    found = blobs(loaded, min_w=120, min_h=48, mask=orange)
    if not found:
        SUMMARY["notes"].append(f"{site}: no orange download button on screen at {url}")
        return
    x, y, w, h = min(found, key=lambda b: abs(b[1] + b[3] / 2 - height / 2))
    name = f"{tag}_button"
    mark(f"{name} {button} at {x + w // 2},{y + h // 2}")
    tap(x + w / 2, y + h / 2)
    time.sleep(1.5)
    shot(name + "_1s")
    time.sleep(5)
    shot(name + "_6s")
    time.sleep(8)
    shot(name + "_14s")
    SUMMARY["browser"].append({"site": site, "movie": url, "button": button, "x": x + w // 2, "y": y + h // 2})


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
    time.sleep(5)
    # The first-run player guide dims the whole picture; close it like a person would.
    for _ in range(4):
        if not tap_label(r"^Skip guide$|^Skip$|^Got it$|^Done$", wait=4):
            break
        time.sleep(1.5)
    time.sleep(6)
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
    time.sleep(6)
    boosted = shot(tag + "_3_boost")
    sf(tag + "_3_boost")
    result["boost"] = sample_bars(boosted)
    tap(w / 2, h * 0.45)
    time.sleep(1.5)
    shot(tag + "_4_controls")
    if tap_label(r"HDR enhancement|^HDR$", wait=12, name=tag + "_4_controls"):
        time.sleep(3)
        shot(tag + "_5_hdr_menu")
        time.sleep(8)
        preset = shot(tag + "_6_preset_on")
        sf(tag + "_6_preset_on")
        result["preset"] = sample_bars(preset)
        if tap_label(r"^Vivid$", wait=8, name=tag + "_6_preset_on"):
            time.sleep(10)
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
        adb("shell", "am", "force-stop", PKG)
        time.sleep(2)
        # The same taps with the ad script let through, as on a phone whose filter lists
        # don't know it yet, plus local copies of both hijacks.
        set_adblock(False)
        serve_pages()
        for index, site in enumerate(SITES + ["http://10.0.2.2:8999/touch.html", "http://10.0.2.2:8999/click.html"]):
            section("unblocked " + site, lambda site=site, index=index: browse_site(site, index, prefix="u"))
        set_adblock(True)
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

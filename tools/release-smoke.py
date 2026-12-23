#!/usr/bin/env python3
"""Yayımlanan küçültülmüş APK'yı emülatörde baştan sona dener: açar, oynatır, dışa aktarır.

    ./gradlew :app:assembleRelease
    python3 tools/release-smoke.py [--apk APK] [--out KLASÖR]

Cihaz testleri hata ayıklama sürümünde koşar; küçültmenin (R8) bozduğu bir şeyi ancak bu görür. Proje uygulamanın
klasörüne yazıldığından `adb root` veren bir emülatör gerekir. Asıl uygulamanın kimliğini kullanır ve onu
baştan kurar: projeleri olan bir cihazda çalıştırılmamalı. Dışa aktarılan video KLASÖR/files/release.mp4 olur.
"""
import argparse
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as xml

ROOT = pathlib.Path(__file__).resolve().parents[1]
MEDIA = ROOT / "app/src/androidTest/assets"
ADB = shutil.which("adb") or os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb")
APP = "com.gnsic.eleventhsec"
DATA = f"/data/data/{APP}"
VIDEOS = "/sdcard/Movies/Eleventh Sec"
NAME = "Surum denemesi"


def adb(*args, check=True):
    done = subprocess.run([ADB, *map(str, args)], timeout=300, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    text = done.stdout.decode(errors="replace").strip()
    if check and done.returncode:
        raise SystemExit(f"adb {' '.join(map(str, args))}: {text}")
    return text


def project():
    """Uygulamanın bütün yollarını kullanır: iki video, geçiş, görsel, yazı, ses. 120 kare."""
    def asset(number, name, kind, **more):
        return {"id": number, "uri": f"file://{DATA}/files/deneme/{name}", "name": name, "kind": kind, **more}

    def clip(number, start, duration, content, **more):
        return {"id": number, "start": start, "duration": duration, "content": content, **more}

    size = {"width": 320, "height": 180}
    return {"version": 1, "project": {
        "id": "deneme", "name": NAME, **size, "frameRate": "FPS_30", "nextId": 30,
        "layers": [
            {"id": 21, "kind": "VISUAL", "clips": [clip(11, 90, 30, {"type": "text", "text": "SON"})]},
            {"id": 22, "kind": "VISUAL", "clips": [
                clip(12, 0, 60, {"type": "video", "assetId": 1}),
                clip(13, 60, 30, {"type": "video", "assetId": 2}, sourceIn=1000,
                     transitionIn={"type": "CROSSFADE", "duration": 10}),
                clip(14, 90, 30, {"type": "image", "assetId": 3}),
            ]},
            {"id": 23, "kind": "AUDIO", "clips": [clip(15, 0, 120, {"type": "audio", "assetId": 4})]},
        ],
        "assets": {
            "1": asset(1, "n30.mp4", "VIDEO", durationUs=8_000_000, hasAudio=True, frameDurationUs=33_333, **size),
            "2": asset(2, "n60.mp4", "VIDEO", durationUs=5_000_000, hasAudio=True, frameDurationUs=16_667, **size),
            "3": asset(3, "quad.png", "IMAGE", width=160, height=90),
            "4": asset(4, "beeps.mp3", "AUDIO", durationUs=4_032_000, hasAudio=True),
        },
    }}


def install(apk):
    adb("root")
    adb("wait-for-device")
    adb("uninstall", APP, check=False)
    adb("install", "-g", apk)
    with tempfile.TemporaryDirectory() as folder:
        source = pathlib.Path(folder, "deneme.json")
        source.write_text(json.dumps(project()))
        adb("shell", f"mkdir -p {DATA}/files/projects {DATA}/files/deneme")
        adb("push", source, f"{DATA}/files/projects/")
        for name in ("n30.mp4", "n60.mp4", "quad.png", "beeps.mp3"):
            adb("push", MEDIA / name, f"{DATA}/files/deneme/")
    adb("shell", f"chown -R $(stat -c %u:%g {DATA}) {DATA}/files && restorecon -R {DATA}/files")
    adb("shell", f"rm -rf '{VIDEOS}'")


def screen():
    """Ekrandaki yazı ve düğme adları, ortalarıyla. Hareket varken Android ekranı okuyamaz; o zaman boştur."""
    adb("shell", "rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml", check=False)
    try:
        nodes = xml.fromstring(adb("shell", "cat /data/local/tmp/ui.xml", check=False)).iter("node")
    except xml.ParseError:
        return []
    found = []
    for node in nodes:
        left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
        name = node.get("text") or node.get("content-desc")
        # Pencerenin başlığı ile düğmesi aynı adı taşıyabilir; düğme önceliklidir.
        if name:
            found.append((node.get("clickable") != "true", name, (left + right) // 2, (top + bottom) // 2))
    return sorted(found)


def wait(name, seconds=60):
    end = time.monotonic() + seconds
    while True:
        seen = screen()
        for _, text, x, y in seen:
            if text == name:
                return x, y
        if not adb("shell", f"pidof {APP}", check=False):
            raise SystemExit(f"uygulama kapandı; beklenen: {name}")
        if time.monotonic() > end:
            raise SystemExit(f"ekranda yok: {name}\ngörünen: {[text for _, text, *_ in seen]}")
        time.sleep(1)


def tap(name):
    x, y = wait(name)
    adb("shell", f"input tap {x} {y}")
    print(f"  ✓ {name}", flush=True)
    return x, y


def smoke(out):
    adb("logcat", "-c", check=False)
    adb("logcat", "-b", "crash", "-c", check=False)
    adb("shell", f"monkey -p {APP} -c android.intent.category.LAUNCHER 1")
    tap(NAME)
    wait("Export")
    before = [text for _, text, *_ in screen()]
    x, y = tap("Play")
    time.sleep(4)
    adb("shell", f"input tap {x} {y}")
    wait("Play")
    after = [text for _, text, *_ in screen()]
    if before == after:
        raise SystemExit(f"oynatma ilerlemedi: {after}")
    print("  ✓ oynattı ve durdu", flush=True)
    tap("Export")
    tap("Low")
    tap("Export")
    wait("Exported", 180)
    videos = adb("shell", f"ls '{VIDEOS}'").splitlines()
    if videos != [f"{NAME}.mp4"]:
        raise SystemExit(f"galeride beklenmeyen dosyalar: {videos}")
    (out / "files").mkdir(parents=True, exist_ok=True)
    adb("pull", f"{VIDEOS}/{videos[0]}", out / "files/release.mp4")
    print("  ✓ dışa aktarıldı", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apk", type=pathlib.Path, default=ROOT / "app/build/outputs/apk/release/app-release.apk")
    parser.add_argument("--out", type=pathlib.Path, default=pathlib.Path("build/device-tests"))
    options = parser.parse_args()
    install(options.apk)
    try:
        smoke(options.out)
        crashes = [line for line in adb("logcat", "-d", "-b", "crash").splitlines() if APP in line]
        if crashes:
            raise SystemExit("çökme var")
    except SystemExit:
        options.out.mkdir(parents=True, exist_ok=True)
        (options.out / "release-logcat.txt").write_text(adb("logcat", "-d", check=False))
        print(adb("logcat", "-d", "-b", "crash", check=False), file=sys.stderr)
        raise


if __name__ == "__main__":
    main()

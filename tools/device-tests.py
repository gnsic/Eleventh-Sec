#!/usr/bin/env python3
"""Cihaz testlerini bağlı telefonda ya da emülatörde çalıştırır ve bıraktıkları dosyaları toplar.

    ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
    python3 tools/device-tests.py [--out KLASÖR] [ui.EditorScreenTest gl.CompositorTest#adı ...]

Testler uygulamanın ayrı kimlikli hata ayıklama sürümünde koşar; kurulu asıl uygulamanın projelerine
dokunmaz. Birden çok cihaz bağlıysa ANDROID_SERIAL ile seçilir. KLASÖR içine `files/` (dışa aktarılan
videolar ve ekran görüntüleri), `logcat.txt` ve testlerin ham çıktısı yazılır.
"""
import argparse
import io
import os
import pathlib
import shutil
import subprocess
import sys
import tarfile
import threading
import time

PACKAGE = "com.gnsic.eleventhsec"
APP = f"{PACKAGE}.debug"
APKS = pathlib.Path(__file__).resolve().parents[1] / "app/build/outputs/apk"
ADB = shutil.which("adb") or os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb")
OK, SKIPPED = 0, (-3, -4)


def adb(*args, **options):
    # Ölen bir cihazı adb sonsuza dek bekler.
    return subprocess.run([ADB, *map(str, args)], timeout=300, **options)


def events(lines):
    """`am instrument -r` çıktısını (durum kodu, alanlar) çiftlerine ayırır; son öğe bitiş kodudur."""
    fields, last = {}, None
    for line in lines:
        line = line.rstrip("\r\n")
        for prefix in ("INSTRUMENTATION_STATUS: ", "INSTRUMENTATION_RESULT: "):
            if line.startswith(prefix):
                last, _, value = line[len(prefix):].partition("=")
                fields[last] = value
                break
        else:
            if line.startswith("INSTRUMENTATION_STATUS_CODE: "):
                yield "test", int(line.split(": ")[1]), fields
                fields, last = {}, None
            elif line.startswith("INSTRUMENTATION_CODE: "):
                yield "end", int(line.split(": ")[1]), fields
            elif last:
                fields[last] += "\n" + line


def run(tests, out, timeout):
    command = [ADB, "shell", "am", "instrument", "-r", "-w"]
    if tests:
        command += ["-e", "class", ",".join(f"{PACKAGE}.{name}" for name in tests)]
    command.append(f"{APP}.test/androidx.test.runner.AndroidJUnitRunner")
    process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
    watchdog = threading.Timer(timeout, process.kill)
    watchdog.start()
    passed, skipped, failed, expected, finished, running = 0, [], [], 0, False, None

    def lines():
        with open(out / "instrument.txt", "w") as raw:
            for line in process.stdout:
                raw.write(line)
                yield line

    started = time.monotonic()
    for kind, code, fields in events(lines()):
        if kind == "end":
            finished = code == -1
            if not finished:
                print("SÜREÇ ÖLDÜ:", fields.get("shortMsg", ""), fields.get("longMsg", ""))
            continue
        name = f"{fields.get('class', '').removeprefix(PACKAGE + '.')}#{fields.get('test', '')}"
        expected = int(fields.get("numtests", expected))
        if code == 1:
            started, running = time.monotonic(), name
            continue
        running = None
        took = f"{time.monotonic() - started:.1f} sn"
        if code == OK:
            passed += 1
            print(f"  ✓ {name}  {took}")
        elif code in SKIPPED:
            skipped.append(name)
            print(f"  – {name}  atlandı: {fields.get('stack', '').splitlines()[0] if fields.get('stack') else ''}")
        else:
            failed.append(name)
            print(f"  ✗ {name}  {took}\n{fields.get('stack', '')}")
        sys.stdout.flush()
    watchdog.cancel()
    process.wait()
    if running:
        print(f"  ✗ {running}  bitmedi")
        failed.append(running)
    done = passed + len(skipped) + len(failed)
    print(f"{passed} geçti, {len(failed)} başarısız, {len(skipped)} atlandı, toplam {expected}")
    return finished and not failed and done == expected and passed > 0


def collect(out):
    with open(out / "logcat.txt", "wb") as log:
        adb("logcat", "-d", stdout=log)
    files = adb("exec-out", "run-as", APP, "tar", "-c", "-C", "files/test-output", ".", stdout=subprocess.PIPE).stdout
    try:
        with tarfile.open(fileobj=io.BytesIO(files)) as archive:
            archive.extractall(out / "files", filter="data")
    except tarfile.TarError:
        print("testler dosya bırakmadı")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("tests", nargs="*", help=f"{PACKAGE} paketine göre sınıf ya da sınıf#test; boşsa hepsi")
    parser.add_argument("--out", type=pathlib.Path, default=pathlib.Path("build/device-tests"))
    parser.add_argument("--timeout", type=int, default=2400, help="saniye")
    options = parser.parse_args()
    shutil.rmtree(options.out, ignore_errors=True)
    options.out.mkdir(parents=True)
    for apk in ("debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk"):
        adb("install", "-r", "-t", "-g", APKS / apk, check=True, stdout=subprocess.DEVNULL)
    adb("shell", "run-as", APP, "rm", "-rf", "files/test-output")
    adb("logcat", "-c")
    good = run(options.tests, options.out, options.timeout)
    collect(options.out)
    if not good:
        adb("logcat", "-d", "-b", "crash")
    sys.exit(0 if good else 1)


if __name__ == "__main__":
    main()

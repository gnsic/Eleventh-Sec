#!/usr/bin/env python3
"""Cihaz testlerinin dışa aktardığı videoları uygulamadan bağımsız denetler (ffmpeg gerekir).

    python3 tools/testmedia/verify.py build/device-tests/files

Her karenin üzerindeki numara (bkz. make.py), kare aralığı ve seslerin başladığı örnek okunur; hepsi
düzenlemede istenenle aynı olmalıdır. Beklenenler ExporterTest ve release-smoke.py içindeki projelerdir.
"""
import array
import json
import pathlib
import subprocess
import sys

problems = []


def check(what, actual, expected):
    good = actual == expected
    print(f"  {'✓' if good else '✗'} {what}")
    if not good:
        print(f"      beklenen {expected}\n      bulunan  {actual}")
        problems.append(what)


def output(*command):
    return subprocess.run(list(map(str, command)), check=True, stdout=subprocess.PIPE).stdout


def stream(path, kind):
    found = json.loads(output("ffprobe", "-v", "error", "-select_streams", kind, "-show_streams", "-show_packets", "-of", "json", path))
    return found["streams"][0], sorted(int(packet["pts"]) for packet in found["packets"])


def spacing(path, frames, fps):
    video, times = stream(path, "v:0")
    unit = int(video["time_base"].split("/")[1])
    check(f"{path.name}: {frames} kare, hepsi tam {unit // fps}/{unit} sn aralıkla", times, [n * unit // fps for n in range(frames)])
    return video


def pictures(path, width, height):
    """Karelerin parlaklık düzlemi; dosyadaki döndürme işareti uygulanmış olarak."""
    raw = output("ffmpeg", "-v", "error", "-i", path, "-map", "0:v:0", "-fps_mode", "passthrough", "-f", "rawvideo", "-pix_fmt", "gray", "-")
    size = width * height
    if len(raw) % size:
        raise SystemExit(f"{path.name}: kare boyutu {width}×{height} değil")
    return [raw[at:at + size] for at in range(0, len(raw), size)]


def number(picture, width, row):
    white = [picture[row * width + (2 * n + 1) * width // 32] > 128 for n in range(16)]
    if white[0] != 1 or white[1] != 0 or white[14] != 1 or white[15] != 0:
        return -1
    return sum(1 << bit for bit in range(12) if white[bit + 2])


def onsets(path):
    """Sessizlikten sonra başlayan seslerin ilk örnekleri (48 kHz, sol kanal)."""
    samples = array.array("h", output("ffmpeg", "-v", "error", "-i", path, "-map", "0:a:0", "-f", "s16le", "-ar", "48000", "-ac", "2", "-"))[::2]
    found, quiet = [], 0
    for at, value in enumerate(samples):
        if abs(value) > 3277:
            if quiet >= 2_000 or quiet == at:
                found.append(at)
            quiet = 0
        else:
            quiet += 1
    return found


def edited(path):
    video = spacing(path, 100, 30)
    check("edited.mp4: bt709, sınırlı aralık", (video.get("color_space"), video.get("color_range")), ("bt709", "tv"))
    shown = [[number(picture, 320, row) for row in (4, 120)] for picture in pictures(path, 320, 180)]
    wanted = []
    for frame in range(100):
        first = frame if frame < 40 else frame + 60
        second = max(frame - 70, 0) * 4
        if frame < 65:
            wanted.append([first, first])
        elif frame >= 75:
            wanted.append([second, second])
        elif frame == 70:
            wanted.append([second, first])
        else:
            wanted.append(shown[frame])  # Geçiş sürüyor; numaralar kısmen örtülü.
    check("edited.mp4: her kare düzenlenen kare", shown, wanted)


def ordered(path, width, height, frames, fps):
    spacing(path, frames, fps)
    check(f"{path.name}: {width}×{height}, kareler sırayla",
          [number(picture, width, height // 2) for picture in pictures(path, width, height)], list(range(frames)))


def main():
    folder = pathlib.Path(sys.argv[1])
    edited(folder / "edited.mp4")
    ordered(folder / "full1920x1080.mp4", 1920, 1080, 20, 60)
    ordered(folder / "full1080x1920.mp4", 1080, 1920, 20, 60)
    ordered(folder / "from4k.mp4", 1920, 1080, 20, 30)
    for fps in (24, 30, 60):
        spacing(folder / f"rate{fps}.mp4", 40, fps)
    found = onsets(folder / "sound.mp4")
    print("  sesler:", found)
    check("sound.mp4: sesler 20. ve 50. karede başlıyor (±2 ms)",
          len(found) == 2 and all(abs(at - frame * 1_600) <= 96 for at, frame in zip(found, (20, 50))), True)
    upright, rotated = (pictures(folder / f"portrait{name}.mp4", 180, 320) for name in ("false", "true"))
    difference = max(sum(abs(a - b) for a, b in zip(one, two)) / len(one) for one, two in zip(upright, rotated))
    check(f"portraittrue.mp4: döndürülmüş kayıt dik kayıtla aynı görünüyor (fark {difference:.1f}/255)",
          len(upright) == len(rotated) == 5 and difference < 6, True)
    hevc = folder / "hevc.mp4"
    if hevc.exists():
        check("hevc.mp4: kareler sırayla", [number(picture, 320, 60) for picture in pictures(hevc, 320, 180)], list(range(12)))
    else:
        print("  – hevc.mp4 yok: cihazda H.265 kodlayıcı yok")
    release = folder / "release.mp4"
    if release.exists():
        spacing(release, 120, 30)
        check("release.mp4: ilk klibin kareleri sırayla",
              [number(picture, 320, 60) for picture in pictures(release, 320, 180)[:55]], list(range(55)))
    else:
        print("  – release.mp4 yok: release-smoke.py çalıştırılmamış")
    if problems:
        raise SystemExit(f"{len(problems)} denetim başarısız")


if __name__ == "__main__":
    main()

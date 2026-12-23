#!/usr/bin/env python3
"""Uçtan uca testlerin medyasını üretir (ffmpeg gerekir): python3 tools/testmedia/make.py

Her video karesi kendi numarasını taşır. Kare 16 dikey şerittir:
beyaz, siyah, 12 bit (küçük bit solda, 1 = beyaz), beyaz, siyah.
Alt çeyreğin sol yarısı kırmızı, sağ yarısı mavidir; yön ve renk bununla denetlenir.
Sesler: her tam saniyede başlayan 50 ms'lik 1 kHz sinüs.
"""
import math
import pathlib
import struct
import subprocess
import tempfile

import numpy as np
from PIL import Image

OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/androidTest/assets"
W, H = 320, 180


def frame(n):
    bits = [1, 0] + [(n >> i) & 1 for i in range(12)] + [1, 0]
    row = np.repeat(np.array(bits, dtype=np.uint8) * 255, W // 16)
    image = np.repeat(np.repeat(row[None, :, None], H, axis=0), 3, axis=2)
    image[H * 3 // 4 :, : W // 2] = (255, 0, 0)
    image[H * 3 // 4 :, W // 2 :] = (0, 0, 255)
    return image


def ffmpeg(*args, stdin=None):
    subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", *map(str, args)], input=stdin, check=True)


def sound(path, seconds, rate, channels, audible):
    """1 kHz sinüs; [audible] olmayan anlarda sessizlik."""
    samples = bytearray()
    for i in range(int(seconds * rate)):
        t = i / rate
        value = math.sin(2 * math.pi * 1000 * t) * 0.5 if audible(t) else 0
        samples += struct.pack("<h", round(value * 32767)) * channels
    ffmpeg("-f", "s16le", "-ar", rate, "-ac", channels, "-i", "-", path, stdin=bytes(samples))


def video(name, frames, rate, codec, audio=None, filters=None, extra=()):
    raw = b"".join(frame(n).tobytes() for n in range(frames))
    args = ["-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", rate, "-i", "-"]
    if audio:
        args += ["-i", audio, "-c:a", "aac", "-b:a", "96k", "-shortest"]
    vf = "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p" + (f",{filters}" if filters else "")
    args += ["-vf", vf, "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", *codec, *extra]
    ffmpeg(*args, OUT / name, stdin=raw)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    x264 = ["-c:v", "libx264", "-preset", "veryslow", "-crf", "20", "-bf", "3"]
    with tempfile.TemporaryDirectory() as tmp:
        stereo, mono, tone = f"{tmp}/s.wav", f"{tmp}/m.wav", f"{tmp}/t.wav"

        def beep(t):
            return t >= 1 and t % 1 < 0.05

        sound(stereo, 8, 48000, 2, beep)
        sound(mono, 5, 44100, 1, beep)
        sound(tone, 1, 48000, 1, lambda t: True)
        # Telefon videosuna benzer: sabit 30 fps, saniyede bir anahtar kare, B kareleri, sesli.
        video("n30.mp4", 240, "30", [*x264, "-g", "30"], audio=stereo)
        # Tek anahtar kareli, uzun GOP'lu 29,97.
        video("n2997.mp4", 150, "30000/1001", [*x264, "-g", "600"])
        # Açık GOP'lu HEVC, 24 fps.
        video("n24.mp4", 120, "24", ["-c:v", "libx265", "-preset", "slow", "-crf", "20", "-tag:v", "hvc1", "-x265-params",
                                     "keyint=24:min-keyint=24:open-gop=1:bframes=4:log-level=error"])
        video("n60.mp4", 300, "60", [*x264, "-g", "60"], audio=mono)
        # Telefonların çektiği gibi 4K.
        video("n4k.mp4", 20, "30", [*x264, "-g", "30", "-refs", "3", "-level", "5.1"], filters="scale=3840:2160:flags=neighbor")
        # Değişken kare hızı: zaman damgaları ±0,4 kare titrer, ilk kare 0'dadır.
        video("vfr.mp4", 150, "30", [*x264, "-g", "30"], filters="settb=1/90000,setpts=(N+0.4*sin(N*1.7))/30/TB",
              extra=["-fps_mode", "vfr", "-enc_time_base", "1:90000", "-video_track_timescale", "90000"])
        ffmpeg("-display_rotation:v:0", "-90", "-i", OUT / "n30.mp4", "-t", "2", "-c", "copy", OUT / "rotated.mp4")
        # Galeride kırpılmış gibi: 45. kareden başlar ama 30. karedeki anahtar kareden itibaren saklanır; öncesini
        # düzenleme listesi (elst) gizler.
        ffmpeg("-ss", "1.5", "-i", OUT / "n30.mp4", "-t", "3", "-c", "copy", OUT / "trimmed.mp4")
        ffmpeg("-i", mono, "-c:a", "aac", "-b:a", "64k", OUT / "beeps.m4a")
        ffmpeg("-i", tone, "-c:a", "aac", "-b:a", "96k", OUT / "tone.m4a")
        # Telefon kayıtlarındaki gibi: görüntü sesten 0,1 sn sonra başlar, aradaki boşluk düzenleme listesinde yazar.
        ffmpeg("-itsoffset", "0.1", "-i", OUT / "n30.mp4", "-i", OUT / "beeps.m4a", "-map", "0:v", "-map", "1:a", "-t", "2",
               "-c", "copy", OUT / "late.mp4")
        ffmpeg("-i", stereo, "-t", "4", "-c:a", "libmp3lame", "-b:a", "96k", OUT / "beeps.mp3")
        # Android'in kendi çözücüleri arasında AC-3 yoktur: dosya açılır, sesi çözülemez.
        ffmpeg("-i", mono, "-t", "1", "-c:a", "ac3", "-b:a", "64k", OUT / "beeps_ac3.mp4")

    # Dört renkli görsel: sol üst kırmızı, sağ üst yeşil, sol alt mavi, sağ alt beyaz.
    quad = np.zeros((90, 160, 3), dtype=np.uint8)
    quad[:45, :80], quad[:45, 80:], quad[45:, :80], quad[45:, 80:] = (255, 0, 0), (0, 255, 0), (0, 0, 255), (255, 255, 255)
    Image.fromarray(quad).save(OUT / "quad.png", optimize=True)
    # Aynı görsel, EXIF'te "saat yönünde 90° döndür" (6) işaretiyle kaydedilmiş.
    exif = Image.Exif()
    exif[0x0112] = 6
    Image.fromarray(np.rot90(quad, 1)).save(OUT / "quad_exif6.jpg", quality=95, exif=exif, subsampling=0)


if __name__ == "__main__":
    main()

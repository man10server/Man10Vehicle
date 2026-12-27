"""
実車の録音から、エンジン音のファイルを切り出す。numpy と soundfile が要る。
使い方: python3 engine.py アイドリングの録音 吹け上がりの録音 出力フォルダ

吹け上がりの録音は、回転の上がり方をなぞって伸び縮みさせ、回転数が一定の音にしてから切り出す。
前後はなめらかに消してあり、半分ずつ重ねて鳴らすとつながって聞こえる（EngineSound.kt）。
ステレオの音は離れても小さくならないので、モノラルで書き出す。
"""
import sys
from pathlib import Path

import numpy as np
import soundfile as sf

RATE = 44100
VARIANTS = 4

# 名前・回転数・長さ（秒）。変えるときは EngineSound.kt も揃える。
IDLE = ("idle", 750, 0.8)
RUNNING = [("low", 2700, 0.5), ("mid", 4000, 0.5), ("high", 5600, 0.5)]

# 吹け上がりの録音で、回転が上がり続けている範囲（秒）と、その始めの爆発の周波数（Hz）。
SWEEP = (5.8, 22.0)
SWEEP_START_HZ = 82.0

LEVEL = 0.2


def load(path):
    samples, rate = sf.read(path, always_2d=True)
    return samples.mean(axis=1), rate


def bandlimit(x, rate, low, high, bass=0.0):
    """[low]〜[high] Hz の外をなだらかに落とし、300 Hz より下を [bass] dB だけ持ち上げる。"""
    spectrum, f = np.fft.rfft(x), np.fft.rfftfreq(len(x), 1 / rate)
    gain = 1 / np.sqrt(1 + (low / np.maximum(f, 1e-6)) ** 6) / np.sqrt(1 + (f / high) ** 6)
    gain *= 1 + (10 ** (bass / 20) - 1) / (1 + (f / 300) ** 4)
    return np.fft.irfft(spectrum * gain, len(x))


def firing(x, rate):
    """吹け上がりの録音の、時刻ごとの爆発の周波数。4 気筒なので 1 回転に 2 回爆発する。"""
    size, times, found = int(0.35 * rate), np.arange(*SWEEP, 0.1), []
    last = SWEEP_START_HZ
    f = np.fft.rfftfreq(1 << 17, 1 / rate)
    for t in times:
        at = int(t * rate)
        s = np.abs(np.fft.rfft(x[at - size // 2: at - size // 2 + size] * np.hanning(size), 1 << 17))
        candidates = np.arange(last - 1.5, last + 3.5, 0.1)
        # 基本の高さと 2 倍・3 倍・4 倍の高さが、揃って強いところを選ぶ。
        score = sum(np.log(np.interp(candidates * k, f, s) + 1e-9) for k in (1, 2, 3, 4))
        last = candidates[np.argmax(score)]
        found.append(last)
    return np.poly1d(np.polyfit(times, found, 5)), times, np.array(found)


def finish(x):
    """大きさを揃え、前後をなめらかに消す。"""
    x = x / np.sqrt(np.mean(x ** 2)) * LEVEL
    x = np.tanh(x * 1.1) / 1.1
    return x * np.sin(np.pi * (np.arange(len(x)) + 0.5) / len(x))


def main(idle_path, sweep_path, out):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)

    def write(name, number, x):
        sf.write(out / f"{name}_{number}.ogg", x, RATE, format="OGG", subtype="VORBIS")

    name, _, seconds = IDLE
    x, rate = load(idle_path)
    x = bandlimit(x, rate, 35, 7000)
    for i in range(VARIANTS):
        start = 2.0 + i * 5.0
        at = (start + np.arange(int(seconds * RATE)) / RATE) * rate
        write(name, i + 1, finish(np.interp(at, np.arange(len(x)), x)))

    x, rate = load(sweep_path)
    curve, times, found = firing(x, rate)
    print("回転数:", " ".join(f"{t:.1f}s={h * 30:.0f}" for t, h in zip(times[::12], curve(times[::12]))),
          "/ ずれの最大", round(float(np.max(np.abs(curve(times) - found) / found)) * 100, 1), "%")
    x = bandlimit(x, rate, 50, 9000, bass=5)
    fine = np.arange(*SWEEP, 1 / rate)
    turned = np.cumsum(curve(fine)) / rate
    for name, rpm, seconds in RUNNING:
        middle = np.interp(rpm / 30, curve(fine), turned)
        for i in range(VARIANTS):
            # 少しずつずらした場所から取り、同じ音の繰り返しに聞こえないようにする。
            center = middle + (i - (VARIANTS - 1) / 2) * 0.45 * rpm / 30
            phase = center + (np.arange(int(seconds * RATE)) / RATE - seconds / 2) * rpm / 30
            at = np.interp(phase, turned, fine) * rate
            write(name, i + 1, finish(np.interp(at, np.arange(len(x)), x)))


if __name__ == "__main__":
    main(*sys.argv[1:])

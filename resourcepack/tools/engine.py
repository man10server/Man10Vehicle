"""
実車の録音から、エンジン音のファイルを切り出す。numpy と soundfile が要る。
使い方: python3 engine.py 車種 アイドリングの録音 走行中の録音 出力フォルダ

走行中の録音は、回転の上がり方をなぞって伸び縮みさせ、回転数が一定の音にしてから切り出す。
前後はなめらかに消してあり、半分ずつ重ねて鳴らすとつながって聞こえる（EngineSound.kt）。
ステレオの音は離れても小さくならないので、モノラルで書き出す。
"""
import sys
from pathlib import Path

import numpy as np
import soundfile as sf

RATE = 44100
VARIANTS = 4
LEVEL = 0.2

# 名前・回転数・長さ（秒）。変えるときは EngineSound.kt も揃える。
IDLE = ("idle", 750, 0.8)
RUNNING = [("low", 2700, 0.5), ("mid", 4000, 0.5), ("high", 5600, 0.5)]

# 車種ごとの、録音の使い方。
#   idle:   アイドリングの録音の回転数、切り出す場所（秒）、300 Hz より下を持ち上げる量（dB）。
#   sweep:  走行中の録音で回転が上がり続けている範囲（秒）と、その始めの爆発の周波数（Hz）。
#   bass:   300 Hz より下を持ち上げる量（dB）。
#   treble: 高い音を落とし始める周波数（Hz）と、1.2 kHz より上を抑える量（dB）。
#   keep:   録音にない低い回転数の音を作るとき、もとの響きをどれだけ保つか。0 なら、回転数と一緒に響きも低くなる。
CARS = {
    "iwagame": dict(idle=(750, [2, 7, 12, 17], 0), sweep=(5.8, 22.0, 82.0), bass=5, treble=(3500, -7), keep={}),
    "tofu": dict(idle=(870, [2.5, 3.1, 3.7, 4.3], -8), sweep=(0.2, 2.2, 246.0), bass=3, treble=(8000, 0),
                 keep={"low": 0.8, "mid": 0.6}),
}


def load(path):
    samples, rate = sf.read(path, always_2d=True)
    return samples.mean(axis=1), rate


def shape(x, rate, low, high, bass=0.0, treble=0.0):
    """[low]〜[high] Hz の外をなだらかに落とし、300 Hz より下を [bass] dB、1.2 kHz より上を [treble] dB だけ変える。"""
    spectrum, f = np.fft.rfft(x), np.fft.rfftfreq(len(x), 1 / rate)
    gain = 1 / np.sqrt(1 + (low / np.maximum(f, 1e-6)) ** 6) / np.sqrt(1 + (f / high) ** 6)
    gain *= 1 + (10 ** (bass / 20) - 1) / (1 + (f / 300) ** 4)
    gain *= 1 + (10 ** (treble / 20) - 1) * (1 - 1 / (1 + (f / 1200) ** 4))
    return np.fft.irfft(spectrum * gain, len(x))


def firing(x, rate, start, end, hz):
    """走行中の録音の、時刻ごとの爆発の周波数。4 気筒なので 1 回転に 2 回爆発する。"""
    size, times, found = int(0.35 * rate), np.arange(start, end, 0.1), []
    f = np.fft.rfftfreq(1 << 17, 1 / rate)
    for t in times:
        at = max(int(t * rate), size // 2)
        s = np.abs(np.fft.rfft(x[at - size // 2: at - size // 2 + size] * np.hanning(size), 1 << 17))
        candidates = np.arange(hz - 1.5, hz + 3.5, 0.1)
        # 基本の高さと 2 倍・3 倍・4 倍の高さが、揃って強いところを選ぶ。
        score = sum(np.log(np.interp(candidates * k, f, s) + 1e-9) for k in (1, 2, 3, 4))
        hz = candidates[np.argmax(score)]
        found.append(hz)
    found = np.array(found)
    curve = np.poly1d(np.polyfit(times, found, 5))
    print("回転数:", " ".join(f"{t:.1f}s={h * 30:.0f}" for t, h in zip(times[::5], curve(times[::5]))),
          "/ ずれの最大", round(float(np.max(np.abs(curve(times) - found) / found)) * 100, 1), "%")
    return curve


def resonance(x, rate):
    """録音の響き（周波数ごとの強さをならしたもの）。"""
    size = 1 << 13
    power = np.mean([np.abs(np.fft.rfft(x[i:i + size] * np.hanning(size))) ** 2 for i in range(0, len(x) - size, size // 2)], axis=0)
    f = np.fft.rfftfreq(size, 1 / rate)
    width = int(500 / f[1]) | 1
    smooth = np.convolve(np.pad(power, width // 2, mode="edge"), np.hanning(width) / np.hanning(width).sum(), "valid")
    # いちばん低い爆発の音より下には何も録れていないので、そこの強さは当てにしない。
    return lambda hz: np.sqrt(np.interp(np.maximum(hz, 300), f, smooth))


def restore(x, response, ratio, amount):
    """[ratio] 倍の速さに変えて響きまで低くなった [x] を、[amount] の割合だけ、もとの響きに戻す。"""
    f = np.fft.rfftfreq(len(x), 1 / RATE)
    gain = np.clip(response(f) / response(f / ratio), 0.05, 8) ** amount
    return np.fft.irfft(np.fft.rfft(x) * gain, len(x))


def finish(x):
    """大きさを揃え、前後をなめらかに消す。"""
    x = x / np.sqrt(np.mean(x ** 2)) * LEVEL
    x = np.tanh(x * 1.1) / 1.1
    return x * np.sin(np.pi * (np.arange(len(x)) + 0.5) / len(x))


def main(car, idle_path, sweep_path, out):
    spec, out = CARS[car], Path(out)
    out.mkdir(parents=True, exist_ok=True)

    def write(name, number, x):
        sf.write(out / f"{name}_{number}.ogg", x, RATE, format="OGG", subtype="VORBIS")

    name, rpm, seconds = IDLE
    x, rate = load(idle_path)
    recorded, starts, bass = spec["idle"]
    x = shape(x, rate, 35, 7000, bass)
    for i, start in enumerate(starts):
        at = (start + np.arange(int(seconds * RATE)) / RATE * rpm / recorded) * rate
        write(name, i + 1, finish(np.interp(at, np.arange(len(x)), x)))

    x, rate = load(sweep_path)
    start, end, hz = spec["sweep"]
    curve = firing(x, rate, start, end, hz)
    cut, treble = spec["treble"]
    x = shape(x, rate, 50, cut, spec["bass"], treble)
    response = resonance(x[int(start * rate):int(end * rate)], rate)
    fine = np.arange(start, end, 1 / rate)
    turned = np.cumsum(curve(fine)) / rate
    for name, rpm, seconds in RUNNING:
        hz = rpm / 30
        half = seconds * hz / 2
        middle = np.interp(hz, curve(fine), turned)
        for i in range(VARIANTS):
            # 少しずつずらした場所から取り、同じ音の繰り返しに聞こえないようにする。
            if curve(start) < hz < curve(end):
                center = middle + (i - (VARIANTS - 1) / 2) * 0.45 * hz
            else:
                center = half + (turned[-1] - 2 * half) * i / (VARIANTS - 1)
            phase = center + (np.arange(int(seconds * RATE)) / RATE - seconds / 2) * hz
            at = np.interp(phase, turned, fine)
            grain = np.interp(at * rate, np.arange(len(x)), x)
            if name in spec["keep"]:
                grain = restore(grain, response, hz / curve(at.mean()), spec["keep"][name])
            write(name, i + 1, finish(grain))


if __name__ == "__main__":
    main(*sys.argv[1:])

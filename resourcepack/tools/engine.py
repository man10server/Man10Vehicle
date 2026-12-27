"""
実車の録音から、エンジン音のファイルを作る。numpy と soundfile が要る。
使い方: python3 engine.py 車種 録音を置いたフォルダ 出力フォルダ

走行中の音（idle・low・mid・high）は、録音の回転の上がり方をなぞって伸び縮みさせ、回転数が一定の音にしてから切り出す。
前後はなめらかに消してあり、半分ずつ重ねて鳴らすとつながって聞こえる（EngineSound.kt）。
アクセルを離している間の音（low_off など）は、同じ場所から切り出して、高い音を落としたもの。
空ぶかしの音（rev_up・rev_down）は、それらを高さを連続的に変えながら混ぜて、1 つの音に仕上げたもの。
ステレオの音は離れても小さくならないので、モノラルで書き出す。
"""
import sys
from pathlib import Path

import numpy as np
import soundfile as sf

RATE = 44100
VARIANTS = 4
LEVEL = 0.2

# 以下は、変えるときは EngineSound.kt も揃える。
# 走行中の音の、名前・回転数・長さ（秒）。回転数の低い順。アイドリングの回転数は、車種ごとの idle。
VOICES = [("idle", None, 0.8), ("low", 2700, 0.5), ("mid", 4000, 0.5), ("high", 5600, 0.5)]
BLEND_WIDTH = 0.3
# 空ぶかしで回す回転数（上限の回転数に対する割合）と、上がる・下がるのにかかる秒数。
REV_RATIO = 0.85
REV_UP, REV_DOWN = 0.4, 1.0
# 空ぶかしの音の終わりに付ける、次の音と重ねるための余り（秒）。
REV_TAIL = 0.3

# 車種ごとの、録音の使い方。
#   idle:    アイドリングの回転数。車種のファイルの engine.idle と揃える。
#   redline: 上限の回転数。車種のファイルの engine.redline と揃える。
#   steady:  回転数が一定の録音。録音の回転数と、切り出す場所（秒）。実際と違う回転数を書くと、その分だけ音の高さが変わる。
#   sweep:   回転が上がり続けている録音。その範囲（秒）、始めの爆発の周波数（Hz）、調べる幅（秒）。
#            回転がゆっくり上がるところを使う。速いと、切り出した音の中で響きが動いて、つないだときにうねる。
#   at:      sweep のうち、切り出す場所の回転数。
#   tone:    響きを似せる録音。周波数ごとの強さを、この録音に近づける。
#   rev:     空ぶかしの音だけ、走行中と違う録音を使うときに書く。すぐに通り過ぎるので、回転が速く上がる録音でもよい。
#   off:     アクセルを離している間の音の仕上げ。書き方は shape と同じ。省略すると、離している間も同じ音を使う（作らない）。
#   shape:   音の仕上げ。残す周波数の範囲（Hz）、300 Hz より下と 1.2 kHz より上を変える量（dB）。
FR_S = dict(file="183654.ogg", sweep=(5.8, 22.0, 82.0, 0.35))
F20C = dict(file="F20C.ogg", notch=300, tone="509626.ogg", shape=(50, 8000, 0, 0))
CARS = {
    "iwagame": dict(idle=850, redline=6300, voices={
        "idle": dict(file="522225.ogg", steady=(750, [2, 7, 12, 17]), shape=(35, 7000, 0, 0)),
        "low": dict(FR_S, at=2700, shape=(50, 3500, 5, -7)),
        "mid": dict(FR_S, at=4000, shape=(50, 3500, 5, -7)),
        "high": dict(FR_S, at=5600, shape=(50, 3500, 5, -7)),
    }),
    "tofu": dict(idle=850, redline=7600, off=(50, 1300, 0, -10), voices={
        "idle": dict(file="509628.ogg", steady=(870, [2.5, 3.1, 3.7, 4.3]), shape=(35, 7000, -8, 0)),
        "low": dict(FR_S, at=2700, tone="509626.ogg", shape=(50, 8000, 0, 0)),
        "mid": dict(FR_S, at=4000, tone="509626.ogg", shape=(50, 8000, 0, 0)),
        # 上まで回したときに録音のままの高さに近くなるよう、高めの回転数のところを使う。
        "high": dict(F20C, sweep=(122.9, 126.3, 231.0, 0.2), at=7340),
    }, rev={
        "low": dict(F20C, sweep=(43.4, 46.3, 64.0, 0.2), at=2900),
        "mid": dict(F20C, sweep=(43.4, 46.3, 64.0, 0.2), at=4000),
        "high": dict(F20C, sweep=(46.75, 48.8, 160.0, 0.12), at=6400),
    }),
}


def load(path):
    samples, rate = sf.read(path, always_2d=True)
    return samples.mean(axis=1), rate


def shape(x, rate, low, high, bass, treble, notch=None):
    """[low]〜[high] Hz の外をなだらかに落とし、300 Hz より下を [bass] dB、1.2 kHz より上を [treble] dB だけ変える。[notch] Hz の雑音は消す。"""
    spectrum, f = np.fft.rfft(x), np.fft.rfftfreq(len(x), 1 / rate)
    gain = 1 / np.sqrt(1 + (low / np.maximum(f, 1e-6)) ** 6) / np.sqrt(1 + (f / high) ** 6)
    gain *= 1 + (10 ** (bass / 20) - 1) / (1 + (f / 300) ** 4)
    gain *= 1 + (10 ** (treble / 20) - 1) * (1 - 1 / (1 + (f / 1200) ** 4))
    if notch:
        gain *= 1 - np.exp(-((f - notch) / 2) ** 2)
    return np.fft.irfft(spectrum * gain, len(x))


def resonance(x, rate):
    """録音の響き。周波数ごとの強さを、およそ半オクターブの幅でならしたもの（dB）。"""
    size = 1 << 13
    power = np.mean([np.abs(np.fft.rfft(x[i:i + size] * np.hanning(size))) ** 2 for i in range(0, len(x) - size, size // 2)], axis=0)
    octaves = np.arange(np.log2(40), np.log2(12000), 1 / 48)
    fine = np.interp(2 ** octaves, np.fft.rfftfreq(size, 1 / rate), power)
    kernel = np.exp(-0.5 * (np.arange(-60, 61) / 48 / 0.3) ** 2)
    smooth = np.convolve(np.pad(fine, 60, mode="edge"), kernel / kernel.sum(), "valid")
    return lambda f: 10 * np.log10(np.interp(np.log2(np.maximum(f, 40)), octaves, smooth) + 1e-12)


def retone(x, rate, own, wanted):
    """響きが [own] の音 [x] を、[wanted] の響きに近づける。"""
    f = np.fft.rfftfreq(len(x), 1 / rate)
    # 似せる先は高い回転数の録音で、その爆発の音より下には何も録れていない。そこは、すぐ上と同じ強さとみなす。
    gain = wanted(np.maximum(f, 260)) - own(np.maximum(f, 90))
    gain = np.clip(gain - np.interp(500, f, gain), -15, 18) * 0.85
    return np.fft.irfft(np.fft.rfft(x) * 10 ** (gain / 20), len(x))


def firing(x, rate, start, end, hz, window):
    """回転が上がり続けている録音の、時刻ごとの爆発の周波数。4 気筒なので 1 回転に 2 回爆発する。"""
    size, times, found = int(window * rate), np.arange(start, end, 0.05), []
    f = np.fft.rfftfreq(1 << 17, 1 / rate)
    for t in times:
        at = int(t * rate) - size // 2
        s = np.abs(np.fft.rfft(x[at:at + size] * np.hanning(size), 1 << 17))
        candidates = np.arange(hz * 0.985, hz * 1.045, 0.1)
        # 基本の高さと 2 倍・3 倍・4 倍の高さが、揃って強いところを選ぶ。
        score = sum(np.log(np.interp(candidates * k, f, s) + 1e-9) for k in (1, 2, 3, 4))
        hz = candidates[np.argmax(score)]
        found.append(hz)
    found = np.array(found)
    curve = np.poly1d(np.polyfit(times, found, 5))
    step = max(1, len(times) // 8)
    print("回転数:", " ".join(f"{t:.1f}s={h * 30:.0f}" for t, h in zip(times[::step], curve(times[::step]))),
          "/ ずれの最大", round(float(np.max(np.abs(curve(times) - found) / found)) * 100, 1), "%")
    return curve


def level(x):
    """大きさを揃える。"""
    x = x / np.sqrt(np.mean(x ** 2)) * LEVEL
    return np.tanh(x * 1.1) / 1.1


def cut(spec, folder, rpm, seconds):
    """[spec] の録音から、回転数を [rpm] に揃えた [seconds] 秒の音を [VARIANTS] 個切り出す。"""
    x, rate = load(Path(folder) / spec["file"])
    time = np.arange(int(seconds * RATE)) / RATE
    if "steady" in spec:
        recorded, starts = spec["steady"]
        places = [start + time * rpm / recorded for start in starts]
    else:
        start, end, hz, window = spec["sweep"]
        curve = firing(x, rate, start, end, hz, window)
        fine = np.arange(start, end, 1 / rate)
        turned = np.cumsum(curve(fine)) / rate
        half = seconds * rpm / 30 / 2
        middle = np.interp(spec["at"] / 30, curve(fine), turned)
        # 少しずつずらした場所から取り、同じ音の繰り返しに聞こえないようにする。
        centers = middle + (np.arange(VARIANTS) - (VARIANTS - 1) / 2) * 0.45 * rpm / 30
        centers = np.clip(centers, turned[0] + half, turned[-1] - half)
        places = [np.interp(center + (time - seconds / 2) * rpm / 30, turned, fine) for center in centers]
    if "tone" in spec:
        # 響きは回転数で変わるので、切り出すところだけで比べる。
        used = x[int(places[0][0] * rate):int(places[-1][-1] * rate)]
        x = retone(x, rate, resonance(used, rate), resonance(*load(Path(folder) / spec["tone"])))
    x = shape(x, rate, *spec["shape"], notch=spec.get("notch"))
    return [level(np.interp(at * rate, np.arange(len(x)), x)) for at in places]


def fade(x):
    return x * np.sin(np.pi * (np.arange(len(x)) + 0.5) / len(x))


def sustain(grains, rpm, seconds):
    """[grains] を重ねてつなぎ、[seconds] 秒の途切れない音にする。波の山が揃う位置を探して重ねる。"""
    size, period = len(grains[0]), int(RATE * 30 / rpm)
    hop, out = size // 2, np.zeros(int(seconds * RATE) + 3 * size)
    at, i = 0, 0
    while at + size + period < len(out):
        grain = fade(grains[i % len(grains)])
        shifts = range(0, period, 4) if at else [0]
        best = max(shifts, key=lambda s: float(np.dot(out[at + s:at + s + hop], grain[:hop])))
        out[at + best:at + best + size] += grain
        at, i = at + best + hop, i + 1
    return out[hop:]


def share(index, rpm, own_rpm):
    """録ったときの回転数が [own_rpm] の音のうち、回転数 [rpm] で、[index] 番目の音をどれだけ混ぜるか。EngineSound.kt の share と同じ。"""
    own = own_rpm[index]
    down, up = own_rpm[max(index - 1, 0)], own_rpm[min(index + 1, len(own_rpm) - 1)]
    next_rpm = np.where(rpm < own, down, up)
    same = next_rpm == own
    away = np.log(rpm / own) / np.log(np.where(same, own * 2, next_rpm) / own)
    away = np.clip((away - 0.5) / BLEND_WIDTH + 0.5, 0, 1)
    return np.where(same, 1.0, np.cos(away * np.pi / 2))


def rev(layers, own_rpm, rpm, loudness, head):
    """回転数が [rpm] のとおりに動くエンジンの音。[loudness] は時刻ごとの大きさ、[head] は出だしをなめらかにする秒数。"""
    out = np.zeros(len(rpm))
    for index, own in enumerate(own_rpm):
        place = np.cumsum(rpm / own)
        out += np.interp(place, np.arange(len(layers[index])), layers[index]) * share(index, rpm, own_rpm)
    out *= loudness
    n, m = int(head * RATE), int(REV_TAIL * RATE)
    out[:n] *= np.sin(np.linspace(0, np.pi / 2, n))
    out[-m:] *= np.cos(np.linspace(0, np.pi / 2, m))
    return out


def main(car, folder, out):
    spec, out = CARS[car], Path(out)
    out.mkdir(parents=True, exist_ok=True)

    def write(name, x):
        sf.write(out / f"{name}.ogg", x, RATE, format="OGG", subtype="VORBIS")

    layers = []
    idle, top = spec["idle"], spec["redline"] * REV_RATIO
    own_rpm = [rpm or idle for _, rpm, _ in VOICES]
    for (name, _, seconds), rpm in zip(VOICES, own_rpm):
        grains = cut(spec["voices"][name], folder, rpm, seconds)
        for i, grain in enumerate(grains):
            write(f"{name}_{i + 1}", fade(grain))
        if "off" in spec and name != "idle":
            for i, grain in enumerate(cut(dict(spec["voices"][name], shape=spec["off"]), folder, rpm, seconds)):
                write(f"{name}_off_{i + 1}", fade(grain))
        if name in spec.get("rev", {}):
            grains = cut(spec["rev"][name], folder, rpm, seconds)
        layers.append(sustain(grains, rpm, (REV_DOWN + REV_TAIL) * max(1.0, top / rpm) + 1))

    def curve(seconds, source, target, speed):
        t = np.arange(int((seconds + REV_TAIL) * RATE)) / RATE
        progress = np.clip((1 - np.exp(-speed * t / seconds)) / (1 - np.exp(-speed)), 0, 1)
        return source + (target - source) * progress

    # 大きさは EngineSound.kt と同じく、回転数とアクセルで変わる。アクセルを踏んで回しきったときが 1。
    def loudness(rpm, load):
        return (0.45 + 0.55 * load) * (0.55 + 0.45 * rpm / spec["redline"])

    up = curve(REV_UP, idle, top, 0.8)
    write("rev_up", rev(layers, own_rpm, up, loudness(up, np.clip(np.arange(len(up)) / RATE / 0.08, 0, 1)), 0.03))
    down = curve(REV_DOWN, top, idle, 3.0)
    write("rev_down", rev(layers, own_rpm, down, loudness(down, np.exp(-np.arange(len(down)) / RATE / 0.12)), 0.05))


if __name__ == "__main__":
    main(*sys.argv[1:])

#!/usr/bin/env python3
"""土台のテンプレート（template.py）が使う部品: タイヤ、ハンドル、素材の色とテクスチャ。

長さはモデルの単位。車の底面の中心を原点に、x が右、y が上、z が後ろ。
config.yml の scale が 1.6 なので、モデルの 1 単位はワールドの 0.1 ブロックになる。
"""
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import png  # noqa: E402

# Blockbench がモデルを開くときに使う、形式のバージョン。1.21.6〜1.21.10 では、
# 要素の回転は 1 軸だけで、-45〜45 度の好きな角度にできる。ゲームはこの値を読まない。
FORMAT_VERSION = "1.21.6"


AXLES = (-13.0, 13.0)
WHEEL_RADIUS = 3.0
WHEEL_WIDTH = 2.2
# タイヤの外側の面。車体の側面より少しだけ内側。
WHEEL_OUTER = 9.3


# ハンドルの中心の位置（右、高さ、後ろ）と、手前へ倒した角度（x 軸のまわり、度）。
STEERING = (4.2, 7.6, -3.8)
STEERING_TILT = -20.0


# リムの絵を貼る板が、タイヤの側面からどれだけ浮いているかと、タイヤに対する大きさ。
RIM_GAP = 0.12
RIM_REACH = 0.78
RIM_SIZE = 32

# 選べるリム。先頭が、買ったときの状態。
RIMS = ["five", "mesh", "dish"]

SIDES = ("north", "east", "south", "west", "up", "down")


# --- 形 ---------------------------------------------------------------------------------------

class Part:
    """モデルファイル 1 つ分の要素。Blockbench で開いたときに探しやすいよう、名前とグループを付ける。"""

    def __init__(self):
        self.elements = []
        self.groups = []

    def group(self, name):
        """ここから後に足す要素を、[name] というグループに入れる。"""
        self.groups.append({"name": name, "origin": [8, 8, 8], "color": 0, "children": []})

    def box(self, name, x, y, z, texture, tint=None, turn=None, only=None):
        """
        [x]・[y]・[z] の範囲を占める箱。[turn] は (軸, 角度, 回転の中心)。
        [tint] を付けた面は、その番号の色で塗られる。[only] を渡すと、その面だけを作る。
        """
        face = {"uv": [0, 0, 16, 16], "texture": "#" + texture}
        if tint is not None:
            face["tintindex"] = tint
        element = {"name": name, "from": [8 + x[0], y[0], 8 + z[0]], "to": [8 + x[1], y[1], 8 + z[1]]}
        if turn:
            axis, angle, origin = turn
            element["rotation"] = {"angle": angle, "axis": axis, "origin": [8 + origin[0], origin[1], 8 + origin[2]]}
        element["faces"] = {side: dict(face) for side in (only or SIDES)}
        self.groups[-1]["children"].append(len(self.elements))
        self.elements.append(element)


def steering_part():
    """ハンドル。4 本の棒で作った輪を、運転席（右）の正面に、手前へ倒して置く。"""
    part = Part()
    part.group("steering")
    x, y, z = STEERING
    lean = ("x", STEERING_TILT, (x, y, z))
    part.box("steering_top", (x - 1.2, x + 1.2), (y + 0.8, y + 1.1), (z - 0.15, z + 0.15), "black", turn=lean)
    part.box("steering_bottom", (x - 1.2, x + 1.2), (y - 1.1, y - 0.8), (z - 0.15, z + 0.15), "black", turn=lean)
    part.box("steering_right", (x + 0.9, x + 1.2), (y - 0.8, y + 0.8), (z - 0.15, z + 0.15), "black", turn=lean)
    part.box("steering_left", (x - 1.2, x - 0.9), (y - 0.8, y + 0.8), (z - 0.15, z + 0.15), "black", turn=lean)
    part.box("steering_spoke", (x - 0.9, x + 0.9), (y - 0.15, y + 0.15), (z - 0.1, z + 0.1), "silver", turn=lean)
    return part


def tyre(part, name, x, centre, plates):
    """
    車軸が x 方向のタイヤ 1 本。[x] は幅の両端、[centre] は中心の (y, z)。
    16 角形のゴムの部分と、[plates] で指定した側（west・east）に、リムの絵を貼る板を付ける。
    リムの板の面は tintindex 0 で、ホイールの色で塗られる。
    """
    cy, cz = centre
    long = WHEEL_RADIUS * math.cos(math.pi / 16)
    short = WHEEL_RADIUS * math.sin(math.pi / 16)
    rim = WHEEL_RADIUS * RIM_REACH
    origin = ((x[0] + x[1]) / 2, cy, cz)
    for index, angle in enumerate((0, 22.5, 45, -22.5, -45)):
        part.box(f"{name}_tread_{index}", x, (cy - short, cy + short), (cz - long, cz + long), "tire", turn=("x", angle, origin) if angle else None)
    for index, angle in enumerate((0, 22.5, -22.5)):
        part.box(f"{name}_tread_{index + 5}", x, (cy - long, cy + long), (cz - short, cz + short), "tire", turn=("x", angle, origin) if angle else None)
    for side in plates:
        plate = (x[0] - RIM_GAP, x[0]) if side == "west" else (x[1], x[1] + RIM_GAP)
        part.box(f"{name}_rim_{side}", plate, (cy - rim, cy + rim), (cz - rim, cz + rim), "rim", tint=0, only=(side,))


def wheels_part():
    """車に付いた位置にある 4 本のタイヤ。リムは外側だけ。"""
    part = Part()
    for axle, z in zip(("front", "rear"), AXLES):
        for side, sign in (("right", 1), ("left", -1)):
            part.group(f"{axle}_{side}")
            outer, inner = sign * WHEEL_OUTER, sign * (WHEEL_OUTER - WHEEL_WIDTH)
            tyre(part, f"{axle}_{side}", (min(outer, inner), max(outer, inner)), (WHEEL_RADIUS, z), ["east" if sign > 0 else "west"])
    return part


# --- テクスチャ -------------------------------------------------------------------------------

COMMON_COLOURS = {
    "white": (255, 255, 255, 255),
    "lightgray": (211, 211, 211, 255),
    "silver": (192, 192, 192, 255),
    "cornsilk": (255, 248, 220, 255),
    "gray12": (51, 51, 51, 255),
    "gray14": (17, 17, 17, 255),
}
# 素材のうち、共通のテクスチャを使うもの。
SHARED = {
    "paint": "white",
    "black": "gray14",
    "dark": "gray12",
    "silver": "silver",
    "tire": "gray14",
    # 消えているランプと、点いているランプ。
    "lamp_head": "lightgray",
    "lamp_head_on": "cornsilk",
}
# この車だけの、1 色のテクスチャ。
SOLIDS = {
    "seat": (92, 38, 34, 255),
    "glass": (30, 40, 52, 96),
    "lamp_brake": (112, 14, 16, 255),
    "lamp_brake_on": (255, 45, 35, 255),
}


def material_colour(name):
    """素材 [name] の色。"""
    return COMMON_COLOURS[SHARED[name]] if name in SHARED else SOLIDS[name]


def solid(path, colour, size=16):
    png.write(path, size, size, [[colour] * size for _ in range(size)])


def rim_texture(path, style):
    """
    横から見たリムの絵。ホイールの色で塗る金属は明るく、向こうが透けて見える所は暗く、外側は透明にする。
    """
    light, mid, dark, clear = (255, 255, 255, 255), (188, 188, 188, 255), (26, 26, 26, 255), (255, 255, 255, 0)
    half = RIM_SIZE / 2
    rows = []
    for py in range(RIM_SIZE):
        row = []
        for px in range(RIM_SIZE):
            x, y = px + 0.5 - half, py + 0.5 - half
            r = math.hypot(x, y) / half
            turn = math.atan2(y, x) / math.tau
            if r > 1.0:
                row.append(clear)
            elif r > 0.88:
                # 外周のリップ。
                row.append(light if r < 0.96 else mid)
            elif style == "dish":
                # 縁に丸い穴の並んだ円盤。
                hole = any(math.hypot(x - 0.62 * half * math.cos(a), y - 0.62 * half * math.sin(a)) < 0.13 * half for a in [k * math.tau / 8 for k in range(8)])
                row.append(dark if hole or 0.80 < r else mid if r < 0.16 else light)
            else:
                spokes, width = (5, 0.34) if style == "five" else (14, 0.1)
                # スポークはリム側でも中心側でも同じ幅なので、外へ行くほど 1 周に占める割合が小さくなる。
                offset = (turn * spokes) % 1.0
                on_spoke = min(offset, 1 - offset) < width / max(r, 0.2) / 2
                row.append(mid if r < 0.1 else light if r < 0.24 or on_spoke else dark)
        rows.append(row)
    png.write(path, RIM_SIZE, RIM_SIZE, rows)


def tidy(value):
    if isinstance(value, float):
        return round(value, 4)
    if isinstance(value, list):
        return [tidy(v) for v in value]
    if isinstance(value, dict):
        return {k: tidy(v) for k, v in value.items()}
    return value

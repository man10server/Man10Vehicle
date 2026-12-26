#!/usr/bin/env python3
"""車モデルを作る人に渡す、見本のリソースパック（../sample）を作る。

usage: sample.py

入っているのは、オリジナルの車 1 台（sample）と、そのホイール 3 種類・エアロ 3 種類だけ。
どこに何を置くか、プラグインから何が渡るかは docs/車モデルの作り方.md に書いてある。
置き場所と、車種を番号で登録する方式は、Man10 のリソースパックに合わせている（registration.py）。

  body          車体と内装。塗装する面は白いテクスチャと tintindex 0。
  glass         窓。透けるテクスチャ。
  wheels_<種類> 車に付いた位置にある 4 本のタイヤ。画面のスロットに車を表示するときに使う。
  wheel_<種類>  モデルの中心に置いたタイヤ 1 本。プラグインが車体とは別に表示して回転させる。
  aero_<種類>   エアロパーツ一式。
  lamp_brake    点灯したブレーキランプ。消灯時のランプに重ねて描く、発光する面。
  lamp_head     点灯したヘッドライト。

車は、底面の中心が (8, 0, 8)、前が北になるように作る。プラグインはこの置き方を前提にしている。
config.yml の scale が 1.6 なので、モデルの 1 単位はワールドの 0.1 ブロックになる。
"""
import json
import math
import os
import re
import shutil
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import png  # noqa: E402
import registration  # noqa: E402

CAR = "sample"
# この車種を登録する番号。config.yml の custom_model_data と同じにする。
# Man10 のリソースパックでは、金のシャベルの 1〜16 番がほかの乗り物に使われている。
NUMBER = 17
# Blockbench がモデルを開くときに使う、形式のバージョン。1.21.6〜1.21.10 では、
# 要素の回転は 1 軸だけで、-45〜45 度の好きな角度にできる。ゲームはこの値を読まない。
FORMAT_VERSION = "1.21.6"

# 以下の長さはモデルの単位。車の底面の中心を原点に、x が右、y が上、z が後ろ。
HALF_WIDTH = 9.5
NOSE, TAIL = -21.0, 21.0
# ドアの上端の高さ。ボンネットの後端も、トランクの上面も同じ高さにしている。
BELT = 8.4
ROOF = 12.2
ROOF_THICKNESS = 0.7
# ボンネットの前端と、フロントガラスの下端（ボンネットの後端）。
HOOD_FRONT = (-20.0, 6.9)
COWL = (-6.0, BELT)
# 屋根の前端と後端、リアガラスの下端。
ROOF_FRONT = (0.5, ROOF)
ROOF_REAR = (8.0, ROOF)
DECK = (18.0, BELT)
# 室内の幅の半分（ドアの内側の面）と、窓ガラスの位置。
CABIN = 7.9
# 室内の前の壁の、前側の面。ドアの前端もここに揃えて、壁の横に車体の面が見えないようにする。
FIREWALL = COWL[0] - 0.4
PANE = (8.0, 8.1)
# 屋根と柱の外側の面、柱の内側の面。
GREENHOUSE = 8.2
PILLAR_INNER = 7.4
# 前の柱と後ろの柱の太さ。
PILLAR_A = 1.1
PILLAR_C = 1.4

AXLES = (-13.0, 13.0)
WHEEL_RADIUS = 3.0
WHEEL_WIDTH = 2.2
# タイヤの外側の面。車体の側面より少しだけ内側。
WHEEL_OUTER = 9.3
# タイヤハウスの前後の幅の半分と、上端の高さ。
ARCH = 3.4
ARCH_TOP = 6.5
# タイヤハウスの上の角を、斜めに埋める大きさ。
ARCH_CORNER = 1.4
# タイヤの内側にある、車体の中央部分の幅の半分。
TUB = 6.7

# ランプの位置。消えているランプは車体に、点いているランプは別のモデルにあり、同じ場所に重なる。
HEADLIGHT = ((5.4, 8.9), (5.1, 6.1))
TAILLIGHT = (6.3, 7.2)

# 色の違う面を、同じ位置やごく近くに重ねると、離れて見たときにちらつく。そうならないように、
# 黒い部品は車体を切り欠いた所に置き、車体の面に付ける部品は面から十分に離す。
# 車体の塗装する部分の下端。これより下は、黒いバンパーとサイドシル。
LOWER = 2.4
# 黒いバンパーとサイドシルを、車体の面からどれだけ引っ込めるか。
INSET = 0.15
# ハンドルの中心の位置（右、高さ、後ろ）と、手前へ倒した角度（x 軸のまわり、度）。
STEERING = (4.2, 7.6, -3.8)
STEERING_TILT = -20.0

# 車体の面に付ける部品（グリル、ランプ、ドアハンドル）を、面からどれだけ浮かせるか。
PROUD = 0.2
# ドアの後端と、ドアの前後の継ぎ目の幅。
DOOR_REAR = 4.0
SEAM = 0.15
# 横の窓を前後に分ける柱の位置。
PILLAR_B = (3.6, 4.4)

# リムの絵を貼る板が、タイヤの側面からどれだけ浮いているかと、タイヤに対する大きさ。
RIM_GAP = 0.12
RIM_REACH = 0.78
RIM_SIZE = 32

# 選べるパーツ。先頭が、買ったときの状態。
RIMS = ["five", "mesh", "dish"]
AEROS = ["street", "sport", "race"]

# 色の枠（custom_model_data の colors の番号）と、塗られていないときの色。
BODY_COLOUR = (0, 0xD0202A)
RIM_COLOUR = (1, 0xC0C0C0)
# パーツの選択（custom_model_data の strings の番号）。
RIM_OPTION = 0
AERO_OPTION = 1
# プラグインが車体に立てるフラグ（custom_model_data の flags の番号）。
BRAKING = registration.BRAKING
HEADLIGHTS = registration.HEADLIGHTS
WHEELS_APART = registration.WHEELS_APART

SIDES = ("north", "east", "south", "west", "up", "down")
# 車の前面・後面に付ける部品の面。車体の中に隠れる裏側の面は作らない。
FRONT_FACES = ("north", "east", "west", "up", "down")
REAR_FACES = ("south", "east", "west", "up", "down")
MIRRORED = {"east": "west", "west": "east"}


# --- 形 ---------------------------------------------------------------------------------------

class Part:
    """モデルファイル 1 つ分の要素。Blockbench で開いたときに探しやすいよう、名前とグループを付ける。"""

    def __init__(self):
        self.elements = []
        self.groups = []

    def group(self, name):
        """ここから後に足す要素を、[name] というグループに入れる。"""
        self.groups.append({"name": name, "origin": [8, 8, 8], "color": 0, "children": []})

    def box(self, name, x, y, z, texture, tint=None, turn=None, glow=False, only=None):
        """
        [x]・[y]・[z] の範囲を占める箱。[turn] は (軸, 角度, 回転の中心)。
        [tint] を付けた面は、その番号の色で塗られる。[glow] の箱は、暗い所でも最大の明るさで描かれる。
        [only] を渡すと、その面だけを作る。
        """
        face = {"uv": [0, 0, 16, 16], "texture": "#" + texture}
        if tint is not None:
            face["tintindex"] = tint
        element = {"name": name, "from": [8 + x[0], y[0], 8 + z[0]], "to": [8 + x[1], y[1], 8 + z[1]]}
        if turn:
            axis, angle, origin = turn
            element["rotation"] = {"angle": angle, "axis": axis, "origin": [8 + origin[0], origin[1], 8 + origin[2]]}
        if glow:
            element["light_emission"] = 15
        element["faces"] = {side: dict(face) for side in (only or SIDES)}
        self.groups[-1]["children"].append(len(self.elements))
        self.elements.append(element)

    def pair(self, name, x, y, z, texture, turn=None, only=None, **more):
        """右側の箱と、それを左右対称に写した左側の箱。"""
        self.box(name + "_r", x, y, z, texture, turn=turn, only=only, **more)
        if turn:
            axis, angle, origin = turn
            turn = (axis, angle if axis == "x" else -angle, (-origin[0], origin[1], origin[2]))
        if only:
            only = tuple(MIRRORED.get(side, side) for side in only)
        self.box(name + "_l", (-x[1], -x[0]), y, z, texture, turn=turn, only=only, **more)

    def ramp(self, name, x, start, end, thickness, texture, above=False, both=False, **more):
        """
        横から見て、(z, y) の [start] から [end] へ伸びる板。上の面がその線に沿い、厚みは線の下に付く。
        [above] なら、下の面が線に沿い、厚みは線の上に付く。[both] なら、左右対称にもう 1 枚作る。
        """
        (z0, y0), (z1, y1) = start, end
        length = math.hypot(z1 - z0, y1 - y0)
        # x 軸まわりの正の回転は、後ろ側を下げる。
        angle = -math.degrees(math.atan2(y1 - y0, z1 - z0))
        y = (y0, y0 + thickness) if above else (y0 - thickness, y0)
        add = self.pair if both else self.box
        add(name, x, y, (z0, z0 + length), texture, turn=("x", angle, (0, y0, z0)), **more)


def along(start, end, z):
    """(z, y) の [start] と [end] を結ぶ線の、[z] での高さ。"""
    (z0, y0), (z1, y1) = start, end
    return y0 + (y1 - y0) * (z - z0) / (z1 - z0)


def reaches(start, end, y):
    """(z, y) の [start] と [end] を結ぶ線が、高さ [y] になる z。"""
    (z0, y0), (z1, y1) = start, end
    return z0 + (z1 - z0) * (y - y0) / (y1 - y0)


def body_part():
    part = Part()
    paint = {"texture": "paint", "tint": 0}
    side = (TUB, HALF_WIDTH)
    floor = 1.6

    def hood(z):
        return along(HOOD_FRONT, COWL, z)

    part.group("front")
    part.ramp("hood", (-HALF_WIDTH, HALF_WIDTH), HOOD_FRONT, COWL, 1.0, **paint)
    part.ramp("hood_bulge", (-3.0, 3.0), (-18.5, hood(-18.5) + 0.25), (-7.5, hood(-7.5) + 0.25), 0.5, **paint)
    # 先端の上面は、ボンネットの前端と同じ高さにする。低いと、ボンネットとの間にすき間ができる。
    part.box("nose", (-9.3, 9.3), (LOWER, HOOD_FRONT[1]), (NOSE, HOOD_FRONT[0]), **paint)
    # ボンネットは斜めの板なので、その下に置く箱は、板の厚みの中に上面が収まる高さにする。
    front_arch = (AXLES[0] - ARCH, AXLES[0] + ARCH)
    part.pair("fender_front", side, (LOWER, 6.6), (HOOD_FRONT[0], front_arch[0]), **paint)
    part.pair("fender_front_top", side, (ARCH_TOP, 7.15), front_arch, **paint)
    part.pair("fender_front_rear", side, (LOWER, 7.7), (front_arch[1], FIREWALL), **paint)
    part.box("grille", (-4.6, 4.6), (2.9, 4.4), (NOSE - PROUD, NOSE + 0.05), "black")
    part.pair("intake", (5.5, 8.6), (2.9, 3.9), (NOSE - PROUD, NOSE + 0.05), "black")
    part.pair("headlight", HEADLIGHT[0], HEADLIGHT[1], (NOSE - PROUD, NOSE + 0.05), "lamp_head", only=FRONT_FACES)
    trim = HALF_WIDTH - INSET
    part.box("valance_front", (-trim, trim), (1.3, LOWER), (NOSE + INSET, front_arch[0]), "black")

    part.group("side")
    rear_arch = (AXLES[1] - ARCH, AXLES[1] + ARCH)
    # タイヤハウスの上の角を斜めに埋めて、四角い穴を丸く見せる。板の厚みは、角の頂点まで届く厚さにする。
    corner = ARCH_CORNER / math.sqrt(2) + 0.1
    for name, (front, rear) in (("arch_front", front_arch), ("arch_rear", rear_arch)):
        part.ramp(name + "_a", side, (front, ARCH_TOP - ARCH_CORNER), (front + ARCH_CORNER, ARCH_TOP), corner, above=True, both=True, **paint)
        part.ramp(name + "_b", side, (rear - ARCH_CORNER, ARCH_TOP), (rear, ARCH_TOP - ARCH_CORNER), corner, above=True, both=True, **paint)
    # ドアの前後の継ぎ目は、パネルの間のすき間にして、その奥に黒い板を置く。
    part.pair("door", (CABIN, HALF_WIDTH), (LOWER, BELT), (FIREWALL + SEAM, DOOR_REAR), **paint)
    part.pair("panel_rear", (CABIN, HALF_WIDTH), (LOWER, BELT), (DOOR_REAR + SEAM, rear_arch[0]), **paint)
    for name, z in (("seam_front", FIREWALL), ("seam_rear", DOOR_REAR)):
        part.pair(name, (CABIN, HALF_WIDTH - PROUD), (LOWER, BELT - PROUD), (z, z + SEAM), "black")
    part.pair("sill", (TUB, trim), (1.3, LOWER), (front_arch[1], rear_arch[0]), "black")
    part.pair("handle", (HALF_WIDTH, HALF_WIDTH + PROUD), (7.3, 7.6), (2.4, 3.6), "silver")
    part.pair("mirror", (HALF_WIDTH, 10.9), (8.5, 9.4), (-4.9, -4.1), **paint)
    part.pair("mirror_stalk", (GREENHOUSE, 9.7), (8.4, 8.7), (-4.8, -4.3), "black")

    part.group("rear")
    part.pair("fender_rear_top", side, (ARCH_TOP, BELT), rear_arch, **paint)
    part.pair("quarter", side, (LOWER, BELT), (rear_arch[1], TAIL), **paint)
    part.box("deck", (-TUB, TUB), (7.4, BELT), (rear_arch[1], TAIL), **paint)
    part.box("tail", (-TUB, TUB), (LOWER, 7.4), (20.0, TAIL), **paint)
    part.box("taillight", (-8.9, 8.9), TAILLIGHT, (TAIL - 0.05, TAIL + PROUD), "lamp_brake", only=REAR_FACES)
    part.box("valance_rear", (-trim, trim), (1.3, LOWER), (rear_arch[1], TAIL - INSET), "black")
    part.pair("exhaust", (3.2, 4.6), (1.6, 2.2), (TAIL - 0.5, TAIL + 0.2), "silver")

    part.group("cabin")
    part.box("roof", (-GREENHOUSE, GREENHOUSE), (ROOF - ROOF_THICKNESS, ROOF), (ROOF_FRONT[0], ROOF_REAR[0]), **paint)
    pillar = (PILLAR_INNER, GREENHOUSE)
    part.ramp("pillar_a", pillar, COWL, ROOF_FRONT, PILLAR_A, both=True, **paint)
    part.ramp("pillar_c", pillar, ROOF_REAR, DECK, PILLAR_C, both=True, **paint)
    part.pair("pillar_b", (PANE[0] - 0.05, PANE[1] + 0.05), (BELT, ROOF - ROOF_THICKNESS), PILLAR_B, "black")

    # タイヤハウスの奥に見える部分と床下は、塗装しない。
    part.group("underbody")
    part.box("tub_front", (-TUB, TUB), (floor, 6.8), (HOOD_FRONT[0], AXLES[0]), "black")
    part.box("tub_front_rear", (-TUB, TUB), (floor, 7.5), (AXLES[0], FIREWALL), "black")
    part.box("tub_rear", (-TUB, TUB), (floor, 7.4), (rear_arch[0], 20.0), "black")
    part.box("floor", (-CABIN, CABIN), (1.3, 1.9), (FIREWALL, rear_arch[0]), "black")

    # 運転している人の視界になるので、座席のまわりは空けておく。
    part.group("interior")
    part.box("firewall", (-CABIN, CABIN), (1.9, 8.2), (FIREWALL, COWL[0]), "black")
    part.box("dash", (-CABIN, CABIN), (6.4, 8.2), (COWL[0], -4.2), "dark")
    part.box("meter_hood", (2.6, 5.8), (8.2, 8.7), (-5.6, -4.4), "dark")
    part.box("console", (-0.9, 0.9), (1.9, 4.2), (-4.2, 6.0), "dark")
    part.box("bulkhead", (-CABIN, CABIN), (1.9, 7.6), (7.2, rear_arch[0]), "black")
    part.box("shelf", (-CABIN, CABIN), (7.6, 8.2), (7.2, DECK[0]), "dark")
    # ハンドルの軸。回るハンドルは、別のモデルにする（steering_part）。
    part.box("steering_column", (3.9, 4.5), (7.3, 7.9), (-4.6, -3.8), "dark", turn=("x", STEERING_TILT, STEERING))
    for name, centre in (("seat_r", 4.2), ("seat_l", -4.2)):
        part.box(name + "_cushion", (centre - 2.1, centre + 2.1), (1.9, 2.2), (0.2, 5.4), "seat")
        part.box(name + "_back", (centre - 2.0, centre + 2.0), (2.2, 8.8), (5.0, 6.0), "seat", turn=("x", 10.0, (centre, 2.2, 5.5)))
        part.box(name + "_headrest", (centre - 1.2, centre + 1.2), (9.0, 10.4), (6.4, 7.2), "seat")
    return part


def steering_part(centred=False):
    """
    ハンドル。4 本の棒で作った輪を、運転席（右）の正面に、手前へ倒して置く。
    [centred] なら、ハンドルの中心をモデルの中心 (8, 8, 8) に置く。プラグインが車体とは別に表示して回すための形。
    """
    part = Part()
    part.group("steering")
    x, y, z = (0.0, 8.0, 0.0) if centred else STEERING
    lean = ("x", STEERING_TILT, (x, y, z))
    part.box("steering_top", (x - 1.2, x + 1.2), (y + 0.8, y + 1.1), (z - 0.15, z + 0.15), "black", turn=lean)
    part.box("steering_bottom", (x - 1.2, x + 1.2), (y - 1.1, y - 0.8), (z - 0.15, z + 0.15), "black", turn=lean)
    part.box("steering_right", (x + 0.9, x + 1.2), (y - 0.8, y + 0.8), (z - 0.15, z + 0.15), "black", turn=lean)
    part.box("steering_left", (x - 1.2, x - 0.9), (y - 0.8, y + 0.8), (z - 0.15, z + 0.15), "black", turn=lean)
    part.box("steering_spoke", (x - 0.9, x + 0.9), (y - 0.15, y + 0.15), (z - 0.1, z + 0.1), "silver", turn=lean)
    return part


def glass_part():
    """窓。横の窓の斜めの縁は階段状にして、その段を柱の太さの中に隠す。"""
    part = Part()
    part.group("glass")
    inner = (-PILLAR_INNER, PILLAR_INNER)
    lower = lambda point: (point[0], point[1] - 0.1)  # noqa: E731
    part.ramp("windshield", inner, lower(COWL), lower(ROOF_FRONT), 0.15, "glass")
    part.ramp("rear_window", inner, lower(ROOF_REAR), lower(DECK), 0.15, "glass")

    ceiling = ROOF - ROOF_THICKNESS
    front = reaches(COWL, ROOF_FRONT, ceiling)
    rear = reaches(ROOF_REAR, DECK, ceiling)
    # 窓を分ける柱とは重ねない。柱の前と後ろで、ガラスを分ける。
    part.pair("side_door", PANE, (BELT, ceiling), (front, PILLAR_B[0]), "glass")
    part.pair("side_quarter", PANE, (BELT, ceiling), (PILLAR_B[1], rear), "glass")
    # 段の上端が柱の上の面より下、段の角が柱の下の面より上にあれば、段は柱に隠れる。
    # 段の数は、それを満たせる最小の数。
    steps = 3
    for name, line, low, high, below in (("side_front", (COWL, ROOF_FRONT), COWL[0], front, 0.12), ("side_rear", (ROOF_REAR, DECK), DECK[0], rear, 0.2)):
        for step in range(steps):
            z0 = low + (high - low) * step / steps
            z1 = low + (high - low) * (step + 1) / steps
            part.pair(f"{name}_{step}", PANE, (BELT, along(*line, z0) - below), (min(z0, z1), max(z0, z1)), "glass")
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


def wheel_part():
    """
    モデルの中心 (8, 8, 8) に置いた、タイヤ 1 本だけのモデル。
    リムを両側に付けてあるので、1 つのモデルを車の左右どちらにも使える。
    """
    part = Part()
    part.group("wheel")
    tyre(part, "wheel", (-WHEEL_WIDTH / 2, WHEEL_WIDTH / 2), (8.0, 0.0), ["west", "east"])
    return part


def aero_part(style):
    part = Part()
    paint = {"texture": "paint", "tint": 0}
    doors = (AXLES[0] + ARCH + 0.2, AXLES[1] - ARCH - 0.2)
    if style == "street":
        part.group("lip")
        part.box("lip", (-9.5, 9.5), (0.9, 1.4), (NOSE - 0.9, -19.6), **paint)
        part.group("skirts")
        part.pair("skirt", (HALF_WIDTH - INSET, 9.95), (1.1, LOWER), doors, **paint)
        part.group("spoiler")
        part.ramp("ducktail", (-9.0, 9.0), (19.2, BELT + 0.1), (21.6, 9.6), 0.5, **paint)
    elif style == "sport":
        part.group("lip")
        part.box("lip", (-9.7, 9.7), (0.8, 1.3), (NOSE - 1.2, -19.6), "black")
        part.pair("lip_fence", (9.4, 9.7), (1.3, 2.6), (NOSE - 0.6, -20.0), "black")
        part.group("skirts")
        part.pair("skirt", (HALF_WIDTH - INSET, 10.0), (0.9, LOWER), doors, "black")
        part.group("wing")
        part.pair("wing_stay", (5.0, 5.5), (BELT, 10.2), (18.9, 20.3), "black")
        part.ramp("wing_blade", (-9.0, 9.0), (18.2, 10.5), (21.4, 10.9), 0.4, **paint)
        part.group("diffuser")
        for index, x in enumerate((-5.0, -1.7, 1.7, 5.0)):
            part.box(f"fin_{index}", (x - 0.15, x + 0.15), (0.9, 2.4), (19.6, TAIL + 0.6), "black")
    else:
        part.group("splitter")
        part.box("splitter", (-10.0, 10.0), (0.7, 1.1), (NOSE - 2.0, -19.0), "black")
        for index, y in enumerate((3.0, 4.4)):
            part.pair(f"canard_{index}", (HALF_WIDTH, 10.5), (y, y + 0.25), (-20.6, -18.6), "black", turn=("x", -18.0, (0, y, -20.6)))
        part.group("skirts")
        part.pair("skirt", (HALF_WIDTH - INSET, 10.2), (0.8, LOWER), doors, "black")
        part.group("wing")
        part.pair("wing_stay", (4.4, 4.9), (BELT, 13.1), (18.8, 20.4), "black")
        part.ramp("wing_blade", (-10.0, 10.0), (18.0, 13.2), (22.0, 13.8), 0.45, **paint)
        part.pair("wing_endplate", (10.0, 10.3), (11.9, 14.6), (17.7, 22.4), "black")
        part.group("diffuser")
        part.box("diffuser", (-7.5, 7.5), (0.8, 1.3), (19.0, TAIL + 1.0), "black")
        for index, x in enumerate((-6.0, -3.0, 0.0, 3.0, 6.0)):
            part.box(f"fin_{index}", (x - 0.15, x + 0.15), (1.3, 2.6), (19.4, TAIL + 1.0), "black")
    return part


def lamp_part(lamp):
    """点灯したランプ。車体の消えたランプをひと回り大きく覆う箱にして、消えたランプのどの面とも重ならないようにする。"""
    part = Part()
    part.group(f"lamp_{lamp}")
    grow = 0.1
    if lamp == "brake":
        part.box("taillight", (-8.9 - grow, 8.9 + grow), (TAILLIGHT[0] - grow, TAILLIGHT[1] + grow), (TAIL, TAIL + PROUD * 2), "lamp", glow=True, only=REAR_FACES)
    else:
        (x0, x1), (y0, y1) = HEADLIGHT
        part.pair("headlight", (x0 - grow, x1 + grow), (y0 - grow, y1 + grow), (NOSE - PROUD * 2, NOSE), "lamp", glow=True, only=FRONT_FACES)
    return part


# --- テクスチャ -------------------------------------------------------------------------------

# Man10 のリソースパックに共通で入っている、1 色のテクスチャ（textures/man10/common/<名前>.png）と、その色。
# Man10 のリソースパックでは、1 色のテクスチャは車ごとに足さず、ここから選ぶ決まりになっている。
COMMON = "man10/common"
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


# --- 書き出し ---------------------------------------------------------------------------------

def tidy(value):
    if isinstance(value, float):
        return round(value, 4)
    if isinstance(value, list):
        return [tidy(v) for v in value]
    if isinstance(value, dict):
        return {k: tidy(v) for k, v in value.items()}
    return value


def write_json(path, value):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as out:
        json.dump(value, out, indent=2, ensure_ascii=False)
        out.write("\n")


def write_model(path, model):
    """インデント付きの json.dump と同じだが、要素とグループは 1 つずつ 1 行に書く。"""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    model = tidy(model)
    listed = {key: model.pop(key) for key in ("elements", "groups") if key in model}
    text = json.dumps(model, indent=2, ensure_ascii=False)
    # 数を並べただけの配列（display の回転や倍率）は 1 行にまとめる。
    text = re.sub(r"\[\s+([^\[\]{}]*?)\s+\]", lambda found: "[" + ", ".join(v.strip() for v in found.group(1).split(",")) + "]", text)
    for key, entries in listed.items():
        lines = ",\n".join("    " + json.dumps(entry, separators=(", ", ": ")) for entry in entries)
        text = text[:-2] + f',\n  "{key}": [\n' + lines + "\n  ]\n}"
    with open(path, "w") as out:
        out.write(text + "\n")


def colour(slot):
    """色の枠 [slot] の色を、アイテムから読む tint。"""
    index, default = slot
    return {"type": "minecraft:custom_model_data", "index": index, "default": default}


def shown(model, *tints):
    """モデル 1 つ。[tints] の n 番目が、そのモデルの tintindex n の面の色になる。"""
    return {"type": "minecraft:model", "model": model, "tints": list(tints)} if tints else {"type": "minecraft:model", "model": model}


def chosen(index, cases, fallback={"type": "minecraft:empty"}):
    """custom_model_data.strings の [index] 番目の文字列で、[cases] のどれかを選ぶ。"""
    return {
        "type": "minecraft:select",
        "property": "minecraft:custom_model_data",
        "index": index,
        "cases": [{"when": when, "model": model} for when, model in cases],
        "fallback": fallback,
    }


flagged = registration.flagged


def main():
    pack = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "sample"))
    assets = os.path.join(pack, "assets", "minecraft")
    # 前に作ったファイルが残らないよう、作り直す。
    shutil.rmtree(os.path.join(pack, "assets"), ignore_errors=True)
    models = os.path.join(assets, "models", registration.CATEGORY, CAR)
    textures = os.path.join(assets, "textures", registration.CATEGORY, CAR)
    os.makedirs(textures)
    # モデルの中から、ほかのモデルやテクスチャを指すときの名前。
    ref = f"{registration.CATEGORY}/{CAR}"

    def texture(name):
        return f"{COMMON}/{SHARED[name]}" if name in SHARED else f"{ref}/{name}"

    write_json(os.path.join(pack, "pack.mcmeta"), {"pack": {"pack_format": 64, "description": "Man10Vehicle sample car"}})
    write_json(os.path.join(assets, "atlases", "blocks.json"), registration.ATLAS)

    for name, value in SOLIDS.items():
        solid(os.path.join(textures, name + ".png"), value)
    # 共通のテクスチャは、Man10 のリソースパックには初めから入っている。このパックだけでも見えるよう、使う分を入れておく。
    os.makedirs(os.path.join(assets, "textures", *COMMON.split("/")))
    for name in sorted(set(SHARED.values())):
        solid(os.path.join(assets, "textures", *COMMON.split("/"), name + ".png"), COMMON_COLOURS[name])
    for rim in RIMS:
        rim_texture(os.path.join(textures, f"rim_{rim}.png"), rim)

    def part(file, built, textures_used):
        """車のパーツを 1 つ書き出し、アイテムモデル定義から参照するときの名前を返す。"""
        model = {"format_version": FORMAT_VERSION, "parent": f"{ref}/base", "textures": {key: texture(value) for key, value in textures_used.items()}}
        model["elements"] = built.elements
        model["groups"] = built.groups
        write_model(os.path.join(models, file + ".json"), model)
        return f"minecraft:{ref}/{file}"

    def variant(of, file, textures_used):
        """別のパーツのテクスチャだけを差し替えたパーツを書き出す。"""
        write_model(os.path.join(models, file + ".json"), {"parent": f"{ref}/{of}", "textures": {key: texture(value) for key, value in textures_used.items()}})
        return f"minecraft:{ref}/{file}"

    # 全パーツの親。画面のスロット・手・地面・額縁での見え方だけを決める。ワールドに出た車の大きさには関わらない。
    length, width = TAIL - NOSE, HALF_WIDTH * 2
    write_model(os.path.join(models, "base.json"), {"display": registration.display(width, length, ROOF)})

    body = body_part()
    body_textures = {key: key for key in ("paint", "black", "dark", "silver", "seat", "lamp_head", "lamp_brake")}
    parts = [shown(part("body", body, dict(body_textures, particle="paint")), colour(BODY_COLOUR))]

    # ホイール。最初の種類のモデルに形を持たせ、残りの種類は、そのリムの絵だけを差し替える。
    def rimmed(shape, built):
        part(f"{shape}_{RIMS[0]}", built, {"tire": "tire", "rim": f"rim_{RIMS[0]}"})
        for rim in RIMS[1:]:
            variant(f"{shape}_{RIMS[0]}", f"{shape}_{rim}", {"rim": f"rim_{rim}"})
        each = [(rim, shown(f"minecraft:{ref}/{shape}_{rim}", colour(RIM_COLOUR))) for rim in RIMS]
        return chosen(RIM_OPTION, each[1:], each[0][1])

    # プラグインがタイヤを車体とは別に表示している間は、車体の側のタイヤを外す。
    parts.append(flagged(WHEELS_APART, {"type": "minecraft:empty"}, rimmed("wheels", wheels_part())))
    wheel = rimmed("wheel", wheel_part())

    parts.append(chosen(AERO_OPTION, [
        (aero, shown(part(f"aero_{aero}", aero_part(aero), {"paint": "paint", "black": "black"}), colour(BODY_COLOUR))) for aero in AEROS
    ]))

    for flag, lamp in ((BRAKING, "brake"), (HEADLIGHTS, "head")):
        parts.append(flagged(flag, shown(part(f"lamp_{lamp}", lamp_part(lamp), {"lamp": f"lamp_{lamp}_on"}))))

    glass = glass_part()
    # ハンドルは、車体の中の位置に置いたものと、プラグインが別に表示して回すものの 2 つを作る。
    steering_textures = {"black": "black", "silver": "silver"}
    steering = (
        shown(part("steering", steering_part(), steering_textures)),
        shown(part("steering_turn", steering_part(centred=True), steering_textures)),
    )

    # 金のシャベルの、この車種の番号に登録する。
    car = registration.car(parts, shown(part("glass", glass, {"glass": "glass"})), steering, wheel)
    write_json(os.path.join(assets, "items", registration.ITEM + ".json"), registration.definition({NUMBER: car}))

    # config.yml に書く値。scale が 1.6 のとき、モデルの 1 単位は 0.1 ブロック。
    unit = 1.6 / 16
    print(f"{CAR}: body {len(body.elements)} elements, glass {len(glass.elements)}")
    print(f"  size: width {round(width * unit, 2)}, length {round(length * unit, 2)}, height {round(ROOF * unit, 2)}")
    print(f"  wheels: radius {round(WHEEL_RADIUS * unit, 2)}, right {round((WHEEL_OUTER - WHEEL_WIDTH / 2) * unit, 2)}, forward {[round(-z * unit, 2) for z in AXLES]}")
    print(f"  steering: right {round(STEERING[0] * unit, 2)}, up {round(STEERING[1] * unit, 2)}, forward {round(-STEERING[2] * unit, 2)}, tilt {STEERING_TILT}")


if __name__ == "__main__":
    main()

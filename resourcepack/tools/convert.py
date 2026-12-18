#!/usr/bin/env python3
"""Man10 のリソースパックにある車のモデルから、../pack のサンプルのリソースパックを作る。

usage: convert.py <checkout of man10_resource_pack>

元のモデルはどれも 1 つのかたまりで、色も 1 色に決まっている。これを、プラグインがアイテムの
コンポーネントで変えられる部品に分ける。

  body      タイヤ以外のすべて。塗装する面には白いテクスチャと tintindex（色の枠ごとに 1 つ）を付け、
            custom_model_data.colors の色で塗られるようにする。
  glass     窓。乗っている人から外が見えるよう、透けるテクスチャにする。
  pattern   塗装する要素を、ほんの少し大きくしてもう一度並べたもの。テクスチャは横・上・前・後ろからの
            投影で貼る。模様の 1 つ 1 つがこのパーツ用のテクスチャで、模様のない所は透明。
  wheels    元のタイヤの位置に作り直したタイヤ。タイヤのゴム部分と、その外側に付けた、リムのテクスチャを貼る板。
  wheel     そのタイヤ 1 本だけを単独のアイテムにしたもの。プラグインが車体とは別に表示して回転させる。
  wing      指定した車だけ。2 種類のリアウイング。パーツを選べる例として用意している。
  guard     指定した車だけ。グリルの前に付ける、棒を組んだグリルガード。
  neon      車の下の光。最大の明るさで描き、塗装と同じように色付けする。
  beacon    屋根の上の回転灯。点滅するアニメーションのテクスチャを使う。
  sticker   車の左右に貼る板。テクスチャ自体の色で絵を表示する。
  lamps     ブレーキランプとヘッドライトを、最大の明るさでもう一度描いたもの。プラグインが点灯を指示したときに表示する。
  plate     前後のナンバープレートと、その上の桁ごとに、渡された数字を表示するパーツ。

あわせて、それらをまとめるアイテムモデル定義も書き出す。車が y = 0 に立ち、中心が x = 8, z = 8、
前が北を向くように全体を移動する。プラグインはこの置き方を前提にしている。
"""
import json
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import png  # noqa: E402

NAMESPACE = "man10vehicle"

# 模様を塗装面からどれだけ浮かせるか。モデルの単位（拡大前で 1 ブロックの 1/16）。
PATTERN_GAP = 0.04

# リムの板をタイヤのゴム部分からどれだけ浮かせるか。
RIM_GAP = 0.12

PATTERN_SIZE = 128
RIM_SIZE = 32

# 模様のテクスチャの中で、車を各方向から見た図が占める場所。ピクセル単位の 左, 上, 幅, 高さ。
TOP = (0, 0, 64, 128)
SIDE = (64, 0, 64, 32)
FRONT = (64, 32, 32, 32)
REAR = (96, 32, 32, 32)

CARS = {
    "chiron": {
        "source": "chiron",
        # 元のモデルでのタイヤの中心 (z, y)、作り直すタイヤの半径、元のタイヤが中心からどこまで広がっているか、
        # 左右のタイヤの外側の面の x。
        "wheels": {"centres": [(-5.8, 2.4), (22.5, 2.4)], "radius": 2.7, "reach": 2.95, "outer": (-2.39, 18.39), "width": 1.3},
        # 色の枠を、アイテムが色を受け取る順に並べたもの。値は、塗られていないときの色。
        "colours": {"body": 0x6495ED, "sub": 0x222222, "pattern": 0xFFFFFF, "rim": 0xC0C0C0, "trim": 0xFFFFFF, "neon": 0x14B4AA},
        # 車体のどこを塗装するか。色の枠、塗り替える元のテクスチャ、車のどの位置か、
        # その上に模様を重ねるかどうか。
        "paint": [
            ("body", "man10/common/cornflowerblue", lambda x, y, z: True, True),
            ("sub", "man10/common/gray13", lambda x, y, z: z >= -1.5, True),
            ("trim", "man10/common/gray0", lambda x, y, z: True, False),
        ],
        # 窓のテクスチャと、車のどの位置か（ヘッドライトも同じテクスチャ）。
        "glass": ("man10/common/gray10", lambda x, y, z: y > 6),
        # ランプのテクスチャ、車のどの位置か、消灯時にテクスチャの明るさをどれだけ残すか。
        # 点灯時は、その上に最大の明るさで重ねて描く。
        "lamps": {
            "brake": ("man10/common/red", lambda x, y, z: True, 0.55),
            "head": ("man10/common/gray10", lambda x, y, z: y <= 6, 1.0),
        },
        # 選べるパーツを、アイテムが strings を受け取る順に並べたもの。
        "options": ["pattern", "wheels", "wing", "window", "neon", "beacon", "sticker"],
    },
    "cybertruck": {
        "source": "cybertruck",
        "wheels": {"centres": [(-1.0, 5.5), (22.0, 5.5)], "radius": 3.19, "reach": 2.9, "outer": (-1.0, 17.0), "width": 1.5},
        "colours": {"body": 0x888888, "pattern": 0x222222, "rim": 0xC0C0C0, "trim": 0x222222, "neon": 0x14B4AA},
        "paint": [
            ("body", "man10/common/gray7", lambda x, y, z: True, True),
            ("trim", "man10/common/gray13", lambda x, y, z: True, False),
        ],
        "glass": ("man10/common/gray11", lambda x, y, z: True),
        "lamps": {
            "brake": ("man10/common/red", lambda x, y, z: True, 0.55),
            "head": ("man10/common/gray0", lambda x, y, z: True, 0.6),
        },
        "options": ["pattern", "wheels", "window", "neon", "beacon", "sticker", "guard"],
    },
}

PATTERNS = ["stripe", "flame", "checker"]
RIMS = ["standard", "sport", "dish"]
WINDOWS = ["clear", "smoke", "dark"]
WINGS = ["sport", "gt"]
STICKERS = ["number", "star"]
BEACONS = {"red": 0xFF2A2A, "blue": 0x2A6BFF, "amber": 0xFFB000}

# タイヤを車体とは別に表示するとき、プラグインが車体に立てるフラグ。ランプとニトロのフラグの次の番号。
WHEELS_APART = 3

# ニトロの噴射中に地面に落ちる光の色と、噴射口が後端の中心からどれだけ離れているか。
NITRO_GLOW = 0x4FA8FF
NOZZLE_OFFSET = 4.3


# --- 幾何計算 ---------------------------------------------------------------------------------

def rotated(point, rotation):
    if not rotation or not rotation.get("angle"):
        return list(point)
    angle = math.radians(rotation["angle"])
    origin = rotation["origin"]
    p = [point[i] - origin[i] for i in range(3)]
    c, s = math.cos(angle), math.sin(angle)
    if rotation["axis"] == "x":
        p = [p[0], p[1] * c - p[2] * s, p[1] * s + p[2] * c]
    elif rotation["axis"] == "y":
        p = [p[0] * c + p[2] * s, p[1], -p[0] * s + p[2] * c]
    else:
        p = [p[0] * c - p[1] * s, p[0] * s + p[1] * c, p[2]]
    return [p[i] + origin[i] for i in range(3)]


def corners(element):
    lo, hi = element["from"], element["to"]
    return [
        rotated([hi[0] if i & 1 else lo[0], hi[1] if i & 2 else lo[1], hi[2] if i & 4 else lo[2]], element.get("rotation"))
        for i in range(8)
    ]


def bounds(elements):
    points = [p for e in elements for p in corners(e)]
    return [min(p[i] for p in points) for i in range(3)], [max(p[i] for p in points) for i in range(3)]


def middle(element):
    return [(element["from"][i] + element["to"][i]) / 2 for i in range(3)]


def moved(element, by):
    out = dict(element)
    out["from"] = [element["from"][i] + by[i] for i in range(3)]
    out["to"] = [element["to"][i] + by[i] for i in range(3)]
    if element.get("rotation"):
        out["rotation"] = dict(element["rotation"], origin=[element["rotation"]["origin"][i] + by[i] for i in range(3)])
    return out


def texture_of(model, element):
    """要素の面のうち、いちばん多くの面が使っているテクスチャをパスで返す。"""
    count = {}
    for face in element["faces"].values():
        count[face["texture"]] = count.get(face["texture"], 0) + 1
    key = max(count, key=count.get)
    return model["textures"][key[1:]]


def is_wheel(model, element, spec, body):
    """要素が元のモデルのタイヤの一部かどうか。車軸の近くにあり、横の端に出ていて、[body] のテクスチャでないものがタイヤ。"""
    lo = min(element["from"][0], element["to"][0])
    hi = max(element["from"][0], element["to"][0])
    if not (hi < 1.5 or lo > 14.5) or texture_of(model, element) == body:
        return False
    at = middle(element)
    return any(math.hypot(at[2] - z, at[1] - y) <= spec["reach"] for z, y in spec["centres"])


def box(lo, hi, faces, rotation=None):
    element = {"from": [min(lo[i], hi[i]) for i in range(3)], "to": [max(lo[i], hi[i]) for i in range(3)]}
    if rotation:
        element["rotation"] = rotation
    element["faces"] = faces
    return element


def all_faces(texture, tint=None):
    face = {"uv": [0, 0, 16, 16], "texture": texture}
    if tint is not None:
        face["tintindex"] = tint
    return {name: dict(face) for name in ("north", "east", "south", "west", "up", "down")}


# --- パーツ -----------------------------------------------------------------------------------

def glass_part(elements):
    """窓。すべての面を窓のテクスチャにする。"""
    return [dict(e, faces={name: {"uv": [0, 0, 16, 16], "texture": "#glass"} for name in e["faces"]}) for e in elements]


def body_part(model, elements, paint):
    """
    要素の塗装する面を白くして色付けしたものを返す。tintindex には、その面に当たる [paint] の項目の
    リスト内での番号を使う。あわせて、このパーツが使うテクスチャ、どの要素をどの項目で塗装したか、
    そのまま残したテクスチャも返す。
    """
    textures = {"paint": f"{NAMESPACE}:item/vehicle/paint", "particle": f"{NAMESPACE}:item/vehicle/paint"}
    keys = {}
    out = []
    painted = []
    for element in elements:
        path = texture_of(model, element)
        entry = next((i for i, (_, texture, where, _) in enumerate(paint) if texture == path and where(*middle(element))), None)
        faces = {}
        for name, face in element["faces"].items():
            source = model["textures"][face["texture"][1:]]
            kept = {k: v for k, v in face.items() if k in ("uv", "rotation")}
            if entry is not None and source == path:
                kept["texture"] = "#paint"
                kept["tintindex"] = entry
            else:
                key = keys.setdefault(source, os.path.basename(source))
                textures[key] = f"{NAMESPACE}:item/vehicle/{key}"
                kept["texture"] = "#" + key
            faces[name] = kept
        out.append(dict(element, faces=faces))
        if entry is not None:
            painted.append((element, entry))
    return out, textures, painted, keys


def reach(elements, axis, sign, at):
    """
    ほかの 2 軸の座標を [at] に合わせた所で、車が [axis] 方向にどこまで達しているかを返す。
    [sign] が正なら大きい側の端を見る。そこに車の何もなければ None。
    """
    best = None
    for element in elements:
        lo, hi = bounds([element])
        if all(i == axis or lo[i] - 0.05 <= at[i] <= hi[i] + 0.05 for i in range(3)):
            edge = hi[axis] if sign > 0 else lo[axis]
            if best is None or (edge > best if sign > 0 else edge < best):
                best = edge
    return best


NORMALS = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0)}

# 面を覆っているとみなすには、その面からどれだけ先まで出ている必要があるか。これより少ない差なら、2 つの面はほぼ同じ位置に並んでいるとみなす。
COVER = 0.3


def unrotated(vector, rotation):
    """方向を表す [vector] を、要素を回転させる前の座標系に直して返す。"""
    if not rotation or not rotation.get("angle"):
        return list(vector)
    return rotated(vector, {"angle": -rotation["angle"], "axis": rotation["axis"], "origin": [0, 0, 0]})


def covers(element, point, direction):
    """[direction] の側から [point] を見たとき、[element] がその手前にかぶさっているかどうか。"""
    rotation = element.get("rotation")
    if rotation and rotation.get("angle"):
        back = {"angle": -rotation["angle"], "axis": rotation["axis"], "origin": rotation["origin"]}
        point = rotated(point, back)
        direction = unrotated(direction, rotation)
    # 点から伸ばした光線が箱に入ってから出ていき、しかも出ていく位置が点から十分先であること。
    enter, leave = 0.0, 1e9
    for axis in range(3):
        lo, hi = element["from"][axis], element["to"][axis]
        if abs(direction[axis]) < 1e-9:
            if not lo <= point[axis] <= hi:
                return False
            continue
        a = (lo - point[axis]) / direction[axis]
        b = (hi - point[axis]) / direction[axis]
        enter = max(enter, min(a, b))
        leave = min(leave, max(a, b))
    return enter < leave and leave > COVER


def exposed(element, name, others):
    """[element] の面 [name] が車の外から見えるかどうか。面上のどこか 1 か所でも、それより外側に何もなければ見える。"""
    normal = NORMALS[name]
    lo, hi = element["from"], element["to"]
    direction = rotated(list(normal), dict(element["rotation"], origin=[0, 0, 0])) if element.get("rotation") else list(normal)
    for u in (0.5, 0.2, 0.8):
        for v in (0.5, 0.2, 0.8):
            share = [u, v]
            at = []
            for axis in range(3):
                if normal[axis]:
                    at.append(hi[axis] if normal[axis] > 0 else lo[axis])
                else:
                    at.append(lo[axis] + (hi[axis] - lo[axis]) * share.pop(0))
            point = rotated(at, element.get("rotation"))
            near = [
                box for box, (low, high) in others
                if box is not element and all(
                    low[a] - 0.01 <= point[a] <= high[a] + 0.01 if not normal[a]
                    else (high[a] > point[a] + COVER if normal[a] > 0 else low[a] < point[a] - COVER)
                    for a in range(3)
                )
            ]
            if not any(covers(box, point, direction) for box in near):
                return True
    return False


def pattern_part(painted, solid):
    """
    塗装した要素を少し大きくしたもの。各面には、模様のテクスチャの中でその面に当たる場所を貼る。
    [solid]（車のうち透けない部分すべて）に隠れる面は省く。模様は外側にだけあるものなので。
    """
    others = [(e, bounds([e])) for e in solid]
    lo, hi = bounds(painted)
    span = [hi[i] - lo[i] for i in range(3)]

    def along(at):
        return (
            (at[0] - lo[0]) / span[0],  # 車の幅方向。左端から
            (at[1] - lo[1]) / span[1],  # 上方向
            (at[2] - lo[2]) / span[2],  # 車の長さ方向。前端から
        )

    def uv(region, u, v, half_u, half_v, flip):
        """[region] の中で (u, v) を中心とする長方形を、テクスチャの単位で返す。u, v はどちらも 0〜1。"""
        left, top, width, height = region
        u0 = min(max(u - half_u, 0.0), 1.0)
        u1 = min(max(u + half_u, 0.0), 1.0)
        v0 = min(max(v - half_v, 0.0), 1.0)
        v1 = min(max(v + half_v, 0.0), 1.0)
        # 領域の端には寄せない。端では隣の図がにじんで入り込むため。
        scale = 16.0 / PATTERN_SIZE
        a = (left + 0.05 + u0 * (width - 0.1)) * scale
        b = (left + 0.05 + u1 * (width - 0.1)) * scale
        c = (top + 0.05 + v0 * (height - 0.1)) * scale
        d = (top + 0.05 + v1 * (height - 0.1)) * scale
        return [round(b if flip else a, 4), round(c, 4), round(a if flip else b, 4), round(d, 4)]

    out = []
    for element in painted:
        size = [element["to"][i] - element["from"][i] for i in range(3)]
        centre = middle(element)
        faces = {}
        for name in element["faces"]:
            if name == "down" or not exposed(element, name, others):
                continue
            # 要素の回転も反映した、面の中心の実際の位置。
            offset = NORMALS[name]
            at = rotated([centre[i] + offset[i] * size[i] / 2 for i in range(3)], element.get("rotation"))
            across, up, length = along(at)
            hx, hy, hz = (size[i] / span[i] / 2 for i in range(3))
            if name == "up":
                rect = uv(TOP, across, length, hx, hz, False)
            elif name == "west":
                rect = uv(SIDE, length, 1 - up, hz, hy, False)
            elif name == "east":
                rect = uv(SIDE, length, 1 - up, hz, hy, True)
            elif name == "north":
                rect = uv(FRONT, across, 1 - up, hx, hy, True)
            else:
                rect = uv(REAR, across, 1 - up, hx, hy, False)
            faces[name] = {"uv": rect, "texture": "#pattern", "tintindex": 0}
        if not faces:
            continue
        grown = dict(element, faces=faces)
        grown["from"] = [element["from"][i] - PATTERN_GAP for i in range(3)]
        grown["to"] = [element["to"][i] + PATTERN_GAP for i in range(3)]
        out.append(grown)
    return out


def wheel(x0, x1, cy, cz, radius, plates):
    """
    x 方向の車軸に付いた、[x0] から [x1] までのタイヤ 1 本。16 角形のタイヤのゴム部分と、
    [plates] で指定した側（west・east）ごとに、リムのテクスチャを貼る板を付ける。
    """
    long = radius * math.cos(math.pi / 16)
    short = radius * math.sin(math.pi / 16)
    rim = radius * 0.8
    lo, hi = min(x0, x1), max(x0, x1)
    origin = [round((lo + hi) / 2, 4), round(cy, 4), round(cz, 4)]
    out = []
    for angle in (0, 22.5, 45, -22.5, -45):
        rotation = {"angle": angle, "axis": "x", "origin": origin} if angle else None
        out.append(box([lo, cy - short, cz - long], [hi, cy + short, cz + long], all_faces("#tire"), rotation))
    for angle in (0, 22.5, -22.5):
        rotation = {"angle": angle, "axis": "x", "origin": origin} if angle else None
        out.append(box([lo, cy - long, cz - short], [hi, cy + long, cz + short], all_faces("#tire"), rotation))
    for face in plates:
        at = lo if face == "west" else hi
        beyond = at - RIM_GAP if face == "west" else at + RIM_GAP
        out.append(box([beyond, cy - rim, cz - rim], [at, cy + rim, cz + rim], {face: {"uv": [0, 0, 16, 16], "texture": "#rim", "tintindex": 0}}))
    return out


def wheel_part(spec, shift):
    """車に付いた位置にある 4 本のタイヤ。どれも外側にリムがある。"""
    out = []
    for z, y in spec["centres"]:
        for side, outer in enumerate(spec["outer"]):
            x0 = outer + shift[0]
            x1 = x0 + (spec["width"] if side == 0 else -spec["width"])
            out += wheel(x0, x1, y + shift[1], z + shift[2], spec["radius"], ["west" if side == 0 else "east"])
    return out


def lone_wheel(spec):
    """
    モデルの中心に置いた、タイヤ 1 本だけのモデル。プラグインが車体とは別に表示して回転させる。
    リムを両側に付けてあるので、1 つのモデルで車の左右どちらにも使える。
    """
    half = spec["width"] / 2
    return wheel(8 - half, 8 + half, 8, 8, spec["radius"], ["west", "east"])


def glowing(element):
    """[element] を、周りの明るさにかかわらず最大の明るさで描くようにしたもの。"""
    return dict(element, light_emission=15)


def lamp_part(elements):
    """ランプである [elements] を、ほんの少し大きくしてもう一度並べたもの。点灯時に元のランプの上に重ねて描く。"""
    out = []
    for element in elements:
        lit = dict(element, faces={name: {"uv": [0, 0, 16, 16], "texture": "#lamp"} for name in element["faces"]})
        lit["from"] = [v - 0.03 for v in element["from"]]
        lit["to"] = [v + 0.03 for v in element["to"]]
        out.append(glowing(lit))
    return out


def wing_part(elements, style):
    """後端の上に付けるリアウイング。2 本の支柱、翼、その両端の板からなる。GT のほうが高く、幅も広い。"""
    lo, hi = bounds(elements)
    tail = [e for e in elements if middle(e)[2] > hi[2] - 4]
    deck = bounds(tail)[1][1]
    paint = all_faces("#paint", 0)
    if style == "sport":
        z0, z1, top, half, plate = hi[2] - 4.6, hi[2] - 0.6, deck + 3.0, 7.6, 1.3
    else:
        z0, z1, top, half, plate = hi[2] - 5.6, hi[2] - 0.4, deck + 5.0, 9.6, 2.4
    out = [
        box([4.0, deck - 0.6, z0 + 1.6], [4.6, top, z0 + 3.0], paint),
        box([11.4, deck - 0.6, z0 + 1.6], [12.0, top, z0 + 3.0], paint),
        box([8 - half, top, z0], [8 + half, top + 0.45, z1], paint),
        box([8 - half - 0.4, top - 0.9, z0 - 0.2], [8 - half, top + plate, z1 + 0.2], paint),
        box([8 + half, top - 0.9, z0 - 0.2], [8 + half + 0.4, top + plate, z1 + 0.2], paint),
    ]
    if style == "gt":
        # 翼の後ろの縁に沿って付けるリップ。
        out.append(box([8 - half, top + 0.45, z1 - 0.5], [8 + half, top + 1.1, z1], paint))
    return out


def guard_part(elements):
    """グリルの前に付ける、棒を組んだグリルガード。ナンバープレートの左右に支柱を 1 本ずつ、上下に横棒を 1 本ずつ付ける。"""
    lo, hi = bounds(elements)
    front = lo[2]
    (plate, _), _ = plate_places(elements)
    under, over = plate - PLATE[1] / 2 - 0.3, plate + PLATE[1] / 2 + 0.3
    post = PLATE[0] / 2 + 0.2
    paint = all_faces("#paint", 0)
    return [
        box([8 - post - 0.7, under - 1.6, front - 0.9], [8 - post, over + 3.2, front - 0.3], paint),
        box([8 + post, under - 1.6, front - 0.9], [8 + post + 0.7, over + 3.2, front - 0.3], paint),
        box([3.2, under - 0.7, front - 1.0], [12.8, under, front - 0.4], paint),
        box([3.2, over + 1.6, front - 1.0], [12.8, over + 2.3, front - 0.4], paint),
    ]


def neon_part(elements, axles):
    """車の下の光。左右のサイドシルの下に 1 本ずつ光る棒を付け、地面には車体からはみ出す光の板を敷く。"""
    lo, hi = bounds(elements)
    bar = all_faces("#paint", 0)
    # モデルは -16〜32 の範囲にしか置けず、長い車はその範囲をほぼ使い切っている。
    sheet = box(
        [max(lo[0] - 4, -16), 0.1, max(lo[2] - 4, -16)],
        [min(hi[0] + 4, 32), 0.12, min(hi[2] + 4, 32)],
        {"up": {"uv": [0, 0, 16, 16], "texture": "#glow", "tintindex": 0}},
    )
    front, rear = min(axles), max(axles)
    return [glowing(e) for e in (
        sheet,
        box([lo[0] + 2.2, 0.35, front + 3], [lo[0] + 2.6, 0.65, rear - 3], bar),
        box([hi[0] - 2.6, 0.35, front + 3], [hi[0] - 2.2, 0.65, rear - 3], bar),
    )]


def beacon_part(elements, windows):
    """屋根の上、車室の中央に付ける回転灯。アニメーションのテクスチャを使う。"""
    glass_lo, glass_hi = bounds(windows)
    z = (glass_lo[2] + glass_hi[2]) / 2
    roof = reach(elements + windows, 1, 1, [8, 0, z])
    return [
        box([6.8, roof, z - 1.2], [9.2, roof + 0.35, z + 1.2], all_faces("#tire")),
        glowing(box([7.2, roof + 0.35, z - 0.8], [8.8, roof + 1.35, z + 0.8], all_faces("#beacon", 0))),
    ]


def sticker_part(elements, axles):
    """車の左右に貼るステッカー。窓より下で、ドアの取っ手より前の位置に貼る。"""
    lo, hi = bounds(elements)
    y = lo[1] + (hi[1] - lo[1]) * 0.4
    z = min(axles) + (max(axles) - min(axles)) * 0.3
    half = 2.2
    out = []
    for sign, face in ((-1, "west"), (1, "east")):
        side = reach(elements, 0, sign, [0, y, z])
        skin = {face: {"uv": [0, 0, 16, 16], "texture": "#sticker"}}
        out.append(box([side, y - half, z - half], [side + sign * 0.08, y + half, z + half], skin))
    return out


# ナンバープレートと、その上の 4 桁の数字それぞれの幅と高さ。モデルの単位。
PLATE = (5.4, 1.7)
DIGIT = (1.15, 1.3)
DIGIT_PITCH = 1.2


def plate_places(elements):
    """ナンバープレートを付ける位置を、前、後ろの順に返す。それぞれ、プレートの中心の高さと、そこで車がどこまで出ているか。"""
    lo, hi = bounds(elements)
    places = []
    for sign, end in ((-1, lo[2]), (1, hi[2])):
        # プレートは、車のその端の中央でいちばん低いもの、つまりバンパーに付ける。
        ends = [bounds([e]) for e in elements]
        ends = [(low, high) for low, high in ends if low[0] <= 8 <= high[0] and abs((high[2] if sign > 0 else low[2]) - end) < 2.5]
        y = min(low[1] for low, _ in ends) + PLATE[1] / 2 + 0.5
        # プレートの裏で車がいちばん外へ出ている所に合わせて、裏にあるものすべてより外側に置く。
        under = [[8 + dx * PLATE[0] / 2, y + dy * PLATE[1] / 2, 0] for dx in (-1, -0.5, 0, 0.5, 1) for dy in (-1, 0, 1)]
        out = [z for z in (reach(elements, 2, sign, at) for at in under) if z is not None]
        places.append((y, min(out) if sign < 0 else max(out)))
    return places


def plate_part(elements):
    """前後のナンバープレートの板そのもの。数字は含まない。"""
    (front_y, front), (rear_y, rear) = plate_places(elements)
    w, h = PLATE[0] / 2, PLATE[1] / 2
    # テクスチャは正方形にしておくのが無難なので正方形にしてあり、プレートはその上の部分だけを使う。
    skin = {"uv": [0, 0, 16, 16 * PLATE[1] / PLATE[0]], "texture": "#plate"}
    return [
        box([8 - w, front_y - h, front - 0.1], [8 + w, front_y + h, front], {"north": skin}),
        box([8 - w, rear_y - h, rear], [8 + w, rear_y + h, rear + 0.1], {"south": skin}),
    ]


def digit_part(elements, position):
    """前後両方のプレート上の、数字 1 桁分の場所。[position] は、プレートを読む向きで左から数える。"""
    (front_y, front), (rear_y, rear) = plate_places(elements)
    w, h = DIGIT[0] / 2, DIGIT[1] / 2
    # 前から見ると車の左側は右に見えるので、前のプレートでは 1 桁目が x の大きい側に来る。
    out = (1.5 - position) * DIGIT_PITCH
    skin = {"uv": [0, 0, 16, 16], "texture": "#digit"}
    return [
        box([8 + out - w, front_y - h, front - 0.13], [8 + out + w, front_y + h, front - 0.1], {"north": skin}),
        box([8 - out - w, rear_y - h, rear + 0.1], [8 - out + w, rear_y + h, rear + 0.13], {"south": skin}),
    ]


def nitro_part(elements):
    """ニトロの噴射。後端のプレートの左右から噴き出す炎と、それが地面に落とす光。"""
    lo, hi = bounds(elements)
    _, (y, _) = plate_places(elements)
    flame = all_faces("#flame")
    out = []
    for x in (8 - NOZZLE_OFFSET, 8 + NOZZLE_OFFSET):
        rear = reach(elements, 2, 1, [x, y, 0])
        if rear is None:
            rear = hi[2]
        # モデルは 32 より先には置けず、長い車はそのすぐ手前で終わる。炎はその残りに収まる長さにする。
        tip = min(rear + 2.4, 32)
        out.append(box([x - 0.5, y - 0.5, rear - 0.1], [x + 0.5, y + 0.5, tip], flame))
        out.append(box([x - 0.8, y - 0.8, rear - 0.1], [x + 0.8, y + 0.8, (rear + tip) / 2], flame))
    # ネオンの光の上に重ねる。ネオンの光もこれと同じ板。
    out.append(box(
        [1, 0.14, hi[2] - 7],
        [15, 0.16, min(hi[2] + 5, 32)],
        {"up": {"uv": [0, 0, 16, 16], "texture": "#glow", "tintindex": 0}},
    ))
    return [glowing(e) for e in out]


# --- テクスチャ -------------------------------------------------------------------------------

def solid(path, colour, size=16):
    png.write(path, size, size, [[colour] * size for _ in range(size)])


def pattern_texture(path, shade):
    """[shade] は、図の向きとその中の位置（各座標は 0〜1）を受け取り、0〜255 を返す。0 は透明。"""
    rows = [[(255, 255, 255, 0)] * PATTERN_SIZE for _ in range(PATTERN_SIZE)]
    for view, (left, top, width, height) in (("top", TOP), ("side", SIDE), ("front", FRONT), ("rear", REAR)):
        for py in range(height):
            for px in range(width):
                value = shade(view, (px + 0.5) / width, (py + 0.5) / height)
                if value > 0:
                    rows[top + py][left + px] = (value, value, value, 255)
    png.write(path, PATTERN_SIZE, PATTERN_SIZE, rows)


def stripe(view, u, v):
    """車の先端から後端まで通る 2 本のレーシングストライプ。"""
    if view == "side":
        return 0
    return 255 if 0.045 <= abs(u - 0.5) <= 0.13 else 0


def flame(view, u, v):
    """車の先端から、ボンネットの上と側面に沿って、なめるように後ろへ伸びる炎の筋。根元がいちばん明るい。"""
    if view == "rear":
        return 0
    if view == "front":
        # 先端そのものは、ボンネットが始まる所まで炎で塗る。
        return 255 if v > 0.35 else 0
    # 車の先端から長さ方向にどれだけ進んだ所か、炎が走る面の幅方向のどこか。
    along, across = (v, u) if view == "top" else (u, v)
    if view == "side" and not 0.3 <= across <= 0.95:
        return 0
    tongues = 4 if view == "top" else 3
    # 炎の筋と筋の間で 0、各筋の真ん中で 1。
    wave = abs(math.sin(across * math.pi * tongues)) ** 2.5
    reach = 0.04 + (0.2 if view == "top" else 0.34) * wave
    if along > reach:
        return 0
    return int(255 - 100 * along / reach)


def checker(view, u, v):
    """側面の低い位置を通る市松模様の帯と、市松模様の後端。"""
    if view == "front":
        return 0
    if view == "side":
        column, row = int(u * 24), int(v * 12)
        return 255 if 7 <= row <= 9 and (column + row) % 2 == 0 else 0
    column, row = int(u * 8), int(v * (16 if view == "top" else 8))
    if (column + row) % 2:
        return 0
    if view == "top" and v < 0.82:
        return 0
    return 255


# 数字の字形。幅 5 ピクセル、高さ 7 ピクセルで、1 行を 1 つの文字列で表す。
DIGITS = {
    "0": ["01110", "10001", "10011", "10101", "11001", "10001", "01110"],
    "1": ["00100", "01100", "00100", "00100", "00100", "00100", "01110"],
    "2": ["01110", "10001", "00001", "00010", "00100", "01000", "11111"],
    "3": ["11110", "00001", "00001", "01110", "00001", "00001", "11110"],
    "4": ["00010", "00110", "01010", "10010", "11111", "00010", "00010"],
    "5": ["11111", "10000", "11110", "00001", "00001", "10001", "01110"],
    "6": ["00110", "01000", "10000", "11110", "10001", "10001", "01110"],
    "7": ["11111", "00001", "00010", "00100", "01000", "01000", "01000"],
    "8": ["01110", "10001", "10001", "01110", "10001", "10001", "01110"],
    "9": ["01110", "10001", "10001", "01111", "00001", "00010", "01100"],
}


def plate_texture(path):
    """縁の暗い白いプレートを、正方形のテクスチャの上の部分に描く。使う行数はプレートの高さに合わせる。"""
    size = 32
    tall = round(size * PLATE[1] / PLATE[0])
    rows = [[(0, 0, 0, 0)] * size for _ in range(size)]
    for py in range(tall):
        for px in range(size):
            rim = px == 0 or py == 0 or px == size - 1 or py == tall - 1
            rows[py][px] = (40, 40, 40, 255) if rim else (240, 240, 240, 255)
    png.write(path, size, size, rows)


def digit_texture(path, digit):
    """数字 1 つ。透明の上に暗い色で描き、周りに 1 ピクセルの余白を取る。"""
    rows = [[(0, 0, 0, 0)] * 8 for _ in range(8)]
    for row, line in enumerate(DIGITS[digit]):
        for column, bit in enumerate(line):
            if bit == "1":
                rows[row][column + 1] = (25, 25, 25, 255)
    png.write(path, 8, 8, rows)


def glow_texture(path):
    """車の下の地面に落ちる光。車体の下ではいちばん濃く、板の縁に向かって消えていく。"""
    size = 32
    rows = []
    for py in range(size):
        row = []
        for px in range(size):
            u, v = (px + 0.5) / size, (py + 0.5) / size
            edge = min(u, 1 - u, v, 1 - v)
            row.append((255, 255, 255, int(170 * min(edge / 0.14, 1.0))))
        rows.append(row)
    png.write(path, size, size, rows)


def beacon_texture(path):
    """点灯した状態とほぼ消えた状態を 1 フレームずつ並べたランプ。アニメーションにするためのメタデータも書き出す。"""
    rows = [[(255, 255, 255, 255)] * 16 for _ in range(16)] + [[(70, 70, 70, 255)] * 16 for _ in range(16)]
    png.write(path, 16, 32, rows)
    write_json(path + ".mcmeta", {"animation": {"frametime": 6}})


def flame_texture(path):
    """何段階かの青の間でちらつく炎。色ごとに 1 フレーム。"""
    shades = [(150, 215, 255), (80, 165, 255), (200, 238, 255), (60, 140, 255)]
    rows = [[shade + (255,)] * 16 for shade in shades for _ in range(16)]
    png.write(path, 16, 16 * len(shades), rows)
    write_json(path + ".mcmeta", {"animation": {"frametime": 2}})


def sticker_texture(path, style):
    """テクスチャ自体の色を持つステッカー。円の中のレースナンバーか、星。"""
    size = 32
    half = size / 2
    clear, white, black, yellow = (0, 0, 0, 0), (245, 245, 245, 255), (20, 20, 20, 255), (250, 205, 30, 255)
    rows = [[clear] * size for _ in range(size)]
    for py in range(size):
        for px in range(size):
            x, y = px + 0.5 - half, py + 0.5 - half
            r = math.hypot(x, y)
            if style == "number":
                if r <= 15:
                    rows[py][px] = black if r > 13 else white
            else:
                # 1/5 回転ごとに星の先端があり、隣り合う先端の中間がくぼむ。
                turn = (math.atan2(x, -y) / math.tau * 5) % 1.0
                edge = 15 / (1 + 1.6 * min(turn, 1 - turn) * 2)
                if r <= edge:
                    rows[py][px] = black if r > edge - 1.6 else yellow
    if style == "number":
        for index, digit in enumerate("10"):
            for row, line in enumerate(DIGITS[digit]):
                for column, bit in enumerate(line):
                    if bit == "1":
                        for dy in range(2):
                            for dx in range(2):
                                rows[9 + row * 2 + dy][5 + index * 12 + column * 2 + dx] = black
    png.write(path, size, size, rows)


def rim_texture(path, style):
    """横から見たタイヤの絵。色付けする金属は明るく、向こうが透けて見える所は暗く、外側は透明にする。"""
    rows = []
    half = RIM_SIZE / 2
    for py in range(RIM_SIZE):
        row = []
        for px in range(RIM_SIZE):
            x, y = px + 0.5 - half, py + 0.5 - half
            r = math.hypot(x, y) / half
            angle = math.atan2(y, x)
            if r > 1.0:
                row.append((255, 255, 255, 0))
                continue
            dark, light, mid = 26, 255, 190
            if style == "dish":
                bolt = any(math.hypot(x - 0.42 * half * math.cos(a), y - 0.42 * half * math.sin(a)) < 1.3 for a in [k * math.tau / 5 for k in range(5)])
                value = dark if bolt or 0.68 < r < 0.76 else mid if r > 0.9 or r < 0.2 else light
            else:
                spokes, width = (10, 0.11) if style == "standard" else (5, 0.3)
                turn = (angle / math.tau * spokes) % 1.0
                # スポークはリム側でも中心側でも同じ幅なので、外へ行くほど 1 周に占める割合が小さくなる。
                on_spoke = min(turn, 1 - turn) < width / max(r, 0.2) / 2
                if r > 0.86:
                    value = light if r < 0.95 else mid
                elif r < 0.22:
                    value = mid if r < 0.1 else light
                else:
                    value = light if on_spoke else dark
            row.append((value, value, value, 255))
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


def write_model(path, model):
    """インデント付きの json.dump と同じだが、要素は 1 つずつ 1 行に書く。"""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    model = tidy(model)
    elements = model.pop("elements", None)
    text = json.dumps(model, indent=2, ensure_ascii=False)
    if elements is not None:
        lines = ",\n".join("    " + json.dumps(e, separators=(", ", ": ")) for e in elements)
        text = text[:-2] + (",\n" if model else "\n") + '  "elements": [\n' + lines + "\n  ]\n}"
    with open(path, "w") as out:
        out.write(text + "\n")


def write_json(path, value):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as out:
        json.dump(value, out, indent=2, ensure_ascii=False)
        out.write("\n")


def tint(slot, default):
    return {"type": "minecraft:custom_model_data", "index": slot, "default": default}


def chosen(index, cases, fallback):
    """custom_model_data.strings の [index] 番目の文字列で、[cases] のどれかを選ぶ。"""
    return {
        "type": "minecraft:select",
        "property": "minecraft:custom_model_data",
        "index": index,
        "cases": [{"when": when, "model": model} for when, model in cases],
        "fallback": fallback,
    }


def numbered(index, models):
    """custom_model_data.floats の [index] 番目の数で、[models] のどれかを選ぶ。1 なら最初、2 なら次、0 なら何も表示しない。"""
    return {
        "type": "minecraft:range_dispatch",
        "property": "minecraft:custom_model_data",
        "index": index,
        "entries": [{"threshold": number + 1, "model": model} for number, model in enumerate(models)],
        "fallback": {"type": "minecraft:empty"},
    }


def flagged(index, model):
    """custom_model_data.flags の [index] 番目が立っている間だけ [model] を表示し、立っていなければ何も表示しない。"""
    return {
        "type": "minecraft:condition",
        "property": "minecraft:custom_model_data",
        "index": index,
        "on_true": model,
        "on_false": {"type": "minecraft:empty"},
    }


def unflagged(index, model):
    """custom_model_data.flags の [index] 番目が立っていなければ [model] を表示する。"""
    return {
        "type": "minecraft:condition",
        "property": "minecraft:custom_model_data",
        "index": index,
        "on_true": {"type": "minecraft:empty"},
        "on_false": model,
    }


def constant(colour):
    return {"type": "minecraft:constant", "value": colour}


def convert(name, spec, source_root, pack):
    model = json.load(open(os.path.join(source_root, "models/man10/vehicle", spec["source"] + ".json")))
    # タイヤの上のフェンダーは、タイヤと同じくらい車軸に近く、1 つ目の塗装のテクスチャでできている。
    wheels = [e for e in model["elements"] if is_wheel(model, e, spec["wheels"], spec["paint"][0][1])]
    rest = [e for e in model["elements"] if not any(e is w for w in wheels)]

    lo, hi = bounds(rest)
    ground = min(lo[1], min(y for _, y in spec["wheels"]["centres"]) - spec["wheels"]["radius"])
    shift = [8 - (lo[0] + hi[0]) / 2, -ground, 8 - (lo[2] + hi[2]) / 2]
    rest = [moved(e, shift) for e in rest]
    axles = [z + shift[2] for z, _ in spec["wheels"]["centres"]]

    models = os.path.join(pack, "assets", NAMESPACE, "models", name)
    textures_dir = os.path.join(pack, "assets", NAMESPACE, "textures/item/vehicle")
    ref = f"{NAMESPACE}:{name}"
    texture = f"{NAMESPACE}:item/vehicle"

    def colour(slot):
        """[slot] という名前の色の枠の色を、アイテムから読む tint を返す。"""
        return tint(list(spec["colours"]).index(slot), spec["colours"][slot])

    def part(file, textures, elements):
        """車のパーツを 1 つ書き出し、アイテムモデルから参照するときの名前を返す。"""
        write_model(os.path.join(models, file + ".json"), {"parent": f"{ref}/base", "textures": textures, "elements": elements})
        return f"{ref}/{file}"

    def variant(of, file, textures):
        """別のパーツのテクスチャだけを差し替えたパーツを書き出す。"""
        write_model(os.path.join(models, file + ".json"), {"parent": f"{ref}/{of}", "textures": textures})
        return f"{ref}/{file}"

    def shown(model_name, *tints):
        return {"type": "minecraft:model", "model": model_name, "tints": list(tints)} if tints else {"type": "minecraft:model", "model": model_name}

    def choice(option, cases, fallback={"type": "minecraft:empty"}):
        """アイテムが [option] に指定した値で、[cases] のどれかを選ぶ。その車に [option] がなければ省く。"""
        if option not in spec["options"]:
            return []
        return [chosen(spec["options"].index(option), cases, fallback)]

    lo, hi = bounds(rest)
    size = [hi[i] - lo[i] for i in range(3)]
    # 斜めから見た姿が、画面のスロットに収まる最大の大きさにする。
    icon = 19.0 / (0.72 * (size[0] + size[2]))
    write_model(
        os.path.join(models, "base.json"),
        {
            "display": {
                "gui": {"rotation": [24, 135, 0], "translation": [0, (8 - hi[1] / 2) * icon, 0], "scale": [icon] * 3},
                "ground": {"scale": [0.3, 0.3, 0.3]},
                "fixed": {"translation": [0, 8 - hi[1] / 2, 0], "scale": [0.6, 0.6, 0.6]},
            },
        },
    )

    glass, where = spec["glass"]
    windows = [e for e in model["elements"] if texture_of(model, e) == glass and where(*middle(e))]
    windows = [e for e in rest if any(moved(w, shift) == e for w in windows)]
    rest = [e for e in rest if not any(e is w for w in windows)]
    solid_parts = rest + windows

    elements, textures, painted, copied = body_part(model, rest, spec["paint"])
    dimmed = {source: keep for source, _, keep in spec["lamps"].values()}
    for source, key in copied.items():
        _, _, rows = png.read(os.path.join(source_root, "textures", source + ".png"))
        r, g, b, a = rows[0][0]
        keep = dimmed.get(source, 1.0)
        solid(os.path.join(textures_dir, key + ".png"), (int(r * keep), int(g * keep), int(b * keep), a))
    parts = [shown(part("body", textures, elements), *[colour(slot) for slot, _, _, _ in spec["paint"]])]

    patterned = [element for element, entry in painted if spec["paint"][entry][3]]
    part("pattern", {"pattern": f"{texture}/pattern/{PATTERNS[0]}"}, pattern_part(patterned, solid_parts))
    parts += choice("pattern", [
        (p, shown(variant("pattern", f"pattern_{p}", {"pattern": f"{texture}/pattern/{p}"}), colour("pattern"))) for p in PATTERNS
    ])

    def rimmed(shape):
        """[shape]（wheels か wheel）のモデルに、アイテムが指定したリムをリムの色で付けたもの。"""
        rims = [(r, shown(variant(shape, f"{shape}_{r}", {"rim": f"{texture}/rim/{r}"}), colour("rim"))) for r in RIMS]
        return (choice("wheels", rims[1:], rims[0][1]) or [rims[0][1]])[0]

    part("wheels", {"tire": f"{texture}/tire", "rim": f"{texture}/rim/{RIMS[0]}"}, wheel_part(spec["wheels"], shift))
    # プラグインがタイヤを車体とは別に表示するときは外す。プラグインはそれを、下で使うフラグの次のフラグで伝える。
    parts.append(unflagged(WHEELS_APART, rimmed("wheels")))
    # タイヤ 1 本だけのモデル。車全体と同じ色と選択肢を受け取る。
    part("wheel", {"tire": f"{texture}/tire", "rim": f"{texture}/rim/{RIMS[0]}"}, lone_wheel(spec["wheels"]))
    write_json(os.path.join(pack, "assets", NAMESPACE, "items", name + "_wheel.json"), {"model": rimmed("wheel")})

    parts += choice("wing", [
        (w, shown(part(f"wing_{w}", {"paint": f"{texture}/paint"}, wing_part(rest, w)), colour("sub"))) for w in WINGS
    ] if "wing" in spec["options"] else [])
    parts += choice("guard", [
        ("guard", shown(part("guard", {"paint": f"{texture}/paint"}, guard_part(rest)), colour("trim"))),
    ] if "guard" in spec["options"] else [])
    parts += choice("neon", [
        ("on", shown(part("neon", {"paint": f"{texture}/paint", "glow": f"{texture}/glow"}, neon_part(rest, axles)), colour("neon"))),
    ])
    beacon = part("beacon", {"tire": f"{texture}/tire", "beacon": f"{texture}/beacon"}, beacon_part(rest, windows))
    parts += choice("beacon", [(b, shown(beacon, constant(value))) for b, value in BEACONS.items()])
    part("sticker", {"sticker": f"{texture}/sticker/{STICKERS[0]}"}, sticker_part(rest, axles))
    parts += choice("sticker", [
        (s, shown(variant("sticker", f"sticker_{s}", {"sticker": f"{texture}/sticker/{s}"}))) for s in STICKERS
    ])

    # プラグインは点灯しているランプごとにフラグを立てる。1 つ目がブレーキランプ、2 つ目がヘッドライト。
    for flag, lamp in enumerate(("brake", "head")):
        source, where, _ = spec["lamps"][lamp]
        lamps = [e for e in model["elements"] if texture_of(model, e) == source and where(*middle(e))]
        lamps = [e for e in rest if any(moved(l, shift) == e for l in lamps)]
        parts.append(flagged(flag, shown(part(f"lamp_{lamp}", {"lamp": f"{texture}/lamp_{lamp}"}, lamp_part(lamps)))))

    # ランプのフラグの次のフラグは、ニトロを噴射している間だけ立つ。
    burning = part("nitro", {"flame": f"{texture}/flame", "glow": f"{texture}/glow"}, nitro_part(rest))
    parts.append(flagged(2, shown(burning, constant(NITRO_GLOW))))

    # プラグインは車のナンバーを 1 桁ずつ、それぞれ 1 を足して渡す。値がない（0 の）ときにナンバーなしを表せるようにするため。
    parts.append(numbered(0, [shown(part("plate", {"plate": f"{texture}/plate"}, plate_part(rest)))]))
    for position in range(4):
        part(f"digit_{position}", {"digit": f"{texture}/digit/0"}, digit_part(rest, position))
        parts.append(numbered(position, [
            shown(variant(f"digit_{position}", f"digit_{position}_{d}", {"digit": f"{texture}/digit/{d}"})) for d in range(10)
        ]))

    # 窓の向こうに見えるものが先に描かれるよう、最後に置く。
    part("glass", {"glass": f"{texture}/glass/{WINDOWS[0]}"}, glass_part(windows))
    panes = [(w, shown(variant("glass", f"glass_{w}", {"glass": f"{texture}/glass/{w}"}))) for w in WINDOWS]
    parts += choice("window", panes[1:], panes[0][1]) or [panes[0][1]]
    write_json(
        os.path.join(pack, "assets", NAMESPACE, "items", name + ".json"),
        {"model": {"type": "minecraft:composite", "models": parts}},
    )

    blocks = [round(v / 16, 2) for v in size]
    print(f"{name}: {len(elements)} body elements, {len(patterned)} under a pattern, {len(windows)} of glass, {len(wheels)} wheel elements replaced")
    print(f"  at scale 1: width {blocks[0]}, height {blocks[1]}, length {blocks[2]} blocks")
    track = (spec["wheels"]["outer"][1] - spec["wheels"]["outer"][0] - spec["wheels"]["width"]) / 2
    print(f"  wheels of radius {round(spec['wheels']['radius'] / 16, 3)}, {round(track / 16, 3)} to either side")
    for z in axles:
        print(f"  axle {round((8 - z) / 16, 3)} blocks ahead of the middle")


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    source_root = os.path.join(sys.argv[1], "assets/minecraft")
    pack = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "pack"))
    textures_dir = os.path.join(pack, "assets", NAMESPACE, "textures/item/vehicle")
    for sub in ("", "pattern", "rim", "glass", "sticker", "digit"):
        os.makedirs(os.path.join(textures_dir, sub), exist_ok=True)

    write_json(
        os.path.join(pack, "pack.mcmeta"),
        {"pack": {"pack_format": 64, "description": "Man10Vehicle sample vehicles"}},
    )
    solid(os.path.join(textures_dir, "paint.png"), (255, 255, 255, 255))
    solid(os.path.join(textures_dir, "tire.png"), (24, 24, 24, 255))
    for pane, colour in zip(WINDOWS, ((30, 40, 52, 96), (18, 22, 28, 175), (8, 8, 10, 238))):
        solid(os.path.join(textures_dir, "glass", pane + ".png"), colour)
    solid(os.path.join(textures_dir, "lamp_brake.png"), (255, 45, 35, 255))
    solid(os.path.join(textures_dir, "lamp_head.png"), (255, 250, 225, 255))
    plate_texture(os.path.join(textures_dir, "plate.png"))
    for digit in DIGITS:
        digit_texture(os.path.join(textures_dir, "digit", digit + ".png"), digit)
    glow_texture(os.path.join(textures_dir, "glow.png"))
    beacon_texture(os.path.join(textures_dir, "beacon.png"))
    flame_texture(os.path.join(textures_dir, "flame.png"))
    for sticker in STICKERS:
        sticker_texture(os.path.join(textures_dir, "sticker", sticker + ".png"), sticker)
    for name, shade in (("stripe", stripe), ("flame", flame), ("checker", checker)):
        pattern_texture(os.path.join(textures_dir, "pattern", name + ".png"), shade)
    for rim in RIMS:
        rim_texture(os.path.join(textures_dir, "rim", rim + ".png"), rim)
    for name, spec in CARS.items():
        convert(name, spec, source_root, pack)


main()

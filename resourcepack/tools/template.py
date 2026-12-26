#!/usr/bin/env python3
"""車を作り始めるための、Blockbench の土台のテンプレート（../blockbench/chassis_template.bbmodel）を作る。

usage: template.py

入っているのは、土台（床・タイヤ・座席の人形・ハンドル）だけ。寸法を決めてから、車体と内装を作っていく。
完成した車の見本（../blockbench/car_template.bbmodel）は、Blockbench で作ったファイルで、このスクリプトは作らない。

作る人が形を変えやすいよう、次のように並べている。

  - 部品を場所ごとのグループに分け、日本語の名前を付ける。
  - 左右対称の部品は、右側だけを「右側（左は自動）」のグループに入れる。左側は、
    Blockbench のプラグイン（../blockbench/man10_vehicle.js）が表示と書き出しのときに作る。
  - 面には「塗装」「黒」のような素材の名前のテクスチャを貼る。何の面かは、プラグインがこの名前で見分ける。
  - 座席の位置は、人形で表す。

グループとテクスチャの名前は、プラグインとの約束なので、変えるときは両方を変える。
"""
import base64
import json
import os
import sys
import tempfile
import uuid

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import png  # noqa: E402
import parts  # noqa: E402

RIGHT = "右側（左は自動）"

# 素材。Blockbench でのテクスチャの名前と、見本の車のテクスチャの名前、Blockbench で見える色。
# 塗装の色は、買ったときの色にもなる。
MATERIALS = [
    ("塗装", "paint", (208, 32, 42, 255)),
    ("サブ塗装", "paint2", (240, 240, 240, 255)),
    ("黒", "black", parts.material_colour("black")),
    ("濃い灰", "dark", parts.material_colour("dark")),
    ("銀", "silver", parts.material_colour("silver")),
    ("シート", "seat", parts.material_colour("seat")),
    ("ガラス", "glass", parts.material_colour("glass")),
    ("ヘッドライト", "lamp_head", parts.material_colour("lamp_head")),
    ("ブレーキランプ", "lamp_brake", parts.material_colour("lamp_brake")),
    ("タイヤ", "tire", parts.material_colour("tire")),
    ("人形", "dummy", (120, 200, 140, 255)),
]
RIM_NAMES = {"five": "5本スポーク", "mesh": "メッシュ", "dish": "ディッシュ"}

# 回るハンドルを入れるグループ。プラグインは、この名前のグループの箱を、前輪と一緒に回るハンドルとして書き出す。
STEERING = "ハンドル"
STEERING_PARTS = {"steering_top": "上", "steering_bottom": "下", "steering_right": "右", "steering_left": "左", "steering_spoke": "中央"}

# 車の設定の、最初の値。
SCALE = 1.6
RIDER_SCALE = 0.75
SEAT = (0.42, 0.2, -0.3)
SETTINGS = {
    "id": "",
    "name": "",
    "number": 20,
    "scale": SCALE,
    "rider_scale": RIDER_SCALE,
    "max_speed_kmh": 43.2,
    "zero_to_100_seconds": 0.35,
    "turning_radius": 8.6,
    "braking_distance": 9.6,
    "durability": 15,
    "price": 3,
}
# 座った人の形。(名前, 幅の両端, 座面からの高さの両端, 前後の両端)。単位はブロックで、前後は前が負。
# 座席の位置は、いちばん上の「体」の底の中心。目の高さは 1.02、頭の上端は 1.27 になる。
DUMMY = [
    ("体", (-0.235, 0.235), (0.0, 0.8), (-0.117, 0.117)),
    ("頭", (-0.235, 0.235), (0.8, 1.27), (-0.235, 0.235)),
    ("足", (-0.235, 0.235), (0.0, 0.235), (-0.8, -0.117)),
    ("腕 右", (0.235, 0.47), (0.1, 0.8), (-0.117, 0.117)),
    ("腕 左", (-0.47, -0.235), (0.1, 0.8), (-0.117, 0.117)),
]

# 土台の寸法（ブロック）。プラグインの「土台を調整」で変えられる。
WHEELBASE, WIDTH, FRONT, REAR = 2.6, 1.85, 0.85, 0.95
FLOOR = 0.14
# 床の厚み、タイヤのまわりの空き、全幅の端からタイヤまでの距離（モデルの単位）。プラグインと揃える。
FLOOR_THICKNESS, WHEEL_GAP, WHEEL_INSET = 0.6, 0.4, 0.2


class Template:
    def __init__(self):
        self.elements = []
        self.outliner = []
        self.textures = {}

    @staticmethod
    def id(*path):
        """作り直しても同じになる ID。変えた所だけが差分に出るようにする。"""
        return str(uuid.uuid5(uuid.NAMESPACE_URL, "man10vehicle/" + "/".join(path)))

    def group(self, parent, name, **more):
        """[parent]（None なら一番上）の中に、グループを作る。すでにあれば、それを返す。"""
        children = parent["children"] if parent else self.outliner
        for child in children:
            if isinstance(child, dict) and child["name"] == name:
                return child
        path = (parent["path"] if parent else []) + [name]
        group = {"name": name, "origin": [8, 0, 8], "color": 0, "uuid": self.id("group", *path), "export": True, "isOpen": False, "locked": False, "visibility": True, "autouv": 0, "children": [], "path": path, **more}
        children.append(group)
        return group

    def cube(self, group, name, element, texture_of, colour=0):
        faces = {}
        for side in parts.SIDES:
            face = element["faces"].get(side)
            faces[side] = {"uv": face["uv"], "texture": self.textures[texture_of(face["texture"][1:])]} if face else {"uv": [0, 0, 16, 16], "texture": None}
        rotation = element.get("rotation")
        cube = {
            "name": name,
            "box_uv": False,
            "rescale": False,
            "locked": False,
            "from": element["from"],
            "to": element["to"],
            "autouv": 0,
            "color": colour,
            "origin": rotation["origin"] if rotation else [(a + b) / 2 for a, b in zip(element["from"], element["to"])],
            "faces": faces,
            "type": "cube",
            "uuid": self.id("cube", *group["path"], name),
        }
        if rotation:
            cube["rotation"] = [rotation["angle"] if axis == rotation["axis"] else 0 for axis in "xyz"]
        self.elements.append(cube)
        group["children"].append(cube["uuid"])


def add_textures(template):
    """素材のテクスチャを登録し、.bbmodel に書く形で返す。"""
    textures = []
    with tempfile.TemporaryDirectory() as folder:
        images = []
        for name, key, colour in MATERIALS:
            path = os.path.join(folder, key + ".png")
            parts.solid(path, colour)
            images.append((name, key, path, 16))
        for rim in parts.RIMS:
            path = os.path.join(folder, f"rim_{rim}.png")
            parts.rim_texture(path, rim)
            images.append((f"リム {rim} {RIM_NAMES[rim]}", f"rim_{rim}", path, parts.RIM_SIZE))
        for index, (name, key, path, size) in enumerate(images):
            template.textures[key] = index
            with open(path, "rb") as image:
                source = "data:image/png;base64," + base64.b64encode(image.read()).decode()
            textures.append({"name": name, "id": str(index), "width": size, "height": size, "uv_width": 16, "uv_height": 16, "particle": key == "paint", "visible": True, "internal": True, "saved": True, "uuid": template.id("texture", key), "source": source})
    return textures


def same(key):
    return key


def plain(low, high, texture):
    """1 つの素材だけを貼った箱。"""
    return {"from": list(low), "to": list(high), "faces": {side: {"uv": [0, 0, 16, 16], "texture": "#" + texture} for side in parts.SIDES}}


def add_steering(template, interior):
    """回るハンドル。[interior] のグループの中に、それだけのグループを作って入れる。"""
    group = template.group(interior, STEERING)
    for element in parts.steering_part().elements:
        template.cube(group, STEERING_PARTS[element["name"]], element, same)


def add_chassis(template):
    """床と、車体・内装を入れる空のグループ。タイヤの (右, 前後) の移動量を、前輪・後輪の順に返す。"""
    unit = 16 / SCALE
    body = template.group(None, "車体", isOpen=True)
    chassis = template.group(body, "シャーシ")
    for name in ("ボディ", "内装"):
        template.group(template.group(body, name, isOpen=True), RIGHT, isOpen=True)
    # 運転席の人形の正面に、回るハンドルを置いておく。
    add_steering(template, template.group(body, "内装"))
    half = WIDTH * unit / 2
    front = 8 - (FRONT + WHEELBASE + REAR) * unit / 2
    rear = 8 + (FRONT + WHEELBASE + REAR) * unit / 2
    axles = (front + FRONT * unit, rear - REAR * unit)
    centre = half - WHEEL_INSET - parts.WHEEL_WIDTH / 2
    tub = centre - parts.WHEEL_WIDTH / 2 - WHEEL_GAP
    gap = parts.WHEEL_RADIUS + WHEEL_GAP
    ends = (front, axles[0] - gap, axles[0] + gap, axles[1] - gap, axles[1] + gap, rear)
    names = ("床 前端", "床 前輪の間", "床 中央", "床 後輪の間", "床 後端")
    for index, name in enumerate(names):
        wide = tub if index % 2 else half
        low, high = FLOOR * unit, FLOOR * unit + FLOOR_THICKNESS
        template.cube(chassis, name, plain((8 - wide, low, ends[index]), (8 + wide, high, ends[index + 1]), "dark"), same)
    right = centre - (parts.WHEEL_OUTER - parts.WHEEL_WIDTH / 2)
    return [(right, axle - 8 - before) for axle, before in zip(axles, parts.AXLES)]


def add_wheels(template, moves):
    """タイヤは右の前後だけ。どちらも同じ形にする。[moves] は、部品（parts.py）の位置からの (右, 前後) の移動量。"""
    wheels = parts.wheels_part().elements
    for (axle, name), (right, along) in zip((("front", "前輪（左は自動）"), ("rear", "後輪（左は自動）")), moves):
        group = template.group(None, name)
        prefix = f"{axle}_right_"
        treads = 0
        for element in wheels:
            if not element["name"].startswith(prefix):
                continue
            rim = "_rim_" in element["name"]
            treads += not rim
            points = [element["from"], element["to"]] + ([element["rotation"]["origin"]] if "rotation" in element else [])
            for point in points:
                point[0] += right
                point[2] += along
            template.cube(group, "リム" if rim else f"ゴム {treads}", element, lambda key: "rim_five" if key == "rim" else key, colour=1)


def add_seats(template):
    """座席の人形。乗っている人は小さく表示されるので、人形もその大きさにする。"""
    seats = template.group(None, "座席", isOpen=True)
    unit = 16 / SCALE
    right, up, forward = SEAT
    for name, side in (("運転席", 1), ("助手席", -1)):
        group = template.group(seats, name)
        base = (8 + side * right * unit, up * unit, 8 - forward * unit)
        size = RIDER_SCALE * unit
        for part, *ranges in DUMMY:
            low, high = ([base[axis] + ranges[axis][end] * size for axis in range(3)] for end in (0, 1))
            template.cube(group, part, plain(low, high, "dummy"), same, colour=2)


def build():
    template = Template()
    textures = add_textures(template)
    add_wheels(template, add_chassis(template))
    add_seats(template)

    def strip(group):
        del group["path"]
        for child in group["children"]:
            if isinstance(child, dict):
                strip(child)

    for group in template.outliner:
        strip(group)
    return {
        "meta": {"format_version": "4.10", "model_format": "java_block", "box_uv": False},
        "name": "",
        "java_block_version": parts.FORMAT_VERSION,
        "man10_vehicle": SETTINGS,
        "resolution": {"width": 16, "height": 16},
        "elements": parts.tidy(template.elements),
        "outliner": template.outliner,
        "textures": textures,
    }


def write(name, model):
    path = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "blockbench", name))
    # 要素を 1 つずつ 1 行に書き、差分を読めるようにする。
    lists = {key: model.pop(key) for key in ("elements", "textures")}
    text = json.dumps(model, indent=2, ensure_ascii=False)
    for key, entries in lists.items():
        lines = ",\n".join("    " + json.dumps(entry, ensure_ascii=False) for entry in entries)
        text = text[:-2] + f',\n  "{key}": [\n{lines}\n  ]\n}}'
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as out:
        out.write(text + "\n")
    print(f"{len(lists['elements'])} cubes -> {path}")


def main():
    write("chassis_template.bbmodel", build())


if __name__ == "__main__":
    main()

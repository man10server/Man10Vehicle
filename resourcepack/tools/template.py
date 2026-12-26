#!/usr/bin/env python3
"""車を作り始めるための、Blockbench のテンプレート（../blockbench/*.bbmodel）を作る。

usage: template.py

  chassis_template.bbmodel  土台（床・タイヤ・座席の人形）だけ。寸法を決めてから、車体と内装を作っていく。
  car_template.bbmodel      完成した車。形は見本の車（sample.py）と同じ。

作る人が形を変えやすいよう、どちらも次のように並べている。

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
import sample  # noqa: E402

RIGHT = "右側（左は自動）"

# 素材。Blockbench でのテクスチャの名前と、見本の車のテクスチャの名前、Blockbench で見える色。
# 塗装の色は、買ったときの色にもなる。
MATERIALS = [
    ("塗装", "paint", (208, 32, 42, 255)),
    ("サブ塗装", "paint2", (240, 240, 240, 255)),
    ("黒", "black", sample.material_colour("black")),
    ("濃い灰", "dark", sample.material_colour("dark")),
    ("銀", "silver", sample.material_colour("silver")),
    ("シート", "seat", sample.material_colour("seat")),
    ("ガラス", "glass", sample.material_colour("glass")),
    ("ヘッドライト", "lamp_head", sample.material_colour("lamp_head")),
    ("ブレーキランプ", "lamp_brake", sample.material_colour("lamp_brake")),
    ("タイヤ", "tire", sample.material_colour("tire")),
    ("人形", "dummy", (120, 200, 140, 255)),
]
RIM_NAMES = {"five": "5本スポーク", "mesh": "メッシュ", "dish": "ディッシュ"}

FRONT, SIDE, CABIN, REAR, INTERIOR, SEATS, UNDER = "前", "横", "屋根と窓", "後ろ", "室内", "シート", "床下"
AREAS = [FRONT, SIDE, CABIN, REAR, INTERIOR, SEATS, UNDER]
# 見本の車の部品の名前から、入れるグループと、日本語の名前への対応。
PARTS = {
    "hood": (FRONT, "ボンネット"),
    "hood_bulge": (FRONT, "ボンネットのふくらみ"),
    "nose": (FRONT, "先端"),
    "grille": (FRONT, "グリル"),
    "valance_front": (FRONT, "バンパーの下"),
    "intake": (FRONT, "吸気口"),
    "headlight": (FRONT, "ヘッドライト"),
    "fender_front": (FRONT, "フェンダー タイヤの前"),
    "fender_front_top": (FRONT, "フェンダー タイヤの上"),
    "fender_front_rear": (FRONT, "フェンダー タイヤの後ろ"),
    "arch_front_a": (FRONT, "タイヤハウスの角 前"),
    "arch_front_b": (FRONT, "タイヤハウスの角 後ろ"),
    "door": (SIDE, "ドア"),
    "panel_rear": (SIDE, "ドアの後ろの板"),
    "seam_front": (SIDE, "ドアの継ぎ目 前"),
    "seam_rear": (SIDE, "ドアの継ぎ目 後ろ"),
    "sill": (SIDE, "ドアの下"),
    "handle": (SIDE, "ドアノブ"),
    "mirror": (SIDE, "ミラー"),
    "mirror_stalk": (SIDE, "ミラーの軸"),
    "roof": (CABIN, "屋根"),
    "pillar_a": (CABIN, "柱 前"),
    "pillar_b": (CABIN, "柱 中央"),
    "pillar_c": (CABIN, "柱 後ろ"),
    "windshield": (CABIN, "フロントガラス"),
    "rear_window": (CABIN, "リアガラス"),
    "side_door": (CABIN, "横の窓 前"),
    "side_quarter": (CABIN, "横の窓 後ろ"),
    **{f"side_front_{n}": (CABIN, f"横の窓 前の段 {n}") for n in (1, 2)},
    **{f"side_rear_{n}": (CABIN, f"横の窓 後ろの段 {n}") for n in (1, 2)},
    "deck": (REAR, "トランクの上面"),
    "tail": (REAR, "後ろの面"),
    "taillight": (REAR, "ブレーキランプ"),
    "valance_rear": (REAR, "バンパーの下"),
    "exhaust": (REAR, "マフラー"),
    "fender_rear_top": (REAR, "フェンダー タイヤの上"),
    "quarter": (REAR, "フェンダー タイヤの後ろ"),
    "arch_rear_a": (REAR, "タイヤハウスの角 前"),
    "arch_rear_b": (REAR, "タイヤハウスの角 後ろ"),
    "firewall": (INTERIOR, "前の壁"),
    "dash": (INTERIOR, "ダッシュボード"),
    "meter_hood": (INTERIOR, "メーター"),
    "console": (INTERIOR, "中央の台"),
    "bulkhead": (INTERIOR, "後ろの壁"),
    "shelf": (INTERIOR, "後ろの棚"),
    "steering_column": (INTERIOR, "ハンドルの軸"),
    "seat_cushion": (SEATS, "座面"),
    "seat_back": (SEATS, "背もたれ"),
    "seat_headrest": (SEATS, "枕"),
    "tub_front": (UNDER, "床下 前"),
    "tub_front_rear": (UNDER, "床下 前タイヤの後ろ"),
    "tub_rear": (UNDER, "床下 後ろ"),
    "floor": (UNDER, "床"),
}
WING_PARTS = {"wing_blade": "羽", "wing_stay": "支え", "wing_endplate": "端の板"}
# 回るハンドルを入れるグループ。プラグインは、この名前のグループの箱を、前輪と一緒に回るハンドルとして書き出す。
STEERING = "ハンドル"
STEERING_PARTS = {"steering_top": "上", "steering_bottom": "下", "steering_right": "右", "steering_left": "左", "steering_spoke": "中央"}

# 見本の車の config.yml と同じ値。
SCALE = 1.6
RIDER_SCALE = 0.75
SEAT = (0.42, 0.2, -0.3)
SETTINGS = {
    "id": "",
    "name": "",
    "number": 20,
    "scale": SCALE,
    "rider_scale": RIDER_SCALE,
    "max_speed": 0.6,
    "acceleration": 0.2,
    "turn_rate": 4,
    "durability": 15,
    "price": 3,
    "trunk": 9,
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

    def cube(self, group, name, element, texture_of, colour=0, visible=True):
        faces = {}
        for side in sample.SIDES:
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
        if not visible:
            cube["visibility"] = False
        self.elements.append(cube)
        group["children"].append(cube["uuid"])


def right_only(elements):
    """左右対称の部品の左側を除く。(左右の印を取った名前, 右側だけの部品かどうか, 要素) を順に返す。"""
    names = {element["name"] for element in elements}
    for element in elements:
        name = element["name"]
        if name.endswith("_l") and name[:-2] + "_r" in names:
            continue
        paired = name.endswith("_r") and name[:-2] + "_l" in names
        yield (name[:-2] if paired else name), paired, element


def add_textures(template):
    """素材のテクスチャを登録し、.bbmodel に書く形で返す。"""
    textures = []
    with tempfile.TemporaryDirectory() as folder:
        images = []
        for name, key, colour in MATERIALS:
            path = os.path.join(folder, key + ".png")
            sample.solid(path, colour)
            images.append((name, key, path, 16))
        for rim in sample.RIMS:
            path = os.path.join(folder, f"rim_{rim}.png")
            sample.rim_texture(path, rim)
            images.append((f"リム {rim} {RIM_NAMES[rim]}", f"rim_{rim}", path, sample.RIM_SIZE))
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
    return {"from": list(low), "to": list(high), "faces": {side: {"uv": [0, 0, 16, 16], "texture": "#" + texture} for side in sample.SIDES}}


def add_car(template):
    """見本の車の車体と、付け替えられるパーツの例。"""
    body = template.group(None, "車体", isOpen=True)
    for area in AREAS:
        template.group(body, area)
    # シートの部品は、右の席の分だけを、左右対称の部品として使う。
    parts = sample.body_part().elements + sample.glass_part().elements
    for element in parts:
        for side in ("r", "l"):
            prefix = f"seat_{side}_"
            if element["name"].startswith(prefix):
                element["name"] = f"seat_{element['name'][len(prefix):]}_{side}"
    for key, paired, element in right_only(parts):
        # 窓の端の段には、柱に隠れて厚みがなくなったものがある。
        if element["from"][1] >= element["to"][1]:
            continue
        area, name = PARTS[key]
        group = template.group(body, area)
        template.cube(template.group(group, RIGHT) if paired else group, name, element, same)
    add_steering(template, template.group(body, INTERIOR))


def add_steering(template, interior):
    """回るハンドル。[interior] のグループの中に、それだけのグループを作って入れる。"""
    group = template.group(interior, STEERING)
    for element in sample.steering_part().elements:
        template.cube(group, STEERING_PARTS[element["name"]], element, same)


def add_wings(template):
    # 重なって見えないよう、最初は隠しておく。
    options = template.group(None, "オプション")
    wing = template.group(options, "リアウイング")
    for style, name in (("sport", "sport スポーツ"), ("race", "gt GT")):
        choice = template.group(wing, name, visibility=False)
        for key, paired, element in right_only(sample.aero_part(style).elements):
            if key in WING_PARTS:
                group = template.group(choice, RIGHT, visibility=False) if paired else choice
                template.cube(group, WING_PARTS[key], element, same, visible=False)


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
    centre = half - WHEEL_INSET - sample.WHEEL_WIDTH / 2
    tub = centre - sample.WHEEL_WIDTH / 2 - WHEEL_GAP
    gap = sample.WHEEL_RADIUS + WHEEL_GAP
    ends = (front, axles[0] - gap, axles[0] + gap, axles[1] - gap, axles[1] + gap, rear)
    names = ("床 前端", "床 前輪の間", "床 中央", "床 後輪の間", "床 後端")
    for index, name in enumerate(names):
        wide = tub if index % 2 else half
        low, high = FLOOR * unit, FLOOR * unit + FLOOR_THICKNESS
        template.cube(chassis, name, plain((8 - wide, low, ends[index]), (8 + wide, high, ends[index + 1]), "dark"), same)
    right = centre - (sample.WHEEL_OUTER - sample.WHEEL_WIDTH / 2)
    return [(right, axle - 8 - before) for axle, before in zip(axles, sample.AXLES)]


def add_wheels(template, moves=((0, 0), (0, 0))):
    """タイヤは右の前後だけ。どちらも同じ形にする。[moves] は、見本の車の位置からの (右, 前後) の移動量。"""
    wheels = sample.wheels_part().elements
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


def build(chassis_only):
    template = Template()
    textures = add_textures(template)
    if chassis_only:
        add_wheels(template, add_chassis(template))
        add_seats(template)
    else:
        add_car(template)
        add_wheels(template)
        add_seats(template)
        add_wings(template)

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
        "java_block_version": sample.FORMAT_VERSION,
        "man10_vehicle": SETTINGS,
        "resolution": {"width": 16, "height": 16},
        "elements": sample.tidy(template.elements),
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
    write("chassis_template.bbmodel", build(chassis_only=True))
    write("car_template.bbmodel", build(chassis_only=False))


if __name__ == "__main__":
    main()

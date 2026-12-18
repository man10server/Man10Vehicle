#!/usr/bin/env python3
"""Makes the sample resource pack in ../pack out of vehicle models of the Man10 resource pack.

usage: convert.py <checkout of man10_resource_pack>

The models there are one piece and one fixed colour each. This takes one apart into what the plugin
can change by the item's components:

  body      everything but the wheels. Painted faces get a white texture and a tint index, one index
            per colour slot, so that custom_model_data.colors paints them.
  glass     the windows, with a texture one can see through, so that whoever sits inside sees out.
  pattern   the painted elements once more, a hair larger, textured by projection from the side, the
            top, the front and the rear. A pattern is a texture for it that is clear where no pattern is.
  wheels    made anew where the wheels were: a tyre, and a plate on its outer side that shows a rim texture.
  wing      for cars that are given one: a rear wing, to show a part that is there or not.

and writes the item definition that puts them together. Everything is moved so that the car stands on
y = 0 with its middle at x = 8, z = 8 and its front to the north, which is where the plugin expects it.
"""
import json
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import png  # noqa: E402

NAMESPACE = "man10vehicle"

# How far the pattern stands off the paint, in model units (sixteenths of a block before scaling).
PATTERN_GAP = 0.04

# How far the rim plate stands off the tyre.
RIM_GAP = 0.12

PATTERN_SIZE = 128
RIM_SIZE = 32

# Where each view of the car lies in a pattern texture, in pixels: left, top, width, height.
TOP = (0, 0, 64, 128)
SIDE = (64, 0, 64, 32)
FRONT = (64, 32, 32, 32)
REAR = (96, 32, 32, 32)

CARS = {
    "chiron": {
        "source": "chiron",
        # Wheel centres as (z, y) in the source model, the radius to make them, how far from a centre
        # the source's own wheel reaches, and the x of the outer side of the left and the right wheels.
        "wheels": {"centres": [(-5.8, 2.4), (22.5, 2.4)], "radius": 2.7, "reach": 2.95, "outer": (-2.39, 18.39), "width": 1.3},
        # One entry per colour slot of the paint: the texture that is painted, and where on the car.
        "paint": [
            ("man10/common/cornflowerblue", lambda x, y, z: True),
            ("man10/common/gray13", lambda x, y, z: z >= -1.5),
        ],
        # The windows: their texture, and where on the car, the grille being of the same.
        "glass": ("man10/common/gray10", lambda x, y, z: y > 6),
        "wing": True,
        # Defaults of the colour slots: the paints first, then the pattern, then the rims.
        "colours": [0x6495ED, 0x222222, 0xFFFFFF, 0xC0C0C0],
    },
    "cybertruck": {
        "source": "cybertruck",
        "wheels": {"centres": [(-1.0, 5.5), (22.0, 5.5)], "radius": 3.19, "reach": 2.9, "outer": (-1.0, 17.0), "width": 1.5},
        "paint": [
            ("man10/common/gray7", lambda x, y, z: True),
        ],
        "glass": ("man10/common/gray11", lambda x, y, z: True),
        "wing": False,
        "colours": [0x888888, 0x222222, 0xC0C0C0],
    },
}

PATTERNS = ["stripe", "flame", "checker"]
RIMS = ["standard", "sport", "dish"]


# --- geometry ---------------------------------------------------------------------------------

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
    """The texture most faces of the element show, by its path."""
    count = {}
    for face in element["faces"].values():
        count[face["texture"]] = count.get(face["texture"], 0) + 1
    key = max(count, key=count.get)
    return model["textures"][key[1:]]


def is_wheel(model, element, spec, body):
    """Whether the element is part of a wheel of the source model: near an axle, out at a side, and not of the [body] texture."""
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


# --- parts ------------------------------------------------------------------------------------

def glass_part(elements):
    """The windows, every face of them the glass texture."""
    return [dict(e, faces={name: {"uv": [0, 0, 16, 16], "texture": "#glass"} for name in e["faces"]}) for e in elements]


def body_part(model, elements, paint):
    """The elements with their painted faces turned white and tinted, and the textures the part needs."""
    textures = {"paint": f"{NAMESPACE}:item/vehicle/paint", "particle": f"{NAMESPACE}:item/vehicle/paint"}
    keys = {}
    out = []
    painted = []
    for element in elements:
        path = texture_of(model, element)
        slot = next((i for i, (texture, where) in enumerate(paint) if texture == path and where(*middle(element))), None)
        faces = {}
        for name, face in element["faces"].items():
            source = model["textures"][face["texture"][1:]]
            kept = {k: v for k, v in face.items() if k in ("uv", "rotation")}
            if slot is not None and source == path:
                kept["texture"] = "#paint"
                kept["tintindex"] = slot
            else:
                key = keys.setdefault(source, os.path.basename(source))
                textures[key] = f"{NAMESPACE}:item/vehicle/{key}"
                kept["texture"] = "#" + key
            faces[name] = kept
        out.append(dict(element, faces=faces))
        if slot is not None:
            painted.append(element)
    return out, textures, painted, keys


NORMALS = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0)}

# How far past a face something has to reach to count as covering it. Less is two faces all but level.
COVER = 0.3


def unrotated(vector, rotation):
    """[vector], a direction, in the frame the element was modelled in."""
    if not rotation or not rotation.get("angle"):
        return list(vector)
    return rotated(vector, {"angle": -rotation["angle"], "axis": rotation["axis"], "origin": [0, 0, 0]})


def covers(element, point, direction):
    """Whether [element] lies over [point] for someone looking at it against [direction]."""
    rotation = element.get("rotation")
    if rotation and rotation.get("angle"):
        back = {"angle": -rotation["angle"], "axis": rotation["axis"], "origin": rotation["origin"]}
        point = rotated(point, back)
        direction = unrotated(direction, rotation)
    # The ray from the point leaves the box later than it enters it, and leaves it well past the point.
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
    """Whether the face [name] of [element] shows from outside the car: somewhere on it, nothing lies further out."""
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
    The painted elements a little larger, each face showing its place in the pattern texture.
    Faces that [solid], everything of the car one cannot see through, hides are left out: a pattern is on the outside.
    """
    others = [(e, bounds([e])) for e in solid]
    lo, hi = bounds(painted)
    span = [hi[i] - lo[i] for i in range(3)]

    def along(at):
        return (
            (at[0] - lo[0]) / span[0],  # across the car, from its left
            (at[1] - lo[1]) / span[1],  # up
            (at[2] - lo[2]) / span[2],  # along the car, from its front
        )

    def uv(region, u, v, half_u, half_v, flip):
        """A rectangle of [region] around (u, v), each from 0 to 1, in texture units."""
        left, top, width, height = region
        u0 = min(max(u - half_u, 0.0), 1.0)
        u1 = min(max(u + half_u, 0.0), 1.0)
        v0 = min(max(v - half_v, 0.0), 1.0)
        v1 = min(max(v + half_v, 0.0), 1.0)
        # Kept off the edges of the region, where a neighbouring view would bleed in.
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
            # Where the middle of the face really is, turned with the element.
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


def wheel_part(spec, shift):
    """Four wheels: each a sixteen-sided tyre and, on its outer side, a plate for the rim texture."""
    radius = spec["radius"]
    long = radius * math.cos(math.pi / 16)
    short = radius * math.sin(math.pi / 16)
    rim = radius * 0.8
    out = []
    for z, y in spec["centres"]:
        for side, outer in enumerate(spec["outer"]):
            inward = 1 if side == 0 else -1
            cy, cz = y + shift[1], z + shift[2]
            x0 = outer + shift[0]
            x1 = x0 + inward * spec["width"]
            origin = [round((x0 + x1) / 2, 4), round(cy, 4), round(cz, 4)]
            for angle in (0, 22.5, 45, -22.5, -45):
                rotation = {"angle": angle, "axis": "x", "origin": origin} if angle else None
                out.append(box([x0, cy - short, cz - long], [x1, cy + short, cz + long], all_faces("#tire"), rotation))
            for angle in (0, 22.5, -22.5):
                rotation = {"angle": angle, "axis": "x", "origin": origin} if angle else None
                out.append(box([x0, cy - long, cz - short], [x1, cy + long, cz + short], all_faces("#tire"), rotation))
            face = "west" if side == 0 else "east"
            out.append(
                box(
                    [x0 - inward * RIM_GAP, cy - rim, cz - rim],
                    [x0, cy + rim, cz + rim],
                    {face: {"uv": [0, 0, 16, 16], "texture": "#rim", "tintindex": 0}},
                ),
            )
    return out


def wing_part(elements):
    """A rear wing over the tail: two posts, a blade and its end plates."""
    lo, hi = bounds(elements)
    tail = [e for e in elements if middle(e)[2] > hi[2] - 4]
    deck = bounds(tail)[1][1]
    z0, z1 = hi[2] - 4.6, hi[2] - 0.6
    top = deck + 3.0
    paint = all_faces("#paint", 0)
    return [
        box([4.0, deck - 0.6, z0 + 1.6], [4.6, top, z0 + 3.0], paint),
        box([11.4, deck - 0.6, z0 + 1.6], [12.0, top, z0 + 3.0], paint),
        box([0.4, top, z0], [15.6, top + 0.45, z1], paint),
        box([0.0, top - 0.9, z0 - 0.2], [0.4, top + 1.3, z1 + 0.2], paint),
        box([15.6, top - 0.9, z0 - 0.2], [16.0, top + 1.3, z1 + 0.2], paint),
    ]


# --- textures ---------------------------------------------------------------------------------

def solid(path, colour, size=16):
    png.write(path, size, size, [[colour] * size for _ in range(size)])


def pattern_texture(path, shade):
    """[shade] answers 0 to 255 for a view and a place in it, each coordinate from 0 to 1; 0 is clear."""
    rows = [[(255, 255, 255, 0)] * PATTERN_SIZE for _ in range(PATTERN_SIZE)]
    for view, (left, top, width, height) in (("top", TOP), ("side", SIDE), ("front", FRONT), ("rear", REAR)):
        for py in range(height):
            for px in range(width):
                value = shade(view, (px + 0.5) / width, (py + 0.5) / height)
                if value > 0:
                    rows[top + py][left + px] = (value, value, value, 255)
    png.write(path, PATTERN_SIZE, PATTERN_SIZE, rows)


def stripe(view, u, v):
    """Two racing stripes over the car from nose to tail."""
    if view == "side":
        return 0
    return 255 if 0.045 <= abs(u - 0.5) <= 0.13 else 0


def flame(view, u, v):
    """Tongues of flame that lick back from the nose, over the bonnet and along the sides, brightest at their roots."""
    if view == "rear":
        return 0
    if view == "front":
        # The nose itself burns up to where the bonnet begins.
        return 255 if v > 0.35 else 0
    # How far along the car from its nose, and where across what the flames run over.
    along, across = (v, u) if view == "top" else (u, v)
    if view == "side" and not 0.3 <= across <= 0.95:
        return 0
    tongues = 4 if view == "top" else 3
    # Zero between two tongues and one down the middle of each.
    wave = abs(math.sin(across * math.pi * tongues)) ** 2.5
    reach = 0.04 + (0.2 if view == "top" else 0.34) * wave
    if along > reach:
        return 0
    return int(255 - 100 * along / reach)


def checker(view, u, v):
    """A chequered band low along the sides, and a chequered tail."""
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


def rim_texture(path, style):
    """A wheel seen from its side: light metal to be tinted, dark where one sees through, clear outside."""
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
                # A spoke is as wide at the rim as at the hub, so it takes less of the turn further out.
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


# --- writing ----------------------------------------------------------------------------------

def tidy(value):
    if isinstance(value, float):
        return round(value, 4)
    if isinstance(value, list):
        return [tidy(v) for v in value]
    if isinstance(value, dict):
        return {k: tidy(v) for k, v in value.items()}
    return value


def write_model(path, model):
    """Like json.dump with an indent, but with each element on a line of its own."""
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
    """One of [cases], by the string at [index] of custom_model_data.strings."""
    return {
        "type": "minecraft:select",
        "property": "minecraft:custom_model_data",
        "index": index,
        "cases": [{"when": when, "model": model} for when, model in cases],
        "fallback": fallback,
    }


def convert(name, spec, source_root, pack):
    model = json.load(open(os.path.join(source_root, "models/man10/vehicle", spec["source"] + ".json")))
    # The wings over the wheels are as near the axles as the wheels themselves, and of the first paint.
    wheels = [e for e in model["elements"] if is_wheel(model, e, spec["wheels"], spec["paint"][0][0])]
    rest = [e for e in model["elements"] if not any(e is w for w in wheels)]

    lo, hi = bounds(rest)
    ground = min(lo[1], min(y for _, y in spec["wheels"]["centres"]) - spec["wheels"]["radius"])
    shift = [8 - (lo[0] + hi[0]) / 2, -ground, 8 - (lo[2] + hi[2]) / 2]
    rest = [moved(e, shift) for e in rest]

    models = os.path.join(pack, "assets", NAMESPACE, "models", name)
    textures_dir = os.path.join(pack, "assets", NAMESPACE, "textures/item/vehicle")
    ref = f"{NAMESPACE}:{name}"

    lo, hi = bounds(rest)
    size = [hi[i] - lo[i] for i in range(3)]
    # As large as a slot of a screen has room for, seen from a corner.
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
    write_model(
        os.path.join(models, "glass.json"),
        {"parent": f"{ref}/base", "textures": {"glass": f"{NAMESPACE}:item/vehicle/glass"}, "elements": glass_part(windows)},
    )

    elements, textures, painted, copied = body_part(model, rest, spec["paint"])
    write_model(os.path.join(models, "body.json"), {"parent": f"{ref}/base", "textures": textures, "elements": elements})
    for source, key in copied.items():
        _, _, rows = png.read(os.path.join(source_root, "textures", source + ".png"))
        solid(os.path.join(textures_dir, key + ".png"), rows[0][0])

    write_model(
        os.path.join(models, "pattern.json"),
        {"parent": f"{ref}/base", "textures": {"pattern": f"{NAMESPACE}:item/vehicle/pattern/{PATTERNS[0]}"}, "elements": pattern_part(painted, rest + windows)},
    )
    for pattern in PATTERNS:
        write_model(
            os.path.join(models, f"pattern_{pattern}.json"),
            {"parent": f"{ref}/pattern", "textures": {"pattern": f"{NAMESPACE}:item/vehicle/pattern/{pattern}"}},
        )

    write_model(
        os.path.join(models, "wheels.json"),
        {
            "parent": f"{ref}/base",
            "textures": {"tire": f"{NAMESPACE}:item/vehicle/tire", "rim": f"{NAMESPACE}:item/vehicle/rim/{RIMS[0]}"},
            "elements": wheel_part(spec["wheels"], shift),
        },
    )
    for rim in RIMS:
        write_model(
            os.path.join(models, f"wheels_{rim}.json"),
            {"parent": f"{ref}/wheels", "textures": {"rim": f"{NAMESPACE}:item/vehicle/rim/{rim}"}},
        )

    colours = spec["colours"]
    paints = len(spec["paint"])
    pattern_slot, rim_slot = paints, paints + 1
    parts = [
        {"type": "minecraft:model", "model": f"{ref}/body", "tints": [tint(i, colours[i]) for i in range(paints)]},
        chosen(
            0,
            [(p, {"type": "minecraft:model", "model": f"{ref}/pattern_{p}", "tints": [tint(pattern_slot, colours[pattern_slot])]}) for p in PATTERNS],
            {"type": "minecraft:empty"},
        ),
        chosen(
            1,
            [(r, {"type": "minecraft:model", "model": f"{ref}/wheels_{r}", "tints": [tint(rim_slot, colours[rim_slot])]}) for r in RIMS[1:]],
            {"type": "minecraft:model", "model": f"{ref}/wheels_{RIMS[0]}", "tints": [tint(rim_slot, colours[rim_slot])]},
        ),
    ]
    if spec["wing"]:
        write_model(
            os.path.join(models, "wing.json"),
            {"parent": f"{ref}/base", "textures": {"paint": f"{NAMESPACE}:item/vehicle/paint"}, "elements": wing_part(rest)},
        )
        parts.append(
            chosen(2, [("wing", {"type": "minecraft:model", "model": f"{ref}/wing", "tints": [tint(1, colours[1])]})], {"type": "minecraft:empty"}),
        )
    # Last, for what is seen through the glass to be drawn before it.
    parts.append({"type": "minecraft:model", "model": f"{ref}/glass"})
    write_json(
        os.path.join(pack, "assets", NAMESPACE, "items", name + ".json"),
        {"model": {"type": "minecraft:composite", "models": parts}},
    )

    blocks = [round(v / 16, 2) for v in size]
    print(f"{name}: {len(elements)} body elements, {len(painted)} painted, {len(windows)} of glass, {len(wheels)} wheel elements replaced")
    print(f"  at scale 1: width {blocks[0]}, height {blocks[1]}, length {blocks[2]} blocks")
    for z, y in spec["wheels"]["centres"]:
        print(f"  axle {round((8 - (z + shift[2])) / 16, 2)} blocks ahead of the middle")


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    source_root = os.path.join(sys.argv[1], "assets/minecraft")
    pack = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "pack"))
    textures_dir = os.path.join(pack, "assets", NAMESPACE, "textures/item/vehicle")
    for sub in ("", "pattern", "rim"):
        os.makedirs(os.path.join(textures_dir, sub), exist_ok=True)

    write_json(
        os.path.join(pack, "pack.mcmeta"),
        {"pack": {"pack_format": 64, "description": "Man10Vehicle sample vehicles"}},
    )
    solid(os.path.join(textures_dir, "paint.png"), (255, 255, 255, 255))
    solid(os.path.join(textures_dir, "tire.png"), (24, 24, 24, 255))
    solid(os.path.join(textures_dir, "glass.png"), (30, 40, 52, 96))
    for name, shade in (("stripe", stripe), ("flame", flame), ("checker", checker)):
        pattern_texture(os.path.join(textures_dir, "pattern", name + ".png"), shade)
    for rim in RIMS:
        rim_texture(os.path.join(textures_dir, "rim", rim + ".png"), rim)
    for name, spec in CARS.items():
        convert(name, spec, source_root, pack)


main()

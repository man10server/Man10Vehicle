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
  wheel     one such wheel by itself, as an item of its own, for the plugin to show apart from the body and turn.
  wing      for cars that are given one: rear wings of two kinds, to show a part there is a choice of.
  guard     for cars that are given one: a guard of bars before the grille.
  neon      light under the car, drawn at full brightness and tinted like paint.
  beacon    a lamp on the roof, with an animated texture that blinks.
  sticker   a plate on either side of the car that shows a picture in colours of its own.
  lamps     the brake lamps and the headlights once more, drawn at full brightness, for when the plugin says they are lit.
  plate     number plates front and rear, and a part for each digit on them that shows the digit it is given.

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
        # The colour slots, in the order the item takes its colours in, each with what it is until it is painted.
        "colours": {"body": 0x6495ED, "sub": 0x222222, "pattern": 0xFFFFFF, "rim": 0xC0C0C0, "trim": 0xFFFFFF, "neon": 0x14B4AA},
        # What of the body is painted: the colour slot, the texture that is painted over, where on the car,
        # and whether a pattern goes over it.
        "paint": [
            ("body", "man10/common/cornflowerblue", lambda x, y, z: True, True),
            ("sub", "man10/common/gray13", lambda x, y, z: z >= -1.5, True),
            ("trim", "man10/common/gray0", lambda x, y, z: True, False),
        ],
        # The windows: their texture, and where on the car, the headlights being of the same.
        "glass": ("man10/common/gray10", lambda x, y, z: y > 6),
        # The lamps: their texture, where on the car, and how much of its brightness the texture keeps
        # for when they are out. Lit, they are drawn over at full brightness.
        "lamps": {
            "brake": ("man10/common/red", lambda x, y, z: True, 0.55),
            "head": ("man10/common/gray10", lambda x, y, z: y <= 6, 1.0),
        },
        # What there is a choice of, in the order the item takes its strings in.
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

# The flag the plugin sets on a body whose wheels it shows apart from it: the one after those of the lamps and the nitro.
WHEELS_APART = 3

# The colour of the light a burning nitro throws on the ground, and how far from the middle of the tail its nozzles are.
NITRO_GLOW = 0x4FA8FF
NOZZLE_OFFSET = 4.3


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
    """
    The elements with their painted faces turned white and tinted, each with the number its entry of [paint]
    has in that list. Also answers the textures the part needs, which elements were painted under which
    entry, and the textures that were left as they were.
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
    How far the car reaches along [axis], towards its high end when [sign] is positive, where the other two
    coordinates are those of [at]. None when nothing of it is there.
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


def wheel(x0, x1, cy, cz, radius, plates):
    """
    One wheel on an axle along x, from [x0] to [x1]: a sixteen-sided tyre, and a plate that shows the rim
    texture on each of the sides named in [plates], which are west and east.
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
    """The four wheels where they are on the car, each with its rim on its outer side."""
    out = []
    for z, y in spec["centres"]:
        for side, outer in enumerate(spec["outer"]):
            x0 = outer + shift[0]
            x1 = x0 + (spec["width"] if side == 0 else -spec["width"])
            out += wheel(x0, x1, y + shift[1], z + shift[2], spec["radius"], ["west" if side == 0 else "east"])
    return out


def lone_wheel(spec):
    """
    One wheel by itself, around the middle of the model, for the plugin to show apart from the body
    and turn. It has its rim on both sides, so the one model does for either side of the car.
    """
    half = spec["width"] / 2
    return wheel(8 - half, 8 + half, 8, 8, spec["radius"], ["west", "east"])


def glowing(element):
    """[element], drawn at full brightness whatever the light around it."""
    return dict(element, light_emission=15)


def lamp_part(elements):
    """[elements], which are lamps, once more and a hair larger, to draw over them when they are lit."""
    out = []
    for element in elements:
        lit = dict(element, faces={name: {"uv": [0, 0, 16, 16], "texture": "#lamp"} for name in element["faces"]})
        lit["from"] = [v - 0.03 for v in element["from"]]
        lit["to"] = [v + 0.03 for v in element["to"]]
        out.append(glowing(lit))
    return out


def wing_part(elements, style):
    """A rear wing over the tail: two posts, a blade and its end plates. The GT one stands taller and wider."""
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
        # A lip along the trailing edge of the blade.
        out.append(box([8 - half, top + 0.45, z1 - 0.5], [8 + half, top + 1.1, z1], paint))
    return out


def guard_part(elements):
    """A guard of bars before the grille: two posts either side of the number plate, and a rail under and over it."""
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
    """Light under the car: a bar under either sill, and a sheet of glow on the ground that reaches out past the body."""
    lo, hi = bounds(elements)
    bar = all_faces("#paint", 0)
    # A model has no room beyond -16 and 32, which a long car all but fills.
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
    """A lamp on the roof, over the middle of the cabin, that takes an animated texture."""
    glass_lo, glass_hi = bounds(windows)
    z = (glass_lo[2] + glass_hi[2]) / 2
    roof = reach(elements + windows, 1, 1, [8, 0, z])
    return [
        box([6.8, roof, z - 1.2], [9.2, roof + 0.35, z + 1.2], all_faces("#tire")),
        glowing(box([7.2, roof + 0.35, z - 0.8], [8.8, roof + 1.35, z + 0.8], all_faces("#beacon", 0))),
    ]


def sticker_part(elements, axles):
    """A sticker on either side of the car, below the windows and ahead of where a door has its handle."""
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


# How wide and how tall a number plate is, and each of the four digits on it, in model units.
PLATE = (5.4, 1.7)
DIGIT = (1.15, 1.3)
DIGIT_PITCH = 1.2


def plate_places(elements):
    """Where the number plates go, front and then rear: for each the height of its middle and how far out the car is there."""
    lo, hi = bounds(elements)
    places = []
    for sign, end in ((-1, lo[2]), (1, hi[2])):
        # The plate hangs on the lowest thing in the middle of that end of the car, which is its bumper.
        ends = [bounds([e]) for e in elements]
        ends = [(low, high) for low, high in ends if low[0] <= 8 <= high[0] and abs((high[2] if sign > 0 else low[2]) - end) < 2.5]
        y = min(low[1] for low, _ in ends) + PLATE[1] / 2 + 0.5
        # It stands clear of everything behind it, wherever under it the car comes out furthest.
        under = [[8 + dx * PLATE[0] / 2, y + dy * PLATE[1] / 2, 0] for dx in (-1, -0.5, 0, 0.5, 1) for dy in (-1, 0, 1)]
        out = [z for z in (reach(elements, 2, sign, at) for at in under) if z is not None]
        places.append((y, min(out) if sign < 0 else max(out)))
    return places


def plate_part(elements):
    """The number plates themselves, front and rear, without the number."""
    (front_y, front), (rear_y, rear) = plate_places(elements)
    w, h = PLATE[0] / 2, PLATE[1] / 2
    # The plate is the top of its texture, which is square as textures had better be.
    skin = {"uv": [0, 0, 16, 16 * PLATE[1] / PLATE[0]], "texture": "#plate"}
    return [
        box([8 - w, front_y - h, front - 0.1], [8 + w, front_y + h, front], {"north": skin}),
        box([8 - w, rear_y - h, rear], [8 + w, rear_y + h, rear + 0.1], {"south": skin}),
    ]


def digit_part(elements, position):
    """The place of one digit on both plates. [position] counts from the left as the plate is read."""
    (front_y, front), (rear_y, rear) = plate_places(elements)
    w, h = DIGIT[0] / 2, DIGIT[1] / 2
    # Seen from the front the car's left is on the right, so the first digit is at the high end of x there.
    out = (1.5 - position) * DIGIT_PITCH
    skin = {"uv": [0, 0, 16, 16], "texture": "#digit"}
    return [
        box([8 + out - w, front_y - h, front - 0.13], [8 + out + w, front_y + h, front - 0.1], {"north": skin}),
        box([8 - out - w, rear_y - h, rear + 0.1], [8 - out + w, rear_y + h, rear + 0.13], {"south": skin}),
    ]


def nitro_part(elements):
    """The nitro burning: a jet of flame out of the tail on either side of the plate, and its light on the ground."""
    lo, hi = bounds(elements)
    _, (y, _) = plate_places(elements)
    flame = all_faces("#flame")
    out = []
    for x in (8 - NOZZLE_OFFSET, 8 + NOZZLE_OFFSET):
        rear = reach(elements, 2, 1, [x, y, 0])
        if rear is None:
            rear = hi[2]
        # A model has no room beyond 32, and a long car ends just short of it: the jet is as long as that leaves it.
        tip = min(rear + 2.4, 32)
        out.append(box([x - 0.5, y - 0.5, rear - 0.1], [x + 0.5, y + 0.5, tip], flame))
        out.append(box([x - 0.8, y - 0.8, rear - 0.1], [x + 0.8, y + 0.8, (rear + tip) / 2], flame))
    # Over the light of the neon, which is a sheet like this one.
    out.append(box(
        [1, 0.14, hi[2] - 7],
        [15, 0.16, min(hi[2] + 5, 32)],
        {"up": {"uv": [0, 0, 16, 16], "texture": "#glow", "tintindex": 0}},
    ))
    return [glowing(e) for e in out]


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


# The digits, five pixels wide and seven tall, a row to a string.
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
    """A white plate with a dark rim, in the top of a square texture: as many rows of it as the plate is tall."""
    size = 32
    tall = round(size * PLATE[1] / PLATE[0])
    rows = [[(0, 0, 0, 0)] * size for _ in range(size)]
    for py in range(tall):
        for px in range(size):
            rim = px == 0 or py == 0 or px == size - 1 or py == tall - 1
            rows[py][px] = (40, 40, 40, 255) if rim else (240, 240, 240, 255)
    png.write(path, size, size, rows)


def digit_texture(path, digit):
    """One digit, dark on nothing, a pixel of margin around it."""
    rows = [[(0, 0, 0, 0)] * 8 for _ in range(8)]
    for row, line in enumerate(DIGITS[digit]):
        for column, bit in enumerate(line):
            if bit == "1":
                rows[row][column + 1] = (25, 25, 25, 255)
    png.write(path, 8, 8, rows)


def glow_texture(path):
    """Light on the ground under a car: full under the body, fading out to nothing at the edge of the sheet."""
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
    """A lamp that is lit and then all but out, a frame for each, with the metadata that makes it an animation."""
    rows = [[(255, 255, 255, 255)] * 16 for _ in range(16)] + [[(70, 70, 70, 255)] * 16 for _ in range(16)]
    png.write(path, 16, 32, rows)
    write_json(path + ".mcmeta", {"animation": {"frametime": 6}})


def flame_texture(path):
    """A flame that flickers between shades of blue, a frame for each."""
    shades = [(150, 215, 255), (80, 165, 255), (200, 238, 255), (60, 140, 255)]
    rows = [[shade + (255,)] * 16 for shade in shades for _ in range(16)]
    png.write(path, 16, 16 * len(shades), rows)
    write_json(path + ".mcmeta", {"animation": {"frametime": 2}})


def sticker_texture(path, style):
    """A sticker in colours of its own: a race number in a roundel, or a star."""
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
                # A point of the star every fifth of a turn, and a notch half-way between two.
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


def numbered(index, models):
    """One of [models], by the number at [index] of custom_model_data.floats: the first for 1, the next for 2, and none for 0."""
    return {
        "type": "minecraft:range_dispatch",
        "property": "minecraft:custom_model_data",
        "index": index,
        "entries": [{"threshold": number + 1, "model": model} for number, model in enumerate(models)],
        "fallback": {"type": "minecraft:empty"},
    }


def flagged(index, model):
    """[model] while the flag at [index] of custom_model_data.flags is set, and nothing while it is not."""
    return {
        "type": "minecraft:condition",
        "property": "minecraft:custom_model_data",
        "index": index,
        "on_true": model,
        "on_false": {"type": "minecraft:empty"},
    }


def unflagged(index, model):
    """[model] unless the flag at [index] of custom_model_data.flags is set."""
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
    # The wings over the wheels are as near the axles as the wheels themselves, and of the first paint.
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
        """The tint that reads the colour slot called [slot] off the item."""
        return tint(list(spec["colours"]).index(slot), spec["colours"][slot])

    def part(file, textures, elements):
        """Writes a part of the car, and answers what an item model calls it."""
        write_model(os.path.join(models, file + ".json"), {"parent": f"{ref}/base", "textures": textures, "elements": elements})
        return f"{ref}/{file}"

    def variant(of, file, textures):
        """Writes a part that is another with other textures."""
        write_model(os.path.join(models, file + ".json"), {"parent": f"{ref}/{of}", "textures": textures})
        return f"{ref}/{file}"

    def shown(model_name, *tints):
        return {"type": "minecraft:model", "model": model_name, "tints": list(tints)} if tints else {"type": "minecraft:model", "model": model_name}

    def choice(option, cases, fallback={"type": "minecraft:empty"}):
        """One of [cases], by what the item says of [option]. An option the car does not have is left out."""
        if option not in spec["options"]:
            return []
        return [chosen(spec["options"].index(option), cases, fallback)]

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
        """The model called [shape], wheels or wheel, with the rims the item says, in the rim colour."""
        rims = [(r, shown(variant(shape, f"{shape}_{r}", {"rim": f"{texture}/rim/{r}"}), colour("rim"))) for r in RIMS]
        return (choice("wheels", rims[1:], rims[0][1]) or [rims[0][1]])[0]

    part("wheels", {"tire": f"{texture}/tire", "rim": f"{texture}/rim/{RIMS[0]}"}, wheel_part(spec["wheels"], shift))
    # Left out when the plugin shows the wheels apart from the body, which it says with the flag after those below.
    parts.append(unflagged(WHEELS_APART, rimmed("wheels")))
    # A wheel by itself, which is given the same colours and choices as the whole car.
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

    # The plugin sets a flag for each lamp that is lit: the brake lamps first, the headlights second.
    for flag, lamp in enumerate(("brake", "head")):
        source, where, _ = spec["lamps"][lamp]
        lamps = [e for e in model["elements"] if texture_of(model, e) == source and where(*middle(e))]
        lamps = [e for e in rest if any(moved(l, shift) == e for l in lamps)]
        parts.append(flagged(flag, shown(part(f"lamp_{lamp}", {"lamp": f"{texture}/lamp_{lamp}"}, lamp_part(lamps)))))

    # The flag after those of the lamps is set while the nitro burns.
    burning = part("nitro", {"flame": f"{texture}/flame", "glow": f"{texture}/glow"}, nitro_part(rest))
    parts.append(flagged(2, shown(burning, constant(NITRO_GLOW))))

    # The plugin gives the number of the car digit by digit, each one more than it is, so that nothing stands for no plate.
    parts.append(numbered(0, [shown(part("plate", {"plate": f"{texture}/plate"}, plate_part(rest)))]))
    for position in range(4):
        part(f"digit_{position}", {"digit": f"{texture}/digit/0"}, digit_part(rest, position))
        parts.append(numbered(position, [
            shown(variant(f"digit_{position}", f"digit_{position}_{d}", {"digit": f"{texture}/digit/{d}"})) for d in range(10)
        ]))

    # Last, for what is seen through the glass to be drawn before it.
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

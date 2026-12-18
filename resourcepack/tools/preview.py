"""Draws Minecraft JSON models from the side, the top, the front and at an angle, to look at without the game.

usage: preview.py out.png model.json [model.json ...] [--colour key=RRGGBB ...]

Several models are drawn together, as the parts of one vehicle are. Faces are flat colours, not textures:
one colour per texture, unless --colour gives another. Its key is part of a texture's path, or tintN
for the faces of tint index N. What a texture leaves clear is drawn all the same.
"""
import json
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import png  # noqa: E402

PALETTE = [(100, 149, 237), (60, 60, 60), (20, 20, 20), (150, 150, 150), (220, 40, 40), (240, 160, 30), (240, 240, 240)]

FACES = {
    "north": ((0, 0, -1), [(1, 1, 0), (0, 1, 0), (0, 0, 0), (1, 0, 0)]),
    "south": ((0, 0, 1), [(0, 1, 1), (1, 1, 1), (1, 0, 1), (0, 0, 1)]),
    "west": ((-1, 0, 0), [(0, 1, 0), (0, 1, 1), (0, 0, 1), (0, 0, 0)]),
    "east": ((1, 0, 0), [(1, 1, 1), (1, 1, 0), (1, 0, 0), (1, 0, 1)]),
    "up": ((0, 1, 0), [(0, 1, 0), (1, 1, 0), (1, 1, 1), (0, 1, 1)]),
    "down": ((0, -1, 0), [(0, 0, 1), (1, 0, 1), (1, 0, 0), (0, 0, 0)]),
}


def rotate(point, rotation):
    if not rotation or not rotation.get("angle"):
        return point
    angle = math.radians(rotation["angle"])
    origin = rotation["origin"]
    p = [point[i] - origin[i] for i in range(3)]
    c, s = math.cos(angle), math.sin(angle)
    axis = rotation["axis"]
    if axis == "x":
        p = [p[0], p[1] * c - p[2] * s, p[1] * s + p[2] * c]
    elif axis == "y":
        p = [p[0] * c + p[2] * s, p[1], -p[0] * s + p[2] * c]
    else:
        p = [p[0] * c - p[1] * s, p[0] * s + p[1] * c, p[2]]
    return [p[i] + origin[i] for i in range(3)]


def quads(model, colours):
    out = []
    for element in model.get("elements", []):
        lo, hi = element["from"], element["to"]
        for name, face in element.get("faces", {}).items():
            normal, corners = FACES[name]
            points = [rotate([hi[i] if c[i] else lo[i] for i in range(3)], element.get("rotation")) for c in corners]
            n = rotate(list(normal), dict(element.get("rotation") or {}, origin=[0, 0, 0])) if element.get("rotation") else list(normal)
            key = face.get("texture")
            colour = colours(model, key, face)
            out.append((points, n, colour))
    return out


def draw(canvas, depth, quad, project, ox, oy, scale, light):
    points, normal, colour = quad
    view = project(normal)
    if view[2] <= 0.01:
        return
    shade = 0.45 + 0.55 * max(0.0, sum(normal[i] * light[i] for i in range(3)))
    rgb = tuple(min(255, int(c * shade)) for c in colour[:3])
    pts = [project(p) for p in points]
    xs = [ox + p[0] * scale for p in pts]
    ys = [oy - p[1] * scale for p in pts]
    zs = [p[2] for p in pts]
    z = sum(zs) / 4
    x0, x1 = int(math.floor(min(xs))), int(math.ceil(max(xs)))
    y0, y1 = int(math.floor(min(ys))), int(math.ceil(max(ys)))
    height, width = len(canvas), len(canvas[0])
    for y in range(max(y0, 0), min(y1 + 1, height)):
        for x in range(max(x0, 0), min(x1 + 1, width)):
            px, py = x + 0.5, y + 0.5
            sign = 0
            inside = True
            for i in range(4):
                ax, ay = xs[i], ys[i]
                bx, by = xs[(i + 1) % 4], ys[(i + 1) % 4]
                cross = (bx - ax) * (py - ay) - (by - ay) * (px - ax)
                if abs(cross) < 1e-9:
                    continue
                s = 1 if cross > 0 else -1
                if sign == 0:
                    sign = s
                elif s != sign:
                    inside = False
                    break
            if inside and z > depth[y][x]:
                depth[y][x] = z
                canvas[y][x] = rgb + (255,)


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    out = sys.argv[1]
    paths = []
    overrides = {}
    args = sys.argv[2:]
    while args:
        arg = args.pop(0)
        if arg == "--colour":
            key, value = args.pop(0).split("=")
            overrides[key] = tuple(int(value[j:j + 2], 16) for j in (0, 2, 4))
        else:
            paths.append(arg)
    assigned = {}

    def colours(model, key, face):
        name = model.get("textures", {}).get((key or "#")[1:], key)
        tint = face.get("tintindex")
        if tint is not None and ("tint%d" % tint) in overrides:
            return overrides["tint%d" % tint]
        for needle, value in overrides.items():
            if needle in str(name):
                return value
        if name not in assigned:
            assigned[name] = PALETTE[len(assigned) % len(PALETTE)]
        return assigned[name]

    all_quads = []
    for path in paths:
        all_quads += quads(json.load(open(path)), colours)

    scale = float(os.environ.get("RSCALE", "12"))
    views = [
        ("side", lambda p: (p[2], p[1], -p[0]), 640, 380),
        ("top", lambda p: (p[2], -p[0], p[1]), 640, 420),
        ("front", lambda p: (p[0], p[1], -p[2]), 460, 380),
    ]
    a, b = math.radians(215), math.radians(28)

    def angled(p):
        x = p[0] * math.cos(a) + p[2] * math.sin(a)
        z = -p[0] * math.sin(a) + p[2] * math.cos(a)
        y = p[1] * math.cos(b) - z * math.sin(b)
        z2 = p[1] * math.sin(b) + z * math.cos(b)
        return (x, y, z2)

    views.append(("angle", angled, 640, 420))
    light = (-0.4, 0.8, -0.45)
    norm = math.sqrt(sum(v * v for v in light))
    light = tuple(v / norm for v in light)

    tiles = []
    for name, project, width, height in views:
        canvas = [[(235, 235, 235, 255)] * width for _ in range(height)]
        depth = [[-1e9] * width for _ in range(height)]
        pts = [project(p) for q in all_quads for p in q[0]]
        cx = (min(p[0] for p in pts) + max(p[0] for p in pts)) / 2
        cy = (min(p[1] for p in pts) + max(p[1] for p in pts)) / 2
        for quad in all_quads:
            draw(canvas, depth, quad, project, width / 2 - cx * scale, height / 2 + cy * scale, scale, light)
        tiles.append(canvas)
    # Two rows of two views, each view padded to the size of its cell.
    blank = (235, 235, 235, 255)
    rows = []
    for left, right in ((tiles[0], tiles[1]), (tiles[2], tiles[3])):
        for y in range(max(len(left), len(right))):
            row = []
            for tile in (left, right):
                line = tile[y] if y < len(tile) else []
                row += line + [blank] * (640 - len(line))
            rows.append(row)
    png.write(out, len(rows[0]), len(rows), rows)


main()

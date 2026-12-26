#!/usr/bin/env python3
"""Generates the Hytale asset pack from the 1.21.1 NeoForge assets.

Usage: python tools/convert_assets.py
Writes into src/main/resources/{Common,Server} and src/main/resources/rtc_data. Requires Pillow.
"""
import hashlib
import json
import math
import os
import shutil
import sys

from PIL import Image, ImageDraw

from rtc_blocks import (BLOCKS, BULB_TEXTURES, CATEGORIES, CONCRETE_COLORS, ITEMS, LANG_EXTRA, SOUNDS)

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
MC_ASSETS = os.path.join(PROJECT, '..', '1.21.1', 'neoforge', 'src', 'main', 'resources', 'assets',
                         'realistictrafficcontrol')
OUT = os.path.join(PROJECT, 'src', 'main', 'resources')

NS = 'realistictrafficcontrol'
PACK = 'RealisticTrafficControl'
LANG_FILE = 'rtc'

# Hytale props are 32 units per block. Boxes are authored at DENSITY x size with 1/DENSITY stretch so the
# fixed one-texel-per-unit UV rule yields 64 texels per block (enough for the mod's 64px textures).
UNITS = 32
DENSITY = 2
PX_PER_BLOCK = UNITS * DENSITY
ICON_SIZE = 64

warnings = []


def warn(msg):
    if msg not in warnings:
        warnings.append(msg)


# ---------------------------------------------------------------------------------------------- math

def mat_identity():
    return [[1.0 if i == j else 0.0 for j in range(4)] for i in range(4)]


def mat_mul(a, b):
    return [[sum(a[i][k] * b[k][j] for k in range(4)) for j in range(4)] for i in range(4)]


def mat_translate(x, y, z):
    m = mat_identity()
    m[0][3], m[1][3], m[2][3] = x, y, z
    return m


def mat_scale(x, y, z):
    m = mat_identity()
    m[0][0], m[1][1], m[2][2] = x, y, z
    return m


def mat_rotate(axis, deg):
    r = math.radians(deg)
    c, s = math.cos(r), math.sin(r)
    m = mat_identity()
    if axis == 'x':
        m[1][1], m[1][2], m[2][1], m[2][2] = c, -s, s, c
    elif axis == 'y':
        m[0][0], m[0][2], m[2][0], m[2][2] = c, s, -s, c
    else:
        m[0][0], m[0][1], m[1][0], m[1][1] = c, -s, s, c
    return m


def mat_apply(m, p):
    return [m[i][0] * p[0] + m[i][1] * p[1] + m[i][2] * p[2] + m[i][3] for i in range(3)]


def mat_from_ops(ops):
    m = mat_identity()
    for op in ops:
        if op[0] == 't':
            m = mat_mul(m, mat_translate(op[1], op[2], op[3]))
        elif op[0] == 'r':
            m = mat_mul(m, mat_rotate(op[1], op[2]))
        elif op[0] == 's':
            m = mat_mul(m, mat_scale(op[1], op[2], op[3]))
        elif op[0] == 'ry_center':
            m = mat_mul(m, mat_translate(0.5, 0.5, 0.5))
            m = mat_mul(m, mat_rotate('y', op[1]))
            m = mat_mul(m, mat_translate(-0.5, -0.5, -0.5))
        else:
            raise ValueError(op)
    return m


def mat_rotation_and_scale(m):
    s = math.sqrt(m[0][0] ** 2 + m[1][0] ** 2 + m[2][0] ** 2)
    r = [[m[i][j] / s for j in range(3)] for i in range(3)]
    return r, s


def mat3_mul(a, b):
    return [[sum(a[i][k] * b[k][j] for k in range(3)) for j in range(3)] for i in range(3)]


def mat3_apply(r, v):
    return [r[i][0] * v[0] + r[i][1] * v[1] + r[i][2] * v[2] for i in range(3)]


def quat_from_mat3(r):
    tr = r[0][0] + r[1][1] + r[2][2]
    if tr > 0:
        s = math.sqrt(tr + 1.0) * 2
        w, x, y, z = 0.25 * s, (r[2][1] - r[1][2]) / s, (r[0][2] - r[2][0]) / s, (r[1][0] - r[0][1]) / s
    elif r[0][0] > r[1][1] and r[0][0] > r[2][2]:
        s = math.sqrt(1.0 + r[0][0] - r[1][1] - r[2][2]) * 2
        w, x, y, z = (r[2][1] - r[1][2]) / s, 0.25 * s, (r[0][1] + r[1][0]) / s, (r[0][2] + r[2][0]) / s
    elif r[1][1] > r[2][2]:
        s = math.sqrt(1.0 + r[1][1] - r[0][0] - r[2][2]) * 2
        w, x, y, z = (r[0][2] - r[2][0]) / s, (r[0][1] + r[1][0]) / s, 0.25 * s, (r[1][2] + r[2][1]) / s
    else:
        s = math.sqrt(1.0 + r[2][2] - r[0][0] - r[1][1]) * 2
        w, x, y, z = (r[1][0] - r[0][1]) / s, (r[0][2] + r[2][0]) / s, (r[1][2] + r[2][1]) / s, 0.25 * s
    n = math.sqrt(w * w + x * x + y * y + z * z)
    return x / n, y / n, z / n, w / n


def rnd(v):
    v = round(v, 4)
    return 0.0 if v == 0 else v


# ---------------------------------------------------------------------------------------------- textures

_tex_cache = {}


def concrete_texture(color):
    rgb = tuple(int(color[i:i + 2], 16) for i in (1, 3, 5))
    img = Image.new('RGBA', (16, 16))
    seed = 7
    for y in range(16):
        for x in range(16):
            seed = (seed * 1103515245 + 12345) & 0x7fffffff
            d = (seed % 9) - 4
            img.putpixel((x, y), tuple(max(0, min(255, c + d)) for c in rgb) + (255,))
    return img


def bark_texture():
    img = Image.new('RGBA', (16, 16))
    seed = 11
    for x in range(16):
        seed = (seed * 1103515245 + 12345) & 0x7fffffff
        col = (seed % 5) - 2
        for y in range(16):
            seed = (seed * 1103515245 + 12345) & 0x7fffffff
            d = col * 8 + (seed % 7) - 3
            img.putpixel((x, y), (max(0, 102 + d), max(0, 78 + d), max(0, 48 + d), 255))
    return img


def load_texture(tex_id):
    if tex_id in _tex_cache:
        return _tex_cache[tex_id]
    img = None
    if tex_id.startswith('rtc:solid/'):
        img = Image.new('RGBA', (16, 16), tex_id.split('/')[1])
    else:
        ns, path = tex_id.split(':', 1) if ':' in tex_id else ('minecraft', tex_id)
        if ns == NS:
            f = os.path.join(MC_ASSETS, 'textures', path.replace('/', os.sep) + '.png')
            if os.path.exists(f):
                img = Image.open(f).convert('RGBA')
                if os.path.exists(f + '.mcmeta') and img.height > img.width:
                    img = img.crop((0, 0, img.width, img.width))
            else:
                warn('missing texture ' + tex_id)
        else:
            name = path.split('/')[-1]
            if name.endswith('_concrete') and name[:-9] in CONCRETE_COLORS:
                img = concrete_texture(CONCRETE_COLORS[name[:-9]])
            elif name == 'oak_log':
                img = bark_texture()
            else:
                warn('vanilla texture substituted: ' + tex_id)
    if img is None:
        img = Image.new('RGBA', (16, 16), (255, 0, 255, 255))
    _tex_cache[tex_id] = img
    return img


def sample_face(tex_id, uv, rotation, out_w, out_h):
    """Crops `uv` (0..16 space, may be reversed for mirroring) and returns it rotated onto a out_w x out_h face."""
    src = load_texture(tex_id)
    sx, sy = src.width / 16.0, src.height / 16.0
    u1, v1, u2, v2 = uv
    flip_x, flip_y = u1 > u2, v1 > v2
    x0, x1 = sorted((u1 * sx, u2 * sx))
    y0, y1 = sorted((v1 * sy, v2 * sy))
    if x1 - x0 < 1e-3:
        x1 = x0 + 0.01
    if y1 - y0 < 1e-3:
        y1 = y0 + 0.01
    sw, sh = (out_h, out_w) if rotation in (90, 270) else (out_w, out_h)
    img = src.transform((sw, sh), Image.Transform.EXTENT, (x0, y0, x1, y1), Image.Resampling.NEAREST)
    if flip_x:
        img = img.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
    if flip_y:
        img = img.transpose(Image.Transpose.FLIP_TOP_BOTTOM)
    if rotation == 90:
        img = img.transpose(Image.Transpose.ROTATE_270)
    elif rotation == 180:
        img = img.transpose(Image.Transpose.ROTATE_180)
    elif rotation == 270:
        img = img.transpose(Image.Transpose.ROTATE_90)
    return img


# ---------------------------------------------------------------------------------------------- MC models

_model_cache = {}

VANILLA_MODELS = {
    'block/cube': {
        'elements': [{
            'from': [0, 0, 0], 'to': [16, 16, 16],
            'faces': {d: {'texture': '#' + d} for d in ('down', 'up', 'north', 'south', 'west', 'east')}}]},
    'block/cube_all': {
        'parent': 'block/cube',
        'textures': {d: '#all' for d in ('down', 'up', 'north', 'south', 'west', 'east')}},
    'block/block': {},
    'item/generated': {},
    'item/handheld': {'parent': 'item/generated'},
}


def model_key(ref):
    ref = ref.replace('minecraft:', '')
    if ref.startswith(NS + ':'):
        return ref
    return ref


def load_model_json(ref):
    key = model_key(ref)
    if key in VANILLA_MODELS:
        return VANILLA_MODELS[key]
    if key.startswith(NS + ':'):
        path = key.split(':', 1)[1]
        f = os.path.join(MC_ASSETS, 'models', path.replace('/', os.sep) + '.json')
        if os.path.exists(f):
            with open(f, encoding='utf-8') as fh:
                return json.load(fh)
    warn('missing model ' + ref)
    return {}


def resolve_model(ref, tex_overrides=None):
    """Returns (elements, textures, generated_layers) with the parent chain flattened."""
    chain = []
    cur = ref
    while cur:
        d = load_model_json(cur)
        chain.append(d)
        cur = d.get('parent')
    textures, elements, generated = {}, None, False
    for d in reversed(chain):
        textures.update(d.get('textures', {}))
        if 'elements' in d:
            elements = d['elements']
    if any(model_key(c) in ('item/generated',) for c in [ref] + [d.get('parent', '') for d in chain]):
        generated = True
    if tex_overrides:
        textures.update(tex_overrides)
    return elements or [], textures, generated


def resolve_texture(ref, textures, depth=0):
    if ref is None or depth > 10:
        return None
    if ref.startswith('#'):
        return resolve_texture(textures.get(ref[1:]), textures, depth + 1)
    return ref


DEFAULT_UV = {
    'north': lambda f, t: [16 - t[0], 16 - t[1], 16 - f[0], 16 - f[1]],
    'south': lambda f, t: [f[0], 16 - t[1], t[0], 16 - f[1]],
    'west': lambda f, t: [f[2], 16 - t[1], t[2], 16 - f[1]],
    'east': lambda f, t: [16 - t[2], 16 - t[1], 16 - f[2], 16 - f[1]],
    'up': lambda f, t: [f[0], f[2], t[0], t[2]],
    'down': lambda f, t: [f[0], 16 - t[2], t[0], 16 - f[2]],
}

HY_FACE = {'north': 'back', 'south': 'front', 'west': 'left', 'east': 'right', 'up': 'top', 'down': 'bottom'}


def face_extent(direction, size):
    """Width/height of a box face in the box's local units (matches Hytale's per-face UV area)."""
    sx, sy, sz = size
    return {'north': (sx, sy), 'south': (sx, sy), 'west': (sz, sy), 'east': (sz, sy),
            'up': (sx, sz), 'down': (sx, sz)}[direction]


def face_corners(direction, f, t):
    """Image top-left, top-right, bottom-left corners of a face in element space (Blockbench/Java convention)."""
    x1, y1, z1 = f
    x2, y2, z2 = t
    return {
        'north': ((x2, y2, z1), (x1, y2, z1), (x2, y1, z1)),
        'south': ((x1, y2, z2), (x2, y2, z2), (x1, y1, z2)),
        'west': ((x1, y2, z1), (x1, y2, z2), (x1, y1, z1)),
        'east': ((x2, y2, z2), (x2, y2, z1), (x2, y1, z2)),
        'up': ((x1, y2, z1), (x2, y2, z1), (x1, y2, z2)),
        'down': ((x1, y1, z2), (x2, y1, z2), (x1, y1, z1)),
    }[direction]


# ---------------------------------------------------------------------------------------------- assembly

class Face:
    __slots__ = ('direction', 'tex', 'uv', 'rotation', 'w', 'h', 'corners', 'box')

    def __init__(self, direction, tex, uv, rotation, w, h, corners, box):
        self.direction, self.tex, self.uv, self.rotation = direction, tex, uv, rotation
        self.w, self.h, self.corners, self.box = w, h, corners, box


class Box:
    __slots__ = ('name', 'pivot', 'quat', 'offset', 'size', 'faces', 'shading')

    def __init__(self, name, pivot, quat, offset, size, shading):
        self.name, self.pivot, self.quat, self.offset, self.size = name, pivot, quat, offset, size
        self.faces = []
        self.shading = shading


def block_to_hytale(p):
    return [(p[0] - 0.5) * UNITS, p[1] * UNITS, (p[2] - 0.5) * UNITS]


def assemble(parts, root_ops):
    """Flattens parts (MC models and synthetic elements under transform chains) into Hytale boxes."""
    root = mat_from_ops(root_ops)
    boxes = []
    for part in parts:
        if part.get('model'):
            elements, textures, _ = resolve_model(NS + ':block/' + part['model'] if ':' not in part['model']
                                                  else part['model'], part.get('textures'))
        else:
            elements, textures = part.get('elements', []), dict(part.get('textures', {}))
        textures.update(part.get('tex', {}))
        m = mat_mul(root, mat_from_ops(part.get('ops', [])))
        if part.get('px', True):
            m = mat_mul(m, mat_scale(1 / 16.0, 1 / 16.0, 1 / 16.0))
        r_part, scale = mat_rotation_and_scale(m)
        for idx, el in enumerate(elements):
            f, t = el['from'], el['to']
            lo = [min(f[i], t[i]) for i in range(3)]
            hi = [max(f[i], t[i]) for i in range(3)]
            rot = el.get('rotation')
            if rot and rot.get('angle'):
                origin = rot.get('origin', [8, 8, 8])
                r_el = mat_rotation_and_scale(mat_rotate(rot['axis'], rot['angle']))[0]
            else:
                origin = [(lo[i] + hi[i]) / 2 for i in range(3)]
                r_el = [[1, 0, 0], [0, 1, 0], [0, 0, 1]]
            r_world = mat3_mul(r_part, r_el)
            pivot_block = mat_apply(m, origin)
            center = [(lo[i] + hi[i]) / 2 for i in range(3)]
            offset_block = [(center[i] - origin[i]) * scale for i in range(3)]
            size_block = [(hi[i] - lo[i]) * scale for i in range(3)]
            box = Box(el.get('name') or '%s_%d' % (part.get('model') or 'part', idx),
                      block_to_hytale(pivot_block), quat_from_mat3(r_world),
                      [v * UNITS for v in offset_block], [v * UNITS for v in size_block],
                      'fullbright' if part.get('glow') else 'standard')

            def to_world(p, _origin=origin, _r=r_world, _pivot=pivot_block, _s=scale):
                local = [(p[i] - _origin[i]) * _s for i in range(3)]
                v = mat3_apply(_r, local)
                return [_pivot[i] + v[i] for i in range(3)]

            for direction, face in el.get('faces', {}).items():
                tex = resolve_texture(face.get('texture'), textures)
                if tex is None:
                    continue
                ew, eh = face_extent(direction, size_block)
                if ew < 1e-5 or eh < 1e-5:
                    continue
                uv = face.get('uv') or DEFAULT_UV[direction](lo, hi)
                w = max(1, int(math.ceil(ew * PX_PER_BLOCK - 1e-3)))
                h = max(1, int(math.ceil(eh * PX_PER_BLOCK - 1e-3)))
                corners = tuple(to_world(c) for c in face_corners(direction, lo, hi))
                box.faces.append(Face(direction, tex, uv, face.get('rotation', 0), w, h, corners, box))
            if box.faces:
                boxes.append(box)
    return boxes


def pack(faces):
    """Shelf-packs face rectangles; returns (width, height) and sets face.atlas offsets."""
    if not faces:
        return 32, 32, {}
    area = sum(f.w * f.h for f in faces)
    widest = max(f.w for f in faces)
    width = 32
    while width < max(widest, math.sqrt(area) * 1.15):
        width *= 2
    order = sorted(range(len(faces)), key=lambda i: (-faces[i].h, -faces[i].w))
    x = y = shelf = 0
    placed = {}
    for i in order:
        f = faces[i]
        if x + f.w > width:
            x, y, shelf = 0, y + shelf, 0
        placed[i] = (x, y)
        x += f.w
        shelf = max(shelf, f.h)
    height = y + shelf
    height = int(math.ceil(height / 32.0)) * 32
    width = int(math.ceil(width / 32.0)) * 32
    return width, height, placed


def build_model(boxes, swaps=None):
    """Returns (blockymodel_json, atlas_image, faces)."""
    swaps = swaps or {}
    faces = [f for b in boxes for f in b.faces]
    width, height, placed = pack(faces)
    atlas = Image.new('RGBA', (width, height), (0, 0, 0, 0))
    face_images = []
    for i, f in enumerate(faces):
        tex = swaps.get(f.tex, f.tex)
        img = sample_face(tex, f.uv, f.rotation, f.w, f.h)
        atlas.paste(img, placed[i])
        face_images.append(img)
    nodes = []
    fi = 0
    for n, b in enumerate(boxes):
        layout = {}
        for f in b.faces:
            ox, oy = placed[faces.index(f)]
            layout[HY_FACE[f.direction]] = {'offset': {'x': ox, 'y': oy}, 'mirror': {'x': False, 'y': False},
                                             'angle': 0}
        nodes.append({
            'id': str(n + 1),
            'name': b.name,
            'position': {'x': rnd(b.pivot[0]), 'y': rnd(b.pivot[1]), 'z': rnd(b.pivot[2])},
            'orientation': {'x': rnd(b.quat[0]), 'y': rnd(b.quat[1]), 'z': rnd(b.quat[2]), 'w': rnd(b.quat[3])},
            'shape': {
                'type': 'box',
                'offset': {'x': rnd(b.offset[0]), 'y': rnd(b.offset[1]), 'z': rnd(b.offset[2])},
                'stretch': {'x': 1.0 / DENSITY, 'y': 1.0 / DENSITY, 'z': 1.0 / DENSITY},
                'settings': {'size': {'x': rnd(b.size[0] * DENSITY), 'y': rnd(b.size[1] * DENSITY),
                                      'z': rnd(b.size[2] * DENSITY)}},
                'textureLayout': layout,
                'unwrapMode': 'custom',
                'visible': True,
                'doubleSided': False,
                'shadingMode': b.shading,
            },
            'children': [],
        })
        fi += len(b.faces)
    model = {'nodes': nodes, 'format': 'prop', 'lod': 'auto'}
    return model, atlas, list(zip(faces, face_images))


# ---------------------------------------------------------------------------------------------- icons

def render_icon(face_imgs, flat=None):
    if flat is not None:
        img = flat.copy()
        img.thumbnail((ICON_SIZE, ICON_SIZE), Image.Resampling.NEAREST)
        canvas = Image.new('RGBA', (ICON_SIZE, ICON_SIZE), (0, 0, 0, 0))
        scale = ICON_SIZE // max(1, max(flat.size)) or 1
        big = flat.resize((flat.width * scale, flat.height * scale), Image.Resampling.NEAREST) if scale > 1 else img
        canvas.paste(big, ((ICON_SIZE - big.width) // 2, (ICON_SIZE - big.height) // 2), big)
        return canvas
    yaw, pitch = math.radians(-35), math.radians(28)

    def proj(p):
        x, y, z = p[0] - 0.5, p[1], p[2] - 0.5
        x1 = x * math.cos(yaw) + z * math.sin(yaw)
        z1 = -x * math.sin(yaw) + z * math.cos(yaw)
        y2 = y * math.cos(pitch) - z1 * math.sin(pitch)
        z2 = y * math.sin(pitch) + z1 * math.cos(pitch)
        return x1, -y2, z2

    quads = []
    for f, img in face_imgs:
        tl, tr, bl = (proj(c) for c in f.corners)
        ux, uy = tr[0] - tl[0], tr[1] - tl[1]
        vx, vy = bl[0] - tl[0], bl[1] - tl[1]
        if ux * vy - uy * vx <= 1e-9:
            continue
        depth = (tl[2] + tr[2] + bl[2] + (tr[2] + bl[2] - tl[2])) / 4
        shade = {'up': 1.0, 'down': 0.5, 'north': 0.8, 'south': 0.8, 'east': 0.65, 'west': 0.65}[f.direction]
        quads.append((depth, tl, tr, bl, img, shade))
    if not quads:
        return Image.new('RGBA', (ICON_SIZE, ICON_SIZE), (0, 0, 0, 0))
    xs = [p[0] for q in quads for p in q[1:4]] + [q[2][0] + q[3][0] - q[1][0] for q in quads]
    ys = [p[1] for q in quads for p in q[1:4]] + [q[2][1] + q[3][1] - q[1][1] for q in quads]
    minx, maxx, miny, maxy = min(xs), max(xs), min(ys), max(ys)
    ss = 4
    size = ICON_SIZE * ss
    margin = size * 0.06
    k = (size - 2 * margin) / max(maxx - minx, maxy - miny, 1e-6)
    offx = (size - (maxx - minx) * k) / 2 - minx * k
    offy = (size - (maxy - miny) * k) / 2 - miny * k
    canvas = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    for depth, tl, tr, bl, img, shade in sorted(quads, key=lambda q: q[0]):
        p0 = (tl[0] * k + offx, tl[1] * k + offy)
        p1 = (tr[0] * k + offx, tr[1] * k + offy)
        p2 = (bl[0] * k + offx, bl[1] * k + offy)
        w, h = img.size
        a, b = (p1[0] - p0[0]) / w, (p2[0] - p0[0]) / h
        d, e = (p1[1] - p0[1]) / w, (p2[1] - p0[1]) / h
        det = a * e - b * d
        if abs(det) < 1e-9:
            continue
        ia, ib, id_, ie = e / det, -b / det, -d / det, a / det
        c = -(ia * p0[0] + ib * p0[1])
        f_ = -(id_ * p0[0] + ie * p0[1])
        src = img
        if shade < 1.0:
            r, g, bch, al = img.split()
            r, g, bch = (ch.point(lambda v, s=shade: int(v * s)) for ch in (r, g, bch))
            src = Image.merge('RGBA', (r, g, bch, al))
        warped = src.transform((size, size), Image.Transform.AFFINE, (ia, ib, c, id_, ie, f_),
                               Image.Resampling.NEAREST)
        canvas.alpha_composite(warped)
    return canvas.resize((ICON_SIZE, ICON_SIZE), Image.Resampling.LANCZOS)


# ---------------------------------------------------------------------------------------------- blockstates

def pascal_id(name):
    return 'RTC_' + '_'.join(p[:1].upper() + p[1:] for p in name.split('_'))


def load_blockstate(name):
    f = os.path.join(MC_ASSETS, 'blockstates', name + '.json')
    if not os.path.exists(f):
        return None
    with open(f, encoding='utf-8') as fh:
        return json.load(fh)


def when_matches(when, props):
    if 'OR' in when:
        return any(when_matches(w, props) for w in when['OR'])
    for k, v in when.items():
        allowed = str(v).lower().split('|')
        if str(props.get(k, '')).lower() not in allowed:
            return False
    return True


def blockstate_parts(name, props):
    bs = load_blockstate(name)
    if bs is None:
        warn('no blockstate for ' + name)
        return []
    parts = []

    def as_part(apply):
        entries = apply if isinstance(apply, list) else [apply]
        e = entries[0]
        ops = []
        if e.get('y'):
            ops.append(('ry_center', -e['y']))
        if e.get('x'):
            ops.append(('t', 0.5, 0.5, 0.5))
            ops.append(('r', 'x', -e['x']))
            ops.append(('t', -0.5, -0.5, -0.5))
        return {'model': e['model'].split(':', 1)[1].replace('block/', ''), 'ops': ops}

    if 'variants' in bs:
        variants = bs['variants']
        chosen = None
        for key, val in variants.items():
            kv = dict(p.split('=') for p in key.split(',') if '=' in p)
            if all(str(props.get(k, kv[k])).lower() == kv[k].lower() for k in kv):
                chosen = val
                break
        if chosen is None:
            chosen = next(iter(variants.values()))
        parts.append(as_part(chosen))
    else:
        for p in bs['multipart']:
            if 'when' in p and not when_matches(p['when'], props):
                continue
            entries = p['apply'] if isinstance(p['apply'], list) else [p['apply']]
            for e in entries:
                parts.append(as_part(e))
    return parts


# ---------------------------------------------------------------------------------------------- output helpers

def write_json(rel, data):
    path = os.path.join(OUT, rel.replace('/', os.sep))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8', newline='\n') as fh:
        json.dump(data, fh, indent=2)
        fh.write('\n')


def write_png(rel, img):
    path = os.path.join(OUT, rel.replace('/', os.sep))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, optimize=True)


def avg_color(img):
    px = [p for p in img.getdata() if p[3] > 128]
    if not px:
        return '#808080'
    r = sum(p[0] for p in px) // len(px)
    g = sum(p[1] for p in px) // len(px)
    b = sum(p[2] for p in px) // len(px)
    return '#%02x%02x%02x' % (r, g, b)


def hitbox_from_boxes(boxes, spec):
    if spec.get('hitbox'):
        return spec['hitbox']
    pts = []
    for b in boxes:
        for f in b.faces:
            for c in f.corners:
                pts.append(c)
    if not pts:
        return [[0, 0, 0, 1, 1, 1]]
    lo = [min(p[i] for p in pts) for i in range(3)]
    hi = [max(p[i] for p in pts) for i in range(3)]
    limit = [1.0, spec.get('max_height', 3.0), 1.0]
    lo = [min(max(0.0, lo[i]), limit[i]) for i in range(3)]
    hi = [min(max(0.0, hi[i]), limit[i]) for i in range(3)]
    for i in range(3):
        if hi[i] - lo[i] < 0.1:
            mid = min(max((hi[i] + lo[i]) / 2, 0.05), limit[i] - 0.05)
            lo[i], hi[i] = mid - 0.05, mid + 0.05
    return [[round(v, 3) for v in lo + hi]]


# ---------------------------------------------------------------------------------------------- conversion

def root_ops(spec=None):
    """MC rotation 0 / facing=north blocks already face +Z toward the placer, which matches Hytale's front."""
    spec = spec or {}
    ops = [('t', 0, 0, spec['_shift_z'])] if spec.get('_shift_z') else []
    deg = spec.get('root_rot', 0)
    if deg:
        ops += [('t', 0.5, 0, 0.5), ('r', 'y', deg), ('t', -0.5, 0, -0.5)]
    return ops


def fit_back(spec):
    """Pole-mounted MC frames hang into the cell behind them; pull them forward so the back is flush with z=0."""
    if not spec.get('fit_back'):
        return
    boxes = assemble(spec_parts(spec, None), root_ops(dict(spec, _shift_z=0)))
    min_z = min((c[2] for b in boxes for f in b.faces for c in f.corners), default=0.0)
    spec['_shift_z'] = -min_z if min_z < 0 else 0


def spec_parts(spec, state_name=None):
    if 'parts_fn' in spec:
        return spec['parts_fn'](state_name)
    if 'parts' in spec:
        return spec['parts']
    return blockstate_parts(spec.get('blockstate', spec['mc']), spec.get('props', {}))


lang = {}
data_out = {'traffic_lights': {}, 'blocks': {}}


def convert_block(spec):
    hid = spec.get('id') or pascal_id(spec['mc'])
    folder = 'Blocks/%s/%s' % (PACK, hid)
    fit_back(spec)
    states = spec.get('states') or {}
    state_names = [None] + list(states.keys())
    models_by_hash = {}
    textures_by_hash = {}
    results = {}
    default_boxes = None
    for st in state_names:
        st_spec = states.get(st, {}) if st else {}
        parts = st_spec.get('parts') if 'parts' in st_spec else spec_parts(spec, st)
        boxes = assemble(parts, root_ops(spec))
        if st is None:
            default_boxes = boxes
        model, atlas, face_imgs = build_model(boxes, st_spec.get('swap'))
        mtext = json.dumps(model, sort_keys=True)
        mh = hashlib.sha1(mtext.encode()).hexdigest()[:10]
        if mh not in models_by_hash:
            mname = '%s/%s.blockymodel' % (folder, 'Model' if not models_by_hash else 'Model_' + (st or 'Default'))
            models_by_hash[mh] = mname
            write_json('Common/' + mname, model)
        th = hashlib.sha1(atlas.tobytes() + str(atlas.size).encode()).hexdigest()[:10]
        if th not in textures_by_hash:
            tname = '%s/%s.png' % (folder, 'Texture' if not textures_by_hash else 'Texture_' + (st or 'Default'))
            textures_by_hash[th] = tname
            write_png('Common/' + tname, atlas)
        results[st] = (models_by_hash[mh], textures_by_hash[th], atlas, face_imgs)
    default_model, default_tex, default_atlas, default_faces = results[None]

    icon = render_icon(default_faces if not spec.get('icon_state') else results[spec['icon_state']][3])
    write_png('Common/Icons/ItemsGenerated/%s.png' % hid, icon)

    hit = hitbox_from_boxes(default_boxes, spec)
    write_json('Server/Item/Block/Hitboxes/%s/%s.json' % (PACK, hid), {
        'Boxes': [{'Min': {'X': b[0], 'Y': b[1], 'Z': b[2]}, 'Max': {'X': b[3], 'Y': b[4], 'Z': b[5]}} for b in hit]})

    material = spec.get('sound', 'Metal')
    block_type = {
        'Material': 'Solid',
        'DrawType': 'Model',
        'Opacity': 'Transparent',
        'CustomModel': default_model,
        'CustomModelTexture': [{'Texture': default_tex, 'Weight': 1}],
        'HitboxType': hid,
        'VariantRotation': spec.get('rotation', 'NESW'),
        'Flags': {},
        'Gathering': {'Soft': {'IsWeaponBreakable': False}},
        'BlockParticleSetId': material,
        'BlockSoundSetId': material,
        'PhysicalMaterialId': material,
        'ParticleColor': avg_color(default_atlas),
    }
    if spec.get('rotation') == 'None':
        del block_type['VariantRotation']
    if spec.get('light'):
        block_type['Light'] = {'Color': spec['light']}
    if spec.get('use'):
        block_type['Interactions'] = {'Use': {'Interactions': [{'Type': 'RTC_UseBlock'}]}}
        block_type['InteractionHint'] = 'rtc.interactionHints.%s' % spec.get('hint', 'configure')
    if spec.get('component'):
        block_type['BlockEntity'] = {'Components': {spec['component']: spec.get('component_data', {})}}
    if states:
        defs = {}
        for st in states:
            mname, tname, _, _ = results[st]
            d = {}
            if mname != default_model:
                d['CustomModel'] = mname
            if tname != default_tex:
                d['CustomModelTexture'] = [{'Texture': tname, 'Weight': 1}]
            if states[st].get('light') is not None:
                d['Light'] = {'Color': states[st]['light']} if states[st]['light'] else None
            elif spec.get('light') and states[st].get('light', 'keep') is None:
                d['Light'] = None
            defs[st] = d
        block_type['State'] = {'Definitions': defs}

    item = {
        'TranslationProperties': {'Name': '%s.items.%s.name' % (LANG_FILE, hid)},
        'Icon': 'Icons/ItemsGenerated/%s.png' % hid,
        'Categories': ['%s.%s' % (PACK, spec['cat'])] if spec.get('cat') else [],
        'PlayerAnimationsId': 'Block',
        'MaxStack': spec.get('stack', 64),
        'Interactions': {'Primary': 'Block_Primary', 'Secondary': 'Block_Secondary'},
        'BlockType': block_type,
        'ItemSoundSetId': 'ISS_Items_Metal' if material == 'Metal' else 'ISS_Blocks_Stone',
        'Tags': {'Type': ['Furniture'], 'Family': [PACK]},
    }
    if not spec.get('cat'):
        del item['Categories']
    write_json('Server/Item/Items/%s/%s.json' % (PACK, hid), item)

    lang['items.%s.name' % hid] = spec.get('name') or mc_name(spec['mc'])
    data_out['blocks'][hid] = {'mc': spec['mc'], 'states': list(states.keys())}
    if 'bulbs' in spec:
        data_out['traffic_lights'][hid] = {'bulbs': [b[2] for b in spec['bulbs']]}
    print('block', hid, '(%d states)' % len(states))


def convert_item(spec):
    hid = spec.get('id') or pascal_id(spec['mc'])
    folder = 'Items/%s/%s' % (PACK, hid)
    model_ref = spec.get('model', NS + ':item/' + spec['mc'])
    elements, textures, generated = resolve_model(model_ref)
    if generated or not elements:
        tex = resolve_texture('#layer0', textures) or (NS + ':item/' + spec['mc'])
        flat = load_texture(tex)
        elements = [{
            'from': [0, 0, 7.5], 'to': [16, 16, 8.5],
            'faces': {'north': {'uv': [16, 0, 0, 16], 'texture': '#s'},
                      'south': {'uv': [0, 0, 16, 16], 'texture': '#s'}}}]
        parts = [{'elements': elements, 'textures': {'s': tex}}]
        icon = render_icon(None, flat=flat)
    else:
        parts = [{'model': model_ref}]
        icon = None
    boxes = assemble(parts, root_ops(spec))
    model, atlas, face_imgs = build_model(boxes)
    write_json('Common/%s/Model.blockymodel' % folder, model)
    write_png('Common/%s/Texture.png' % folder, atlas)
    if icon is None:
        icon = render_icon(face_imgs)
    write_png('Common/Icons/ItemsGenerated/%s.png' % hid, icon)
    item = {
        'TranslationProperties': {'Name': '%s.items.%s.name' % (LANG_FILE, hid)},
        'Icon': 'Icons/ItemsGenerated/%s.png' % hid,
        'Categories': ['%s.%s' % (PACK, spec.get('cat', 'Tools'))],
        'Model': '%s/Model.blockymodel' % folder,
        'Texture': '%s/Texture.png' % folder,
        'MaxStack': spec.get('stack', 1),
        'Quality': 'Common',
        'PlayerAnimationsId': 'Block',
        'ItemSoundSetId': 'ISS_Items_Metal',
        'Tags': {'Type': ['Tool'], 'Family': [PACK]},
    }
    if spec.get('description'):
        item['TranslationProperties']['Description'] = '%s.items.%s.description' % (LANG_FILE, hid)
        lang['items.%s.description' % hid] = spec['description']
    if spec.get('use'):
        item['Interactions'] = {'Secondary': {'Interactions': [{'Type': 'RTC_UseTool'}]}}
    write_json('Server/Item/Items/%s/%s.json' % (PACK, hid), item)
    lang['items.%s.name' % hid] = spec.get('name') or mc_name(spec['mc'])
    print('item ', hid)


_mc_lang = None


def mc_name(name):
    global _mc_lang
    if _mc_lang is None:
        with open(os.path.join(MC_ASSETS, 'lang', 'en_us.json'), encoding='utf-8') as fh:
            _mc_lang = json.load(fh)
    for key in ('block.%s.%s.name', 'item.%s.%s.name', 'block.%s.%s', 'item.%s.%s'):
        v = _mc_lang.get(key % (NS, name))
        if v:
            return v.replace('(RTC) ', '')
    return ' '.join(p.capitalize() for p in name.split('_'))


def convert_sounds():
    for name, (file, attn) in SOUNDS.items():
        src = os.path.join(MC_ASSETS, 'sounds', file + '.ogg')
        dst_rel = 'Common/Sounds/%s/%s.ogg' % (PACK, file)
        dst = os.path.join(OUT, dst_rel.replace('/', os.sep))
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copyfile(src, dst)
        write_json('Server/Audio/SoundEvents/%s/%s.json' % (PACK, name), {
            'AudioCategory': 'AudioCat_SFX',
            'Layers': [{'Files': ['Sounds/%s/%s.ogg' % (PACK, file)]}],
            'Volume': 0,
            'MaxInstance': 8,
            'Parent': attn,
        })
        print('sound', name)


def convert_category():
    children = []
    for cid, (label, icon_item) in CATEGORIES.items():
        icon_rel = 'Icons/ItemCategories/%s_%s.png' % (PACK, cid)
        src = os.path.join(OUT, 'Common', 'Icons', 'ItemsGenerated', icon_item + '.png')
        write_png('Common/' + icon_rel, Image.open(src).resize((48, 48), Image.Resampling.LANCZOS))
        children.append({'Id': cid, 'Name': '%s.ui.itemcategory.%s' % (LANG_FILE, cid.lower()), 'Icon': icon_rel})
        lang['ui.itemcategory.%s' % cid.lower()] = label
    write_json('Server/Item/Category/CreativeLibrary/%s.json' % PACK, {
        'Icon': 'Icons/ItemCategories/%s.png' % PACK,
        'Order': 10,
        'Children': children,
    })
    src = os.path.join(OUT, 'Common', 'Icons', 'ItemsGenerated', CATEGORIES['Traffic_Lights'][1] + '.png')
    icon = Image.open(src).resize((88, 88), Image.Resampling.LANCZOS)
    write_png('Common/Icons/ItemCategories/%s.png' % PACK, icon)


def write_lang():
    lang.update(LANG_EXTRA)
    path = os.path.join(OUT, 'Server', 'Languages', 'en-US', LANG_FILE + '.lang')
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8', newline='\n') as fh:
        for k in sorted(lang):
            fh.write('%s = %s\n' % (k, lang[k]))


def clean():
    for rel in ('Common/Blocks/' + PACK, 'Common/Items/' + PACK, 'Common/Sounds/' + PACK,
                'Server/Item/Items/' + PACK, 'Server/Item/Block/Hitboxes/' + PACK,
                'Server/Audio/SoundEvents/' + PACK):
        p = os.path.join(OUT, rel.replace('/', os.sep))
        if os.path.isdir(p):
            shutil.rmtree(p)
    for folder, prefix in (('ItemsGenerated', 'RTC_'), ('ItemCategories', PACK)):
        icons = os.path.join(OUT, 'Common', 'Icons', folder)
        if os.path.isdir(icons):
            for f in os.listdir(icons):
                if f.startswith(prefix):
                    os.remove(os.path.join(icons, f))


def main():
    if not os.path.isdir(MC_ASSETS):
        sys.exit('1.21.1 assets not found at ' + MC_ASSETS)
    only = set(sys.argv[1:])
    if not only:
        clean()
    for spec in BLOCKS:
        if only and spec['mc'] not in only and spec.get('id') not in only:
            continue
        convert_block(spec)
    for spec in ITEMS:
        if only and spec['mc'] not in only:
            continue
        convert_item(spec)
    if not only:
        convert_sounds()
        convert_category()
        write_lang()
        data_out['bulb_textures'] = sorted(BULB_TEXTURES)
        write_json('rtc_data/blocks.json', data_out)
    for w in warnings:
        print('WARN', w)


if __name__ == '__main__':
    main()

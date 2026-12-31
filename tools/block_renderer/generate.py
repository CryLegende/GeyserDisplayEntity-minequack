"""Generate the block renderer's data from a vanilla Java client jar.

Bedrock has no entity that draws an arbitrary block scaled and rotated freely, so block displays (and item displays of
block items) are drawn by the resource pack: a list of geometries and a list of textures, and one render controller that
picks one of each by number. One draw per block, whatever its shape. This script produces:

  * src/main/resources/block_render.tsv - per block, its blockstate rules leading to a shape (geometry + texture),
    and per block item the shape of its item model. The extension reads it at startup.
  * pack/textures/geyser_display/blocks/*.png - the block textures (first animation frame, biome tint baked in). A block
    that shows several textures has them side by side in one image.
  * pack/entity, pack/models/entity, pack/render_controllers, pack/animations - the files that list those textures.

Every box of a model is drawn, with its UVs and rotations. Geometries are shared: all the wooden stairs use the same
three, each with its own texture, and every block with the same texture on six sides uses the same cube. A blockstate's x
and y rotations are left to the extension, which turns the drawn block, so a barrel lying down has its hoops the right way.

Usage: uv run --with pillow python tools/block_renderer/generate.py <client.jar> [repo root]
"""
import io, itertools, json, math, sys, zipfile
from pathlib import Path

from PIL import Image

FACES = ["north", "south", "east", "west", "up", "down"]
NORMALS = {"north": (0, 0, -1), "south": (0, 0, 1), "east": (1, 0, 0), "west": (-1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0)}
DIRECTION = {v: k for k, v in NORMALS.items()}

# Which Bedrock geometry face shows each Java face. The pack's bone space has Z flipped against Java's world axes,
# so north and south swap. Bedrock geometry files name east the side at -X, so east and west swap too
BEDROCK_FACE = {"north": "south", "south": "north", "east": "west", "west": "east", "up": "up", "down": "down"}

# Java draws a chest without a block model: a chest-sized box with the texture of the closest block stands in for it
CHESTS = {"chest": "oak_planks", "trapped_chest": "oak_planks", "ender_chest": "obsidian", "copper_chest": "copper_block",
          "exposed_copper_chest": "exposed_copper", "weathered_copper_chest": "weathered_copper",
          "oxidized_copper_chest": "oxidized_copper", "waxed_copper_chest": "copper_block",
          "waxed_exposed_copper_chest": "exposed_copper", "waxed_weathered_copper_chest": "weathered_copper",
          "waxed_oxidized_copper_chest": "oxidized_copper"}

# Default biome colours for tinted faces (plains), as Java's BlockColors would use outside a world
GRASS, FOLIAGE = (0x91, 0xBD, 0x59), (0x77, 0xAB, 0x2F)
TINTS = {
    **{b: GRASS for b in ("grass_block", "short_grass", "tall_grass", "fern", "large_fern", "potted_fern", "sugar_cane", "bush")},
    "birch_leaves": (0x80, 0xA7, 0x55), "spruce_leaves": (0x61, 0x99, 0x61), "lily_pad": (0x20, 0x80, 0x30),
    "water": (0x3F, 0x76, 0xE4), "water_cauldron": (0x3F, 0x76, 0xE4),
}


class Assets:
    def __init__(self, jar):
        self.zip = zipfile.ZipFile(jar)
        self.names = set(self.zip.namelist())
        self.model_cache = {}

    def json(self, path):
        return json.loads(self.zip.read(path))

    @staticmethod
    def location(ref, kind):
        ns, _, path = ref.partition(":") if ":" in ref else ("minecraft", "", ref)
        return f"assets/{ns}/{kind}/{path}"

    def model(self, ref):
        """Resolved (textures, elements) of a model, following parents."""
        ref = ref if ":" in ref else "minecraft:" + ref
        if ref in self.model_cache:
            return self.model_cache[ref]
        path = self.location(ref, "models") + ".json"
        if path not in self.names:
            self.model_cache[ref] = ({}, None)
            return self.model_cache[ref]
        data = self.json(path)
        textures, elements = ({}, None)
        if "parent" in data and not data["parent"].startswith("builtin/"):
            textures, elements = self.model(data["parent"])
            textures = dict(textures)
        textures.update(data.get("textures", {}))
        if "elements" in data:
            elements = data["elements"]
        self.model_cache[ref] = (textures, elements)
        return self.model_cache[ref]


def resolve_texture(textures, ref, depth=0):
    # Since 1.21.11 a texture can also be {"sprite": ..., "force_translucent": ...}
    sprite = lambda r: r.get("sprite", "") if isinstance(r, dict) else r
    ref = sprite(ref)
    while ref.startswith("#") and depth < 16:
        ref = sprite(textures.get(ref[1:], ""))
        depth += 1
    return None if not ref or ref.startswith("#") else (ref if ":" in ref else "minecraft:" + ref)


def default_uv(face, lo, hi):
    """Java's UV of a face without one: [u1, v1, u2, v2]."""
    (x1, y1, z1), (x2, y2, z2) = lo, hi
    return {"down": [x1, 16 - z2, x2, 16 - z1], "up": [x1, z1, x2, z2],
            "north": [16 - x2, 16 - y2, 16 - x1, 16 - y1], "south": [x1, 16 - y2, x2, 16 - y1],
            "west": [z1, 16 - y2, z2, 16 - y1], "east": [16 - z2, 16 - y2, 16 - z1, 16 - y1]}[face]


def turned_uv(uv, quarter_turns):
    """The UV that shows, in a texture turned clockwise by that many quarter turns, what uv shows turned on its face."""
    for _ in range(quarter_turns % 4):
        u1, v1, u2, v2 = uv
        uv = [16 - v2, u1, 16 - v1, u2]
    return uv


def element_rotation(element):
    """(angles x y z, origin) of an element's own rotation, or None."""
    rotation = element.get("rotation")
    if not rotation:
        return None
    if "axis" in rotation:
        angles = [rotation.get("angle", 0) if rotation["axis"] == axis else 0 for axis in "xyz"]
    else:
        angles = [rotation.get(axis, 0) for axis in "xyz"]
    return (angles, rotation.get("origin", [8, 8, 8])) if any(angles) else None


def number(v):
    v = round(v, 4)
    return int(v) if v == int(v) else v


def rotation_matrix(x, y):
    """Java's ModelRotation: rotateYXZ(-y, -x, 0), in exact 90 degree steps."""
    def rx(a):
        c, s = [(1, 0), (0, 1), (-1, 0), (0, -1)][(a // 90) % 4]
        return [[1, 0, 0], [0, c, -s], [0, s, c]]
    def ry(a):
        c, s = [(1, 0), (0, 1), (-1, 0), (0, -1)][(a // 90) % 4]
        return [[c, 0, s], [0, 1, 0], [-s, 0, c]]
    def mul(a, b):
        return [[sum(a[i][k] * b[k][j] for k in range(3)) for j in range(3)] for i in range(3)]
    return mul(ry(-y), rx(-x))


def apply(m, v):
    return tuple(sum(m[i][k] * v[k] for k in range(3)) for i in range(3))


class Generator:
    def __init__(self, assets):
        self.assets = assets
        self.textures = {}      # (texture, tint) -> index
        self.translucent = set()
        self.shapes = {}        # shape tuple -> index
        self.images = {}        # index -> PIL image
        self.geometries = {}    # (tiles, cubes, texture height) as JSON -> index
        # The first geometries have fixed numbers: a player head and a head with a hat (skyhand/HeadPack.java: six faces of
        # 8 x 8 side by side; Java draws the hat 0.25 px bigger), then a flat item (tools/flat_items_pack.py: a plate with
        # one face, at the front; the pack draws both its sides)
        for grown in (0, 0.25):
            self.geometry(6, [{"origin": [number(4 - grown), number(-grown), number(-12 - grown)],
                               "size": [number(8 + 2 * grown)] * 3,
                               "uv": {BEDROCK_FACE[f]: {"uv": [8 * i, 0], "uv_size": [8, 8]} for i, f in enumerate(FACES)}}], 8)
        self.geometry(1, [{"origin": [0, 0, -8.5], "size": [16, 16, 1], "uv": {BEDROCK_FACE["south"]: {"uv": [0, 0], "uv_size": [16, 16]}}}])

    def geometry(self, tiles, cubes, size=16):
        return self.geometries.setdefault(json.dumps([tiles, cubes, size]), len(self.geometries))

    def texture(self, name, tint):
        key = (name, tint)
        if key in self.textures:
            return self.textures[key]
        path = self.assets.location(name, "textures") + ".png"
        if path not in self.assets.names:
            return -1
        image = Image.open(io.BytesIO(self.assets.zip.read(path))).convert("RGBA")
        if image.height > image.width:  # animated strip: first frame
            image = image.crop((0, 0, image.width, image.width))
        if tint:
            pixels = image.load()
            for px in range(image.width):
                for py in range(image.height):
                    r, g, b, a = pixels[px, py]
                    pixels[px, py] = (r * tint[0] // 255, g * tint[1] // 255, b * tint[2] // 255, a)
        return self.add_image(key, image)

    def add_image(self, key, image):
        if key in self.textures:
            return self.textures[key]
        index = len(self.textures)
        self.textures[key] = index
        self.images[index] = image
        alphas = {a for _, _, _, a in image.getdata()}
        if any(0 < a < 255 for a in alphas):
            self.translucent.add(index)
        return index

    def tile(self, layers, quarter_turns):
        """A 16 x 16 texture: these (texture, tint) drawn over one another, turned clockwise."""
        images = [self.images[index] for index in layers]
        out = Image.new("RGBA", (16, 16))
        for image in images:
            image = image if image.size == (16, 16) else image.resize((16, 16), Image.NEAREST)
            out = Image.alpha_composite(out, image)
        return out.rotate(-90 * quarter_turns, expand=True) if quarter_turns else out

    def rule(self, parts, owner):
        """(shape, x, y) drawing these (model, x, y, uvlock) together: the shape, and the turns left to the extension."""
        if len(parts) == 1:
            model, x, y, uvlock = parts[0]
            _, elements = self.assets.model(model)
            if not elements:
                return None
            if self.is_plain(elements):
                # One box: a locked texture doesn't turn with its block, so that box is turned here
                shape = self.box(model, owner, x, y) if uvlock else self.box(model, owner)
                return None if shape is None else (shape, 0, 0) if uvlock else (shape, x, y)
            shape = self.baked([(model, 0, 0)], owner)
            return None if shape is None else (shape, x, y)
        # Connected blocks: the same shape turned a quarter is the same geometry
        turned = []
        for turn in (0, 90, 180, 270):
            turned.append((sorted((m, x, (y - turn) % 360) for m, x, y, _ in parts), turn))
        parts, turn = min(turned)
        shape = self.baked(parts, owner)
        return None if shape is None else (shape, 0, turn)

    @staticmethod
    def is_plain(elements):
        if len(elements) != 1 or element_rotation(elements[0]):
            return False
        element = elements[0]
        for name, face in element.get("faces", {}).items():
            if face.get("rotation"):
                return False
            uv = face.get("uv")
            if uv and any(abs(a - b) > 0.01 for a, b in zip(uv, default_uv(name, element["from"], element["to"]))):
                return False
        return True

    def baked(self, parts, owner):
        """The shape of models drawn with a geometry of their own, every box of them."""
        tiles, cubes, translucent = [], [], False
        for model, x, y in parts:
            textures, elements = self.assets.model(model)
            boxes = []   # [element, {face: [layers, uv, turns]}]
            for element in elements or []:
                faces = {}
                flat = [a == b for a, b in zip(element["from"], element["to"])]
                for name in FACES:
                    face = element.get("faces", {}).get(name)
                    texture = face and resolve_texture(textures, face.get("texture", ""))
                    if not texture:
                        continue
                    # The pack draws both sides of a face: the back of a flat box would fight with its front
                    axis = [i for i in range(3) if NORMALS[name][i]][0]
                    if flat[axis] and any(NORMALS[other][axis] for other in faces):
                        continue
                    tint = TINTS.get(owner, FOLIAGE) if "tintindex" in face else None
                    index = self.texture(texture, tint)
                    if index < 0:
                        continue
                    uv = face.get("uv") or default_uv(name, element["from"], element["to"])
                    faces[name] = [[index], list(uv), face.get("rotation", 0) // 90]
                if not faces:
                    continue
                # A second box right on the first (the tinted sides of a grass block) is painted over its textures
                under = next((b for b in boxes if b[0]["from"] == element["from"] and b[0]["to"] == element["to"]
                              and element_rotation(b[0]) == element_rotation(element)), None)
                if under and all(n not in under[1] or under[1][n][1:] == f[1:] for n, f in faces.items()):
                    for name, face in faces.items():
                        if name in under[1]:
                            under[1][name][0] += face[0]
                        else:
                            under[1][name] = face
                    continue
                boxes.append([element, faces])
            for element, faces in boxes:
                (x1, y1, z1), (x2, y2, z2) = element["from"], element["to"]
                rotation = element_rotation(element)
                if rotation and element["rotation"].get("rescale"):
                    angles, origin = rotation
                    around = [i for i in range(3) if angles[i]]
                    if len(around) == 1:
                        grow = 1 / math.cos(math.radians(abs(angles[around[0]])))
                        a, b = [x1, y1, z1], [x2, y2, z2]
                        for i in range(3):
                            if i != around[0]:
                                a[i] = origin[i] + (a[i] - origin[i]) * grow
                                b[i] = origin[i] + (b[i] - origin[i]) * grow
                        (x1, y1, z1), (x2, y2, z2) = a, b
                # Bedrock's bone space has Z flipped against Java's, and turns the other way around X
                cube = {"origin": [number(x1), number(y1), number(-z2)],
                        "size": [number(x2 - x1), number(y2 - y1), number(z2 - z1)], "uv": {}}
                if rotation:
                    (ax, ay, az), (ox, oy, oz) = rotation
                    cube["pivot"] = [number(ox), number(oy), number(-oz)]
                    cube["rotation"] = [number(ax), number(-ay), number(-az)]
                elif x or y:
                    # A part turned by the blockstate, around the block's centre. On the cube itself: the client shares a
                    # bone's own rotation between geometries that name it the same
                    cube["pivot"] = [8, 8, -8]
                    cube["rotation"] = [-x, y, 0]
                for name, (layers, uv, turns) in faces.items():
                    tile = (tuple(layers), turns % 4)
                    if tile not in tiles:
                        tiles.append(tile)
                    if any(layer in self.translucent for layer in layers[:1]):
                        translucent = True
                    u1, v1, u2, v2 = turned_uv(uv, turns)
                    cube["uv"][BEDROCK_FACE[name]] = {"uv": [number(u1 + 16 * tiles.index(tile)), number(v1)],
                                                     "uv_size": [number(u2 - u1), number(v2 - v1)]}
                cubes.append(cube)
        return self.shape(tiles, cubes, translucent) if cubes else None

    def shape(self, tiles, cubes, translucent):
        """The number of a shape: tiles are (textures drawn over one another, quarter turns), side by side."""
        if len(tiles) == 1 and len(tiles[0][0]) == 1 and tiles[0][1] == 0 and self.images[tiles[0][0][0]].size == (16, 16):
            texture = tiles[0][0][0]
        else:
            sheet = Image.new("RGBA", (16 * len(tiles), 16))
            for i, (layers, turns) in enumerate(tiles):
                sheet.paste(self.tile(layers, turns), (16 * i, 0))
            texture = self.add_image(tuple(tiles), sheet)
        key = (self.geometry(len(tiles), cubes), texture, 1 if translucent else 0)
        return self.shapes.setdefault(key, len(self.shapes))

    def box(self, model_ref, owner, x=0, y=0):
        """The shape of a model of one plain box, turned by the blockstate with its textures left upright."""
        textures, elements = self.assets.model(model_ref)
        element = elements[0]
        rot = rotation_matrix(x, y)
        corners = [apply(rot, (cx - 8, cy - 8, cz - 8)) for cx in (element["from"][0], element["to"][0])
                   for cy in (element["from"][1], element["to"][1]) for cz in (element["from"][2], element["to"][2])]
        lo = [min(c[i] for c in corners) + 8 for i in range(3)]
        hi = [max(c[i] for c in corners) + 8 for i in range(3)]
        faces = {}
        for name, face in element.get("faces", {}).items():
            texture = resolve_texture(textures, face.get("texture", ""))
            index = self.texture(texture, TINTS.get(owner, FOLIAGE) if "tintindex" in face else None) if texture else -1
            if index >= 0:
                faces[DIRECTION[apply(rot, NORMALS[name])]] = index
        return self.plain(lo, hi, faces)

    def plain(self, lo, hi, faces):
        """The shape of a box with Java's default UVs and this texture per face."""
        if not faces:
            return None
        tiles, uv = [], {}
        for name in FACES:
            if name not in faces:
                continue
            tile = ((faces[name],), 0)
            if tile not in tiles:
                tiles.append(tile)
            u1, v1, u2, v2 = default_uv(name, lo, hi)
            uv[BEDROCK_FACE[name]] = {"uv": [number(u1 + 16 * tiles.index(tile)), number(v1)], "uv_size": [number(u2 - u1), number(v2 - v1)]}
        cube = {"origin": [number(lo[0]), number(lo[1]), number(-hi[2])], "size": [number(b - a) for a, b in zip(lo, hi)], "uv": uv}
        return self.shape(tiles, [cube], any(index in self.translucent for index in faces.values()))


def condition(when):
    """Multipart 'when' as alternatives separated by '||', each a comma list of prop=v1|v2 (all must hold)."""
    if not when:
        return "*"
    if "OR" in when or "or" in when:
        return "||".join(condition(w) for w in when.get("OR", when.get("or")))
    if "AND" in when or "and" in when:
        merged = {}
        for w in when.get("AND", when.get("and")):
            merged.update(w)
        return condition(merged)
    return ",".join(f"{k}={v}" for k, v in when.items())


def combinations(multipart, most=64):
    """(condition, parts shown) for every state of a connected block, when they are few enough. A wall's low and tall sides
    count as the same: low."""
    def alternatives(when):
        if not when:
            return [{}]
        for word in ("OR", "or"):
            if word in when:
                return [a for w in when[word] for a in alternatives(w)]
        for word in ("AND", "and"):
            if word in when:
                out = [{}]
                for w in when[word]:
                    out = [{**a, **b} for a in out for b in alternatives(w)]
                return out
        return [{k: str(v).lower().split("|") for k, v in when.items()}]

    rules = [(alternatives(p.get("when")), p["apply"]) for p in multipart]
    values = {}
    for rule, _ in rules:
        for alternative in rule:
            for name, allowed in alternative.items():
                values.setdefault(name, set()).update(allowed)
    for name, found in values.items():
        if found & {"true", "false"}:
            found |= {"true", "false"}
        if found & {"low", "tall"}:
            found.discard("tall")
            found |= {"none", "low"}
    names = sorted(values)
    if not names or math.prod(len(values[n]) for n in names) > most:
        return []
    out = []
    for combination in itertools.product(*(sorted(values[n]) for n in names)):
        state = dict(zip(names, combination))
        parts = [apply_ for rule, apply_ in rules
                 if any(all(state[k] in allowed for k, allowed in a.items()) for a in rule)]
        if parts:
            when = ",".join(f"{k}={'low|tall' if v == 'low' else v}" for k, v in state.items())
            out.append((when, parts))
    return out


def main():
    jar = sys.argv[1]
    root = Path(sys.argv[2]) if len(sys.argv) > 2 else Path(__file__).resolve().parents[2]
    assets = Assets(jar)
    gen = Generator(assets)

    # Sanity checks on the rotation convention: a furnace facing east shows its front east,
    # an x-axis log shows its ends east and west
    furnace = gen.assets.model("minecraft:block/furnace")[1][0]["faces"]
    assert DIRECTION[apply(rotation_matrix(0, 90), NORMALS["north"])] == "east", "furnace y=90"
    assert DIRECTION[apply(rotation_matrix(90, 90), NORMALS["up"])] in ("east", "west"), "log x=90 y=90"

    lines, missing = [], []
    blockstates = sorted(n for n in assets.names if n.startswith("assets/minecraft/blockstates/") and n.endswith(".json"))
    for path in blockstates:
        block = "minecraft:" + path.rsplit("/", 1)[1][:-5]
        owner = block.split(":")[1]
        data = assets.json(path)
        found = False
        def line(kind, when, parts):
            rule = gen.rule([(a["model"], a.get("x", 0), a.get("y", 0), a.get("uvlock", False)) for a in parts], owner)
            if rule is not None:
                lines.append(f"{kind}\t{block}\t{when}\t" + "\t".join(map(str, rule)))
            return rule is not None

        first = lambda a: a[0] if isinstance(a, list) else a
        for key, apply_ in data.get("variants", {}).items():
            found |= line("variant", key, [first(apply_)])
        if "multipart" in data:
            for when, parts in combinations(data["multipart"]):
                found |= line("variant", when, [first(p) for p in parts])
            for part in data["multipart"]:
                found |= line("part", condition(part.get("when")), [first(part["apply"])])
        if not found:
            missing.append(block)

    items = 0
    for path in sorted(n for n in assets.names if n.startswith("assets/minecraft/items/") and n.endswith(".json")):
        model = assets.json(path).get("model", {})
        if model.get("type") not in ("minecraft:model", "model"):
            continue
        item = "minecraft:" + path.rsplit("/", 1)[1][:-5]
        _, elements = assets.model(model["model"])
        # Only 3D models: flat item sprites are drawn fine by the item rig already
        if not elements or model["model"].split(":")[-1].startswith("item/generated"):
            continue
        rule = gen.rule([(model["model"], 0, 0, False)], item.split(":")[1])
        if rule is not None:
            lines.append(f"item\t{item}\t{rule[0]}")
            items += 1

    for chest, like in CHESTS.items():
        texture = gen.texture(f"minecraft:block/{like}", None)
        if texture >= 0:
            lines.append(f"standin\tminecraft:{chest}\t{gen.plain([1, 0, 1], [15, 14, 15], {f: texture for f in FACES})}")

    shape_lines = [f"shape\t{index}\t" + "\t".join(str(v) for v in key) for key, index in sorted(gen.shapes.items(), key=lambda kv: kv[1])]
    out = root / "src/main/resources/block_render.tsv"
    out.write_text("# Generated by tools/block_renderer/generate.py - do not edit\n"
                   "# shape: index, geometry, texture, flags (1 = translucent, 4 = flat item, 8 = held like a tool)\n"
                   "# variant, part: block, state, shape, blockstate rotation x and y left to turn\n"
                   + "\n".join(shape_lines + lines) + "\n")

    write_pack(root / "pack", gen)
    print(f"blocks: {len(blockstates) - len(missing)} of {len(blockstates)} (no model box: {len(missing)}), "
          f"block items: {items}, shapes: {len(gen.shapes)}, geometries: {len(gen.geometries)}, textures: {len(gen.textures)} ({len(gen.translucent)} translucent)")


# The first geometries of the pack, for player heads: without and with a hat
HEADS = ("head", "hat")


def write_pack(pack, gen):
    textures_dir = pack / "textures/geyser_display/blocks"
    textures_dir.mkdir(parents=True, exist_ok=True)
    for old in textures_dir.glob("*.png"):
        old.unlink()
    for index, image in gen.images.items():
        image.save(textures_dir / f"{index}.png", optimize=True)
    count = len(gen.textures)

    # Every geometry has the same bones: the display's translation and left rotation, its scale, its right rotation
    geometries = []
    for description, index in gen.geometries.items():
        tiles, cubes, size = json.loads(description)
        geometries.append({
            "description": {"identifier": f"geometry.geyser_model_{index}", "texture_width": size * tiles, "texture_height": size,
                            "visible_bounds_width": 16, "visible_bounds_height": 16, "visible_bounds_offset": [0, 0, 0]},
            "bones": [
                {"name": "block_left", "pivot": [0, 0, 0]},
                {"name": "block_scale", "parent": "block_left", "pivot": [0, 0, 0]},
                {"name": "block_right", "parent": "block_scale", "pivot": [0, 0, 0], "cubes": cubes},
            ],
        })
    (pack / "models/entity/geyser_block.geo.json").write_text(json.dumps(
        {"format_version": "1.12.0", "minecraft:geometry": geometries}, separators=(",", ":")))

    p = lambda name: f"q.property('geyser:{name}')"
    (pack / "render_controllers/geyser_block.render_controllers.json").write_text(json.dumps(
        {"format_version": "1.8.0", "render_controllers": {"controller.render.geyser_block": {
            "arrays": {"textures": {"Array.textures": [f"Texture.t{i}" for i in range(count)]},
                       "geometries": {"Array.geometries": [f"Geometry.m{i}" for i in range(len(gen.geometries))]},
                       "materials": {"Array.materials": ["Material.cutout", "Material.blend"]}},
            "geometry": f"Array.geometries[{p('b_model')}]",
            "materials": [{"*": f"Array.materials[{p('b_blend')}]"}],
            "textures": [f"Array.textures[{p('b_texture')}]"],
        },
            # Every player head is a tile of one image, made by the extension (HeadPack), which also writes "uv_anim"
            **{f"controller.render.geyser_{name}": {"geometry": f"Geometry.m{i}", "materials": [{"*": "Material.tile"}],
                                                    "textures": ["Texture.heads"]} for i, name in enumerate(HEADS)},
        }}, indent="\t"))

    (pack / "animations/geyser_block.animation.json").write_text(json.dumps({
        "format_version": "1.8.0",
        "animations": {"animation.geyser_block": {"loop": True, "bones": {
            "block_left": {"position": [p("t_x"), p("t_y"), p("t_z")], "rotation": [p("r_x"), p("r_y"), p("r_z")]},
            "block_scale": {"scale": [p("s_x"), p("s_y"), p("s_z")]},
            "block_right": {"rotation": [p("b_rrx"), p("b_rry"), p("b_rrz")]},
        }}},
    }, indent="\t"))

    renderers = lambda also: [{f"controller.render.geyser_{name}": f"{also}{p('b_model')} == {i}"} for i, name in enumerate(HEADS)] + [
        {"controller.render.geyser_block": f"{also}{p('b_model')} >= {len(HEADS)}"}]
    block_textures = {"heads": "textures/geyser_display/heads"} | {f"t{i}": f"textures/geyser_display/blocks/{i}" for i in range(count)}
    block_geometry = {f"m{i}": f"geometry.geyser_model_{i}" for i in range(len(gen.geometries))}
    # conduit_wind is entity_alphatest with "uv_anim", which entity_alphatest ignores
    block_materials = {"cutout": "entity_alphatest", "blend": "entity_alphablend", "tile": "conduit_wind"}
    block_entity = {"format_version": "1.10.0", "minecraft:client_entity": {"description": {
        "identifier": "geyser:block_display", "min_engine_version": "1.8.0",
        "materials": block_materials, "textures": block_textures, "geometry": block_geometry,
        "animations": {"block": "animation.geyser_block"},
        "scripts": {"animate": ["block"]},
        "render_controllers": renderers(""),
        "enable_attachables": False,
    }}}
    (pack / "entity/block_display.entity.json").write_text(json.dumps(block_entity, indent=4))

    # The item display keeps its item rig (geyser:b_mode 0) and switches to the block renderer for block items (1)
    item_path = pack / "entity/item_display.entity.json"
    item_entity = json.loads(item_path.read_text())
    d = item_entity["minecraft:client_entity"]["description"]
    rig = f"{p('b_mode')} == 0"
    d["materials"] = {"default": "armor_stand", **block_materials}
    d["textures"] = {"default": "textures/entity/armor_stand", **block_textures}
    d["geometry"] = {"default": "geometry.display", **block_geometry}
    d["animations"] = {k: v for k, v in d["animations"].items() if k in ("interpolate", "stable", "debug")}
    d["animations"]["block"] = "animation.geyser_block"
    d["scripts"]["animate"] = [
        {"interpolate": f"v.interpolating && {rig}"},
        {"stable": f"!v.interpolating && {rig}"},
        {"debug": rig},
        {"block": f"{p('b_mode')} == 1"},
    ]
    d["render_controllers"] = [{"controller.render.display": rig}] + renderers(f"{p('b_mode')} == 1 && ")
    item_path.write_text(json.dumps(item_entity, indent=4))


if __name__ == "__main__":
    main()

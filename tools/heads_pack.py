"""Adds player heads to the block cube: every head becomes a box of 8 x 8 x 8 pixels whose six faces are textures of the
pack, so a head in an item display is drawn with its real size and rotation instead of the upright skull entity.

Usage: python -I heads_pack.py <pack in.mcpack> <pack out.mcpack> <hashes.txt> <skin cache dir> <heads.tsv out>

hashes.txt: one skin hash per line (the last part of a textures.minecraft.net/texture/<hash> URL), more files can be
merged before. Skins are downloaded once into the cache. heads.tsv: "<hash>\t<n> <s> <e> <w> <u> <d>	<hat>", texture indices
of the six faces, read by the extension (BlockShapes.loadHeads).

Faces follow the item model's space before the item display's half turn: the face looks to +Z (south), the head's right
side is on -X (west). Each face texture is the 8 x 8 face itself, drawn whole on the box (flag 16 of geyser:b_flags,
added to the cube's render controllers here). The hat layer is drawn over the head; Java draws it 0.25 px bigger on
every side, so a head with a hat gets an 8.5 px box (last column of heads.tsv: 1).
"""
import hashlib
import io
import json
import os
import sys
import time
import urllib.request
import zipfile

from PIL import Image

PACK_IN, PACK_OUT, HASHES, CACHE, TSV = sys.argv[1:6]
FACE_ORDER = ["north", "south", "east", "west", "up", "down"]
# Skin regions (x, y) of the 8 x 8 head faces, for each box face in model space (front = south)
SKIN = {"south": (8, 8), "north": (24, 8), "west": (0, 8), "east": (16, 8), "up": (8, 0), "down": (16, 0)}


def skin(h):
    path = os.path.join(CACHE, h + ".png")
    if not os.path.exists(path):
        for attempt in range(3):
            try:
                req = urllib.request.Request("https://textures.minecraft.net/texture/" + h, headers={"User-Agent": "skin-cache"})
                data = urllib.request.urlopen(req, timeout=20).read()
                open(path, "wb").write(data)
                break
            except Exception as e:
                if attempt == 2:
                    print("skip", h, e)
                    return None
                time.sleep(1)
    try:
        return Image.open(path).convert("RGBA")
    except Exception as e:
        print("bad", h, e)
        return None


def faces(img):
    """The six 8 x 8 faces with the hat drawn over, and whether the hat layer shows anything."""
    hat = img.crop((32, 0, 64, 16))
    hat_used = any(a > 0 for *_, a in hat.getdata())
    if img.height == 32 and not any(a < 128 for *_, a in hat.getdata()):
        # Java (doNotchTransparencyHack): a fully opaque hat area of an old 64 x 32 skin is no hat at all
        hat_used = False
    out = {}
    for face in FACE_ORDER:
        x, y = SKIN[face]
        base = img.crop((x, y, x + 8, y + 8))
        if hat_used:
            base = Image.alpha_composite(base, img.crop((x + 32, y, x + 40, y + 8)))
        out[face] = base
    return out, hat_used


def main():
    os.makedirs(CACHE, exist_ok=True)
    hashes = []
    for line in open(HASHES, encoding="utf-8"):
        h = line.strip().lower()
        if h and not h.startswith("#") and h not in hashes:
            hashes.append(h)

    zin = zipfile.ZipFile(PACK_IN)
    files = {n: zin.read(n) for n in zin.namelist()}
    item = json.loads(files["entity/item_display.entity.json"])
    block = json.loads(files["entity/block_display.entity.json"])
    tex_map = item["minecraft:client_entity"]["description"]["textures"]
    count = max(int(k[1:]) for k in tex_map if k.startswith("t") and k[1:].isdigit()) + 1

    seen = {}  # image bytes -> index
    new_textures = {}
    rows = []
    for i, h in enumerate(hashes):
        img = skin(h)
        if img is None or img.width != 64 or img.height not in (32, 64):
            continue
        idx = []
        all_faces, hat_used = faces(img)
        for face in FACE_ORDER:
            buf = io.BytesIO()
            faces_img = all_faces[face]
            faces_img.save(buf, "PNG", optimize=True)
            key = hashlib.sha1(faces_img.tobytes()).hexdigest()
            if key not in seen:
                seen[key] = count
                new_textures[count] = buf.getvalue()
                count += 1
            idx.append(seen[key])
        rows.append(f"{h}\t{' '.join(map(str, idx))}\t{1 if hat_used else 0}")
        if i % 200 == 0:
            print(f"{i}/{len(hashes)}")

    for index, data in new_textures.items():
        files[f"textures/geyser_display/heads/{index}.png"] = data
        for entity in (item, block):
            entity["minecraft:client_entity"]["description"]["textures"][f"t{index}"] = f"textures/geyser_display/heads/{index}"
    files["entity/item_display.entity.json"] = json.dumps(item, indent=4).encode()
    files["entity/block_display.entity.json"] = json.dumps(block, indent=4).encode()

    rc_name = "render_controllers/geyser_block.render_controllers.json"
    rc = json.loads(files[rc_name])
    head = "(math.mod(math.floor(q.property('geyser:b_flags') / 16), 2) == 1)"
    for controller in rc["render_controllers"].values():
        array = controller["arrays"]["textures"]["Array.textures"]
        have = len(array)
        array.extend(f"Texture.t{i}" for i in range(have, count))
        # A head face is its whole texture, whatever the box size (8 or 8.5 px)
        uv = controller.get("uv_anim")
        if uv and head not in uv["offset"][0]:
            uv["offset"] = [f"{head} ? 0 : ({e})" for e in uv["offset"]]
            uv["scale"] = [f"{head} ? 1 : ({e})" for e in uv["scale"]]
    files[rc_name] = json.dumps(rc, indent="\t").encode()

    manifest = json.loads(files["manifest.json"])
    # A Bedrock client keeps a pack by uuid + version and never downloads the same version again: two builds with the
    # same version but different textures give it the old textures for the new indices. The version comes from the
    # content, so any change gets a new one.
    digest = hashlib.sha1()
    for name in sorted(files):
        if name != "manifest.json":
            digest.update(name.encode())
            digest.update(files[name])
    for index in sorted(new_textures):
        digest.update(new_textures[index])
    h = int(digest.hexdigest()[:8], 16)
    version = [manifest["header"]["version"][0], 1000 + h % 60000, (h // 60000) % 60000]
    manifest["header"]["version"] = version
    for module in manifest.get("modules", []):
        module["version"] = version
    files["manifest.json"] = json.dumps(manifest, indent=4).encode()

    with zipfile.ZipFile(PACK_OUT, "w", zipfile.ZIP_DEFLATED) as z:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, files[name])
    with open(TSV, "w", encoding="utf-8", newline="\n") as f:
        f.write("# skin hash\tface textures n s e w u d	hat layer (tools/heads_pack.py)\n")
        f.write("\n".join(rows) + "\n")
    print(f"heads: {len(rows)} of {len(hashes)}, new face textures: {len(new_textures)}, textures now {count}, pack {version}")


main()

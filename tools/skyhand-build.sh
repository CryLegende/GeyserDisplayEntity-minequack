#!/bin/bash
# Construit l'extension de zéro pour SkyHand : blocs et objets plats tirés du client Java, glissement, têtes de joueur
# en cube, jar pour Geyser Standalone. Le jar va dans build-skyhand/out/.
# Usage : tools/skyhand-build.sh <Geyser-Standalone.jar> <client.jar> <version> [listes de têtes en plus...]
# Il faut python3 avec Pillow, javac et jar (JDK 21 ou plus), et l'accès à textures.minecraft.net (têtes).
set -euo pipefail
GEYSER="$1"; CLIENT="$2"; VERSION="$3"; shift 3
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
mkdir -p packs build-cache/skins
python3 tools/block_renderer/generate.py "$CLIENT" .
python3 tools/build_pack.py
python3 -I tools/patch_pack.py packs/GeyserDisplayEntityPack.mcpack packs/p2.mcpack
python3 -I tools/flat_items_pack.py "$CLIENT" packs/p2.mcpack packs/p3.mcpack src/main/resources/block_render.tsv packs/block_render.tsv
cp packs/block_render.tsv src/main/resources/block_render.tsv
# Têtes connues : la liste du dépôt et celles que l'extension a vues sans les avoir (unknown-heads.txt)
cat tools/heads/heads-skyhand.txt "$@" 2>/dev/null | tr -d '\r' | grep -E '^[0-9a-f]{40,}$' | sort -u > packs/heads.txt
python3 -I tools/heads_pack.py packs/p3.mcpack packs/final.mcpack packs/heads.txt build-cache/skins src/main/resources/heads.tsv
bash tools/build-skyhand.sh "$GEYSER" packs/final.mcpack "$VERSION"

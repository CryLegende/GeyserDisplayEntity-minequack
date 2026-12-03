#!/bin/bash
# Construit l'extension de zéro pour SkyHand : blocs et objets plats tirés du client Java, glissement, jar pour Geyser
# Standalone. Le jar va dans build-skyhand/out/. Les têtes de joueur ne passent plus par ici : l'extension les note quand
# Geyser les dessine et les met dans son pack à chaque démarrage (skyhand/HeadPack.java).
# Usage : tools/skyhand-build.sh <Geyser-Standalone.jar> <client.jar> <version>
# Il faut python3 avec Pillow, javac et jar (JDK 21 ou plus).
set -euo pipefail
GEYSER="$1"; CLIENT="$2"; VERSION="$3"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
mkdir -p packs
python3 tools/block_renderer/generate.py "$CLIENT" .
python3 tools/build_pack.py
python3 -I tools/patch_pack.py packs/GeyserDisplayEntityPack.mcpack packs/p2.mcpack
python3 -I tools/flat_items_pack.py "$CLIENT" packs/p2.mcpack packs/p3.mcpack src/main/resources/block_render.tsv packs/block_render.tsv
cp packs/block_render.tsv src/main/resources/block_render.tsv
bash tools/build-skyhand.sh "$GEYSER" packs/p3.mcpack "$VERSION"

#!/bin/bash
# Construit GeyserDisplayEntity-<version>.jar pour Geyser Standalone (SkyHand).
# Usage : tools/build-skyhand.sh <Geyser-Standalone.jar> <GeyserDisplayEntityPack.mcpack> [version]
# Standalone embarque configurate et adventure sans les renommer : on compile directement contre lui.
set -euo pipefail
GEYSER="$1"; PACK="$2"; VERSION="${3:-1.0.15-skyhand.1}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; B="$ROOT/build-skyhand"
rm -rf "$B"; mkdir -p "$B/classes" "$B/out"
cd "$ROOT"
find src/main/java -name '*.java' > "$B/files.txt"
javac --release 21 -nowarn -encoding UTF-8 -proc:none -cp "$GEYSER" -d "$B/classes" @"$B/files.txt"
cp -r "$ROOT/src/main/resources/." "$B/classes/"
sed -i "s/\${version}/$VERSION/" "$B/classes/extension.yml"
cp "$PACK" "$B/classes/GeyserDisplayEntityPack.mcpack"
jar --create --file "$B/out/GeyserDisplayEntity-$VERSION.jar" -C "$B/classes" .
echo "$B/out/GeyserDisplayEntity-$VERSION.jar"

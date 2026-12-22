#!/usr/bin/env bash
# JDK 25+, no third-party dependencies. An optional client jar enables integration checks.
set -euo pipefail
cd "$(dirname "$0")/.."
out=entry/src/main/resources/resfile/game/terrain-agent.jar
build=$(mktemp -d "${TMPDIR:-/tmp}/homl-agent.XXXXXX")
trap 'rm -rf "$build"' EXIT
javac --release 25 -encoding UTF-8 -cp entry/src/main/resources/resfile/lwjgl.jar -d "$build/classes" scripts/terrain-agent/src/homl/terrain/*.java
javac --release 25 -encoding UTF-8 -cp "$build/classes" -d "$build/test" scripts/terrain-agent/test/homl/terrain/*.java
printf 'Premain-Class: homl.terrain.TerrainAgent\n' > "$build/manifest"
jar --create --file "$build/terrain-agent.jar" --manifest "$build/manifest" -C "$build/classes" .
java -ea -Xverify:all --enable-native-access=ALL-UNNAMED -Dhoml.test.capture=true \
  -cp "$build/test:$build/terrain-agent.jar:entry/src/main/resources/resfile/lwjgl.jar" homl.terrain.TerrainTest "$@"
cp "$build/terrain-agent.jar" "$out"

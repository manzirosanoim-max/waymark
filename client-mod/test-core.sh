#!/usr/bin/env bash
# Runs the tests of the game-independent code without Gradle. Needs JDK 25, Node and Gson.
set -euo pipefail
cd "$(dirname "$0")"
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
GSON="${GSON_JAR:-/usr/share/java/gson.jar}"
OUT="$(mktemp -d)"
"${JAVA_BIN}javac" --release 25 -Xlint:all -cp "$GSON" -d "$OUT" src/main/java/dev/waymark/core/*.java src/test/java/dev/waymark/core/*.java
(cd ../relay-server && [ -d node_modules ] || npm install --silent)
PORT=18765 node ../relay-server/src/index.js > "$OUT/relay.log" 2>&1 &
RELAY=$!
trap 'kill $RELAY 2>/dev/null; rm -rf "$OUT"' EXIT
sleep 1
WAYMARK_RELAY=ws://127.0.0.1:18765 "${JAVA_BIN}java" -cp "$OUT:$GSON" dev.waymark.core.CoreTest

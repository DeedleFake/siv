#!/usr/bin/env bash
set -euo pipefail
SKILL_DIR=$(cd "$(dirname "$0")/.." && pwd)
MODEL=$(basename "$SKILL_DIR/model"/*.tla .tla)
CACHE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/siv-tla"
JAR="${TLA2TOOLS:-$CACHE_DIR/tla2tools-1.7.4.jar}"
EXPECTED_SHA="936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88"

if [ ! -f "$JAR" ]; then
  mkdir -p "$CACHE_DIR"
  curl -fsSL -o "$JAR" "https://github.com/tlaplus/tlaplus/releases/download/v1.7.4/tla2tools.jar"
  echo "$EXPECTED_SHA  $JAR" | sha256sum -c - >/dev/null
fi

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
set +e
java -XX:+UseParallelGC -cp "$JAR" tlc2.TLC \
  -workers 1 -cleanup -continue -metadir "$TMP/meta" \
  -config "$SKILL_DIR/model/$MODEL.cfg" \
  "$SKILL_DIR/model/$MODEL.tla" | tee "$TMP/tlc.out"
RC=${PIPESTATUS[0]}
set -e
if [ "$RC" -ne 0 ] || grep -qE '^Error: (Invariant|Deadlock|Temporal|Property)' "$TMP/tlc.out"; then
  exit 1
fi

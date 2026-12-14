#!/usr/bin/env bash
# Downloads medio.aar from the TeamShryne/medio-core release into app/libs.
# CI runs this before building; locally it lets dev builds work too.
# The .aar is NEVER committed (see .gitignore).
set -euo pipefail
VERSION="${MEDIO_CORE_VERSION:-v0.1.0}"
OUT="$(dirname "$0")/../app/libs/medio.aar"
mkdir -p "$(dirname "$OUT")"
if [ -f "$OUT" ]; then echo "medio.aar present, skipping"; exit 0; fi
echo "Downloading medio.aar $VERSION from TeamShryne/medio-core…"
curl -fL "https://github.com/TeamShryne/medio-core/releases/download/${VERSION}/medio.aar" -o "$OUT"
ls -lh "$OUT"

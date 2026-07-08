#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT="$ROOT/output"
mkdir -p "$OUT"

echo "=== Build MAX MeshGateway APK ==="
cd "$ROOT/app" && ./build_apk.sh
cp -f "$ROOT/app/MeshGatewayApp-debug.apk" "$OUT/MeshGatewayApp-debug.apk"

for ROLE in GATEWAY EPD_NODE_4IN EPD_7IN3 GATEWAY_4IN; do
  echo "=== Build MAX $ROLE FWPKG ==="
  "$ROOT/build_firmware.sh" "$ROLE"
done

echo "=== Done ==="
ls -lh "$OUT"/

#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT="$ROOT/output"
FAIL=0

has_str() {
  local f=$1 pat=$2
  strings "$f" | grep -F "$pat" | head -1 | grep -q .
}

verify_role() {
  local role=$1 lc=$2
  local audit="$OUT/audit_${lc}"
  local fwpkg="$OUT/ws63-liteos-app_max_${lc}.fwpkg"
  local sign="$audit/sign.bin"
  local mcfg="$audit/mconfig.h"
  echo "--- $role ---"
  if [[ ! -f "$fwpkg" ]]; then echo "  FAIL: missing $fwpkg"; FAIL=1; return; fi
  if [[ ! -f "$sign" ]]; then echo "  FAIL: missing $sign"; FAIL=1; return; fi
  if [[ ! -f "$mcfg" ]]; then echo "  FAIL: missing $mcfg"; FAIL=1; return; fi
  case "$role" in
    GATEWAY)
      grep -q 'CONFIG_MAX_MESH_GATEWAY_ENABLE 1' "$mcfg" || { echo "  FAIL: mconfig not GATEWAY"; FAIL=1; }
      has_str "$sign" 'starting BLE gateway' || { echo "  FAIL: no BLE gateway"; FAIL=1; }
      ;;
    EPD_4IN)
      grep -q 'CONFIG_MAX_MESH_EPD_4IN_ENABLE 1' "$mcfg" || { echo "  FAIL: mconfig not EPD_4IN"; FAIL=1; }
      has_str "$sign" 'BLE gateway disabled' || { echo "  FAIL: BLE not disabled"; FAIL=1; }
      ;;
    EPD_7IN3)
      grep -q 'CONFIG_MAX_MESH_EPD_7IN3_ENABLE 1' "$mcfg" || { echo "  FAIL: mconfig not EPD_7IN3"; FAIL=1; }
      has_str "$sign" 'BLE gateway disabled' || { echo "  FAIL: BLE not disabled"; FAIL=1; }
      ;;
  esac
  python3 - "$fwpkg" "$sign" <<'PY'
import sys
pkg = open(sys.argv[1], 'rb').read()
sig = open(sys.argv[2], 'rb').read(4096)
if sig not in pkg:
    print('  FAIL: sign not in fwpkg', file=sys.stderr)
    sys.exit(1)
print('  OK: sign embedded')
PY
}

echo "=== MAX firmware strict verify ==="
verify_role GATEWAY gateway
verify_role EPD_4IN epd_4in
verify_role EPD_7IN3 epd_7in3
[[ -f "$OUT/MeshGatewayApp-debug.apk" ]] && echo "OK: APK present" || { echo "FAIL: APK missing"; FAIL=1; }
exit $FAIL

#!/usr/bin/env bash
# 按参考包 epd_7in_standalone（2026-07）编译 7.3 寸独立点屏固件
# 输出:
#   ws63-liteos-app_ch2_epd_7in_standalone_full.fwpkg
#   ws63-liteos-app_ch2_epd_7in_standalone_load_only.fwpkg
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/../../../.." && pwd)"
OUT_DIR="$SCRIPT_DIR/output"
CFG="$ROOT/build/config/target_config/ws63/menuconfig/acore/ws63_liteos_app.config"
FWPKG_ALL_SRC="$ROOT/output/ws63/fwpkg/ws63-liteos-app/ws63-liteos-app_all.fwpkg"
FWPKG_LOAD_ONLY_SRC="$ROOT/output/ws63/fwpkg/ws63-liteos-app/ws63-liteos-app_load_only.fwpkg"
SIGN_SRC="$ROOT/output/ws63/acore/ws63-liteos-app/ws63-liteos-app-sign.bin"
MCFG_SRC="$ROOT/output/ws63/acore/ws63-liteos-app/mconfig.h"

python3 - "$CFG" <<'PY'
import re, sys

path = sys.argv[1]

def set_opt(text, name, on):
    if on:
        new = f"{name}=y"
        if re.search(rf'^{re.escape(name)}=', text, re.M):
            return re.sub(rf'^{re.escape(name)}=.*$', new, text, flags=re.M)
        if re.search(rf'^# {re.escape(name)} is not set', text, re.M):
            return re.sub(rf'^# {re.escape(name)} is not set.*$', new, text, flags=re.M)
        return text + "\n" + new + "\n"
    new = f"# {name} is not set"
    if re.search(rf'^{re.escape(name)}=', text, re.M):
        return re.sub(rf'^{re.escape(name)}=.*$', new, text, flags=re.M)
    return text

def set_int(text, name, value):
    new = f"{name}={value}"
    if re.search(rf'^{re.escape(name)}=', text, re.M):
        return re.sub(rf'^{re.escape(name)}=.*$', new, text, flags=re.M)
    return text + "\n" + new + "\n"

text = open(path, encoding='utf-8', errors='replace').read()

opts_on = [
    'CONFIG_AIOTCOMM_ENABLE',
    'CONFIG_CH2_ENABLE',
    'CONFIG_AIOTCOMM_MESH_NONE',
    'CONFIG_CH2_EPD_7IN_STANDALONE_ENABLE',
]
opts_off = [
    'CONFIG_AIOTCOMM_MESH_MAX',
    'CONFIG_AIOTCOMM_MESH_CH2_7IN3',
    'CONFIG_AIOTCOMM_MESH_TEST_4IN',
    'CONFIG_AIOTCOMM_MESH_TEST_HUG_7IN3',
    'CONFIG_AIOTCOMM_MESH_T6T',
    'CONFIG_MAX_MESH_GATEWAY_ENABLE',
    'CONFIG_MAX_MESH_GATEWAY_4IN_ENABLE',
    'CONFIG_MAX_MESH_RELAY_ENABLE',
    'CONFIG_MAX_MESH_EPD_NODE_4IN_ENABLE',
    'CONFIG_MAX_MESH_EPD_7IN3_ENABLE',
    'CONFIG_SAMPLE_SUPPORT_SLE_MESH_NETWORKING',
    'CONFIG_SAMPLE_SUPPORT_SLE_MESH',
    'CONFIG_TEST_MESH_ENABLE',
    'CONFIG_TEST_HUG_MESH_ENABLE',
    'CONFIG_T6T_MESH_ENABLE',
    'CONFIG_CH2_MESH_ENABLE',
    'CONFIG_CH2_MESH_GATEWAY_ENABLE',
    'CONFIG_CH2_MESH_RELAY_ENABLE',
    'CONFIG_CH2_MESH_EPD_NODE_ENABLE',
    'CONFIG_CH2_OLED_ENABLE',
    'CONFIG_CH2_WS_WS_ENABLE',
    'CONFIG_CH2_EPD_HUG_ENABLE',
    'CONFIG_CH2_EPD111_TEST_ENABLE',
    'CONFIG_CH2_NEW_TEST_ENABLE',
    'CONFIG_EPD_TEST_ENABLE',
    'CONFIG_CH4_ENABLE',
    'CONFIG_L610_ROUTER_ENABLE',
]

for o in opts_off:
    text = set_opt(text, o, False)
for o in opts_on:
    text = set_opt(text, o, True)

text = set_int(text, 'CONFIG_LOG_UART', 0)
text = set_int(text, 'CONFIG_LOG_UART_BAUDRATE', 115200)
text = set_int(text, 'CONFIG_UART0_BAUDRATE', 115200)
text = set_int(text, 'CONFIG_DEBUG_UART_BAUDRATE', 115200)

open(path, 'w', encoding='utf-8').write(text)
print(f"Patched {path} for CH2 epd_7in_standalone")
PY

echo "=== Build CH2 epd_7in_standalone ==="
cd "$ROOT"
python3 build.py -c ws63-liteos-app

for f in "$FWPKG_ALL_SRC" "$FWPKG_LOAD_ONLY_SRC" "$SIGN_SRC" "$MCFG_SRC"; do
  if [[ ! -f "$f" ]]; then
    echo "ERROR: missing build artifact: $f" >&2
    exit 1
  fi
done

has_str() {
  local f=$1 pat=$2
  strings "$f" | grep -F "$pat" | head -1 | grep -q .
}

grep -q 'CONFIG_CH2_EPD_7IN_STANDALONE_ENABLE 1' "$MCFG_SRC" || { echo "ERROR: mconfig missing EPD_7IN_STANDALONE"; exit 1; }
has_str "$SIGN_SRC" '[EPD TEST] === 7inch E6 standalone test ===' || { echo "ERROR: sign.bin missing standalone test"; exit 1; }
has_str "$SIGN_SRC" 'EPD111: OHOS_SystemInit' && { echo "ERROR: sign.bin still contains old EPD111 path"; exit 1; }
has_str "$SIGN_SRC" 'SLEMeshTask' && { echo "ERROR: sign.bin contains SLEMeshTask"; exit 1; }

AUDIT_DIR="$OUT_DIR/audit_epd_7in_standalone"
mkdir -p "$AUDIT_DIR"
cp -f "$SIGN_SRC" "$AUDIT_DIR/sign.bin"
cp -f "$MCFG_SRC" "$AUDIT_DIR/mconfig.h"
cp -f "$FWPKG_ALL_SRC" "$AUDIT_DIR/full.fwpkg"
cp -f "$FWPKG_LOAD_ONLY_SRC" "$AUDIT_DIR/load_only.fwpkg"

OUT_FULL="$OUT_DIR/ws63-liteos-app_ch2_epd_7in_standalone_full.fwpkg"
OUT_LOAD="$OUT_DIR/ws63-liteos-app_ch2_epd_7in_standalone_load_only.fwpkg"
OUT_FULL_ALIAS="$OUT_DIR/ws63-liteos-app_ch2_epd111_test_full.fwpkg"
OUT_LOAD_ALIAS="$OUT_DIR/ws63-liteos-app_ch2_epd111_test_load_only.fwpkg"
cp -f "$FWPKG_ALL_SRC" "$OUT_FULL"
cp -f "$FWPKG_LOAD_ONLY_SRC" "$OUT_LOAD"
cp -f "$FWPKG_ALL_SRC" "$OUT_FULL_ALIAS"
cp -f "$FWPKG_LOAD_ONLY_SRC" "$OUT_LOAD_ALIAS"

python3 - "$AUDIT_DIR/full.fwpkg" "$AUDIT_DIR/sign.bin" <<'PY'
import sys
pkg = open(sys.argv[1], 'rb').read()
sig = open(sys.argv[2], 'rb').read(4096)
if sig not in pkg:
    print('ERROR: sign.bin not embedded in fwpkg', file=sys.stderr)
    sys.exit(1)
print('OK: sign.bin embedded in full.fwpkg')
PY

{
  echo "role=CH2_EPD_7IN_STANDALONE"
  echo "reference=2026-07/ch4"
  echo "pins=CS10 DC11 RST12 BUSY0 PWR6 SCK7 MOSI9"
  echo "uart_baud=115200"
  echo "built=$(date -Iseconds)"
  echo "full_fwpkg=$(readlink -f "$OUT_FULL")"
  echo "full_md5=$(md5sum "$OUT_FULL" | awk '{print $1}')"
  echo "full_alias=$(readlink -f "$OUT_FULL_ALIAS")"
  echo "full_alias_md5=$(md5sum "$OUT_FULL_ALIAS" | awk '{print $1}')"
  echo "marker=[EPD TEST] === 7inch E6 standalone test ==="
  echo "load_only_fwpkg=$(readlink -f "$OUT_LOAD")"
  echo "load_only_md5=$(md5sum "$OUT_LOAD" | awk '{print $1}')"
} > "$AUDIT_DIR/BUILD_INFO.txt"

echo "FLASH full:      $OUT_FULL"
echo "FLASH load_only: $OUT_LOAD"
echo "SERIAL: 115200 | pins CS=10 DC=11 RST=12 BUSY=0 PWR=6 SCK=7 MOSI=9"
cat "$AUDIT_DIR/BUILD_INFO.txt"

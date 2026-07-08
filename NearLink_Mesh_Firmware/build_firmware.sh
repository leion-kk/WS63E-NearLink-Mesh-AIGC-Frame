#!/usr/bin/env bash
# 编译 MAX 统一 Mesh 固件
# 角色: GATEWAY(无屏转发) | GATEWAY_4IN(板载4寸自显) | RELAY | EPD_NODE_4IN | EPD_7IN3
#
# output/ 仅保留各角色烧录包: ws63-liteos-app_max_<role>_load_only.fwpkg
# 完整 fwpkg / sign.bin 只在 output/audit_<role>/ 内留档
# 清理: bash build_firmware.sh clean
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/../../../.." && pwd)"
OUT_DIR="$SCRIPT_DIR/output"
CFG="$ROOT/build/config/target_config/ws63/menuconfig/acore/ws63_liteos_app.config"
FWPKG_SRC="$ROOT/output/ws63/fwpkg/ws63-liteos-app/ws63-liteos-app_all.fwpkg"
FWPKG_LOAD_ONLY_SRC="$ROOT/output/ws63/fwpkg/ws63-liteos-app/ws63-liteos-app_load_only.fwpkg"
SIGN_SRC="$ROOT/output/ws63/acore/ws63-liteos-app/ws63-liteos-app-sign.bin"
MCFG_SRC="$ROOT/output/ws63/acore/ws63-liteos-app/mconfig.h"

clean_output_junk() {
  rm -f "$OUT_DIR"/ws63-liteos-app_all.fwpkg
  rm -f "$OUT_DIR"/ws63-liteos-app_max_FIXED.fwpkg
  rm -f "$OUT_DIR"/*_FIXED_*.fwpkg
  rm -f "$OUT_DIR"/MeshGatewayApp-debug.apk
  # 仅保留 load_only；去掉 output 根目录历史 full/sign 副本
  local f
  for f in "$OUT_DIR"/ws63-liteos-app_max_*.fwpkg; do
    [[ -e "$f" ]] || continue
    [[ "$f" == *_load_only.fwpkg ]] && continue
    rm -f "$f"
  done
  rm -f "$OUT_DIR"/ws63-liteos-app_max_*_sign.bin
}

if [[ "${1:-}" == "clean" ]]; then
  mkdir -p "$OUT_DIR"
  rm -rf "$OUT_DIR"/audit_*
  rm -f "$OUT_DIR"/ws63-liteos-app_max_*
  rm -f "$OUT_DIR"/ws63-liteos-app_all.fwpkg
  rm -f "$OUT_DIR"/*_FIXED_*.fwpkg
  rm -f "$OUT_DIR"/MeshGatewayApp-debug.apk
  echo "Cleaned $OUT_DIR"
  exit 0
fi

ROLE="${1:-GATEWAY}"
ROLE="$(echo "$ROLE" | tr '[:lower:]' '[:upper:]')"
# 兼容旧脚本参数
if [ "$ROLE" = "EPD_4IN" ]; then
  ROLE="GATEWAY_4IN"
fi
ROLE_LC="$(echo "$ROLE" | tr '[:upper:]' '[:lower:]')"

python3 - "$CFG" "$ROLE" <<'PY'
import re, sys
path, role = sys.argv[1], sys.argv[2]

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

def set_int(text, name, val):
    new = f"{name}={val}"
    if re.search(rf'^{re.escape(name)}=', text, re.M):
        return re.sub(rf'^{re.escape(name)}=.*$', new, text, flags=re.M)
    return text + "\n" + new + "\n"

# 4 寸屏 GPIO：与 ch2/epd_test/inc/ws63_hal_port.h 一致
EPD_PINS_4IN = {
    'CONFIG_MAX_MESH_EPD_BUSY_PIN': 14,
    'CONFIG_MAX_MESH_EPD_DIN_PIN': 9,
    'CONFIG_MAX_MESH_EPD_CLK_PIN': 7,
    'CONFIG_MAX_MESH_EPD_CS_PIN': 10,
    'CONFIG_MAX_MESH_EPD_RST_PIN': 12,
    'CONFIG_MAX_MESH_EPD_PWR_PIN': 6,
    'CONFIG_MAX_MESH_EPD_DC_PIN': 11,
}
# 7.3 寸屏 GPIO：与 ch4 参考驱动一致
EPD_PINS_7IN3 = {
    'CONFIG_MAX_MESH_EPD_BUSY_PIN': 0,
    'CONFIG_MAX_MESH_EPD_DIN_PIN': 9,
    'CONFIG_MAX_MESH_EPD_CLK_PIN': 7,
    'CONFIG_MAX_MESH_EPD_CS_PIN': 10,
    'CONFIG_MAX_MESH_EPD_RST_PIN': 12,
    'CONFIG_MAX_MESH_EPD_PWR_PIN': 6,
    'CONFIG_MAX_MESH_EPD_DC_PIN': 11,
}

text = open(path, encoding='utf-8', errors='replace').read()
opts_on = [
    'CONFIG_AIOTCOMM_ENABLE',
    'CONFIG_CH2_ENABLE',
    'CONFIG_AIOTCOMM_MESH_MAX',
    f'CONFIG_MAX_MESH_{role}_ENABLE',
]
opts_off = [
    'CONFIG_AIOTCOMM_MESH_NONE',
    'CONFIG_AIOTCOMM_MESH_CH2_7IN3',
    'CONFIG_AIOTCOMM_MESH_TEST_4IN',
    'CONFIG_AIOTCOMM_MESH_TEST_HUG_7IN3',
    'CONFIG_AIOTCOMM_MESH_T6T',
    'CONFIG_TEST_MESH_ENABLE',
    'CONFIG_TEST_MESH_GATEWAY_ENABLE',
    'CONFIG_TEST_MESH_RELAY_ENABLE',
    'CONFIG_TEST_MESH_EPD_NODE_ENABLE',
    'CONFIG_TEST_HUG_MESH_ENABLE',
    'CONFIG_TEST_HUG_MESH_GATEWAY_ENABLE',
    'CONFIG_TEST_HUG_MESH_RELAY_ENABLE',
    'CONFIG_TEST_HUG_MESH_EPD_NODE_ENABLE',
    'CONFIG_CH2_MESH_ENABLE',
    'CONFIG_CH2_MESH_GATEWAY_ENABLE',
    'CONFIG_CH2_MESH_RELAY_ENABLE',
    'CONFIG_CH2_MESH_EPD_NODE_ENABLE',
    'CONFIG_T6T_MESH_ENABLE',
    'CONFIG_T6T_MESH_GATEWAY_ENABLE',
    'CONFIG_T6T_MESH_RELAY_ENABLE',
    'CONFIG_T6T_MESH_EPD_4IN_ENABLE',
    'CONFIG_T6T_MESH_EPD_7IN3_ENABLE',
    'CONFIG_MAX_MESH_GATEWAY_ENABLE',
    'CONFIG_MAX_MESH_GATEWAY_4IN_ENABLE',
    'CONFIG_MAX_MESH_RELAY_ENABLE',
    'CONFIG_MAX_MESH_EPD_NODE_4IN_ENABLE',
    'CONFIG_MAX_MESH_EPD_7IN3_ENABLE',
    'CONFIG_CH2_OLED_ENABLE',
    'CONFIG_CH2_OLED_TEST_SLE_ENABLE',
    'CONFIG_CH2_WS_WS_ENABLE',
    'CONFIG_CH2_WS_WS_ROLE_OLED_ENABLE',
    'CONFIG_CH2_WS_WS_ROLE_EPD_ENABLE',
    'CONFIG_EPD_TEST_ENABLE',
    'CONFIG_CH2_EPD_HUG_ENABLE',
    'CONFIG_CH2_EPD_7IN_STANDALONE_ENABLE',
    'CONFIG_CH4_ENABLE',
]
for o in opts_off:
    if o not in opts_on:
        text = set_opt(text, o, False)
for o in opts_on:
    text = set_opt(text, o, True)
if role in ('GATEWAY', 'GATEWAY_4IN'):
    for o in ['CONFIG_RADAR_SERVICE', 'CONFIG_RADAR_AI', 'CONFIG_RADAR_MFG']:
        text = set_opt(text, o, False)
if role in ('GATEWAY_4IN', 'EPD_NODE_4IN'):
    for k, v in EPD_PINS_4IN.items():
        text = set_int(text, k, v)
elif role == 'EPD_7IN3':
    for k, v in EPD_PINS_7IN3.items():
        text = set_int(text, k, v)
open(path, 'w', encoding='utf-8').write(text)
print(f"Patched {path} for MAX role {role}")
PY

echo "=== Build MAX $ROLE ==="
cd "$ROOT"
python3 build.py -c ws63-liteos-app

for f in "$FWPKG_SRC" "$SIGN_SRC" "$MCFG_SRC"; do
  if [[ ! -f "$f" ]]; then
    echo "ERROR: missing build artifact: $f" >&2
    exit 1
  fi
done

has_str() {
  local f=$1 pat=$2
  strings "$f" | grep -F "$pat" | head -1 | grep -q .
}

case "$ROLE" in
  GATEWAY)
    grep -q 'CONFIG_MAX_MESH_GATEWAY_ENABLE 1' "$MCFG_SRC" || { echo "ERROR: mconfig not GATEWAY"; exit 1; }
    grep -q 'CONFIG_MAX_MESH_GATEWAY_4IN_ENABLE 1' "$MCFG_SRC" && { echo "ERROR: GATEWAY must not enable GATEWAY_4IN"; exit 1; }
    has_str "$SIGN_SRC" 'starting BLE gateway' || { echo "ERROR: GATEWAY sign.bin missing BLE gateway"; exit 1; }
    has_str "$SIGN_SRC" 'ePaper(4in)' && { echo "ERROR: no-EPD GATEWAY must not contain 4in driver strings"; exit 1; }
    ;;
  GATEWAY_4IN)
    grep -q 'CONFIG_MAX_MESH_GATEWAY_4IN_ENABLE 1' "$MCFG_SRC" || { echo "ERROR: mconfig not GATEWAY_4IN"; exit 1; }
    grep -q 'CONFIG_MAX_MESH_EPD_BUSY_PIN 14' "$MCFG_SRC" || { echo "ERROR: GATEWAY_4IN EPD BUSY pin not 14"; exit 1; }
    has_str "$SIGN_SRC" 'starting BLE gateway' || { echo "ERROR: GATEWAY_4IN sign.bin missing BLE gateway"; exit 1; }
    has_str "$SIGN_SRC" 'ePaper(4in)' || { echo "ERROR: GATEWAY_4IN sign.bin missing 4in driver"; exit 1; }
    ;;
  EPD_NODE_4IN|EPD_4IN)
    grep -q 'CONFIG_MAX_MESH_EPD_NODE_4IN_ENABLE 1' "$MCFG_SRC" || { echo "ERROR: mconfig not EPD_NODE_4IN"; exit 1; }
    grep -q 'CONFIG_MAX_MESH_EPD_BUSY_PIN 14' "$MCFG_SRC" || { echo "ERROR: EPD_NODE EPD BUSY pin not 14"; exit 1; }
    has_str "$SIGN_SRC" 'starting BLE gateway' || { echo "ERROR: EPD_NODE_4IN sign.bin missing mesh stack"; exit 1; }
    has_str "$SIGN_SRC" 'ePaper(4in)' || { echo "ERROR: EPD_NODE_4IN sign.bin missing 4in driver"; exit 1; }
    ;;
  EPD_7IN3)
    grep -q 'CONFIG_MAX_MESH_EPD_7IN3_ENABLE 1' "$MCFG_SRC" || { echo "ERROR: mconfig not EPD_7IN3"; exit 1; }
    grep -q 'CONFIG_MAX_MESH_EPD_BUSY_PIN 0' "$MCFG_SRC" || { echo "ERROR: EPD_7IN3 EPD BUSY pin not 0"; exit 1; }
    has_str "$SIGN_SRC" 'starting BLE gateway' || { echo "ERROR: EPD_7IN3 sign.bin missing mesh stack"; exit 1; }
    has_str "$SIGN_SRC" 'ePaper(7.3in)' || { echo "ERROR: EPD_7IN3 sign.bin missing 7.3in driver"; exit 1; }
    ;;
  RELAY)
    grep -q 'CONFIG_MAX_MESH_RELAY_ENABLE 1' "$MCFG_SRC" || { echo "ERROR: mconfig not RELAY"; exit 1; }
    ;;
esac

if has_str "$SIGN_SRC" '[wsws_oled]'; then
  echo "ERROR: sign.bin contains wsws_oled — wrong Kconfig"; exit 1
fi
if ! has_str "$SIGN_SRC" 'SLEMeshTask'; then
  echo "ERROR: sign.bin missing SLEMeshTask — not mesh firmware"; exit 1
fi

AUDIT_DIR="$OUT_DIR/audit_${ROLE_LC}"
mkdir -p "$AUDIT_DIR"
clean_output_junk
cp -f "$SIGN_SRC" "$AUDIT_DIR/sign.bin"
cp -f "$MCFG_SRC" "$AUDIT_DIR/mconfig.h"
cp -f "$FWPKG_SRC" "$AUDIT_DIR/full.fwpkg"
if [[ -f "$FWPKG_LOAD_ONLY_SRC" ]]; then
  cp -f "$FWPKG_LOAD_ONLY_SRC" "$AUDIT_DIR/load_only.fwpkg"
fi

OUT_LOAD="$OUT_DIR/ws63-liteos-app_max_${ROLE_LC}_load_only.fwpkg"
if [[ ! -f "$FWPKG_LOAD_ONLY_SRC" ]]; then
  echo "ERROR: missing load_only fwpkg: $FWPKG_LOAD_ONLY_SRC" >&2
  exit 1
fi
cp -f "$FWPKG_LOAD_ONLY_SRC" "$OUT_LOAD"

python3 - "$AUDIT_DIR/full.fwpkg" "$AUDIT_DIR/sign.bin" <<'PY'
import sys
pkg = open(sys.argv[1], 'rb').read()
sig = open(sys.argv[2], 'rb').read(4096)
if sig not in pkg:
    print('ERROR: sign.bin not embedded in fwpkg', file=sys.stderr)
    sys.exit(1)
print('OK: sign.bin embedded in fwpkg')
PY

{
  echo "role=$ROLE"
  echo "built=$(date -Iseconds)"
  echo "sign_md5=$(md5sum "$AUDIT_DIR/sign.bin" | awk '{print $1}')"
  echo "sign_size=$(stat -c%s "$AUDIT_DIR/sign.bin")"
  echo "load_only_fwpkg=$(readlink -f "$OUT_LOAD")"
  echo "load_only_md5=$(md5sum "$OUT_LOAD" | awk '{print $1}')"
  echo "load_only_size=$(stat -c%s "$OUT_LOAD")"
  echo "audit_dir=$(readlink -f "$AUDIT_DIR")"
} > "$AUDIT_DIR/BUILD_INFO.txt"

echo "FLASH: $OUT_LOAD"
cat "$AUDIT_DIR/BUILD_INFO.txt"

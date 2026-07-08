#!/usr/bin/env bash
# 已切换为 epd_7in_standalone（2026-07 参考包），见 build_epd_7in_standalone.sh
exec "$(dirname "$0")/build_epd_7in_standalone.sh" "$@"

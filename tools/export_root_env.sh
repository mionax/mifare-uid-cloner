#!/usr/bin/env bash
# Export the adb shell environment needed by app_process.
#
# A root shell spawned by an exploit usually inherits only a tiny environment
# (ANDROID_ROOT/ANDROID_DATA/HOME/PATH/TMPDIR). ART's app_process needs
# BOOTCLASSPATH (and ANDROID_ART_ROOT / ANDROID_I18N_ROOT / ...); without it,
# app_process exits silently with code 0 and no output.
#
# Usage:
#   ./export_root_env.sh > rootenv.sh          # with one device attached, or:
#   ANDROID_SERIAL=XXXX ./export_root_env.sh > rootenv.sh
#   adb push rootenv.sh /data/local/tmp/rootenv.sh
#   (inside the root shell) . /data/local/tmp/rootenv.sh
set -euo pipefail
ADB=(adb)
if [ -n "${ANDROID_SERIAL:-}" ]; then
    ADB+=(-s "$ANDROID_SERIAL")
fi
"${ADB[@]}" shell 'env' \
  | grep -E '^(BOOTCLASSPATH|DEX2OATBOOTCLASSPATH|ANDROID_ART_ROOT|ANDROID_ASSETS|ANDROID_ROOT|ANDROID_DATA|ANDROID_I18N_ROOT|ANDROID_STORAGE|ANDROID_TZDATA_ROOT|ASEC_MOUNTPOINT|EXTERNAL_STORAGE|HOME|PATH|TMPDIR)=' \
  | sed 's/^/export /'

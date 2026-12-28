#!/usr/bin/env bash
# Build the VTool dex helper (run on device with app_process).
#
# Usage:
#   ANDROID_JAR=/path/to/android.jar R8_JAR=/path/to/r8.jar ./build.sh
#
set -euo pipefail
cd "$(dirname "$0")"

: "${ANDROID_JAR:?Set ANDROID_JAR to the platform android.jar}"
: "${R8_JAR:?Set R8_JAR to the r8.jar (contains d8)}"

OUT="build"
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex"

javac -source 8 -target 8 -Xlint:-options -classpath "$ANDROID_JAR" \
    -d "$OUT/classes" src/vt/VTool.java
java -cp "$R8_JAR" com.android.tools.r8.D8 --lib "$ANDROID_JAR" \
    --min-api 26 --output "$OUT/dex" "$OUT/classes/vt/VTool.class"
(cd "$OUT/dex" && zip -q ../vtool.jar classes.dex)

echo "Built: $OUT/vtool.jar"
echo "Push:  adb push $OUT/vtool.jar /data/local/tmp/vtool.jar"

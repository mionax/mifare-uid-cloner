#!/usr/bin/env bash
# Build and sign the batch-cloner APK without Gradle.
#
# Requirements:
#   - JDK 17+ (javac, java, keytool) on PATH or JAVA_HOME set
#   - Android SDK platform android.jar (API 34+)
#   - Android build-tools (aapt2, zipalign, apksigner + lib/apksigner.jar)
#
# Usage:
#   ANDROID_JAR=/path/to/android.jar BUILD_TOOLS=/path/to/build-tools/36.0.0 ./build.sh
#
set -euo pipefail
cd "$(dirname "$0")"

: "${ANDROID_JAR:?Set ANDROID_JAR to the platform android.jar}"
: "${BUILD_TOOLS:?Set BUILD_TOOLS to the Android build-tools directory}"

OUT="build"
mkdir -p "$OUT/classes" "$OUT/dex"
rm -rf "$OUT/classes"/* "$OUT/dex"/* "$OUT/base.apk" "$OUT/aligned.apk" "$OUT/batchclone.apk"

AAPT2="$BUILD_TOOLS/aapt2"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER_JAR="$BUILD_TOOLS/lib/apksigner.jar"

javac -source 8 -target 8 -Xlint:-options -classpath "$ANDROID_JAR" \
    -d "$OUT/classes" src/dev/uidclone/batch/BatchCloneActivity.java

if [ -n "${R8_JAR:-}" ]; then
    java -cp "$R8_JAR" com.android.tools.r8.D8 --lib "$ANDROID_JAR" \
        --min-api 26 --output "$OUT/dex" "$OUT/classes"/dev/uidclone/batch/*.class
else
    # Use d8 from build-tools if available (build-tools >= 31 ships lib/d8.jar)
    java -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 --lib "$ANDROID_JAR" \
        --min-api 26 --output "$OUT/dex" "$OUT/classes"/dev/uidclone/batch/*.class
fi

cp "$OUT/dex/classes.dex" "$OUT/classes.dex"

"$AAPT2" link -o "$OUT/base.apk" -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 34
(cd "$OUT" && zip -q -j base.apk classes.dex)
"$ZIPALIGN" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

if [ ! -f debug.keystore ]; then
    keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US"
fi
java -jar "$APKSIGNER_JAR" sign --ks debug.keystore --ks-pass pass:android \
    --key-pass pass:android --out "$OUT/batchclone.apk" "$OUT/aligned.apk"

echo "Built: $OUT/batchclone.apk"
echo "Install: adb install -r $OUT/batchclone.apk"

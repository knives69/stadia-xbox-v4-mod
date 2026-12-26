#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/android-sdk}}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/$(ls -1 "$SDK/build-tools" 2>/dev/null | sort -V | tail -n 1)}"
PLATFORM="${ANDROID_PLATFORM_JAR:-$SDK/platforms/$(ls -1 "$SDK/platforms" 2>/dev/null | grep -E '^android-[0-9]+$' | sort -V | tail -n 1)/android.jar}"

if [ -z "${JAVA_HOME:-}" ]; then
  if [ -d "$HOME/jdk17" ]; then
    JAVA_HOME="$HOME/jdk17"
  elif command -v javac >/dev/null 2>&1; then
    JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
  else
    echo "Error: JAVA_HOME not set and javac not found in PATH." >&2
    exit 1
  fi
fi
export PATH="$JAVA_HOME/bin:$PATH"

for f in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$PLATFORM"; do
  if [ ! -e "$f" ]; then
    echo "Error: Missing Android SDK tool or platform: $f" >&2
    echo "Set ANDROID_SDK_ROOT (and optionally ANDROID_BUILD_TOOLS / ANDROID_PLATFORM_JAR)." >&2
    exit 1
  fi
done

BUILD="$DIR/build"
rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$BUILD/compiled_res"

echo "[1/5] Compiling resources with aapt2..."
"$BT/aapt2" compile --dir "$DIR/res" -o "$BUILD/compiled_res.zip"
"$BT/aapt2" link \
  -o "$BUILD/app-unaligned.apk" \
  -I "$PLATFORM" \
  --manifest "$DIR/AndroidManifest.xml" \
  --java "$BUILD/gen" \
  --auto-add-overlay \
  "$BUILD/compiled_res.zip"

echo "[2/5] Compiling Java sources..."
find "$DIR/src" "$BUILD/gen" -name "*.java" > "$BUILD/sources.txt"
"$JAVA_HOME/bin/javac" \
  --release 11 \
  -cp "$PLATFORM" \
  -d "$BUILD/classes" \
  @"$BUILD/sources.txt"

echo "[3/5] Dexing with d8..."
"$BT/d8" \
  --lib "$PLATFORM" \
  --min-api 30 \
  --output "$BUILD/dex" \
  $(find "$BUILD/classes" -name "*.class")

echo "[4/5] Packaging & aligning APK..."
cp "$BUILD/app-unaligned.apk" "$BUILD/app-unsigned.apk"
(cd "$BUILD/dex" && zip -q "$BUILD/app-unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$BUILD/app-unsigned.apk" "$BUILD/app-aligned.apk"

echo "[5/5] Signing APK..."
KEYSTORE="${KEYSTORE_PATH:-$DIR/debug.keystore}"
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android -keypass android \
    -alias androiddebugkey \
    -dname "CN=StadiaStudioTV,O=StadiaMod,C=ES" \
    -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --ks-key-alias androiddebugkey \
  --out "$DIR/StadiaStudioTV.apk" \
  "$BUILD/app-aligned.apk"

ls -lh "$DIR/StadiaStudioTV.apk"

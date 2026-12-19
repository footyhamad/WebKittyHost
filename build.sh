#!/usr/bin/env bash
# Builds WebKittyHost.apk with the Android SDK build-tools only (no Gradle needed).
# Works on Windows (Git Bash) and Linux (GitHub Actions).
set -euo pipefail
cd "$(dirname "$0")"

ROOT="$(pwd)"
EXE=""
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) EXE=".exe" ;;
esac

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:-$HOME/AppData/Local}/Android/Sdk}}"
[ -d "$SDK/build-tools" ] || { echo "Missing Android SDK at $SDK (set ANDROID_HOME)" >&2; exit 1; }
BT_VERSION="${BUILD_TOOLS_VERSION:-$(ls "$SDK/build-tools" | sort -V | tail -1)}"
BT="$SDK/build-tools/$BT_VERSION"
PLATFORM_VERSION="${PLATFORM_VERSION:-$(ls "$SDK/platforms" | sort -V | tail -1)}"
ANDROID_JAR="$SDK/platforms/$PLATFORM_VERSION/android.jar"

if [ -n "${JDK_HOME:-}" ]; then
  JDK="$JDK_HOME"
elif [ -x "$ROOT/.build/jdk/jdk17/bin/javac$EXE" ]; then
  JDK="$ROOT/.build/jdk/jdk17"
else
  JAVAC_BIN="$(command -v javac || true)"
  [ -n "$JAVAC_BIN" ] || { echo "No JDK 17 found (set JDK_HOME)" >&2; exit 1; }
  JDK="$(dirname "$(dirname "$JAVAC_BIN")")"
fi

OUT="$ROOT/.build/apk"
DIST="$ROOT/dist"
PKG="com.arabpixel.webkittyhost"
VERSION_CODE="${VERSION_CODE:-5}"
VERSION_NAME="${VERSION_NAME:-1.4}"

export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"

for tool in "$BT/aapt2$EXE" "$ANDROID_JAR" "$JDK/bin/javac$EXE"; do
  [ -e "$tool" ] || { echo "Missing $tool" >&2; exit 1; }
done

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/gen" "$OUT/dex" "$DIST"

echo "== manifest"
sed 's|<manifest |<manifest package="'"$PKG"'" |' \
  "$ROOT/app/src/main/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"

echo "== resources"
"$BT/aapt2$EXE" compile --dir "$ROOT/app/src/main/res" -o "$OUT/res.zip"
"$BT/aapt2$EXE" link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  -R "$OUT/res.zip" \
  --java "$OUT/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 35 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --auto-add-overlay

echo "== compile"
mapfile -t SOURCES < <(find "$ROOT/app/src/main/java" "$OUT/gen" -name '*.java')
"$JDK/bin/javac$EXE" --release 11 -Xlint:-options -classpath "$ANDROID_JAR" -d "$OUT/classes" "${SOURCES[@]}"

echo "== dex"
mapfile -t CLASSES < <(find "$OUT/classes" -name '*.class')
"$JDK/bin/java$EXE" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --release --min-api 24 --lib "$ANDROID_JAR" --output "$OUT/dex" "${CLASSES[@]}"

echo "== package"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && "$JDK/bin/jar$EXE" uf "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign$EXE" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "== sign"
# Checked-in debug keystore: local builds and GitHub Actions releases share one signing key,
# so a newer release APK installs over an older copy and keeps its data.
KEYSTORE="$ROOT/keystore/webkittyhost-debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  KEYSTORE="$ROOT/.build/debug.keystore"
  if [ ! -f "$KEYSTORE" ]; then
    mkdir -p "$ROOT/.build"
    "$JDK/bin/keytool$EXE" -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
      -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" \
      -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
  fi
fi
"$JDK/bin/java$EXE" -jar "$BT/lib/apksigner.jar" sign --ks "$KEYSTORE" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$DIST/WebKittyHost.apk" "$OUT/aligned.apk"
"$JDK/bin/java$EXE" -jar "$BT/lib/apksigner.jar" verify --print-certs "$DIST/WebKittyHost.apk" | head -3

echo
echo "Built: $DIST/WebKittyHost.apk"

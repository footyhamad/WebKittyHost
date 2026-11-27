#!/usr/bin/env bash
# Builds WebKittyHost.apk with the Android SDK build-tools only (no Gradle needed).
set -euo pipefail
cd "$(dirname "$0")"

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-${LOCALAPPDATA:-$HOME/AppData/Local}/Android/Sdk}"
BT="$SDK/build-tools/35.0.0"
ANDROID_JAR="$SDK/platforms/android-35/android.jar"
JDK="${JDK_HOME:-$ROOT/.build/jdk/jdk17}"
OUT="$ROOT/.build/apk"
DIST="$ROOT/dist"
PKG="com.arabpixel.webkittyhost"

export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"

for tool in "$BT/aapt2.exe" "$ANDROID_JAR"; do
  [ -e "$tool" ] || { echo "Missing $tool" >&2; exit 1; }
done
[ -x "$JDK/bin/javac.exe" ] || { echo "Missing JDK 17 at $JDK (set JDK_HOME)" >&2; exit 1; }

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/gen" "$OUT/dex" "$DIST"

echo "== manifest"
sed 's|<manifest |<manifest package="'"$PKG"'" |' \
  "$ROOT/app/src/main/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"

echo "== resources"
"$BT/aapt2.exe" compile --dir "$ROOT/app/src/main/res" -o "$OUT/res.zip"
"$BT/aapt2.exe" link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  -R "$OUT/res.zip" \
  --java "$OUT/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 35 \
  --version-code 2 \
  --version-name 1.1 \
  --auto-add-overlay

echo "== compile"
mapfile -t SOURCES < <(find "$ROOT/app/src/main/java" "$OUT/gen" -name '*.java')
"$JDK/bin/javac.exe" --release 11 -Xlint:-options -classpath "$ANDROID_JAR" -d "$OUT/classes" "${SOURCES[@]}"

echo "== dex"
mapfile -t CLASSES < <(find "$OUT/classes" -name '*.class')
"$JDK/bin/java.exe" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --release --min-api 24 --lib "$ANDROID_JAR" --output "$OUT/dex" "${CLASSES[@]}"

echo "== package"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && "$JDK/bin/jar.exe" uf "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign.exe" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "== sign"
KEYSTORE="$ROOT/.build/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  "$JDK/bin/keytool.exe" -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" \
    -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
"$JDK/bin/java.exe" -jar "$BT/lib/apksigner.jar" sign --ks "$KEYSTORE" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$DIST/WebKittyHost.apk" "$OUT/aligned.apk"
"$JDK/bin/java.exe" -jar "$BT/lib/apksigner.jar" verify --print-certs "$DIST/WebKittyHost.apk" | head -3

echo
echo "Built: $DIST/WebKittyHost.apk"

#!/usr/bin/env bash
# Construit l'APK "Mes Instants" sans Gradle (aapt2 + javac + d8 + apksigner).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK:-/tmp/tools/sdk}"
JDK="${JAVA_HOME:-/tmp/tools/jdk-17.0.21.1+2}"
BT="$SDK/build-tools/34.0.0"
AJ="$SDK/platforms/android-34/android.jar"
export PATH="$JDK/bin:$PATH"

OUT="$ROOT/build"
APP="$ROOT/app"
APK_NAME="MesInstants-1.2.apk"
KEYSTORE="$ROOT/keystore/mesinstants.jks"
KS_PASS="mesinstants"

# Clé de signature : si le fichier binaire manque, le décoder depuis le texte base64 du dépôt
if [ ! -f "$KEYSTORE" ] && [ -f "$KEYSTORE.b64" ]; then
  base64 -d "$KEYSTORE.b64" > "$KEYSTORE"
fi

if [ ! -f "$BT/aapt2" ]; then echo "Android build-tools introuvables: $BT"; exit 1; fi
if [ ! -f "$AJ" ]; then echo "android.jar introuvable: $AJ"; exit 1; fi

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$ROOT/keystore"

echo "[1/7] Compilation des ressources"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/res.zip"

echo "[2/7] Édition des liens (manifest + ressources + assets)"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$AJ" \
  --manifest "$APP/AndroidManifest.xml" \
  -A "$APP/assets" \
  --java "$OUT" \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  --auto-add-overlay \
  "$OUT/res.zip"

echo "[3/7] Compilation Java"
javac -encoding UTF-8 -source 8 -target 8 \
  -bootclasspath "$AJ" -classpath "$AJ" \
  -d "$OUT/classes" \
  $(find "$APP/java" "$OUT/com" -name '*.java')

echo "[4/7] Conversion en DEX"
"$BT/d8" --release --lib "$AJ" --min-api 24 --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

echo "[5/7] Assemblage de l'APK"
cp "$OUT/base.apk" "$OUT/app-unsigned.apk"
(cd "$OUT/dex" && zip -q -j "$OUT/app-unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"

echo "[6/7] Signature"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -alias mesinstants \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=Mes Instants, O=Personal, C=FR" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias mesinstants \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$ROOT/$APK_NAME" "$OUT/app-aligned.apk"

echo "[7/7] Vérification"
"$BT/apksigner" verify --print-certs "$ROOT/$APK_NAME" | head -4
"$BT/aapt2" dump badging "$ROOT/$APK_NAME" | grep -E "^(package|application-label|launchable-activity|sdkVersion|targetSdkVersion)"
ls -lh "$ROOT/$APK_NAME"
echo "OK -> $ROOT/$APK_NAME"

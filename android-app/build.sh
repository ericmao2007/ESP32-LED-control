#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_SDK_ROOT:-$PWD/../.tools/android-sdk}"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"
rm -rf build/classes build/dex
mkdir -p build/classes build/dex ../dist
"$BT/aapt2" link -o build/resources.apk --manifest AndroidManifest.xml -I "$PLATFORM" --auto-add-overlay
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$PLATFORM:$BT/core-lambda-stubs.jar" -d build/classes src/com/eric/leds/MainActivity.java
jar cf build/classes.jar -C build/classes .
"$BT/d8" --lib "$PLATFORM" --min-api 26 --output build/dex build/classes.jar
cp build/resources.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias androiddebugkey -dname 'CN=ESP32 LED Development' -keyalg RSA -keysize 2048 -validity 10000
fi
"$BT/apksigner" sign --ks debug.keystore --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out ../dist/ESP32-LED.apk build/aligned.apk
"$BT/apksigner" verify --verbose ../dist/ESP32-LED.apk

cp ../dist/ESP32-LED.apk ../dist/ESP32-LED-BLE.apk

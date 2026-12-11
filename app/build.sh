#!/usr/bin/env bash
# Builds Office Wi-Fi Login without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Output: build/office-wifi-login.apk
set -euo pipefail

cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/.local/opt/jdk17}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-$HOME/.local/opt/android-sdk}"
BT="$SDK/build-tools/37.0.0"
ANDROID_JAR="$SDK/platforms/android-36/android.jar"
KEYSTORE="signing/release.keystore"   # keep this file: updates must be signed with the same key

rm -rf build && mkdir -p build/res build/gen build/classes build/dex

echo "1/5 resources"
"$BT/aapt2" compile --dir res -o build/res/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml --java build/gen build/res/res.zip

echo "2/5 compile"
find src build/gen -name '*.java' > build/sources.txt
javac -source 17 -target 17 -Xlint:-options -encoding UTF-8 \
    -classpath "$ANDROID_JAR" -d build/classes @build/sources.txt

echo "3/5 dex"
"$BT/d8" --release --min-api 31 --lib "$ANDROID_JAR" --output build/dex \
    $(find build/classes -name '*.class')
(cd build/dex && zip -q -j ../unsigned.apk classes.dex)

echo "4/5 align"
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk

echo "5/5 sign"
if [ ! -f "$KEYSTORE" ]; then
    mkdir -p signing
    PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9')
    echo "$PASS" > signing/keystore-password.txt
    chmod 600 signing/keystore-password.txt
    keytool -genkeypair -keystore "$KEYSTORE" -alias app -keyalg RSA -keysize 2048 \
        -validity 10000 -storepass "$PASS" -keypass "$PASS" -dname "CN=Office Wi-Fi Login" >/dev/null 2>&1
    chmod 600 "$KEYSTORE"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias app \
    --ks-pass "file:signing/keystore-password.txt" \
    --out build/office-wifi-login.apk build/aligned.apk
"$BT/apksigner" verify build/office-wifi-login.apk
echo "Built: $(pwd)/build/office-wifi-login.apk ($(du -h build/office-wifi-login.apk | cut -f1))"

#!/bin/sh
# Manual APK build for Wake by CJVFX (Gradle cannot run in this VM).
# aapt2 compile + link -> javac -> d8 -> zipalign -> apksigner
# with the app's own key (signing/).
set -e
cd "$(dirname "$0")/../.."
JDK="$HOME/workspace/toolchain/jdk17/bin"
export PATH="$JDK:$PATH"
BT="$HOME/workspace/toolchain/android-sdk/build-tools/34.0.0"
AJAR="$HOME/workspace/toolchain/android-sdk/platforms/android-34/android.jar"
M=build/manual
rm -rf "$M/gen" "$M/classes" "$M/dex" "$M/res.zip" "$M/base.apk" \
    "$M/classes.jar" "$M/unaligned.apk" "$M/aligned.apk"
mkdir -p "$M/gen" "$M/classes" "$M/dex"
echo "## aapt2 compile + link"
"$BT/aapt2" compile --dir app/src/main/res -o "$M/res.zip"
"$BT/aapt2" link -o "$M/base.apk" -I "$AJAR" \
    --manifest "$M/AndroidManifest.xml" \
    --min-sdk-version 26 --target-sdk-version 34 \
    --version-code 27 --version-name 0.27 \
    --java "$M/gen" "$M/res.zip"
echo "## javac"
find app/src/main/java "$M/gen" -name '*.java' > "$M/sources.txt"
"$JDK/javac" -encoding UTF-8 -cp "$AJAR" -d "$M/classes" @"$M/sources.txt"
echo "## d8"
"$JDK/jar" --create --file "$M/classes.jar" -C "$M/classes" .
"$BT/d8" --min-api 26 --output "$M/dex" "$M/classes.jar"
echo "## package + align + sign"
cp "$M/base.apk" "$M/unaligned.apk"
(cd "$M/dex" && zip -q "../unaligned.apk" classes*.dex)
"$BT/zipalign" -f -p 4 "$M/unaligned.apk" "$M/aligned.apk"
PW="$(grep 'Store password:' signing/keystore-info.txt | awk '{print $NF}')"
mkdir -p app/build/outputs/apk/debug
"$BT/apksigner" sign \
    --ks signing/ziijhaywake.keystore --ks-pass "pass:$PW" \
    --key-pass "pass:$PW" --ks-key-alias ziijhaywake \
    --out app/build/outputs/apk/debug/app-debug.apk "$M/aligned.apk"
echo "## verify"
"$BT/apksigner" verify --print-certs app/build/outputs/apk/debug/app-debug.apk
"$BT/aapt2" dump badging app/build/outputs/apk/debug/app-debug.apk | head -3
ls -l app/build/outputs/apk/debug/app-debug.apk

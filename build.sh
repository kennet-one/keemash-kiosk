#!/usr/bin/env bash
# MASH Panel kiosk APK build script (no Gradle, direct aapt2+javac+python-generated d8 args+apksigner)
set -e

SDK=/c/mtk-job/android-sdk
BT="$SDK/build-tools/30.0.3"
PLATFORM="$SDK/platforms/android-22/android.jar"
JDK17="C:\\Users\\kennet\\scoop\\apps\\openjdk17\\current"
JAVA="$JDK17\\bin\\java.exe"
D8JAR="C:\\mtk-job\\android-sdk\\build-tools\\30.0.3\\lib\\d8.jar"
PROJ=/c/mtk-job/kiosk
OUT="$PROJ/build"
KEYSTORE="$PROJ/kiosk.keystore"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile =="
"$BT/aapt2.exe" compile -o "$OUT/res.zip" --dir "$PROJ/res"

echo "== aapt2 link =="
"$BT/aapt2.exe" link -o "$OUT/base.apk" -I "$PLATFORM" \
    --manifest "$PROJ/AndroidManifest.xml" \
    --java "$OUT/gen" "$OUT/res.zip"

echo "== javac =="
javac -source 8 -target 8 -bootclasspath "$PLATFORM" \
    -encoding UTF-8 \
    -classpath "$OUT/gen" \
    -d "$OUT/classes" \
    $(find "$PROJ/src" -name "*.java")

echo "== d8 =="
python3 "$PROJ/gen_args.py" > /dev/null
"$JAVA" -cp "$D8JAR" com.android.tools.r8.D8 --release \
    --lib "$PLATFORM" --min-api 22 \
    --output "C:\\mtk-job\\kiosk\\build\\dex" @"C:\\mtk-job\\kiosk\\d8args_raw.txt"

echo "== d8 sanity =="
[ -s "$OUT/dex/classes.dex" ] || { echo "FATAL: classes.dex missing after d8"; exit 1; }
[ "$(head -c 3 "$OUT/dex/classes.dex")" = "dex" ] || { echo "FATAL: bad dex magic"; exit 1; }
ls -la "$OUT/dex/classes.dex"

echo "== package =="
cd "$OUT"
cp dex/classes.dex classes.dex
"$BT/aapt.exe" add base.apk classes.dex > /dev/null

echo "== zipalign =="
"$BT/zipalign.exe" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

echo "== sign =="
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -v -keystore "$KEYSTORE" -alias mash \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass mashkiosk -keypass mashkiosk \
        -dname "CN=mash, OU=mash, O=mash, L=Kyiv, C=UA" 2>&1 | tail -2
fi
"$BT/apksigner.bat" sign --ks "$KEYSTORE" --ks-pass pass:mashkiosk --key-pass pass:mashkiosk \
    --ks-key-alias mash \
    --out "$OUT/mash-kiosk.apk" "$OUT/aligned.apk"

rm -f "$OUT/classes.dex"
echo "BUILD OK -> $OUT/mash-kiosk.apk"
ls -la "$OUT/mash-kiosk.apk"

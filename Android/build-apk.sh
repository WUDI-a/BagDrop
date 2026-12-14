#!/usr/bin/env bash
# BagDrop 手机端构建：aapt2 -> javac -> d8 -> zipalign -> apksigner
# 依赖：Android SDK（platforms;android-34 + build-tools;34.0.0）、JDK 17、Python 3
# 签名口令：写在 keystore/pass.txt（已 gitignore），或用环境变量 BAGDROP_KS_PASS
set -euo pipefail

cd "$(dirname "$0")"

SDK="${ANDROID_SDK:-D:/Bag/.build/sdk}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
JAVA_HOME_DIR="${JAVA_HOME:-D:/JDK-17}"
PY="${PYTHON:-D:/Python3.9/python.exe}"
[ -x "$PY" ] || PY="python3"

APPDIR="app"
BUILD="build"
OUT="../dist"
KEYSTORE="keystore/bagdrop.jks"
ALIAS="bagdrop"

KS_PASS="${BAGDROP_KS_PASS:-}"
if [ -z "$KS_PASS" ] && [ -f keystore/pass.txt ]; then
  KS_PASS="$(tr -d '\r\n' < keystore/pass.txt)"
fi
if [ -z "$KS_PASS" ]; then
  echo "缺少签名口令：把口令写成一行放进 keystore/pass.txt，或设 BAGDROP_KS_PASS 环境变量" >&2
  exit 1
fi

rm -rf "$BUILD"
mkdir -p "$BUILD/compiled" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$OUT" keystore

echo "==> 1/6 编译资源"
"$BT/aapt2.exe" compile --dir "$APPDIR/res" -o "$BUILD/compiled/res.zip"

echo "==> 2/6 链接资源 + 生成 R.java"
"$BT/aapt2.exe" link \
  -o "$BUILD/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APPDIR/AndroidManifest.xml" \
  --java "$BUILD/gen" \
  --min-sdk-version 23 \
  --target-sdk-version 34 \
  --version-code 1 \
  --version-name 1.0 \
  --auto-add-overlay \
  "$BUILD/compiled/res.zip"

echo "==> 3/6 javac"
mapfile -t SOURCES < <(find "$APPDIR/src" "$BUILD/gen" -name '*.java')
"$JAVA_HOME_DIR/bin/javac.exe" \
  -encoding UTF-8 \
  -source 8 -target 8 \
  -bootclasspath "$ANDROID_JAR" \
  -classpath "$ANDROID_JAR" \
  -nowarn \
  -d "$BUILD/classes" \
  "${SOURCES[@]}" 2>&1 | grep -v "bootstrap class path\|source value 8\|target value 8\|警告\|warning" || true

echo "==> 4/6 d8 -> classes.dex"
mapfile -t CLASSES < <(find "$BUILD/classes" -name '*.class')
"$BT/d8.bat" --lib "$ANDROID_JAR" --min-api 23 --release --output "$BUILD/dex" "${CLASSES[@]}"

echo "==> 5/6 打进 APK"
"$PY" - "$BUILD/base.apk" "$BUILD/dex/classes.dex" <<'PYEOF'
import sys, zipfile, shutil, os
apk, dex = sys.argv[1], sys.argv[2]
tmp = apk + ".tmp"
with zipfile.ZipFile(apk, 'r') as zin, zipfile.ZipFile(tmp, 'w', zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        zout.writestr(item, zin.read(item.filename))
    zout.write(dex, 'classes.dex', compress_type=zipfile.ZIP_DEFLATED)
os.replace(tmp, apk)
print("classes.dex 已写入 APK")
PYEOF

echo "==> 6/6 对齐 + 签名"
"$BT/zipalign.exe" -f -p 4 "$BUILD/base.apk" "$BUILD/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  echo "    生成签名证书"
  "$JAVA_HOME_DIR/bin/keytool.exe" -genkeypair -v \
    -keystore "$KEYSTORE" \
    -alias "$ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=BagDrop, OU=BagDrop, O=BagDrop, C=CN" >/dev/null 2>&1
fi

"$BT/apksigner.bat" sign \
  --ks "$KEYSTORE" --ks-key-alias "$ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --min-sdk-version 23 \
  --out "$OUT/BagDrop.apk" \
  "$BUILD/aligned.apk"

"$BT/apksigner.bat" verify --verbose "$OUT/BagDrop.apk" | head -6
ls -lh "$OUT/BagDrop.apk"
echo "构建完成"

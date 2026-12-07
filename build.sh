#!/bin/bash
# 在本机（Ubuntu arm64 proot）直接产出可安装的 LSPosed 模块 APK
set -e
SDK=/opt/abuild
AJ=$SDK/plat/android-35/android.jar
D8J=$SDK/bt/android-14/lib/d8.jar
ROOT=/root/workspace/mediacardgate
VER="4.0"                       # 必须与 AndroidManifest.xml 的 android:versionName 一致
OUT="MediaCardGate-${VER}.apk"  # 发行版文件名（发 GitHub Release 用的就是这一个）
cd "$ROOT"

rm -rf build && mkdir -p build/classes build/stubs build/dex

echo "[1/6] 编译 Xposed API 桩"
javac -nowarn -source 17 -target 17 -classpath "$AJ" -d build/stubs \
    $(find stubs -name '*.java')

echo "[2/6] 编译模块"
javac -nowarn -source 17 -target 17 -classpath "$AJ:build/stubs" -d build/classes \
    $(find src -name '*.java')

echo "[3/6] dex (d8)"
java -cp "$D8J" com.android.tools.r8.D8 --min-api 33 --lib "$AJ" \
    --output build/dex $(find build/classes -name '*.class')
ls -l build/dex

echo "[4/6] aapt 打包（含 assets/xposed_init）"
aapt package -f -M AndroidManifest.xml -A assets -I /opt/abuild/plats/android-11/android.jar -F build/base.apk \
    

echo "[5/6] 塞入 classes.dex"
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q -X ../unsigned.apk classes.dex)
zipalign -f -p 4 build/unsigned.apk build/aligned.apk

echo "[6/6] 签名"
KS=$ROOT/debug.keystore          # 放在 build/ 之外：开头 rm -rf build 不会再清掉签名密钥
if [ ! -f "$KS" ]; then
    keytool -genkeypair -v -keystore "$KS" -storepass android -keypass android \
        -alias mck -keyalg RSA -keysize 2048 -validity 3650 \
        -dname "CN=MediaCardGate, OU=lab, O=lab, L=lab, S=lab, C=CN" >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --v2-signing-enabled true --out "$OUT" build/aligned.apk
apksigner verify --print-certs "$OUT" | head -5
ls -l "$OUT"
echo "OK -> $ROOT/$OUT"

#!/bin/sh
# Builds PixSync.apk with Ubuntu's Android packages (aapt, dalvik-exchange, apksigner, zipalign).
set -e
cd "$(dirname "$0")"
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf out && mkdir -p out/classes
javac -nowarn --release 8 -cp $JAR -d out/classes src/app/pixsync/*.java
dalvik-exchange --dex --min-sdk-version=29 --output=out/classes.dex out/classes
aapt package -f -M AndroidManifest.xml -S res -I $JAR --min-sdk-version 29 --target-sdk-version 34 \
  --version-code 4 --version-name 3.0 -F out/unsigned.apk
(cd out && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f 4 out/unsigned.apk out/aligned.apk
[ -f ../pixsync.keystore ] || keytool -genkeypair -keystore ../pixsync.keystore -storepass pixsync -keypass pixsync \
  -alias pixsync -keyalg RSA -keysize 2048 -validity 10000 -dname CN=PixSync >/dev/null 2>&1
apksigner sign --ks ../pixsync.keystore --ks-pass pass:pixsync --out out/PixSync.apk out/aligned.apk
apksigner verify out/PixSync.apk && echo "Built out/PixSync.apk"

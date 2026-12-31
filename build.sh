#!/bin/sh
# Builds the APK without Gradle. Ubuntu/Debian packages:
#   android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange openjdk
set -e
cd "$(dirname "$0")"
JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
rm -rf build && mkdir -p build/gen build/classes
aapt package -f -m -M AndroidManifest.xml -S res -A assets -I "$JAR" -J build/gen -F build/unaligned.apk
javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath "$JAR" -d build/classes \
    $(find src build/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=24 --output=build/classes.dex build/classes
(cd build && aapt add unaligned.apk classes.dex >/dev/null)
zipalign -f 4 build/unaligned.apk build/aligned.apk
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname CN=Debug
apksigner sign --ks debug.keystore --ks-pass pass:android --min-sdk-version 24 --out build/zzz-scanner.apk build/aligned.apk
apksigner verify --min-sdk-version 24 build/zzz-scanner.apk
echo "OK: build/zzz-scanner.apk"

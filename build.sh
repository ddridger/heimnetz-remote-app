#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:?Android SDK fehlt}
bt="$sdk/build-tools/${TOOLS:-37.0.0}"
jar="$sdk/platforms/${PLATFORM:-android-37.0}/android.jar"
out=${BUILD_DIR:-$PWD/build}
mkdir -p "$out"
if [ ! -f "$out/debug.p12" ]; then
  keytool -genkeypair -keystore "$out/debug.p12" -storepass android -alias debug -keyalg RSA -keysize 2048 -validity 3650 -dname CN=AndroidDebug
fi
build() {
  local dir="$out/$1"
  mkdir -p "$dir/classes"
  rm -f "$out/$1-debug.apk"
  find "$dir/classes" -name '*.class' -delete
  "$bt/aapt2" compile --dir res -o "$dir/res.zip"
  "$bt/aapt2" link -I "$jar" -A assets --manifest "$2" -o "$dir/base.apk" "$dir/res.zip"
  javac --release 8 -encoding UTF-8 -cp "$jar:$out/app/classes:dependencies/zxing-core-3.5.4.jar" -d "$dir/classes" "$3"/*.java
  (cd "$dir/classes" && zip -qr - . > ../code.jar)
  "$bt/d8" --min-api 26 --lib "$jar" --output "$dir" "$dir/code.jar" "${@:4}"
  (cd "$dir" && zip -q base.apk classes.dex)
  "$bt/zipalign" -f 4 "$dir/base.apk" "$dir/aligned.apk"
  "$bt/apksigner" sign --ks "$out/debug.p12" --ks-pass pass:android --out "$out/$1-debug.apk" "$dir/aligned.apk"
  "$bt/apksigner" verify --verbose "$out/$1-debug.apk"
}
build app AndroidManifest.xml src dependencies/zxing-core-3.5.4.jar
if [ "${1:-}" = test ]; then build test test/AndroidManifest.xml test --classpath "$out/app/code.jar"; fi

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mode=${1:-preview}
version=${2:-1}
[[ "$mode" == preview || "$mode" == release ]] || { echo "Choose preview or release." >&2; exit 2; }
[[ "$version" =~ ^[1-9][0-9]{0,8}$ ]] || { echo "Version must be a positive Android version code." >&2; exit 2; }
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
platform=${ANDROID_PLATFORM_JAR:-"$sdk/platforms/android-35/android.jar"}
bt=${ANDROID_BUILD_TOOLS:-"$sdk/build-tools/35.0.0"}
out="build/$mode"
mkdir -p "$out"
work=$(mktemp -d "$out/work.XXXXXX")
trap 'rm -rf "$work"' EXIT
app_id=dev.taskhandler
if [[ "$mode" == preview ]]; then
    app_id=dev.taskhandler.preview
    keystore="$work/preview.p12"
    export STORE_PASSWORD=android
    keytool -genkeypair -noprompt -keystore "$keystore" -storetype PKCS12 -alias taskhandler -storepass:env STORE_PASSWORD \
        -keyalg RSA -keysize 2048 -validity 100 -dname 'CN=Task Handler preview' >/dev/null 2>&1
else
    keystore=${SIGNING_KEYSTORE:?Set SIGNING_KEYSTORE to the release PKCS12 file}
    : "${STORE_PASSWORD:?Set STORE_PASSWORD}"
fi
src="app/src/main"
sed "s/APPLICATION_ID/$app_id/g" "$src/AndroidManifest.xml" > "$work/AndroidManifest.xml"
"$bt/aapt2" compile --dir "$src/res" -o "$work/resources.zip"
"$bt/aapt2" link -I "$platform" --manifest "$work/AndroidManifest.xml" --rename-manifest-package "$app_id" \
    --version-code "$version" --version-name "1.$version" --java "$work/gen" -o "$work/base.apk" "$work/resources.zip"
mkdir -p "$work/classes" "$work/dex"
find "$src/java" "$work/gen" -name '*.java' > "$work/sources"
java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$platform" -d "$work/classes" @"$work/sources"
mkdir -p "$work/tests"
java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -classpath "$platform:$work/classes" \
    -d "$work/tests" tests/CleanupEvidenceTest.java tests/ShareEvidenceTest.java
java -cp "$work/tests:$work/classes:$platform" dev.taskhandler.CleanupEvidenceTest
java -cp "$work/tests:$work/classes:$platform" dev.taskhandler.ShareEvidenceTest
(cd "$work/classes" && zip -q -r ../classes.jar .)
"$bt/d8" --lib "$platform" --min-api 28 --output "$work/dex" "$work/classes.jar"
(cd "$work/dex" && zip -q -0 ../base.apk classes.dex)
"$bt/zipalign" -f -P 16 4 "$work/base.apk" "$work/aligned.apk"
"$bt/apksigner" sign --ks "$keystore" --ks-key-alias taskhandler --ks-pass env:STORE_PASSWORD \
    --out "$work/task-handler.apk" "$work/aligned.apk"
"$bt/apksigner" verify --verbose "$work/task-handler.apk"
mv "$work/task-handler.apk" "$out/task-handler.apk"
echo "Built $out/task-handler.apk"

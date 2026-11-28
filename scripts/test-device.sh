#!/usr/bin/env bash
# Disposable Android 12+ emulator only. No real accounts or media.
set -euo pipefail
cd "$(dirname "$0")/.."
repo_dir="$PWD"
platform=${ANDROID_PLATFORM_JAR:-"$ANDROID_HOME/platforms/android-35/android.jar"}
bt=${ANDROID_BUILD_TOOLS:-"$ANDROID_HOME/build-tools/35.0.0"}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fixture="$repo_dir/tests/device/fixture"
mkdir -p "$work"/{gen,classes,dex} "$work/companion"
"$bt/aapt2" compile --dir "$fixture/res" -o "$work/res.zip"
"$bt/aapt2" link -I "$platform" --manifest "$fixture/AndroidManifest.xml" --version-code 52052032 --version-name 1 \
    --java "$work/gen" -o "$work/fixture.apk" "$work/res.zip"
java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -Xlint:-options -classpath "$platform" -d "$work/classes" \
    "$fixture/UploadContentActivity.java" "$fixture/ArchiveDocuments.java" "$work/gen/app/revanced/android/photos/R.java"
(cd "$work/classes" && zip -qr "$work/classes.jar" .)
"$bt/d8" --lib "$platform" --min-api 31 --output "$work/dex" "$work/classes.jar"
(cd "$work/dex" && zip -q -0 "$work/fixture.apk" classes.dex)
"$bt/zipalign" -f 4 "$work/fixture.apk" "$work/aligned.apk"
export TEST_PASSWORD=android
keytool -genkeypair -noprompt -keystore "$work/test.p12" -storetype PKCS12 -alias fixture -storepass:env TEST_PASSWORD \
    -keyalg RSA -keysize 2048 -validity 10 -dname 'CN=Emulator fixture' >/dev/null 2>&1
"$bt/apksigner" sign --ks "$work/test.p12" --ks-pass env:TEST_PASSWORD --out "$work/signed.apk" "$work/aligned.apk"
fixture_signer=$("$bt/apksigner" verify --print-certs "$work/signed.apk" | awk '/certificate SHA-256 digest:/ {print $NF;exit}')
[[ "$fixture_signer" =~ ^[0-9a-f]{64}$ ]]
cp -r app scripts tests "$work/companion"
src="$work/companion/app/src/main"
cp tests/device/QueueDeviceTest.java "$src/java/dev/taskhandler/"
# Only this temporary integration APK is paired with the ephemeral fixture certificate.
python3 - "$src" "$fixture_signer" <<'PY'
import pathlib,sys,re
p=pathlib.Path(sys.argv[1])
f=p/'java/dev/taskhandler/CleanupService.java'
s,n=re.subn(r'(String SIGNER = ")[0-9a-f]{64}(")',lambda m:m[1]+sys.argv[2]+m[2],f.read_text())
assert n==1
s=s.replace('        ShareSession.event(this,event);',
    '        if (event.getEventType()==32 || event.getEventType()==64) android.util.Log.i("BulkDeviceTest","event "+event.getEventType()+" "+event.getPackageName()+" "+event.getClassName()+" "+event.getWindowId()+" "+(event.getEventType()==64 ? event.getText().toString() : ""));\n        ShareSession.event(this,event);')
f.write_text(s)
f=p/'AndroidManifest.xml'
f.write_text(f.read_text().replace('<application ', '<application android:debuggable="true" ').replace('</application>',
    '<activity android:name="dev.taskhandler.QueueDeviceTest" android:exported="true"/></application>'))
PY
bash "$work/companion/scripts/build.sh" preview 1
if [[ ${1:-} == --compile-only ]]; then exit 0; fi
emulator_flag=$(adb shell getprop ro.boot.qemu | tr -d '\r')
legacy_flag=$(adb shell getprop ro.kernel.qemu | tr -d '\r')
[[ "$emulator_flag" == 1 || "$legacy_flag" == 1 ]]
adb install "$work/signed.apk"
adb shell pm grant app.revanced.android.photos android.permission.POST_NOTIFICATIONS
adb install "$work/companion/build/preview/task-handler.apk"
app=dev.taskhandler.preview
adb shell pm grant "$app" android.permission.READ_MEDIA_IMAGES
adb shell pm grant "$app" android.permission.READ_MEDIA_VIDEO
adb shell pm grant "$app" android.permission.ACCESS_MEDIA_LOCATION
adb shell appops set "$app" MANAGE_MEDIA allow
adb shell appops set "$app" MANAGE_EXTERNAL_STORAGE allow
# This disposable headless emulator has no operator to dismiss unrelated launcher crash dialogs.
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure anr_show_background 0
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put global captive_portal_mode 0
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell am start -W -a dev.taskhandler.SEED -n app.revanced.android.photos/com.google.android.apps.photos.upload.intent.UploadContentActivity
adb shell am start -W -n "$app/dev.taskhandler.QueueDeviceTest"
adb shell appops set "$app" ACCESS_RESTRICTED_SETTINGS allow || true
adb shell settings put secure enabled_accessibility_services "$app/dev.taskhandler.CleanupService"
adb shell settings put secure accessibility_enabled 1
for attempt in {1..210}; do
    if adb shell run-as "$app" cat files/device-result.txt > "$work/test.log" 2>/dev/null; then break; fi
    sleep 2
done
cat "$work/test.log"
if ! grep -q 'Bulk device checks passed' "$work/test.log"; then
    adb shell dumpsys accessibility | grep -iE 'enabledServices|bound services|crashedServices|dev.taskhandler' | head -35 || true
    adb shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head || true
    adb logcat -d -s AndroidRuntime:E SimulatedPhotos:I NotificationService:W BulkDeviceTest:I ActivityTaskManager:W ToastPresenter:W | tail -200
    exit 1
fi

export SIGNING_KEYSTORE="$work/upgrade.p12" STORE_PASSWORD="$TEST_PASSWORD"
keytool -genkeypair -noprompt -keystore "$SIGNING_KEYSTORE" -storetype PKCS12 -alias taskhandler \
    -storepass:env STORE_PASSWORD -keyalg RSA -keysize 2048 -validity 10 -dname 'CN=Emulator upgrade test' >/dev/null 2>&1
for version in 11 12; do
    bash "$work/companion/scripts/build.sh" release "$version"
    apk="$work/companion/build/release/task-handler.apk"
    if [[ "$version" == 11 ]]; then
        adb install "$apk"
        adb shell run-as dev.taskhandler mkdir -p files
        adb shell run-as dev.taskhandler touch files/upgrade-sentinel
    else
        adb install -r "$apk"
        adb shell run-as dev.taskhandler ls files/upgrade-sentinel
        adb shell dumpsys package dev.taskhandler | grep -F 'versionCode=12 '
    fi
done

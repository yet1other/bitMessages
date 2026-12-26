#!/bin/sh
# Runs the crypto on the release build as R8 leaves it: app/androidApp/check-minified.sh <serial of an emulator, as "adb devices" names it>
#
# Builds the release APK with the check of app/androidApp/src/minifiedCheck, signed with the debug key, installs it and
# runs the check. Run it after a change of proguard-rules.pro, of the crypto library or of the Android Gradle plugin. The
# app stays installed, minified: the place to go through the screens by hand.
set -eu

serial=${1:?"usage: app/androidApp/check-minified.sh <serial of an emulator>"}
case $serial in
    emulator-*) ;;
    *) echo "$serial is not an emulator: this puts a debug-signed release on it" >&2; exit 2 ;;
esac

cd "$(dirname "$0")/../.."
adb="${ANDROID_HOME:?"ANDROID_HOME is not set"}/platform-tools/adb"
package=$(sed -n 's/^app\.basePackage=//p' gradle.properties)

./gradlew :androidApp:assembleRelease -Pbitmessage.minifiedCheck=true
"$adb" -s "$serial" install -r app/androidApp/build/outputs/apk/release/androidApp-release.apk
result=$("$adb" -s "$serial" shell am instrument -w "$package/$package.MinifiedCheck")
echo "$result"
# am instrument exits with 0 also when the app crashed.
case $result in
    *"MINIFIED CHECK PASSED"*) ;;
    *) exit 1 ;;
esac

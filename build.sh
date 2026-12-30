#!/usr/bin/env bash
# Builds the app inside Docker. Usage: ./build.sh [gradle tasks]
# With no arguments: unit tests, lint and an installable APK in dist/.
set -euo pipefail
cd "$(dirname "$0")"
export MSYS_NO_PATHCONV=1
root=$(pwd -W 2>/dev/null || pwd)
image=celluloid-android-build
docker image inspect $image >/dev/null 2>&1 || docker build -t $image docker
run() { docker run --rm -v "$root:/work" -v celluloid-gradle-cache:/gradle-cache $image "$@"; }

if [ ! -f signing.keystore ]; then
  run keytool -genkeypair -keystore signing.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Celluloid" -noprompt
fi
if [ $# -gt 0 ]; then run gradle --no-daemon --console=plain "$@"; exit; fi
run gradle --no-daemon --console=plain testDebugUnitTest lintDebug assembleRelease
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk dist/Celluloid.apk
echo "Built dist/Celluloid.apk"

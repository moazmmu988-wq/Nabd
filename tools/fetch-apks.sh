#!/usr/bin/env bash
# Put the APKs under test into ./apks, and print exactly which bytes they are.
#
# Three ways in, in this order:
#   RUN_ID set          -> that workflow run's "apks" artifact.
#   RUN_ID empty        -> the newest successful build of main. That is the APK he is being
#                          handed, byte for byte, so what the emulator proves is what he installs.
#   nothing downloadable-> build this branch here. Slower, but it needs no other run.
set -u
REPO="${GITHUB_REPOSITORY:-moazmmu988-wq/Nabd}"
mkdir -p apks

if [ -z "${RUN_ID:-}" ]; then
  RUN_ID=$(gh run list -R "$REPO" --workflow=build.yml --branch=main --status=success \
    --limit=1 --json databaseId -q '.[0].databaseId' 2>/dev/null || true)
  echo "newest successful build of main: ${RUN_ID:-none}"
fi

if [ -n "${RUN_ID:-}" ]; then
  echo "downloading the apks artifact of run $RUN_ID"
  gh run download "$RUN_ID" -n apks -D apks -R "$REPO" || echo "artifact download failed; will build instead"
fi

if [ ! -f apks/nabd-debug.apk ] || [ ! -f apks/nabd.apk ]; then
  echo "building this branch"
  gradle :app:assembleRelease :app:assembleDebug :app:assembleDebugAndroidTest \
    -Pnabd.geminiKey="${GEMINI_API_KEY:-}" --stacktrace || exit 1
  cp app/build/outputs/apk/release/app-release.apk apks/nabd.apk
  cp app/build/outputs/apk/debug/app-debug.apk apks/nabd-debug.apk
  cp app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk apks/nabd-androidTest.apk
fi

echo "RUN_ID=${RUN_ID:-built-here}" > apks/WHERE_THIS_APK_CAME_FROM
ls -l apks
sha256sum apks/*.apk

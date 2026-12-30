#!/usr/bin/env bash
# Put the APKs under test into ./apks, and print what they are.
#
# Two ways in:
#   RUN_ID set  -> download the "apks" artifact of that workflow run. That is the exact APK the
#                  build published, byte for byte, so what the emulator proves is what he installs.
#   RUN_ID empty-> build this branch here. Slower, but it needs no other run.
set -u
mkdir -p apks
if [ -n "${RUN_ID:-}" ]; then
  echo "downloading the apks artifact of run $RUN_ID"
  gh run download "$RUN_ID" -n apks -D apks -R "${GITHUB_REPOSITORY:-moazmmu988-wq/Nabd}" || exit 1
else
  echo "no run id: building this branch"
  gradle :app:assembleRelease :app:assembleDebug :app:assembleDebugAndroidTest \
    -Pnabd.geminiKey="${GEMINI_API_KEY:-}" --stacktrace || exit 1
  cp app/build/outputs/apk/release/app-release.apk apks/nabd.apk
  cp app/build/outputs/apk/debug/app-debug.apk apks/nabd-debug.apk
  cp app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk apks/nabd-androidTest.apk
fi
ls -l apks
sha256sum apks/*.apk

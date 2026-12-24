#!/bin/zsh
# Starts the full WorkPulse demo on this Mac: emulator + local fake backend + demo app.
# Nothing goes online: the "backend" is tools/fake_supabase.py on this machine.
set -e
cd "$(dirname "$0")/.."
SDK="$HOME/Library/Android/sdk"; ADB="$SDK/platform-tools/adb"

if ! "$ADB" devices | grep -q "emulator-"; then
  echo "Starting emulator (4 GB RAM for this run)..."
  "$SDK/emulator/emulator" -avd Medium_Phone_API_36.1 -memory 4096 -cores 4 -no-boot-anim -no-snapshot-save >/dev/null 2>&1 &
  "$ADB" wait-for-device
  until [ "$("$ADB" shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 3; done
fi

if ! curl -s http://127.0.0.1:54321/__state >/dev/null; then
  echo "Starting the local fake backend on :54321 ..."
  USER_SPEC=$(grep -v '^#' tools/e2e-test-users.txt | head -1)
  python3 tools/fake_supabase.py --port 54321 --user "$USER_SPEC" --jobs demo/demo-jobs.json > /tmp/workpulse-fake-backend.log 2>&1 &
  sleep 2
fi

"$ADB" install -r demo/WorkPulse-demo-emulator.apk >/dev/null
"$ADB" shell am start -n app.workpulse.debug/app.workpulse.MainActivity >/dev/null
echo "Demo running. Sign in (Settings > Sign in) with the test user in tools/e2e-test-users.txt."
echo "Dark mode: $ADB shell cmd uimode night yes"

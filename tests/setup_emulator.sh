#!/bin/sh
# Install a debug build on an emulator and switch Sahayak on, with the demo family profile and the computer as brain.
#   ANDROID_SERIAL=emulator-5556 tests/setup_emulator.sh [apk]
# Refuses real phones: there a person must turn on Accessibility themselves.
set -e
APK=${1:-$(dirname "$0")/../app/build/outputs/apk/debug/app-debug.apk}
case "$(adb shell getprop ro.kernel.qemu)$(adb shell getprop ro.boot.qemu)" in *1*) ;; *) echo "not an emulator"; exit 1;; esac
adb install -r "$APK" >/dev/null
adb shell pm grant com.sahayak.app android.permission.RECORD_AUDIO
cat <<'X' | adb shell run-as com.sahayak.app sh -c "'mkdir -p shared_prefs; cat > shared_prefs/sahayak.xml'"
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="parent_name">Papa</string><string name="language">hi-IN</string><string name="brain">bridge</string>
<string name="bridge_url">http://127.0.0.1:8765</string><string name="child_phone"></string>
<string name="profile">Name: Rajinder Singh (demo profile)
Phone: 98765 43210
Email: rajinder.demo@example.com
Home: 12 Model Town, Ludhiana, Punjab 141002
Likes: vegetarian, extra cheese, evening deliveries around 7 pm
Talks in Hindi/Punjabi, calls his daughter "beta"</string></map>
X
adb shell settings put secure enabled_accessibility_services com.sahayak.app/com.sahayak.app.AgentService
adb shell settings put secure accessibility_enabled 1
adb shell am set-debug-app --persistent com.android.chrome   # lets Chrome read the flags below
adb shell "echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line"
adb reverse tcp:8765 tcp:${BRIDGE_PORT:-8765} >/dev/null
echo ready

#!/usr/bin/env bash
# Installs a published test APK over the one before it, the way a phone does, and opens it.
# Usage: check_release_install.sh <previous.apk> <new.apk>. The Google images run arm64 apps.
set -uo pipefail
previous=$1 new=$2 package=com.hiOne.og result=0
adb shell getprop ro.product.cpu.abilist
install() {
  local answer; answer=$(adb install --no-streaming -r "$1" 2>&1); echo "$2: $answer"
  grep -q '^Success' <<<"$answer" || { result=1; adb logcat -d | grep -E 'PackageManager|PackageInstaller|NativeLibraryHelper|PackageParser|installd|INSTALL_' | tail -40; }
}
install "$previous" "Older version"
adb logcat -c
install "$new" "New version over it"
adb shell dumpsys package $package | grep -E 'versionName|versionCode|primaryCpuAbi' | sort -u
adb shell pm path $package
adb uninstall $package
install "$new" "New version on a clean phone"
adb logcat -c
adb shell am start -W -n $package/com.example.MainActivity
sleep 20
adb shell pidof $package || { echo "HiOne isn't running"; result=1; }
adb logcat -d | grep -E 'FATAL EXCEPTION|Fatal signal|AndroidRuntime: |ANR in' | head -30
exit $result

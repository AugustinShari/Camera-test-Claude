#!/bin/bash
# Crée et démarre un téléphone Android virtuel (accélération matérielle /dev/kvm nécessaire). usage : android-emulateur.sh NIVEAU_API
set -e
API=${1:?usage : android-emulateur.sh NIVEAU_API (30 = Android 11, 36 = Android 16)}
SDK=${ANDROID_HOME:-/opt/android-sdk}; export PATH=$SDK/platform-tools:$SDK/emulator:$SDK/cmdline-tools/latest/bin:$PATH
export ANDROID_AVD_HOME=${ANDROID_AVD_HOME:-$HOME/.android/avd}; mkdir -p "$ANDROID_AVD_HOME"
IMAGE="system-images;android-$API;google_apis;x86_64"; JOURNAL=${JOURNAL:-emulateur.log}
yes 2>/dev/null | sdkmanager --licenses > /dev/null || true
sdkmanager --install emulator platform-tools "$IMAGE" > /dev/null
echo no | avdmanager create avd --force -n temoin -k "$IMAGE" -d pixel_6 > /dev/null
printf '%s\n' hw.ramSize=4096 hw.cpu.ncore=4 hw.audioInput=yes disk.dataPartition.size=6G hw.keyboard=yes >> "$ANDROID_AVD_HOME/temoin.avd/config.ini"
nohup emulator -avd temoin -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect -camera-back emulated -camera-front emulated > "$JOURNAL" 2>&1 &
for i in $(seq 150); do
  [ "$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
  kill -0 $! 2>/dev/null || { echo "le téléphone virtuel s'est arrêté :"; tail -20 "$JOURNAL"; exit 1; }
  sleep 2
done
[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "démarrage trop long"; tail -20 "$JOURNAL"; exit 1; }
for r in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $r 0; done
adb shell settings put global hide_error_dialogs 1; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null # accueil lent qui se met devant Témoin
adb shell svc power stayon true; adb shell input keyevent 82
echo "téléphone virtuel prêt : Android $(adb shell getprop ro.build.version.release | tr -d '\r'), démarré en $((i*2)) s"

#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
PROJ="$ROOT/MeshGatewayApp"

SDKROOT="$ROOT/toolchain/android-sdk"
JDKROOT="$ROOT/toolchain/jdk/jdk-17"
GRADLE="$ROOT/toolchain/gradle/gradle-8.5/bin/gradle"

export ANDROID_SDK_ROOT="$SDKROOT"
export JAVA_HOME="$JDKROOT"
export PATH="$JAVA_HOME/bin:$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$ANDROID_SDK_ROOT/platform-tools:$PATH"

if [ ! -x "$GRADLE" ]; then
  echo "ERROR: Gradle not found: $GRADLE"
  echo "This workspace is expected to contain toolchain under: $ROOT/toolchain"
  exit 1
fi

cd "$PROJ"
"$GRADLE" --no-daemon :app:assembleDebug

APK_SRC="$PROJ/app/build/outputs/apk/debug/app-debug.apk"
APK_DST="$ROOT/MeshGatewayApp-debug.apk"
cp -f "$APK_SRC" "$APK_DST"
echo "APK ready: $APK_DST"

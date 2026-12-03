#!/usr/bin/env bash
set -euo pipefail
project_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Linux Android SDK}"
export PATH="$JAVA_HOME/bin:$PATH"
cd "$project_root"
git submodule update --init --recursive
cd android
bash gradlew testDebugUnitTest assembleDebug --no-daemon --console=plain
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose app/build/outputs/apk/debug/app-debug.apk

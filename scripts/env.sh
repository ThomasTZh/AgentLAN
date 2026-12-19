#!/usr/bin/env bash
# AgentLAN Android build environment.
#
# Keeps every Gradle/JDK/SDK cache write inside the project so sandboxed builds
# with a read-only home still work. Source this file before running ./gradlew:
#
#   source scripts/env.sh
#   ./gradlew :app:assembleDebug :app:testDebugUnitTest
#
# Requirements: JDK 17 and an Android SDK with platform 37 and build-tools
# 36.0.0. Override JAVA_HOME / ANDROID_HOME before sourcing to use other
# installations.
set -euo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$ROOT/.local/gradle-home}"
export XDG_DATA_HOME="${XDG_DATA_HOME:-$ROOT/.local/xdg-data}"
export ANDROID_USER_HOME="${ANDROID_USER_HOME:-$ROOT/.local/android-user}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
if [ -z "${JAVA_HOME:-}" ] && [ -d "$HOME/.jdks/temurin-17.0.20.1" ]; then
  export JAVA_HOME="$HOME/.jdks/temurin-17.0.20.1"
fi
export JAVA_HOME="${JAVA_HOME:-}"
mkdir -p "$GRADLE_USER_HOME" "$XDG_DATA_HOME" "$ANDROID_USER_HOME"
export PATH="$ANDROID_HOME/platform-tools${JAVA_HOME:+:$JAVA_HOME/bin}:$PATH"
echo "JAVA_HOME=$JAVA_HOME"
echo "ANDROID_HOME=$ANDROID_HOME"
echo "GRADLE_USER_HOME=$GRADLE_USER_HOME"

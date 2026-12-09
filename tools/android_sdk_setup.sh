#!/bin/zsh
# One-time Android SDK setup for building the app (no sudo needed).
# It shows Google's Android SDK licence: read it and type "y" to accept, or "n" to stop.
set -e
export JAVA_HOME="$(cat ~/.local/jdk/JAVA_HOME.txt)"
SDK="$HOME/Library/Android/sdk"
mkdir -p "$SDK"
sdkmanager --sdk_root="$SDK" --licenses
sdkmanager --sdk_root="$SDK" "platforms;android-35" "build-tools;35.0.0"
echo
echo "Android SDK ready in $SDK. Tell Miss Potts to build."

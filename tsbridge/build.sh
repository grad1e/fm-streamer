#!/bin/sh
# Builds the Tailscale bridge into app/libs/tsbridge.aar (arm64 only, to keep the APK small).
#
# Needs: Go, gomobile and gobind (go install golang.org/x/mobile/cmd/gomobile@latest
# golang.org/x/mobile/cmd/gobind@latest), and the Android SDK with an NDK installed.
set -eu
cd "$(dirname "$0")"
export PATH="$PATH:$(go env GOPATH)/bin"
: "${ANDROID_HOME:=$HOME/Library/Android/sdk}"
export ANDROID_HOME
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$(ls "$ANDROID_HOME/ndk" | sort -V | tail -1)"
fi
export ANDROID_NDK_HOME
mkdir -p ../app/libs
gomobile bind -target=android/arm64 -androidapi 29 -javapkg com.grad1e.fmstreamer.ts \
  -ldflags="-s -w" -trimpath -o ../app/libs/tsbridge.aar .
rm -f ../app/libs/tsbridge-sources.jar
ls -lh ../app/libs/tsbridge.aar

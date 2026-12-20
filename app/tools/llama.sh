#!/bin/sh
# llama.cpp for the iPhone build: the on-device model that reads Russian and Ukrainian.
#   fetch — downloads the pinned release once into iosApp/Vendor (not in git), checks its SHA-256.
#   embed — copies the framework into the app and signs it (device builds only).
# The simulator gets no llama.cpp (the release has no simulator slice); the app then says so.
set -e
TAG=b13520
SHA=d3ffe44460ce82acedd1403dd492dd5667a12d0f234e4f0ab555048bfbc749d2
DIR="$(cd "$(dirname "$0")/.." && pwd)/iosApp/Vendor"
case "$1" in
fetch)
  [ "${PLATFORM_NAME:-iphoneos}" = iphoneos ] || exit 0
  [ -f "$DIR/llama.framework/llama" ] && exit 0
  mkdir -p "$DIR"
  tmp=$(mktemp -d)
  curl -fsSL --retry 3 -o "$tmp/l.zip" "https://github.com/ggml-org/llama.cpp/releases/download/$TAG/llama-$TAG-xcframework.zip"
  echo "$SHA  $tmp/l.zip" | shasum -a 256 -c - >/dev/null
  unzip -q "$tmp/l.zip" -d "$tmp"
  rm -rf "$DIR/llama.framework"
  cp -R "$tmp/build-apple/llama.xcframework/ios-arm64/llama.framework" "$DIR/"
  rm -rf "$tmp"
  ;;
embed)
  [ "$PLATFORM_NAME" = iphoneos ] || exit 0
  dst="$TARGET_BUILD_DIR/$FRAMEWORKS_FOLDER_PATH"
  mkdir -p "$dst"
  rm -rf "$dst/llama.framework"
  cp -R "$DIR/llama.framework" "$dst/"
  rm -rf "$dst/llama.framework/Headers" "$dst/llama.framework/Modules"
  if [ "$CODE_SIGNING_ALLOWED" != "NO" ] && [ -n "$EXPANDED_CODE_SIGN_IDENTITY" ]; then
    codesign --force --sign "$EXPANDED_CODE_SIGN_IDENTITY" --preserve-metadata=identifier,entitlements "$dst/llama.framework"
  fi
  ;;
*) echo "usage: llama.sh fetch|embed" >&2; exit 2 ;;
esac

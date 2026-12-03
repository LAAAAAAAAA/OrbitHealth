#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 4 ]]; then
  echo "Usage: $0 <version> <arm64-binary> <x86_64-binary> <output-directory>" >&2
  exit 2
fi
version=$1
arm64=$2
intel=$3
out=$4
source_dir=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$out"
stage=$(mktemp -d "$out/.macos-app.XXXXXX")
trap 'rm -rf "$stage"' EXIT
app="$stage/xLeaptic.app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"

lipo -create "$arm64" "$intel" -output "$app/Contents/MacOS/xleaptic"
archs=$(lipo -archs "$app/Contents/MacOS/xleaptic")
case "$archs" in
  "arm64 x86_64"|"x86_64 arm64") ;;
  *) echo "Expected a universal binary, found: $archs" >&2; exit 1 ;;
esac
chmod 755 "$app/Contents/MacOS/xleaptic"
cp "$source_dir/assets/xleaptic.icns" "$app/Contents/Resources/"
cp "$source_dir/../LICENSE" "$app/Contents/Resources/"
cp "$source_dir/Info.plist" "$app/Contents/Info.plist"
plutil -replace CFBundleShortVersionString -string "$version" "$app/Contents/Info.plist"
plutil -replace CFBundleVersion -string "$version" "$app/Contents/Info.plist"
plutil -lint "$app/Contents/Info.plist"
codesign --force --sign - --timestamp=none "$app"
codesign --verify --strict --verbose=2 "$app"
ditto -c -k --keepParent "$app" "$stage/app.zip"
mv "$stage/app.zip" "$out/xleaptic-$version-macos-universal.zip"

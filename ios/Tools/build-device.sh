#!/bin/bash
# Build with the Apple SDK. Signing, notarization and upload are separate steps.
set -euo pipefail
cd "$(dirname "$0")/../.."
work="$(mktemp -d "${TMPDIR:-/tmp}/shiqian.XXXXXXXX")"
version=$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" ios/Shiqian/Info.plist)
mkdir -p "$work/Payload" dist
xcodebuild -quiet -project ios/Shiqian.xcodeproj -scheme Shiqian -configuration Release \
    -destination 'generic/platform=iOS' -derivedDataPath "$work/device" \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO build
app="$work/Payload/Shiqian.app"
ditto "$work/device/Build/Products/Release-iphoneos/Shiqian.app" "$app"
test -f "$app/Web/ios.js"
test -f "$app/assets/studio.js"
test ! -e "$app/embedded.mobileprovision"
lipo "$app/Shiqian" -verify_arch arm64
out="$PWD/dist/Shiqian-iOS-$version-beta.1-unsigned.ipa"
(cd "$work" && /usr/bin/zip -qry "$work/test.ipa" Payload)
cp "$work/test.ipa" "$out"
shasum -a 256 "$out"

#!/bin/sh
# Builds mac/leitstand_iterm/unlock.zip from main.swift. Only after a change there: macOS ties the accessibility
# permission to these exact bytes, so every new build asks the user to allow it again.
set -eu
cd "$(dirname "$0")"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
APP="$WORK/Leitstand Unlock.app"
mkdir -p "$APP/Contents/MacOS"
for arch in arm64 x86_64; do
    xcrun swiftc -O -runtime-compatibility-version none -target "$arch-apple-macos12.0" main.swift -o "$WORK/$arch"
done
lipo -create "$WORK/arm64" "$WORK/x86_64" -output "$APP/Contents/MacOS/leitstand-unlock"
strip -x "$APP/Contents/MacOS/leitstand-unlock"
cat > "$APP/Contents/Info.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>io.celox.leitstand.unlock</string>
<key>CFBundleName</key><string>Leitstand Unlock</string>
<key>CFBundleExecutable</key><string>leitstand-unlock</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>1</string>
<key>LSMinimumSystemVersion</key><string>12.0</string>
<key>LSUIElement</key><true/>
<key>LeitstandSource</key><string>$(shasum -a 256 main.swift | cut -d' ' -f1)</string>
</dict></plist>
P
codesign --force -s - "$APP"
codesign --verify --strict "$APP"
(cd "$WORK" && zip -qrX unlock.zip "Leitstand Unlock.app")
mv "$WORK/unlock.zip" ../leitstand_iterm/unlock.zip

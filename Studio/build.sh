#!/bin/zsh
# Builds SnapBox Layout Studio → dist/SnapBox Layout Studio.app
#
# The repository's path is written into the app, so the layouts it edits are the
# ones inside Android/app/src/main/assets/layouts and the APK it builds is this
# repository's.
set -euo pipefail
cd "$(dirname "$0")/.."
REPO="$(pwd)"
APP="dist/SnapBox Layout Studio.app"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"

swiftc -O -parse-as-library -target arm64-apple-macos14.0 \
  -o "$APP/Contents/MacOS/LayoutStudio" Studio/Sources/*.swift

[ -f Resources/AppIcon.icns ] && cp Resources/AppIcon.icns "$APP/Contents/Resources/"

cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>SnapBox Layout Studio</string>
  <key>CFBundleDisplayName</key><string>SnapBox Layout Studio</string>
  <key>CFBundleIdentifier</key><string>com.snapbox.layoutstudio</string>
  <key>CFBundleExecutable</key><string>LayoutStudio</string>
  <key>CFBundleIconFile</key><string>AppIcon</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>1.0</string>
  <key>LSMinimumSystemVersion</key><string>14.0</string>
  <key>NSHighResolutionCapable</key><true/>
  <key>SnapBoxRepo</key><string>$REPO</string>
</dict>
</plist>
PLIST
codesign --force --sign - "$APP" >/dev/null 2>&1 || true
echo "→ $APP"

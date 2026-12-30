#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DIST_DIR="$ROOT_DIR/dist"
APK_PATH="$ROOT_DIR/system/priv-app/DeviceAsWebcam/DeviceAsWebcam.apk"
DRY_RUN=0

for arg in "$@"; do
  case "$arg" in
    --dry-run)
      DRY_RUN=1
      ;;
    -h|--help)
      echo "Usage: $0 [--dry-run]"
      echo "  (default)  Build production flashable zip dist/deviceaswebcam_plus-v1.0.zip"
      echo "             (requires system/priv-app/DeviceAsWebcam/DeviceAsWebcam.apk)"
      echo "  --dry-run  Build non-flashable scaffold dist/deviceaswebcam_plus-v1.0-scaffold-NOFLASH.zip"
      exit 0
      ;;
    *)
      echo "ERROR: Unknown argument: $arg" >&2
      exit 1
      ;;
  esac
done

mkdir -p "$DIST_DIR"
STAGE_DIR="$(mktemp -d)"
trap 'rm -rf "$STAGE_DIR"' EXIT

# Copy core module files only (never leak patches/, scripts/, .git/, PLACE_APK_HERE.txt, or *.template)
cp -f "$ROOT_DIR/module.prop" "$STAGE_DIR/module.prop"
cp -f "$ROOT_DIR/customize.sh" "$STAGE_DIR/customize.sh"
cp -f "$ROOT_DIR/service.sh" "$STAGE_DIR/service.sh"
chmod 755 "$STAGE_DIR/customize.sh" "$STAGE_DIR/service.sh"
chmod 644 "$STAGE_DIR/module.prop"

# Copy active system/ files, excluding dev placeholders, stale oat/, and inactive *.template files
if [ -d "$ROOT_DIR/system" ]; then
  (
    cd "$ROOT_DIR"
    find system -type f \
      ! -name 'PLACE_APK_HERE.txt' \
      ! -name '*.template' \
      ! -path '*/oat/*' \
      -print0
  ) | while IFS= read -r -d '' rel; do
    mkdir -p "$STAGE_DIR/$(dirname "$rel")"
    cp -f "$ROOT_DIR/$rel" "$STAGE_DIR/$rel"
    chmod 644 "$STAGE_DIR/$rel"
  done
  find "$STAGE_DIR/system" -type d -exec chmod 755 {} + 2>/dev/null || true
fi

if [ "$DRY_RUN" -eq 1 ]; then
  OUT_ZIP="$DIST_DIR/deviceaswebcam_plus-v1.0-scaffold-NOFLASH.zip"
  echo "DRY-RUN: Building non-flashable scaffold zip (omits PLACE_APK_HERE.txt, *.template, patches/, scripts/)."
else
  if [ ! -f "$APK_PATH" ]; then
    echo "ERROR: Missing $APK_PATH" >&2
    echo "Use --dry-run to build a non-flashable scaffold zip instead." >&2
    exit 1
  fi
  OUT_ZIP="$DIST_DIR/deviceaswebcam_plus-v1.0.zip"
  echo "PRODUCTION: Building flashable zip with DeviceAsWebcam.apk."
fi

rm -f "$OUT_ZIP"
(
  cd "$STAGE_DIR"
  zip -r9 -q "$OUT_ZIP" .
)

echo "Built: $OUT_ZIP ($(stat -c%s "$OUT_ZIP") bytes)"
echo "Contents:"
unzip -l "$OUT_ZIP"

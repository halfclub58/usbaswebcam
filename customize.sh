#!/system/bin/sh
# DeviceAsWebcam Plus - BakaSU / KernelSU installer script

SKIPUNZIP=0

DEVICE="$(getprop ro.product.device 2>/dev/null || getprop ro.product.vendor.device 2>/dev/null)"
ui_print "- DeviceAsWebcam Plus v1.0 (by halfclub58)"
ui_print "- Detected device: ${DEVICE:-unknown}"

if [ "$DEVICE" != "tundra" ]; then
  ui_print "! WARNING: This module targets Motorola Edge 30 Fusion (tundra) on LineageOS 24.0."
  ui_print "! Continuing anyway — verify APK compatibility and install path for '$DEVICE'."
fi

# Verify stock DeviceAsWebcam install path (hints for system_ext / product)
STOCK_DIR="/system/priv-app/DeviceAsWebcam"
if [ -d "$STOCK_DIR" ]; then
  ui_print "- Found stock install path: $STOCK_DIR"
elif [ -d "/system_ext/priv-app/DeviceAsWebcam" ]; then
  ui_print "! NOTE: Stock DeviceAsWebcam resides at /system_ext/priv-app/DeviceAsWebcam"
  ui_print "! Relocate system/priv-app/DeviceAsWebcam to system/system_ext/priv-app/DeviceAsWebcam before flashing."
elif [ -d "/product/priv-app/DeviceAsWebcam" ]; then
  ui_print "! NOTE: Stock DeviceAsWebcam resides at /product/priv-app/DeviceAsWebcam"
  ui_print "! Relocate system/priv-app/DeviceAsWebcam to system/product/priv-app/DeviceAsWebcam before flashing."
else
  ui_print "! WARNING: Stock DeviceAsWebcam directory not found in /system, /system_ext, or /product."
fi

# Abort cleanly if compiled APK is missing
APK_PATH="$MODPATH/system/priv-app/DeviceAsWebcam/DeviceAsWebcam.apk"
if [ ! -f "$APK_PATH" ]; then
  abort "! ERROR: Missing system/priv-app/DeviceAsWebcam/DeviceAsWebcam.apk — this is a scaffold package and is NOT flashable!"
fi

# Strip stale oat/ directories and inactive *.template files / dev placeholders
rm -rf "$MODPATH/system/priv-app/DeviceAsWebcam/oat"
rm -f "$MODPATH/system/priv-app/DeviceAsWebcam/PLACE_APK_HERE.txt"
find "$MODPATH/system" -type f -name '*.template' -delete

# Set strict POSIX permissions
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$APK_PATH" 0 0 0644

if [ -d "$MODPATH/system/etc/permissions" ]; then
  set_perm_recursive "$MODPATH/system/etc/permissions" 0 0 0755 0644
fi

# Flag one-time dalvik-cache cleanup and speed-profile recompile on next boot
mkdir -p "$MODPATH/.state"
: > "$MODPATH/.state/pending_cache_clean"
ui_print "- Scheduled one-time dalvik-cache cleanup & speed-profile compile on next boot."
ui_print "- Installation complete."

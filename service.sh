#!/system/bin/sh
# DeviceAsWebcam Plus - one-time post-boot cache cleanup & ART recompile

MODDIR="${0%/*}"
FLAG="$MODDIR/.state/pending_cache_clean"

# Wait for boot completion
while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ]; do
  sleep 2
done

# Execute once per module install/update
if [ -f "$FLAG" ]; then
  rm -f /data/dalvik-cache/*/*DeviceAsWebcam*
  cmd package compile -m speed-profile -f com.android.DeviceAsWebcam >/dev/null 2>&1 || true
  rm -f "$FLAG"
fi

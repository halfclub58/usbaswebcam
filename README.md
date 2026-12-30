# DeviceAsWebcam Plus (`usbaswebcam`)

BakaSU / KernelSU module scaffold and verified Kotlin/C++ patch helpers for AOSP
**`DeviceAsWebcam`** targeting the **Motorola Edge 30 Fusion (`tundra`)** running
**LineageOS 24.0 (Android 17)** with BakaSU + SUSFS.

> **Status:** Scaffold & patch helpers only. `dist/deviceaswebcam_plus-v1.0-scaffold-NOFLASH.zip`
> is explicitly **non-flashable** until a compiled, platform-signed `DeviceAsWebcam.apk`
> is placed at `system/priv-app/DeviceAsWebcam/DeviceAsWebcam.apk`.

## Features & Preview Controls

All 4 on-screen preview controls live under `patches/` and wire into `DeviceAsWebcamPreview`:

1. **Rotation Lock (`0° / 90° / 180° / 270°`) + Fit / Crop Mode**
   - Locks upright portrait or landscape video inside standard landscape UVC frames.
   - `FIT` adds even-aligned limited-range black letterbox/pillarbox borders (`Y=16, U=128, V=128`).
   - `CROP` center-crops cleanly to fill the output UVC frame.
2. **Front / Rear Mirror Toggle**
   - Persisted per facing; defaults **`ON` for front**, **`OFF` for rear**.
3. **Torch / Flash Toggle**
   - Applies `CaptureRequest.FLASH_MODE_TORCH` on the active repeating `CaptureRequest.Builder`.
   - Strictly guarded by `CameraCharacteristics.FLASH_INFO_AVAILABLE` and auto-disabled before every camera switch.
4. **Multi-Camera Switcher**
   - Cycles all cameras reported by `CameraManager.getCameraIdList()` (rear + front) without tearing down the active UVC gadget session.

## Preserved Yellow-as-Blue (NV12 ↔ NV21 / YUYV) Fix

- **`FrameTransformConfig.kt`:** Exposes `swapUvChroma: Boolean = false` (persisted in `SharedPreferences`, toggled via `toggleSwapUvChroma()`) so the verified working chroma order stays intact by default while retaining a diagnostic override.
- **`FrameTransformProcessor.kt` & `patches/cpp/frame_transform_lut.hpp`:**
  - Tracks separate `uRowStride` / `uPixelStride` and `vRowStride` / `vPixelStride` (avoiding Qualcomm Camera2 HAL stride skew — upstream `SdkFrameProvider.cpp:112` assumes shared `uvPixelStride`).
  - Emits explicit **`(V, U)`** pairs for **`NV21`** and packed **`(Y0, U, Y1, V)`** quads for **`YUYV`** on even byte boundaries across `0° / 90° / 180° / 270°` + horizontal mirror.
  - Also provides planar `transformToI420(...)` for `Encoder::i420ToJpeg` and fills letterbox/pillarbox borders with even-aligned limited-range black (`Y=16, U=128, V=128`).

## Repository Layout

```text
├── module.prop                       # id=deviceaswebcam_plus, v1.0
├── customize.sh                      # device/path checks, strips oat/ & *.template, perms
├── service.sh                        # one-time dalvik-cache cleanup & speed-profile compile
├── scripts/build_module.sh           # production zip or --dry-run NOFLASH scaffold zip
├── system/
│   ├── etc/permissions/
│   │   └── privapp-permissions-com.android.DeviceAsWebcam.xml.template
│   └── priv-app/DeviceAsWebcam/
│       └── PLACE_APK_HERE.txt
├── patches/
│   ├── INTEGRATION.md                # exact hook points in LineageOS 24.0 DeviceAsWebcam
│   ├── cpp/frame_transform_lut.hpp   # C++17 LUT + NV21/YUYV/I420 transform
│   ├── java/com/android/deviceaswebcam/plus/
│   │   ├── FrameTransformConfig.kt
│   │   ├── FrameTransformProcessor.kt
│   │   ├── PreviewControlsHelper.kt
│   │   └── TorchAndCameraSwitcher.kt
│   └── res/layout/preview_controls_overlay.xml
└── dist/
    └── deviceaswebcam_plus-v1.0-scaffold-NOFLASH.zip
```

## Build & Packaging

### 1. Build a Non-Flashable Scaffold Zip (Dry Run)
```bash
./scripts/build_module.sh --dry-run
```
Produces `dist/deviceaswebcam_plus-v1.0-scaffold-NOFLASH.zip` containing only `module.prop`,
`customize.sh`, and `service.sh` (excludes `PLACE_APK_HERE.txt`, `*.template`, `patches/`,
and `scripts/`).

### 2. Build a Production Flashable Zip
Requires building `DeviceAsWebcam.apk` against LineageOS 24.0 / AOSP `android-37` with:
- Matching ROM source (`packages/services/DeviceAsWebcam`) and `libjni_deviceAsWebcam`
- Stock install path check (`adb shell pm path com.android.DeviceAsWebcam`)
- Platform signing keys (`platform.pk8` / `platform.x509.pem` — never commit keys!)
- Only rename `privapp-permissions-com.android.DeviceAsWebcam.xml.template` to `.xml` if diffing against stock confirms `MANAGE_USB` or `SYSTEM_CAMERA` is missing.

Then copy the signed APK to `system/priv-app/DeviceAsWebcam/DeviceAsWebcam.apk` and run:
```bash
./scripts/build_module.sh
```
Produces `dist/deviceaswebcam_plus-v1.0.zip`.

## Install & Rollback (BakaSU / KernelSU)

- **Install:** Flash `dist/deviceaswebcam_plus-v1.0.zip` in BakaSU / KernelSU Manager and reboot. On first boot, `service.sh` clears stale `/data/dalvik-cache/*/*DeviceAsWebcam*` and runs `cmd package compile -m speed-profile -f com.android.DeviceAsWebcam`.
- **Rollback:** Disable or remove **DeviceAsWebcam Plus** in BakaSU / KernelSU Manager and reboot to restore stock `DeviceAsWebcam`.

## Credits

- [LineageOS `android_packages_services_DeviceAsWebcam`](https://github.com/LineageOS/android_packages_services_DeviceAsWebcam)
- [AndrewChqng/android-usb-webcam](https://github.com/AndrewChqng/android-usb-webcam)
- [Qwinty/plugcam](https://github.com/Qwinty/plugcam)

## License

Apache License 2.0 — see [LICENSE](LICENSE).

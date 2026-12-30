# Integration Guide — `LineageOS/android_packages_services_DeviceAsWebcam`

These patch helpers are written against LineageOS 24.0 `packages/services/DeviceAsWebcam`
(`c5b6159`). Wire them into a full AOSP/LineageOS tree before compiling and signing
`DeviceAsWebcam.apk` with the matching ROM platform key.

## 1. Native JNI (`interface/jni/`)
- **`SdkFrameProvider.cpp` (line 112):**
  Upstream stores only `yuvDesc.uvPixelStride = planes.planes[1].pixelStride;`, assuming U and V
  share identical pixel stride. Populate separate `uPixelStride` (`planes.planes[1].pixelStride`)
  and `vPixelStride` (`planes.planes[2].pixelStride`) into `daw_plus::Yuv420Planes`.
- **`Encoder.cpp` (`i420ToJpeg` line 114, `encodeToMJpeg` line 271, `encodeToYUYV` line 311):**
  Include `patches/cpp/frame_transform_lut.hpp`, maintain a cached `daw_plus::TransformLut`, and:
  - Call `transformToI420(...)` before `i420ToJpeg` (or `transformToNv21(...)` / `transformToYuyv(...)` directly).
  - Keep `swapUvChroma = false` by default so the working chroma order (`NV21`: `V,U`; `YUYV`: `Y0,U,Y1,V`) is preserved.
  - Letterbox/pillarbox borders automatically fill with even-aligned limited-range black (`Y=16, U=128, V=128`).
  - *Note:* If using the standalone `tundra` binary patch instead of rebuilding from source, `android::webcam::Encoder::i420ToJpeg` swaps U/V registers via `0xa94bae8d` -> `0xa94bb68b`.

## 2. Java / Kotlin (`impl/src/com/android/deviceaswebcam/`)
Copy `patches/java/com/android/deviceaswebcam/plus/*.kt` into `impl/src/com/android/deviceaswebcam/plus/`.

- **`CameraController.java`:**
  - `mPreviewRequestBuilder` (line 134): expose a helper calling
    `TorchAndCameraSwitcher.applyTorch(activeId, mPreviewRequestBuilder, mCaptureSession, mServiceEventsHandler, enabled)`
    so `CaptureRequest.FLASH_MODE_TORCH` is applied on the repeating request (guarded by `FLASH_INFO_AVAILABLE`).
  - `toggleCamera()` (line 1348) & `switchCamera(CameraId)` (line 1365): unconditionally invoke
    `disableTorchForCameraSwitch(...)` *before* closing the current camera device.
  - `mCameraManager.getCameraIdList()` (line 478): use `TorchAndCameraSwitcher.getNextCamera(currentId)`
    to cycle rear + front cameras without tearing down the active UVC session.
- **`DeviceAsWebcamPreview.java` & `impl/res/layout/preview_layout.xml`:**
  - Include `patches/res/layout/preview_controls_overlay.xml` inside `texture_view_card`.
  - Bind `PreviewControlsHelper` in `onCreate()`, invoke `applyPreviewMatrix(mTextureView, ...)`
    on config/size changes, and call `onCameraChanged(cameraId)` whenever the active camera switches.

## 3. Permissions & Packaging
- Verify stock install path first: `adb shell pm path com.android.DeviceAsWebcam`.
- Keep `system/etc/permissions/privapp-permissions-com.android.DeviceAsWebcam.xml.template`
  inactive unless diffing against stock shows `MANAGE_USB` or `SYSTEM_CAMERA` is missing.
- Never commit signing keys (`*.pk8`, `*.pem`, `*.keystore`, `*.jks`).

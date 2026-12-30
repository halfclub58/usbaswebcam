/*
 * Copyright (C) 2026 halfclub58
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.deviceaswebcam.plus

import android.content.Context
import android.content.SharedPreferences

/**
 * Persistent configuration state for DeviceAsWebcam Plus preview & frame transforms.
 *
 * Key invariant: [swapUvChroma] defaults to `false` so the verified working chroma
 * order (NV21: V,U; YUYV: Y0,U,Y1,V) is preserved unless the user explicitly enables
 * the diagnostic override.
 */
data class FrameTransformConfig(
    val rotationDegrees: Int = 0,
    val scaleMode: ScaleMode = ScaleMode.FIT,
    val mirrorFrontCamera: Boolean = true,
    val mirrorRearCamera: Boolean = false,
    val swapUvChroma: Boolean = false,
    val torchEnabled: Boolean = false,
    val selectedCameraId: String? = null,
) {
    enum class ScaleMode(val prefValue: Int) {
        FIT(0),   // Letterbox / pillarbox with even-aligned limited-range black (Y=16,U=128,V=128)
        CROP(1);  // Center-crop to fill output UVC frame

        companion object {
            fun fromPref(value: Int): ScaleMode = if (value == CROP.prefValue) CROP else FIT
        }
    }

    fun isMirrorEnabled(isFrontCamera: Boolean): Boolean =
        if (isFrontCamera) mirrorFrontCamera else mirrorRearCamera

    fun normalizedRotation(): Int {
        val r = ((rotationDegrees % 360) + 360) % 360
        return when (r) {
            90, 180, 270 -> r
            else -> 0
        }
    }

    fun cycleRotation(): FrameTransformConfig =
        copy(rotationDegrees = (normalizedRotation() + 90) % 360)

    fun toggleScaleMode(): FrameTransformConfig =
        copy(scaleMode = if (scaleMode == ScaleMode.FIT) ScaleMode.CROP else ScaleMode.FIT)

    fun toggleMirrorForCamera(isFrontCamera: Boolean): FrameTransformConfig =
        if (isFrontCamera) {
            copy(mirrorFrontCamera = !mirrorFrontCamera)
        } else {
            copy(mirrorRearCamera = !mirrorRearCamera)
        }

    fun toggleSwapUvChroma(): FrameTransformConfig =
        copy(swapUvChroma = !swapUvChroma)

    fun withTorch(enabled: Boolean): FrameTransformConfig =
        copy(torchEnabled = enabled)

    fun withCameraId(cameraId: String?): FrameTransformConfig =
        copy(selectedCameraId = cameraId, torchEnabled = false)

    companion object {
        private const val PREFS_NAME = "device_as_webcam_plus_prefs"
        private const val KEY_ROTATION_DEG = "rotation_degrees"
        private const val KEY_SCALE_MODE = "scale_mode"
        private const val KEY_MIRROR_FRONT = "mirror_front_camera"
        private const val KEY_MIRROR_REAR = "mirror_rear_camera"
        private const val KEY_SWAP_UV_CHROMA = "swap_uv_chroma"
        private const val KEY_SELECTED_CAMERA_ID = "selected_camera_id"

        fun load(context: Context): FrameTransformConfig {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return load(prefs)
        }

        fun load(prefs: SharedPreferences): FrameTransformConfig = FrameTransformConfig(
            rotationDegrees = normalize(prefs.getInt(KEY_ROTATION_DEG, 0)),
            scaleMode = ScaleMode.fromPref(prefs.getInt(KEY_SCALE_MODE, ScaleMode.FIT.prefValue)),
            mirrorFrontCamera = prefs.getBoolean(KEY_MIRROR_FRONT, true),
            mirrorRearCamera = prefs.getBoolean(KEY_MIRROR_REAR, false),
            swapUvChroma = prefs.getBoolean(KEY_SWAP_UV_CHROMA, false),
            torchEnabled = false, // Never auto-enable torch on cold start
            selectedCameraId = prefs.getString(KEY_SELECTED_CAMERA_ID, null),
        )

        fun save(context: Context, config: FrameTransformConfig) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            save(prefs, config)
        }

        fun save(prefs: SharedPreferences, config: FrameTransformConfig) {
            prefs.edit()
                .putInt(KEY_ROTATION_DEG, config.normalizedRotation())
                .putInt(KEY_SCALE_MODE, config.scaleMode.prefValue)
                .putBoolean(KEY_MIRROR_FRONT, config.mirrorFrontCamera)
                .putBoolean(KEY_MIRROR_REAR, config.mirrorRearCamera)
                .putBoolean(KEY_SWAP_UV_CHROMA, config.swapUvChroma)
                .putString(KEY_SELECTED_CAMERA_ID, config.selectedCameraId)
                .apply()
        }

        private fun normalize(deg: Int): Int {
            val r = ((deg % 360) + 360) % 360
            return if (r == 90 || r == 180 || r == 270) r else 0
        }
    }
}

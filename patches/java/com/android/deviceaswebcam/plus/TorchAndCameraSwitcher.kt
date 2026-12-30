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

import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.util.Log

/**
 * Helper for:
 *  - Torch / flash toggle using [CaptureRequest.FLASH_MODE_TORCH] on the active repeating
 *    request, strictly guarded by [CameraCharacteristics.FLASH_INFO_AVAILABLE] and
 *    automatically disabled before switching cameras.
 *  - Multi-camera cycling across all IDs returned by [CameraManager.getCameraIdList]
 *    (rear + front) without tearing down the active UVC session.
 */
class TorchAndCameraSwitcher(
    private val cameraManager: CameraManager,
) {
    data class CameraEntry(
        val id: String,
        val lensFacing: Int,
        val hasFlash: Boolean,
        val label: String,
    ) {
        val isFront: Boolean get() = lensFacing == CameraCharacteristics.LENS_FACING_FRONT
    }

    fun listAvailableCameras(): List<CameraEntry> {
        val result = mutableListOf<CameraEntry>()
        val ids = try {
            cameraManager.cameraIdList
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to query camera ID list", e)
            return emptyList()
        }

        for (id in ids) {
            try {
                val chars = cameraManager.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                    ?: CameraCharacteristics.LENS_FACING_BACK
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val focal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                    ?.firstOrNull()
                val facingLabel = when (facing) {
                    CameraCharacteristics.LENS_FACING_FRONT -> "Front"
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "Ext"
                    else -> "Rear"
                }
                val label = if (focal != null) {
                    "$facingLabel $id (${"%.1f".format(focal)}mm)"
                } else {
                    "$facingLabel $id"
                }
                result.add(CameraEntry(id, facing, hasFlash, label))
            } catch (e: CameraAccessException) {
                Log.w(TAG, "Skipping inaccessible camera $id", e)
            }
        }
        return result
    }

    fun isTorchAvailable(cameraId: String?): Boolean {
        if (cameraId.isNullOrEmpty()) return false
        return try {
            cameraManager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } catch (e: CameraAccessException) {
            Log.w(TAG, "Unable to read FLASH_INFO_AVAILABLE for $cameraId", e)
            false
        }
    }

    /**
     * Apply torch state onto the active repeating [CaptureRequest.Builder].
     * Returns the actual resulting torch state (`false` if hardware lacks flash).
     */
    fun applyTorch(
        cameraId: String?,
        requestBuilder: CaptureRequest.Builder?,
        captureSession: CameraCaptureSession?,
        handler: Handler?,
        requestedEnabled: Boolean,
    ): Boolean {
        if (requestBuilder == null || captureSession == null) return false
        val available = isTorchAvailable(cameraId)
        val effective = requestedEnabled && available
        requestBuilder.set(
            CaptureRequest.FLASH_MODE,
            if (effective) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF,
        )
        return try {
            captureSession.setRepeatingRequest(requestBuilder.build(), null, handler)
            effective
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to update FLASH_MODE on repeating request", e)
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Capture session closed while updating torch", e)
            false
        }
    }

    /** Auto-off helper invoked unconditionally before closing/switching cameras. */
    fun disableTorchForCameraSwitch(
        cameraId: String?,
        requestBuilder: CaptureRequest.Builder?,
        captureSession: CameraCaptureSession?,
        handler: Handler?,
    ) {
        if (isTorchAvailable(cameraId)) {
            applyTorch(cameraId, requestBuilder, captureSession, handler, requestedEnabled = false)
        }
    }

    /**
     * Return the next camera ID in [CameraManager.getCameraIdList] order, cycling
     * through all rear and front cameras without tearing down the UVC gadget stream.
     */
    fun getNextCamera(currentCameraId: String?): CameraEntry? {
        val cameras = listAvailableCameras()
        if (cameras.isEmpty()) return null
        val idx = cameras.indexOfFirst { it.id == currentCameraId }
        val nextIdx = if (idx < 0) 0 else (idx + 1) % cameras.size
        return cameras[nextIdx]
    }

    companion object {
        private const val TAG = "TorchAndCameraSwitcher"
    }
}

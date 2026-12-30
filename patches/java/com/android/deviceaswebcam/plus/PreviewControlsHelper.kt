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
import android.graphics.Matrix
import android.view.TextureView
import android.view.View
import android.widget.Button
import kotlin.math.max
import kotlin.math.min

/**
 * Wires all 4 on-screen preview controls in `preview_controls_overlay.xml`:
 *  1. Rotation lock (0° / 90° / 180° / 270°) + Fit / Crop mode
 *  2. Front/rear mirror toggle (default ON for front, OFF for rear)
 *  3. Torch / flash toggle (guarded by FLASH_INFO_AVAILABLE, auto-off on switch)
 *  4. Multi-camera switcher (cycles all CameraManager IDs without tearing down UVC)
 */
class PreviewControlsHelper(
    private val context: Context,
    private val switcher: TorchAndCameraSwitcher,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onConfigChanged(config: FrameTransformConfig)
        fun onTorchRequested(enabled: Boolean): Boolean
        fun onSwitchCameraRequested(nextCameraId: String)
        fun getActiveCameraId(): String?
        fun isActiveCameraFront(): Boolean
    }

    var config: FrameTransformConfig = FrameTransformConfig.load(context)
        private set

    private var btnRotate: Button? = null
    private var btnScaleMode: Button? = null
    private var btnMirror: Button? = null
    private var btnTorch: Button? = null
    private var btnSwitchCamera: Button? = null

    fun bind(root: View) {
        btnRotate = root.findViewById(context.resources.getIdentifier("btn_rotation_lock", "id", context.packageName))
        btnScaleMode = root.findViewById(context.resources.getIdentifier("btn_scale_mode", "id", context.packageName))
        btnMirror = root.findViewById(context.resources.getIdentifier("btn_mirror_toggle", "id", context.packageName))
        btnTorch = root.findViewById(context.resources.getIdentifier("btn_torch_toggle", "id", context.packageName))
        btnSwitchCamera = root.findViewById(context.resources.getIdentifier("btn_camera_cycle", "id", context.packageName))

        btnRotate?.setOnClickListener {
            config = config.cycleRotation()
            persistAndNotify()
        }
        btnScaleMode?.setOnClickListener {
            config = config.toggleScaleMode()
            persistAndNotify()
        }
        btnMirror?.setOnClickListener {
            config = config.toggleMirrorForCamera(callbacks.isActiveCameraFront())
            persistAndNotify()
        }
        btnTorch?.setOnClickListener {
            val activeId = callbacks.getActiveCameraId()
            if (!switcher.isTorchAvailable(activeId)) {
                config = config.withTorch(false)
                refreshLabels()
                return@setOnClickListener
            }
            val applied = callbacks.onTorchRequested(!config.torchEnabled)
            config = config.withTorch(applied)
            refreshLabels()
        }
        btnSwitchCamera?.setOnClickListener {
            val currentId = callbacks.getActiveCameraId()
            // Always auto-off torch before switching cameras
            if (config.torchEnabled) {
                callbacks.onTorchRequested(false)
                config = config.withTorch(false)
            }
            val next = switcher.getNextCamera(currentId) ?: return@setOnClickListener
            config = config.withCameraId(next.id)
            FrameTransformConfig.save(context, config)
            callbacks.onSwitchCameraRequested(next.id)
            refreshLabels()
        }

        refreshLabels()
    }

    fun onCameraChanged(newCameraId: String?) {
        // Ensure torch state resets on every camera switch
        config = config.withCameraId(newCameraId)
        FrameTransformConfig.save(context, config)
        refreshLabels()
    }

    fun refreshLabels() {
        val activeId = callbacks.getActiveCameraId()
        val isFront = callbacks.isActiveCameraFront()
        val torchSupported = switcher.isTorchAvailable(activeId)

        btnRotate?.text = "${config.normalizedRotation()}°"
        btnScaleMode?.text = if (config.scaleMode == FrameTransformConfig.ScaleMode.FIT) "FIT" else "CROP"
        btnMirror?.text = if (config.isMirrorEnabled(isFront)) "MIR:ON" else "MIR:OFF"
        btnTorch?.apply {
            isEnabled = torchSupported
            alpha = if (torchSupported) 1.0f else 0.4f
            text = if (torchSupported && config.torchEnabled) "TORCH:ON" else "TORCH:OFF"
        }
        val camCount = switcher.listAvailableCameras().size
        btnSwitchCamera?.apply {
            isEnabled = camCount > 1
            text = if (activeId != null) "CAM $activeId" else "CAM"
        }
    }

    private fun persistAndNotify() {
        FrameTransformConfig.save(context, config)
        refreshLabels()
        callbacks.onConfigChanged(config)
    }

    /** Compute a TextureView Matrix matching rotation lock, mirror, and FIT/CROP mode. */
    fun applyPreviewMatrix(textureView: TextureView, bufferWidth: Int, bufferHeight: Int) {
        val viewW = textureView.width.toFloat()
        val viewH = textureView.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || bufferWidth <= 0 || bufferHeight <= 0) return

        val rot = config.normalizedRotation()
        val mirror = config.isMirrorEnabled(callbacks.isActiveCameraFront())
        val swapWH = rot == 90 || rot == 270
        val effW = (if (swapWH) bufferHeight else bufferWidth).toFloat()
        val effH = (if (swapWH) bufferWidth else bufferHeight).toFloat()

        val scaleX = viewW / effW
        val scaleY = viewH / effH
        val scale = if (config.scaleMode == FrameTransformConfig.ScaleMode.FIT) {
            min(scaleX, scaleY)
        } else {
            max(scaleX, scaleY)
        }

        val cx = viewW / 2f
        val cy = viewH / 2f
        val matrix = Matrix().apply {
            postRotate(rot.toFloat(), cx, cy)
            postScale(
                (if (mirror) -1f else 1f) * (effW * scale / viewW),
                effH * scale / viewH,
                cx,
                cy,
            )
        }
        textureView.setTransform(matrix)
    }
}

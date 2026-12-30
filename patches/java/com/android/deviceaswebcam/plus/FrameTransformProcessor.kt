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

import android.graphics.ImageFormat
import android.media.Image
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Kotlin frame transform helper mirroring `patches/cpp/frame_transform_lut.hpp`.
 *
 * Reads U and V plane strides independently ([uRowStride]/[uPixelStride] and
 * [vRowStride]/[vPixelStride]) to avoid Qualcomm Camera2 HAL stride skew, emits
 * explicit `(V, U)` for NV21 and `(Y0, U, Y1, V)` for YUYV on even byte boundaries,
 * and fills letterbox/pillarbox borders with limited-range black (Y=16, U=128, V=128).
 */
class FrameTransformProcessor {

    data class YuvPlanes(
        val yBuffer: ByteBuffer,
        val yRowStride: Int,
        val yPixelStride: Int,
        val uBuffer: ByteBuffer,
        val uRowStride: Int,
        val uPixelStride: Int,
        val vBuffer: ByteBuffer,
        val vRowStride: Int,
        val vPixelStride: Int,
        val width: Int,
        val height: Int,
    ) {
        companion object {
            /** Extract separate Y, U, and V descriptors without assuming shared UV strides. */
            fun fromImage(image: Image): YuvPlanes {
                require(image.format == ImageFormat.YUV_420_888) {
                    "Expected YUV_420_888 image, got format=${image.format}"
                }
                val y = image.planes[0]
                val u = image.planes[1]
                val v = image.planes[2]
                return YuvPlanes(
                    yBuffer = y.buffer.duplicate(),
                    yRowStride = y.rowStride,
                    yPixelStride = y.pixelStride,
                    uBuffer = u.buffer.duplicate(),
                    uRowStride = u.rowStride,
                    uPixelStride = u.pixelStride,
                    vBuffer = v.buffer.duplicate(),
                    vRowStride = v.rowStride,
                    vPixelStride = v.pixelStride,
                    width = image.width,
                    height = image.height,
                )
            }
        }
    }

    private var cachedSrcW = 0
    private var cachedSrcH = 0
    private var cachedDstW = 0
    private var cachedDstH = 0
    private var cachedRot = -1
    private var cachedMirror = false
    private var cachedScaleMode: FrameTransformConfig.ScaleMode? = null

    private var srcX = IntArray(0)
    private var srcY = IntArray(0)
    private var srcCx = IntArray(0)
    private var srcCy = IntArray(0)

    private fun ensureLut(
        sw: Int,
        sh: Int,
        dw: Int,
        dh: Int,
        rotationDegrees: Int,
        mirrorHorizontal: Boolean,
        scaleMode: FrameTransformConfig.ScaleMode,
    ) {
        val outW = dw and 1.inv()
        val outH = dh and 1.inv()
        val rot = when (((rotationDegrees % 360) + 360) % 360) {
            90, 180, 270 -> ((rotationDegrees % 360) + 360) % 360
            else -> 0
        }
        if (cachedSrcW == sw && cachedSrcH == sh &&
            cachedDstW == outW && cachedDstH == outH &&
            cachedRot == rot && cachedMirror == mirrorHorizontal &&
            cachedScaleMode == scaleMode
        ) {
            return
        }

        cachedSrcW = sw
        cachedSrcH = sh
        cachedDstW = outW
        cachedDstH = outH
        cachedRot = rot
        cachedMirror = mirrorHorizontal
        cachedScaleMode = scaleMode

        srcX = IntArray(outW * outH) { -1 }
        srcY = IntArray(outW * outH) { -1 }
        val halfW = outW / 2
        val halfH = outH / 2
        srcCx = IntArray(halfW * halfH) { -1 }
        srcCy = IntArray(halfW * halfH) { -1 }

        val swapWH = rot == 90 || rot == 270
        val rotW = if (swapWH) sh else sw
        val rotH = if (swapWH) sw else sh

        val sxRatio = outW.toDouble() / rotW.toDouble()
        val syRatio = outH.toDouble() / rotH.toDouble()
        val scale = if (scaleMode == FrameTransformConfig.ScaleMode.FIT) {
            min(sxRatio, syRatio)
        } else {
            max(sxRatio, syRatio)
        }

        val drawW = max(2, ((rotW * scale + 0.5).toInt()) and 1.inv())
        val drawH = max(2, ((rotH * scale + 0.5).toInt()) and 1.inv())
        val offX = ((outW - drawW) / 2) and 1.inv()
        val offY = ((outH - drawH) / 2) and 1.inv()

        fun mapX(rxIn: Int, ry: Int): Int {
            val rx = if (mirrorHorizontal) (rotW - 1) - rxIn else rxIn
            val ox = when (rot) {
                90 -> ry
                180 -> (sw - 1) - rx
                270 -> (sw - 1) - ry
                else -> rx
            }
            return ox.coerceIn(0, sw - 1)
        }

        fun mapY(rxIn: Int, ry: Int): Int {
            val rx = if (mirrorHorizontal) (rotW - 1) - rxIn else rxIn
            val oy = when (rot) {
                90 -> (sh - 1) - rx
                180 -> (sh - 1) - ry
                270 -> rx
                else -> ry
            }
            return oy.coerceIn(0, sh - 1)
        }

        for (dy in 0 until outH) {
            val relY = dy - offY
            if (relY < 0 || relY >= drawH) continue
            val ry = ((relY.toLong() * rotH) / drawH).toInt().coerceIn(0, rotH - 1)
            val rowBase = dy * outW
            for (dx in 0 until outW) {
                val relX = dx - offX
                if (relX < 0 || relX >= drawW) continue
                val rx = ((relX.toLong() * rotW) / drawW).toInt().coerceIn(0, rotW - 1)
                srcX[rowBase + dx] = mapX(rx, ry)
                srcY[rowBase + dx] = mapY(rx, ry)
            }
        }

        for (cy in 0 until halfH) {
            val relY = (cy * 2) - offY
            if (relY < 0 || relY >= drawH) continue
            val ry = ((relY.toLong() * rotH) / drawH).toInt().coerceIn(0, rotH - 1)
            val cBase = cy * halfW
            for (cx in 0 until halfW) {
                val relX = (cx * 2) - offX
                if (relX < 0 || relX >= drawW) continue
                val rx = ((relX.toLong() * rotW) / drawW).toInt().coerceIn(0, rotW - 1)
                srcCx[cBase + cx] = mapX(rx, ry) shr 1
                srcCy[cBase + cx] = mapY(rx, ry) shr 1
            }
        }
    }

    /** Emit explicit NV21: Y plane followed by interleaved (V, U) pairs. */
    fun transformToNv21(
        src: YuvPlanes,
        dst: ByteArray,
        dstWidth: Int,
        dstHeight: Int,
        config: FrameTransformConfig,
        isFrontCamera: Boolean,
    ) {
        val outW = dstWidth and 1.inv()
        val outH = dstHeight and 1.inv()
        require(dst.size >= outW * outH * 3 / 2) { "NV21 destination buffer too small" }

        ensureLut(
            sw = src.width,
            sh = src.height,
            dw = outW,
            dh = outH,
            rotationDegrees = config.normalizedRotation(),
            mirrorHorizontal = config.isMirrorEnabled(isFrontCamera),
            scaleMode = config.scaleMode,
        )

        for (dy in 0 until outH) {
            val rowBase = dy * outW
            for (dx in 0 until outW) {
                val sx = srcX[rowBase + dx]
                dst[rowBase + dx] = if (sx < 0) {
                    BLACK_Y
                } else {
                    val sy = srcY[rowBase + dx]
                    src.yBuffer.get(sy * src.yRowStride + sx * src.yPixelStride)
                }
            }
        }

        val vuOffset = outW * outH
        val halfW = outW / 2
        val halfH = outH / 2
        for (cy in 0 until halfH) {
            val cBase = cy * halfW
            val vuRow = vuOffset + cy * outW
            for (cx in 0 until halfW) {
                val scx = srcCx[cBase + cx]
                if (scx < 0) {
                    dst[vuRow + cx * 2] = BLACK_V
                    dst[vuRow + cx * 2 + 1] = BLACK_U
                } else {
                    val scy = srcCy[cBase + cx]
                    val rawU = src.uBuffer.get(scy * src.uRowStride + scx * src.uPixelStride)
                    val rawV = src.vBuffer.get(scy * src.vRowStride + scx * src.vPixelStride)
                    if (config.swapUvChroma) {
                        dst[vuRow + cx * 2] = rawU
                        dst[vuRow + cx * 2 + 1] = rawV
                    } else {
                        dst[vuRow + cx * 2] = rawV      // Explicit V first for NV21
                        dst[vuRow + cx * 2 + 1] = rawU  // Explicit U second for NV21
                    }
                }
            }
        }
    }

    /** Emit explicit YUYV (YUY2): packed (Y0, U, Y1, V) on even 4-byte boundaries. */
    fun transformToYuyv(
        src: YuvPlanes,
        dst: ByteArray,
        dstWidth: Int,
        dstHeight: Int,
        config: FrameTransformConfig,
        isFrontCamera: Boolean,
    ) {
        val outW = dstWidth and 1.inv()
        val outH = dstHeight and 1.inv()
        require(dst.size >= outW * outH * 2) { "YUYV destination buffer too small" }

        ensureLut(
            sw = src.width,
            sh = src.height,
            dw = outW,
            dh = outH,
            rotationDegrees = config.normalizedRotation(),
            mirrorHorizontal = config.isMirrorEnabled(isFrontCamera),
            scaleMode = config.scaleMode,
        )

        val halfW = outW / 2
        for (dy in 0 until outH) {
            val rowBase = dy * outW
            val outRow = dy * outW * 2
            val cBase = (dy / 2) * halfW
            for (cx in 0 until halfW) {
                val dx0 = cx * 2
                val dx1 = dx0 + 1
                val sx0 = srcX[rowBase + dx0]
                val sx1 = srcX[rowBase + dx1]
                val scx = srcCx[cBase + cx]

                val y0 = if (sx0 < 0) BLACK_Y else src.yBuffer.get(srcY[rowBase + dx0] * src.yRowStride + sx0 * src.yPixelStride)
                val y1 = if (sx1 < 0) BLACK_Y else src.yBuffer.get(srcY[rowBase + dx1] * src.yRowStride + sx1 * src.yPixelStride)

                var u = BLACK_U
                var v = BLACK_V
                if (scx >= 0) {
                    val scy = srcCy[cBase + cx]
                    val rawU = src.uBuffer.get(scy * src.uRowStride + scx * src.uPixelStride)
                    val rawV = src.vBuffer.get(scy * src.vRowStride + scx * src.vPixelStride)
                    if (config.swapUvChroma) {
                        u = rawV
                        v = rawU
                    } else {
                        u = rawU
                        v = rawV
                    }
                }

                val px = outRow + cx * 4
                dst[px] = y0      // Y0
                dst[px + 1] = u   // U (Cb)
                dst[px + 2] = y1  // Y1
                dst[px + 3] = v   // V (Cr)
            }
        }
    }

    companion object {
        const val BLACK_Y: Byte = 16.toByte()
        const val BLACK_U: Byte = 128.toByte()
        const val BLACK_V: Byte = 128.toByte()
    }
}

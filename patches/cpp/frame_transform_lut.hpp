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
#ifndef DEVICE_AS_WEBCAM_PLUS_FRAME_TRANSFORM_LUT_HPP
#define DEVICE_AS_WEBCAM_PLUS_FRAME_TRANSFORM_LUT_HPP

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace daw_plus {

// Limited-range BT.601/BT.709 black for letterbox/pillarbox borders.
constexpr uint8_t kBlackY = 16;
constexpr uint8_t kBlackU = 128;
constexpr uint8_t kBlackV = 128;

enum class ScaleMode {
    FIT = 0,   // Letterbox / pillarbox with even-aligned limited-range black
    CROP = 1,  // Center-crop to fill destination frame
};

// Separate plane descriptors prevent Qualcomm Camera2 HAL chroma stride skew
// (e.g. when planes[1] and planes[2] report differing row/pixel strides).
struct Yuv420Planes {
    const uint8_t* yData = nullptr;
    int yRowStride = 0;
    int yPixelStride = 1;

    const uint8_t* uData = nullptr;
    int uRowStride = 0;
    int uPixelStride = 1;

    const uint8_t* vData = nullptr;
    int vRowStride = 0;
    int vPixelStride = 1;

    int width = 0;
    int height = 0;
};

struct TransformParams {
    int rotationDegrees = 0;  // 0, 90, 180, 270 (clockwise)
    bool mirrorHorizontal = false;
    ScaleMode scaleMode = ScaleMode::FIT;
    bool swapUvChroma = false;  // Default false preserves working NV21/YUYV order
};

struct TransformLut {
    int srcWidth = 0;
    int srcHeight = 0;
    int dstWidth = 0;
    int dstHeight = 0;
    int rotationDegrees = 0;
    bool mirrorHorizontal = false;
    ScaleMode scaleMode = ScaleMode::FIT;

    // For each destination pixel index [dy * dstWidth + dx]:
    // -1 means letterbox/pillarbox border (fill with Y=16, U=128, V=128).
    // Otherwise holds (sy * srcWidth + sx) encoded as srcX / srcY pairs.
    std::vector<int32_t> srcX;
    std::vector<int32_t> srcY;

    // Chroma LUT sampled on even-aligned 2x2 destination blocks:
    // index [(dy / 2) * (dstWidth / 2) + (dx / 2)].
    std::vector<int32_t> srcCx;
    std::vector<int32_t> srcCy;

    static int normalizeRotation(int deg) {
        int r = deg % 360;
        if (r < 0) r += 360;
        if (r != 0 && r != 90 && r != 180 && r != 270) return 0;
        return r;
    }

    static bool isEven(int v) { return (v & 1) == 0; }

    bool valid() const {
        return srcWidth > 0 && srcHeight > 0 && dstWidth > 0 && dstHeight > 0 &&
               isEven(dstWidth) && isEven(dstHeight) &&
               srcX.size() == static_cast<size_t>(dstWidth) * dstHeight &&
               srcCx.size() == static_cast<size_t>(dstWidth / 2) * (dstHeight / 2);
    }

    bool matches(int sw, int sh, int dw, int dh, const TransformParams& p) const {
        return srcWidth == sw && srcHeight == sh && dstWidth == dw && dstHeight == dh &&
               rotationDegrees == normalizeRotation(p.rotationDegrees) &&
               mirrorHorizontal == p.mirrorHorizontal &&
               scaleMode == p.scaleMode;
    }

    void build(int sw, int sh, int dw, int dh, const TransformParams& p) {
        srcWidth = sw;
        srcHeight = sh;
        dstWidth = dw & ~1;
        dstHeight = dh & ~1;
        rotationDegrees = normalizeRotation(p.rotationDegrees);
        mirrorHorizontal = p.mirrorHorizontal;
        scaleMode = p.scaleMode;

        const int outW = dstWidth;
        const int outH = dstHeight;
        srcX.assign(static_cast<size_t>(outW) * outH, -1);
        srcY.assign(static_cast<size_t>(outW) * outH, -1);
        srcCx.assign(static_cast<size_t>(outW / 2) * (outH / 2), -1);
        srcCy.assign(static_cast<size_t>(outW / 2) * (outH / 2), -1);

        if (sw <= 0 || sh <= 0 || outW <= 0 || outH <= 0) return;

        // Effective dimensions after rotation before scaling into outW x outH
        const bool swapWH = (rotationDegrees == 90 || rotationDegrees == 270);
        const int rotW = swapWH ? sh : sw;
        const int rotH = swapWH ? sw : sh;

        // Compute scale using integer-friendly double math, then snap active rect
        // to even pixel boundaries so chroma pairs stay aligned at borders.
        const double sxRatio = static_cast<double>(outW) / static_cast<double>(rotW);
        const double syRatio = static_cast<double>(outH) / static_cast<double>(rotH);
        const double scale = (scaleMode == ScaleMode::FIT)
                                 ? std::min(sxRatio, syRatio)
                                 : std::max(sxRatio, syRatio);

        int drawW = static_cast<int>(rotW * scale + 0.5);
        int drawH = static_cast<int>(rotH * scale + 0.5);
        drawW = std::max(2, drawW & ~1);
        drawH = std::max(2, drawH & ~1);

        const int offX = ((outW - drawW) / 2) & ~1;
        const int offY = ((outH - drawH) / 2) & ~1;

        auto mapCoord = [&](int rx, int ry, int& ox, int& oy) {
            if (mirrorHorizontal) {
                rx = (rotW - 1) - rx;
            }
            switch (rotationDegrees) {
                case 90:
                    ox = ry;
                    oy = (sh - 1) - rx;
                    break;
                case 180:
                    ox = (sw - 1) - rx;
                    oy = (sh - 1) - ry;
                    break;
                case 270:
                    ox = (sw - 1) - ry;
                    oy = rx;
                    break;
                case 0:
                default:
                    ox = rx;
                    oy = ry;
                    break;
            }
            ox = std::clamp(ox, 0, sw - 1);
            oy = std::clamp(oy, 0, sh - 1);
        };

        for (int dy = 0; dy < outH; ++dy) {
            const int relY = dy - offY;
            if (relY < 0 || relY >= drawH) continue;
            const int ry = std::clamp(
                static_cast<int>((static_cast<int64_t>(relY) * rotH) / drawH),
                0, rotH - 1);
            for (int dx = 0; dx < outW; ++dx) {
                const int relX = dx - offX;
                if (relX < 0 || relX >= drawW) continue;
                const int rx = std::clamp(
                    static_cast<int>((static_cast<int64_t>(relX) * rotW) / drawW),
                    0, rotW - 1);
                int ox = 0, oy = 0;
                mapCoord(rx, ry, ox, oy);
                const size_t idx = static_cast<size_t>(dy) * outW + dx;
                srcX[idx] = ox;
                srcY[idx] = oy;
            }
        }

        const int halfW = outW / 2;
        const int halfH = outH / 2;
        for (int cy = 0; cy < halfH; ++cy) {
            const int dy = cy * 2;
            const int relY = dy - offY;
            if (relY < 0 || relY >= drawH) continue;
            const int ry = std::clamp(
                static_cast<int>((static_cast<int64_t>(relY) * rotH) / drawH),
                0, rotH - 1);
            for (int cx = 0; cx < halfW; ++cx) {
                const int dx = cx * 2;
                const int relX = dx - offX;
                if (relX < 0 || relX >= drawW) continue;
                const int rx = std::clamp(
                    static_cast<int>((static_cast<int64_t>(relX) * rotW) / drawW),
                    0, rotW - 1);
                int ox = 0, oy = 0;
                mapCoord(rx, ry, ox, oy);
                const size_t cidx = static_cast<size_t>(cy) * halfW + cx;
                srcCx[cidx] = ox >> 1;
                srcCy[cidx] = oy >> 1;
            }
        }
    }

    static void sampleChroma(const Yuv420Planes& src, int cx, int cy,
                             bool swapUvChroma, uint8_t& outU, uint8_t& outV) {
        const size_t uOff = static_cast<size_t>(cy) * src.uRowStride +
                            static_cast<size_t>(cx) * src.uPixelStride;
        const size_t vOff = static_cast<size_t>(cy) * src.vRowStride +
                            static_cast<size_t>(cx) * src.vPixelStride;
        const uint8_t u = src.uData[uOff];
        const uint8_t v = src.vData[vOff];
        if (swapUvChroma) {
            outU = v;
            outV = u;
        } else {
            outU = u;
            outV = v;
        }
    }

    // Emit explicit NV21: full Y plane followed by interleaved (V, U) pairs.
    // Size required: dstWidth * dstHeight * 3 / 2 bytes.
    bool transformToNv21(const Yuv420Planes& src, uint8_t* dst,
                         bool swapUvChroma = false) const {
        if (!valid() || !dst || !src.yData || !src.uData || !src.vData) return false;
        const int outW = dstWidth;
        const int outH = dstHeight;

        for (int dy = 0; dy < outH; ++dy) {
            uint8_t* yRow = dst + static_cast<size_t>(dy) * outW;
            const size_t rowBase = static_cast<size_t>(dy) * outW;
            for (int dx = 0; dx < outW; ++dx) {
                const int32_t sx = srcX[rowBase + dx];
                if (sx < 0) {
                    yRow[dx] = kBlackY;
                } else {
                    const int32_t sy = srcY[rowBase + dx];
                    yRow[dx] = src.yData[static_cast<size_t>(sy) * src.yRowStride +
                                         static_cast<size_t>(sx) * src.yPixelStride];
                }
            }
        }

        uint8_t* vuPlane = dst + static_cast<size_t>(outW) * outH;
        const int halfW = outW / 2;
        const int halfH = outH / 2;
        for (int cy = 0; cy < halfH; ++cy) {
            uint8_t* vuRow = vuPlane + static_cast<size_t>(cy) * outW;
            const size_t cBase = static_cast<size_t>(cy) * halfW;
            for (int cx = 0; cx < halfW; ++cx) {
                const int32_t scx = srcCx[cBase + cx];
                if (scx < 0) {
                    // Explicit NV21 border: (V, U) = (128, 128)
                    vuRow[cx * 2] = kBlackV;
                    vuRow[cx * 2 + 1] = kBlackU;
                } else {
                    const int32_t scy = srcCy[cBase + cx];
                    uint8_t u = kBlackU, v = kBlackV;
                    sampleChroma(src, scx, scy, swapUvChroma, u, v);
                    vuRow[cx * 2] = v;      // Explicit V first for NV21
                    vuRow[cx * 2 + 1] = u;  // Explicit U second for NV21
                }
            }
        }
        return true;
    }

    // Emit explicit packed YUYV (YUY2): (Y0, U, Y1, V) on even 4-byte boundaries.
    // Size required: dstWidth * dstHeight * 2 bytes.
    bool transformToYuyv(const Yuv420Planes& src, uint8_t* dst,
                         bool swapUvChroma = false) const {
        if (!valid() || !dst || !src.yData || !src.uData || !src.vData) return false;
        const int outW = dstWidth;
        const int outH = dstHeight;
        const int halfW = outW / 2;

        for (int dy = 0; dy < outH; ++dy) {
            uint8_t* outRow = dst + static_cast<size_t>(dy) * outW * 2;
            const size_t rowBase = static_cast<size_t>(dy) * outW;
            const size_t cBase = static_cast<size_t>(dy / 2) * halfW;
            for (int cx = 0; cx < halfW; ++cx) {
                const int dx0 = cx * 2;
                const int dx1 = dx0 + 1;
                const int32_t sx0 = srcX[rowBase + dx0];
                const int32_t sx1 = srcX[rowBase + dx1];
                const int32_t scx = srcCx[cBase + cx];

                const uint8_t y0 = (sx0 < 0)
                                       ? kBlackY
                                       : src.yData[static_cast<size_t>(srcY[rowBase + dx0]) * src.yRowStride +
                                                   static_cast<size_t>(sx0) * src.yPixelStride];
                const uint8_t y1 = (sx1 < 0)
                                       ? kBlackY
                                       : src.yData[static_cast<size_t>(srcY[rowBase + dx1]) * src.yRowStride +
                                                   static_cast<size_t>(sx1) * src.yPixelStride];
                uint8_t u = kBlackU;
                uint8_t v = kBlackV;
                if (scx >= 0) {
                    sampleChroma(src, scx, srcCy[cBase + cx], swapUvChroma, u, v);
                }

                const size_t px = static_cast<size_t>(cx) * 4;
                outRow[px + 0] = y0;  // Y0
                outRow[px + 1] = u;   // U (Cb)
                outRow[px + 2] = y1;  // Y1
                outRow[px + 3] = v;   // V (Cr)
            }
        }
        return true;
    }

    // Emit planar I420 (separate Y, U, V buffers) for DeviceAsWebcam Encoder::i420ToJpeg.
    bool transformToI420(const Yuv420Planes& src,
                         uint8_t* dstY, int dstYRowStride,
                         uint8_t* dstU, int dstURowStride,
                         uint8_t* dstV, int dstVRowStride,
                         bool swapUvChroma = false) const {
        if (!valid() || !src.yData || !src.uData || !src.vData ||
            !dstY || !dstU || !dstV) {
            return false;
        }
        const int outW = dstWidth;
        const int outH = dstHeight;
        for (int dy = 0; dy < outH; ++dy) {
            uint8_t* yRow = dstY + static_cast<size_t>(dy) * dstYRowStride;
            const size_t rowBase = static_cast<size_t>(dy) * outW;
            for (int dx = 0; dx < outW; ++dx) {
                const int32_t sx = srcX[rowBase + dx];
                yRow[dx] = (sx < 0)
                               ? kBlackY
                               : src.yData[static_cast<size_t>(srcY[rowBase + dx]) * src.yRowStride +
                                           static_cast<size_t>(sx) * src.yPixelStride];
            }
        }
        const int halfW = outW / 2;
        const int halfH = outH / 2;
        for (int cy = 0; cy < halfH; ++cy) {
            uint8_t* uRow = dstU + static_cast<size_t>(cy) * dstURowStride;
            uint8_t* vRow = dstV + static_cast<size_t>(cy) * dstVRowStride;
            const size_t cBase = static_cast<size_t>(cy) * halfW;
            for (int cx = 0; cx < halfW; ++cx) {
                const int32_t scx = srcCx[cBase + cx];
                if (scx < 0) {
                    uRow[cx] = kBlackU;
                    vRow[cx] = kBlackV;
                } else {
                    sampleChroma(src, scx, srcCy[cBase + cx], swapUvChroma,
                                 uRow[cx], vRow[cx]);
                }
            }
        }
        return true;
    }
};

}  // namespace daw_plus

#endif  // DEVICE_AS_WEBCAM_PLUS_FRAME_TRANSFORM_LUT_HPP

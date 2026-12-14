package com.personal.night60.engine

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.Image
import com.personal.night60.model.CaptureMode
import kotlin.math.max
import kotlin.math.pow

/**
 * 32-bit floating-point linear-light frame stacker for Android Camera2 YUV_420_888 frames.
 * Uses precomputed gamma LUTs and fixed-point BT.601 YUV->RGB conversion so full-frame
 * accumulation runs in tens of milliseconds with zero GPU driver quirks across Android devices.
 */
class ExposureStacker {
    private var width: Int = 0
    private var height: Int = 0
    private var accumR: FloatArray = FloatArray(0)
    private var accumG: FloatArray = FloatArray(0)
    private var accumB: FloatArray = FloatArray(0)

    private var yBuffer: ByteArray = ByteArray(0)
    private var uBuffer: ByteArray = ByteArray(0)
    private var vBuffer: ByteArray = ByteArray(0)

    var frameCount: Int = 0
        private set

    companion object {
        private const val SRGB_LUT_SIZE = 4096

        private val srgbToLinear = FloatArray(256) { i ->
            (i / 255.0).pow(2.2).toFloat()
        }

        private val linearToSrgb = IntArray(SRGB_LUT_SIZE) { i ->
            val lin = i / (SRGB_LUT_SIZE - 1).toDouble()
            (lin.pow(1.0 / 2.2) * 255.0 + 0.5).toInt().coerceIn(0, 255)
        }
    }

    @Synchronized
    fun reset() {
        frameCount = 0
        width = 0
        height = 0
        accumR = FloatArray(0)
        accumG = FloatArray(0)
        accumB = FloatArray(0)
    }

    private fun prepareIfNeeded(w: Int, h: Int) {
        val pixelCount = w * h
        if (width == w && height == h && accumR.size == pixelCount) {
            return
        }
        width = w
        height = h
        accumR = FloatArray(pixelCount)
        accumG = FloatArray(pixelCount)
        accumB = FloatArray(pixelCount)
        frameCount = 0
    }

    @Synchronized
    fun accumulate(image: Image, mode: CaptureMode): Int {
        val w = image.width
        val h = image.height
        prepareIfNeeded(w, h)

        val planes = image.planes
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val ySize = yBuf.remaining()
        val uSize = uBuf.remaining()
        val vSize = vBuf.remaining()

        if (yBuffer.size < ySize) yBuffer = ByteArray(ySize)
        if (uBuffer.size < uSize) uBuffer = ByteArray(uSize)
        if (vBuffer.size < vSize) vBuffer = ByteArray(vSize)

        yBuf.get(yBuffer, 0, ySize)
        uBuf.get(uBuffer, 0, uSize)
        vBuf.get(vBuffer, 0, vSize)

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val rArr = accumR
        val gArr = accumG
        val bArr = accumB
        val linLut = srgbToLinear
        val isTrails = (mode == CaptureMode.TRAILS)

        var outIdx = 0
        for (row in 0 until h) {
            val yRowOffset = row * yRowStride
            val uvRow = row shr 1
            val uRowOffset = uvRow * uRowStride
            val vRowOffset = uvRow * vRowStride

            for (col in 0 until w) {
                val yIdx = yRowOffset + col * yPixelStride
                val uvCol = col shr 1
                val uIdx = uRowOffset + uvCol * uPixelStride
                val vIdx = vRowOffset + uvCol * vPixelStride

                val yVal = if (yIdx < ySize) (yBuffer[yIdx].toInt() and 0xFF) else 0
                val uVal = (if (uIdx < uSize) (uBuffer[uIdx].toInt() and 0xFF) else 128) - 128
                val vVal = (if (vIdx < vSize) (vBuffer[vIdx].toInt() and 0xFF) else 128) - 128

                var r = yVal + ((1436 * vVal) shr 10)
                var g = yVal - ((352 * uVal + 731 * vVal) shr 10)
                var b = yVal + ((1815 * uVal) shr 10)

                if (r < 0) r = 0 else if (r > 255) r = 255
                if (g < 0) g = 0 else if (g > 255) g = 255
                if (b < 0) b = 0 else if (b > 255) b = 255

                val linR = linLut[r]
                val linG = linLut[g]
                val linB = linLut[b]

                if (isTrails) {
                    if (linR > rArr[outIdx]) rArr[outIdx] = linR
                    if (linG > gArr[outIdx]) gArr[outIdx] = linG
                    if (linB > bArr[outIdx]) bArr[outIdx] = linB
                } else {
                    rArr[outIdx] += linR
                    gArr[outIdx] += linG
                    bArr[outIdx] += linB
                }
                outIdx++
            }
        }

        frameCount += 1
        return frameCount
    }

    @Synchronized
    fun resolveBitmap(
        mode: CaptureMode,
        brightnessBoostEV: Float,
        rotationDegrees: Int,
        downsample: Int = 1
    ): Bitmap? {
        if (frameCount <= 0 || width <= 0 || height <= 0) return null

        val step = downsample.coerceAtLeast(1)
        val outW = (width + step - 1) / step
        val outH = (height + step - 1) / step
        val pixels = IntArray(outW * outH)

        val gain = 2.0.pow(brightnessBoostEV.toDouble()).toFloat()
        val scale = if (mode == CaptureMode.TRAILS) {
            max(gain, 1.0f)
        } else {
            gain / max(frameCount, 1).toFloat()
        }

        val rArr = accumR
        val gArr = accumG
        val bArr = accumB
        val srgbLut = linearToSrgb
        val lutMax = SRGB_LUT_SIZE - 1

        var dst = 0
        var srcRow = 0
        while (srcRow < height) {
            val rowOffset = srcRow * width
            var srcCol = 0
            while (srcCol < width) {
                val src = rowOffset + srcCol
                val lr = toneMap(rArr[src] * scale)
                val lg = toneMap(gArr[src] * scale)
                val lb = toneMap(bArr[src] * scale)

                val r = srgbLut[(lr * lutMax).toInt().coerceIn(0, lutMax)]
                val g = srgbLut[(lg * lutMax).toInt().coerceIn(0, lutMax)]
                val b = srgbLut[(lb * lutMax).toInt().coerceIn(0, lutMax)]

                pixels[dst++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                srcCol += step
            }
            srcRow += step
        }

        val rawBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        rawBitmap.setPixels(pixels, 0, outW, 0, 0, outW, outH)

        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        if (normalizedRot == 0) {
            return rawBitmap
        }

        val matrix = Matrix().apply { postRotate(normalizedRot.toFloat()) }
        val rotated = Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
        if (rotated !== rawBitmap) {
            rawBitmap.recycle()
        }
        return rotated
    }

    private fun toneMap(linearValue: Float): Float {
        if (linearValue <= 0f) return 0f
        // Preserve shadows & midtones faithfully while smoothly compressing highlights above 0.65
        val excess = linearValue - 0.65f
        val mapped = if (excess > 0f) {
            linearValue / (1f + excess * 0.85f)
        } else {
            linearValue
        }
        return mapped.coerceIn(0f, 1f)
    }
}

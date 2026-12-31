package com.anthonyla.paperize.service.image

import android.graphics.Bitmap
import androidx.core.graphics.scale
import java.nio.IntBuffer
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

private const val BACKDROP_MAX_SIZE = 64
private const val BACKDROP_BLUR_PERCENT = 25

private val weights = run {
    val sigma = blurSigma(BACKDROP_BLUR_PERCENT)
    val radius = ceil(3 * sigma).toInt()
    val gaussian =
        FloatArray(2 * radius + 1) {
            val x = (it - radius) / sigma
            exp(-0.5f * x * x)
        }
    val sum = gaussian.sum()
    FloatArray(gaussian.size) { gaussian[it] / sum }
}

fun createBlurredBackdrop(source: Bitmap): Bitmap {
    var small = source
    while (maxOf(small.width, small.height) > BACKDROP_MAX_SIZE) {
        val half = small.scale(maxOf(1, small.width / 2), maxOf(1, small.height / 2))
        if (small !== source) small.recycle()
        small = half
    }
    val result = small.copy(Bitmap.Config.ARGB_8888, true)
    if (small !== source) small.recycle()
    val w = result.width
    val h = result.height
    val stride = result.rowBytes / Int.SIZE_BYTES
    val pixels = IntBuffer.allocate(stride * h)
    val scratch = IntArray(w * h)
    result.copyPixelsToBuffer(pixels)
    blurAndTranspose(pixels.array(), scratch, w, h, stride, h)
    blurAndTranspose(scratch, pixels.array(), h, w, h, stride)
    pixels.rewind()
    result.copyPixelsFromBuffer(pixels)
    return result
}

private fun blurAndTranspose(
    source: IntArray,
    result: IntArray,
    width: Int,
    height: Int,
    inStride: Int,
    outStride: Int,
) {
    val radius = weights.size / 2
    for (y in 0 until height) for (x in 0 until width) {
        var a = 0f
        var r = 0f
        var g = 0f
        var b = 0f
        for (i in weights.indices) {
            val pixel = source[y * inStride + (x + i - radius).coerceIn(0, width - 1)]
            val weight = weights[i]
            a += (pixel ushr 24) * weight
            r += (pixel ushr 16 and 255) * weight
            g += (pixel ushr 8 and 255) * weight
            b += (pixel and 255) * weight
        }
        result[x * outStride + y] =
            (a.roundToInt() shl 24) or (r.roundToInt() shl 16) or (g.roundToInt() shl 8) or b.roundToInt()
    }
}

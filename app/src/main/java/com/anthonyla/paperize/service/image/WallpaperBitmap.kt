package com.anthonyla.paperize.service.image

import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.HardwareRenderer
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.net.Uri
import android.util.Log
import androidx.core.graphics.createBitmap
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.domain.model.WallpaperFrame
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val TAG = "WallpaperBitmap"
private const val MAX_BLUR_RADIUS = 25.0f
private const val SKIA_SIGMA_PER_RADIUS = 0.57735f
private const val SKIA_SIGMA_OFFSET = 0.5f

private const val VIGNETTE_DIVISOR = 150f
private const val VIGNETTE_MIN_RADIUS = 1f
private const val VIGNETTE_INNER_ALPHA = 0.1f
private const val VIGNETTE_OUTER_ALPHA = 0.8f
private val VIGNETTE_GRADIENT_POSITIONS = floatArrayOf(0f, 0.7f, 1f)

internal fun blurSigma(percent: Int) = SKIA_SIGMA_PER_RADIUS * (percent / 100f * MAX_BLUR_RADIUS) + SKIA_SIGMA_OFFSET

fun retrieveBitmap(
    context: Context,
    wallpaperUri: Uri,
    width: Int,
    height: Int,
    scaling: ScalingType,
    preserveSourceOverflow: Boolean,
    blurFitBackground: Boolean,
    frame: WallpaperFrame = WallpaperFrame(),
): Bitmap? {
    var cropped = false
    val zoom = if (scaling == ScalingType.FILL && !preserveSourceOverflow) frame.zoom else 1f
    val bitmap =
        decodeBitmap(
            context.contentResolver,
            wallpaperUri,
            (width * zoom).roundToInt(),
            (height * zoom).roundToInt(),
            scaling,
            allowUpscaling = true,
        ) { decodedWidth, decodedHeight ->
            if (
                scaling == ScalingType.FILL &&
                    !preserveSourceOverflow &&
                    (decodedWidth > width || decodedHeight > height)
            ) {
                val cropX = ((decodedWidth - width) * frame.x).toInt()
                val cropY = ((decodedHeight - height) * frame.y).toInt()
                crop = Rect(cropX, cropY, cropX + width, cropY + height)
            } else if (scaling == ScalingType.NONE) {
                centeredCrop(decodedWidth, decodedHeight, width, height)?.let {
                    crop = it
                    cropped = true
                }
            }
            isMutableRequired = true
        }

    // Exact canvas, or the launcher rescales FIT and NONE
    if (bitmap == null || scaling == ScalingType.FILL || scaling == ScalingType.STRETCH) return bitmap
    if (cropped && bitmap.hasAlpha() && bitmap.width == width && bitmap.height == height) {
        Canvas(bitmap).drawColor(Color.BLACK, PorterDuff.Mode.DST_OVER)
    }
    return centerOnCanvas(bitmap, width, height, blurredBackdrop = scaling == ScalingType.FIT && blurFitBackground)
}

internal fun centeredCrop(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Rect? {
    val x = (width - targetWidth).coerceAtLeast(0) / 2
    val y = (height - targetHeight).coerceAtLeast(0) / 2
    return if (x > 0 || y > 0) Rect(x, y, width - x, height - y) else null
}

/** EXIF orientation already applied by ImageDecoder. */
internal fun decodeBitmap(
    contentResolver: ContentResolver,
    uri: Uri,
    targetWidth: Int,
    targetHeight: Int,
    scaling: ScalingType,
    allowUpscaling: Boolean,
    openedFile: AssetFileDescriptor? = null,
    configure: ImageDecoder.(decodedWidth: Int, decodedHeight: Int) -> Unit = { _, _ -> },
): Bitmap? =
    try {
        val source =
            if (openedFile == null) ImageDecoder.createSource(contentResolver, uri)
            else ImageDecoder.createSource { openedFile }
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (scaledWidth, scaledHeight) =
                calculateDecodeSize(info.size.width, info.size.height, targetWidth, targetHeight, scaling)
            val width = if (allowUpscaling) scaledWidth else minOf(info.size.width, scaledWidth)
            val height = if (allowUpscaling) scaledHeight else minOf(info.size.height, scaledHeight)
            decoder.setTargetSize(width, height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setOnPartialImageListener { true }
            decoder.configure(width, height)
        }
    } catch (e: Exception) {
        Log.w(TAG, "Could not decode $uri", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.e(TAG, "OOM decoding $uri", e)
        null
    }

private fun centerOnCanvas(source: Bitmap, canvasW: Int, canvasH: Int, blurredBackdrop: Boolean): Bitmap {
    if (source.width == canvasW && source.height == canvasH) return source
    fun centered(width: Float, height: Float) =
        RectF((canvasW - width) / 2f, (canvasH - height) / 2f, (canvasW + width) / 2f, (canvasH + height) / 2f)
    val result = createBitmap(canvasW, canvasH)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    Canvas(result).apply {
        if (blurredBackdrop) {
            val backdrop = createBlurredBackdrop(source)
            val cover = maxOf(canvasW.toFloat() / backdrop.width, canvasH.toFloat() / backdrop.height)
            drawBitmap(backdrop, null, centered(backdrop.width * cover, backdrop.height * cover), paint)
            backdrop.recycle()
        } else {
            drawColor(Color.BLACK)
        }
        drawBitmap(source, null, centered(source.width.toFloat(), source.height.toFloat()), paint)
    }
    source.recycle()
    return result
}

private fun drawVignette(canvas: Canvas, width: Int, height: Int, percent: Int) {
    val centerX = width / 2f
    val centerY = height / 2f
    val radius = (hypot(centerX, centerY) * (1 - percent / VIGNETTE_DIVISOR)).coerceAtLeast(VIGNETTE_MIN_RADIUS)
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader =
                RadialGradient(
                    centerX,
                    centerY,
                    radius,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb((VIGNETTE_INNER_ALPHA * 255).toInt(), 0, 0, 0),
                        Color.argb((VIGNETTE_OUTER_ALPHA * 255).toInt(), 0, 0, 0),
                    ),
                    VIGNETTE_GRADIENT_POSITIONS,
                    Shader.TileMode.CLAMP,
                )
        }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
}

private fun adjustBitmapBrightness(source: Bitmap, brightnessFactor: Float) {
    if (brightnessFactor == 1.0f) return
    val paint =
        Paint().apply {
            colorFilter =
                ColorMatrixColorFilter(
                    ColorMatrix().apply {
                        setScale(brightnessFactor, brightnessFactor, brightnessFactor, 1f)
                    }
                )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
    Canvas(source).drawBitmap(source, 0f, 0f, paint)
}

fun getAdaptiveBrightnessMultiplier(context: Context, brightness: Float): Float {
    return BrightnessCalculator.getAdaptiveMultiplier(context.resources.configuration.isNightModeActive, brightness)
}

fun adaptiveBrightnessAdjustment(context: Context, source: Bitmap) {
    val brightness = BrightnessCalculator.calculateBitmapBrightness(source)
    adjustBitmapBrightness(source, getAdaptiveBrightnessMultiplier(context, brightness))
}

fun processBitmap(source: Bitmap, effects: WallpaperEffects): Bitmap {
    if (!effects.isActive) return source
    if (effects.activeBlur == 0) return processBitmapCpu(source, effects)

    try {
        return processBitmapGpu(source, effects)
    } catch (e: Exception) {
        Log.w(TAG, "GPU effects pipeline failed, falling back to CPU", e)
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "OOM in GPU effects pipeline, falling back to CPU", e)
    }

    return processBitmapCpu(source, effects)
}

private fun processBitmapGpu(source: Bitmap, effects: WallpaperEffects): Bitmap {
    val w = source.width
    val h = source.height

    val imageReader =
        ImageReader.newInstance(
            w,
            h,
            PixelFormat.RGBA_8888,
            1,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
        )
    val renderNode = RenderNode("EffectsChain")
    val hardwareRenderer = HardwareRenderer()

    try {
        hardwareRenderer.setSurface(imageReader.surface)
        hardwareRenderer.setContentRoot(renderNode)
        renderNode.setPosition(0, 0, w, h)

        val chain = buildList {
            if (effects.activeDarken > 0) {
                val factor = (100 - effects.activeDarken) / 100f
                val matrix = ColorMatrix().apply { setScale(factor, factor, factor, 1f) }
                add(RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix)))
            }
            val radius = (effects.activeBlur / 100f) * MAX_BLUR_RADIUS
            add(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
            if (effects.activeGrayscale > 0) {
                val matrix = ColorMatrix().apply { setSaturation(1 - effects.activeGrayscale / 100f) }
                add(RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix)))
            }
        }
        renderNode.setRenderEffect(chain.reduce { inner, outer -> RenderEffect.createChainEffect(outer, inner) })

        val canvas = renderNode.beginRecording()
        canvas.drawBitmap(source, 0f, 0f, null)

        if (effects.activeVignette > 0) {
            drawVignette(canvas, w, h, effects.activeVignette)
        }

        renderNode.endRecording()

        hardwareRenderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()

        return checkNotNull(imageReader.acquireNextImage()) { "Failed to acquire rendered image" }
            .use { image ->
                checkNotNull(image.hardwareBuffer) { "Failed to acquire hardware buffer" }
                    .use { buffer ->
                        val bitmap =
                            checkNotNull(Bitmap.wrapHardwareBuffer(buffer, null)) { "Failed to wrap hardware buffer" }
                        try {
                            checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, true)) {
                                "Failed to copy hardware bitmap"
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
            }
    } finally {
        hardwareRenderer.destroy()
        renderNode.discardDisplayList()
        imageReader.close()
    }
}

private fun processBitmapCpu(source: Bitmap, effects: WallpaperEffects): Bitmap {
    val result = if (source.isMutable) source else source.copy(source.config ?: Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(result)
    if (effects.activeDarken > 0 || effects.activeGrayscale > 0) {
        val colorMatrix = ColorMatrix()
        if (effects.activeGrayscale > 0) colorMatrix.setSaturation(1 - effects.activeGrayscale / 100f)
        if (effects.activeDarken > 0) {
            val factor = (100 - effects.activeDarken) / 100f
            colorMatrix.postConcat(ColorMatrix().apply { setScale(factor, factor, factor, 1f) })
        }
        val paint =
            Paint().apply {
                colorFilter = ColorMatrixColorFilter(colorMatrix)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
            }
        canvas.drawBitmap(result, 0f, 0f, paint)
    }
    if (effects.activeVignette > 0) drawVignette(canvas, result.width, result.height, effects.activeVignette)
    return result
}

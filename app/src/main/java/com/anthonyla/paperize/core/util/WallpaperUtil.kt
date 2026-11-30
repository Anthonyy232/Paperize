package com.anthonyla.paperize.core.util

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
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
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.net.Uri
import android.util.Log
import android.util.Size
import android.view.Display
import android.view.WindowManager
import android.view.WindowMetrics
import androidx.core.graphics.scale
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.constants.Constants
import kotlin.math.hypot

private const val TAG = "WallpaperUtil"
private const val BUILT_IN_DISPLAY_CATEGORY =
    "android.hardware.display.category.BUILT_IN_DISPLAYS"

private const val BACKDROP_MAX_SIZE = 64
private const val BACKDROP_BLUR_PERCENT = 25

private const val VIGNETTE_DIVISOR = 150f
private const val VIGNETTE_MIN_RADIUS = 1f  // guards against zero-radius RadialGradient crash
private const val VIGNETTE_INNER_ALPHA = 0.1f
private const val VIGNETTE_OUTER_ALPHA = 0.8f
private val VIGNETTE_GRADIENT_POSITIONS = floatArrayOf(0f, 0.7f, 1f)

fun getDeviceScreenSize(context: Context): Size {
    val windowManager = context.getSystemService(WindowManager::class.java)
    val metrics: WindowMetrics = windowManager.currentWindowMetrics
    val currentWindow = metrics.bounds.width() to metrics.bounds.height()

    // Display.Mode dimensions are reported in the panel's natural orientation. Prefer them
    // over currentWindowMetrics so a scheduled change while a landscape game is foregrounded
    // cannot permanently rotate and over-crop the wallpaper bitmap.
    val displayManager = context.getSystemService(DisplayManager::class.java)
    val builtInDisplays = displayManager
        ?.getDisplays(BUILT_IN_DISPLAY_CATEGORY)
        .orEmpty()
    val candidateDisplays = if (builtInDisplays.isNotEmpty()) {
        // Android 17+ returns all built-in panels, including currently inactive panels.
        builtInDisplays.asSequence()
    } else {
        // Compatibility fallback for releases where the built-in category is unknown.
        // Exclude presentation and app-owned virtual displays.
        displayManager?.displays
            ?.asSequence()
            ?.filter { display ->
                display.flags and Display.FLAG_PRESENTATION == 0 &&
                    display.flags and Display.FLAG_PRIVATE == 0
            }
            .orEmpty()
    }
    val supportedModes = candidateDisplays
        .flatMap { display ->
            display.supportedModes.asSequence().map { mode ->
                mode.physicalWidth to mode.physicalHeight
            }
        }
        .toList()
    val selected = selectWallpaperDisplayDimensions(currentWindow, supportedModes)
    return Size(selected.first, selected.second)
}

internal fun selectWallpaperDisplayDimensions(
    currentWindow: Pair<Int, Int>,
    supportedModes: Iterable<Pair<Int, Int>>
): Pair<Int, Int> = selectLargestDisplayDimensions(supportedModes)
    ?: currentWindow.takeIf { (width, height) -> width > 0 && height > 0 }
    ?: (1 to 1)

internal fun selectLargestDisplayDimensions(
    candidates: Iterable<Pair<Int, Int>>
): Pair<Int, Int>? = candidates
    .filter { (width, height) -> width > 0 && height > 0 }
    .maxWithOrNull(
        compareBy<Pair<Int, Int>>(
            { (width, height) -> width.toLong() * height.toLong() },
            { (width, height) -> maxOf(width, height) },
            { (width, height) -> minOf(width, height) }
        )
    )

fun retrieveBitmap(
    context: Context,
    wallpaperUri: Uri,
    width: Int,
    height: Int,
    scaling: ScalingType,
    preserveSourceOverflow: Boolean,
    blurFitBackground: Boolean
): Bitmap? {
    // ImageDecoder applies EXIF orientation and reports dimensions after it.
    val bitmap = try {
        val source = ImageDecoder.createSource(context.contentResolver, wallpaperUri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (targetW, targetH) = calculateDecodeSize(
                info.size.width, info.size.height, width, height, scaling
            )
            decoder.setTargetSize(targetW, targetH)
            // Crop during decode to avoid allocating fill-scale overflow.
            if (scaling == ScalingType.FILL && !preserveSourceOverflow &&
                (targetW > width || targetH > height)
            ) {
                val cropX = ((targetW - width) / 2).coerceAtLeast(0)
                val cropY = ((targetH - height) / 2).coerceAtLeast(0)
                decoder.setCrop(Rect(cropX, cropY, cropX + width, cropY + height))
            }

            decoder.isMutableRequired = true
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setOnPartialImageListener { true }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Could not decode $wallpaperUri", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.e(TAG, "OOM during retrieveBitmap for $wallpaperUri", e)
        null
    }

    // Decoded at final scale; FIT and NONE get an exact canvas so the launcher can't rescale them.
    if (bitmap == null || scaling == ScalingType.FILL || scaling == ScalingType.STRETCH) return bitmap
    return centerOnCanvas(bitmap, width, height, blurredBackdrop = scaling == ScalingType.FIT && blurFitBackground)
}

/** Consumes [source]. */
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

/**
 * A blurred copy of [source] at most [BACKDROP_MAX_SIZE] pixels across, meant to be
 * stretched over the screen. Halving step by step averages every pixel; a single large downscale
 * samples only a few and turns detailed images into noise.
 */
fun createBlurredBackdrop(source: Bitmap): Bitmap {
    var small = source
    while (maxOf(small.width, small.height) > BACKDROP_MAX_SIZE) {
        val half = small.scale(maxOf(1, small.width / 2), maxOf(1, small.height / 2))
        if (small !== source) small.recycle()
        small = half
    }
    if (small === source) small = source.copy(Bitmap.Config.ARGB_8888, false)
    val blurred = processBitmap(small, enableBlur = true, blurPercent = BACKDROP_BLUR_PERCENT)
    if (blurred !== small) small.recycle()
    return blurred
}

private fun drawVignette(canvas: Canvas, width: Int, height: Int, percent: Int) {
    val centerX = width / 2f
    val centerY = height / 2f
    val radius = (hypot(centerX, centerY) *
        (1 - percent / VIGNETTE_DIVISOR))
        .coerceAtLeast(VIGNETTE_MIN_RADIUS)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            centerX, centerY, radius,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb((VIGNETTE_INNER_ALPHA * 255).toInt(), 0, 0, 0),
                Color.argb((VIGNETTE_OUTER_ALPHA * 255).toInt(), 0, 0, 0)
            ),
            VIGNETTE_GRADIENT_POSITIONS, Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
}

private fun adjustBitmapBrightness(source: Bitmap, brightnessFactor: Float) {
    if (brightnessFactor == 1.0f) return
    val paint = Paint().apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
            setScale(brightnessFactor, brightnessFactor, brightnessFactor, 1f)
        })
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }
    Canvas(source).drawBitmap(source, 0f, 0f, paint)
}

fun getAdaptiveBrightnessMultiplier(context: Context, brightness: Float): Float {
    return BrightnessCalculator.getAdaptiveMultiplier(context.resources.configuration.isNightModeActive, brightness)
}

/** Adjusts the mutable [source] in place. */
fun adaptiveBrightnessAdjustment(context: Context, source: Bitmap) {
    val brightness = BrightnessCalculator.calculateBitmapBrightness(source)
    adjustBitmapBrightness(source, getAdaptiveBrightnessMultiplier(context, brightness))
}

fun processBitmap(
    source: Bitmap,
    enableDarken: Boolean = false,
    darkenPercent: Int = 0,
    enableBlur: Boolean = false,
    blurPercent: Int = 0,
    enableVignette: Boolean = false,
    vignettePercent: Int = 0,
    enableGrayscale: Boolean = false,
    grayscalePercent: Int = 0
): Bitmap {
    val hasDarken = enableDarken && darkenPercent > 0
    val hasBlur = enableBlur && blurPercent > 0
    val hasVignette = enableVignette && vignettePercent > 0
    val hasGrayscale = enableGrayscale && grayscalePercent > 0
    if (!hasDarken && !hasBlur && !hasVignette && !hasGrayscale) return source

    try {
        return processBitmapGpu(
            source,
            hasDarken, darkenPercent,
            hasBlur, blurPercent,
            hasVignette, vignettePercent,
            hasGrayscale, grayscalePercent
        )
    } catch (e: Exception) {
        Log.w(TAG, "GPU effects pipeline failed, falling back to CPU", e)
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "OOM in GPU effects pipeline, falling back to CPU", e)
    }

    return processBitmapCpu(
        source,
        hasDarken, darkenPercent,
        hasVignette, vignettePercent,
        hasGrayscale, grayscalePercent
    )
}

/**
 * GPU-accelerated effects pipeline.
 *
 * Chains darken, blur, and grayscale as [RenderEffect]s on a single [RenderNode],
 * draws the vignette overlay on the same canvas, and reads back the result once.
 */
private fun processBitmapGpu(
    source: Bitmap,
    hasDarken: Boolean, darkenPercent: Int,
    hasBlur: Boolean, blurPercent: Int,
    hasVignette: Boolean, vignettePercent: Int,
    hasGrayscale: Boolean, grayscalePercent: Int
): Bitmap {
    val w = source.width
    val h = source.height

    val imageReader = ImageReader.newInstance(
        w, h, PixelFormat.RGBA_8888, 1,
        HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
    )
    val renderNode = RenderNode("EffectsChain")
    val hardwareRenderer = HardwareRenderer()

    try {
        hardwareRenderer.setSurface(imageReader.surface)
        hardwareRenderer.setContentRoot(renderNode)
        renderNode.setPosition(0, 0, w, h)

        var effect: RenderEffect? = null

        if (hasDarken) {
            val factor = (100 - darkenPercent) / 100f
            val cm = ColorMatrix().apply { setScale(factor, factor, factor, 1f) }
            val darkenEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
            effect = darkenEffect
        }

        if (hasBlur) {
            val radius = (blurPercent / 100f) * Constants.MAX_BLUR_RADIUS
            val blurEffect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            effect = if (effect != null) {
                RenderEffect.createChainEffect(blurEffect, effect)
            } else {
                blurEffect
            }
        }

        if (hasGrayscale) {
            val factor = grayscalePercent / 100f
            val cm = ColorMatrix().apply { setSaturation(1 - factor) }
            val gsEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
            effect = if (effect != null) {
                RenderEffect.createChainEffect(gsEffect, effect)
            } else {
                gsEffect
            }
        }

        if (effect != null) {
            renderNode.setRenderEffect(effect)
        }

        val canvas = renderNode.beginRecording()
        canvas.drawBitmap(source, 0f, 0f, null)

        if (hasVignette) {
            drawVignette(canvas, w, h, vignettePercent)
        }

        renderNode.endRecording()

        hardwareRenderer.createRenderRequest()
            .setWaitForPresent(true)
            .syncAndDraw()

        return checkNotNull(imageReader.acquireNextImage()) { "Failed to acquire rendered image" }.use { image ->
            checkNotNull(image.hardwareBuffer) { "Failed to acquire hardware buffer" }.use { buffer ->
                val bitmap = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, null)) { "Failed to wrap hardware buffer" }
                try {
                    checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, true)) { "Failed to copy hardware bitmap" }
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

/**
 * Fallback when the GPU pipeline fails. Darken, grayscale and vignette are plain canvas
 * operations; blur requires [RenderEffect], so it is skipped here.
 */
private fun processBitmapCpu(
    source: Bitmap,
    hasDarken: Boolean, darkenPercent: Int,
    hasVignette: Boolean, vignettePercent: Int,
    hasGrayscale: Boolean, grayscalePercent: Int
): Bitmap {
    // The caller owns and recycles [source] if a copy is returned.
    val result = if (source.isMutable) source else source.copy(source.config ?: Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(result)
    if (hasDarken || hasGrayscale) {
        val colorMatrix = ColorMatrix()
        if (hasGrayscale) colorMatrix.setSaturation(1 - grayscalePercent / 100f)
        if (hasDarken) {
            val factor = (100 - darkenPercent) / 100f
            colorMatrix.postConcat(ColorMatrix().apply { setScale(factor, factor, factor, 1f) })
        }
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(colorMatrix)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
        canvas.drawBitmap(result, 0f, 0f, paint)
    }
    if (hasVignette) drawVignette(canvas, result.width, result.height, vignettePercent)
    return result
}

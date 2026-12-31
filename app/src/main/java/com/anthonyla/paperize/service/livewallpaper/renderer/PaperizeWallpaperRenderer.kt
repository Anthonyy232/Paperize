package com.anthonyla.paperize.service.livewallpaper.renderer

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.service.image.BrightnessCalculator
import com.anthonyla.paperize.service.image.blurSigma
import com.anthonyla.paperize.service.image.createBlurredBackdrop
import com.anthonyla.paperize.service.image.getAdaptiveBrightnessMultiplier
import com.anthonyla.paperize.service.livewallpaper.gl.GLFrameBuffer
import com.anthonyla.paperize.service.livewallpaper.gl.GLPicture
import com.anthonyla.paperize.service.livewallpaper.gl.TextureProgram
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicLong
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val CROSSFADE_DURATION_MS = 750f

class PaperizeWallpaperRenderer
internal constructor(
    private val context: Context,
    private val callbacks: Callbacks,
    private val nanoTime: () -> Long = System::nanoTime,
    private val createBuffer: (Int, Int) -> GLFrameBuffer? = GLFrameBuffer.Companion::create,
) : GLSurfaceView.Renderer {

    interface Callbacks {
        fun queueEventOnGlThread(event: () -> Unit): Boolean

        fun requestRender()

        fun onDecodeResult(loader: ImageLoader, success: Boolean) {}
    }

    private var surfaceWidth = 0
    private var surfaceHeight = 0

    private var copyProgram: TextureProgram? = null
    private var blurProgram: TextureProgram? = null
    private lateinit var effectsProgram: TextureProgram

    private var uAlphaHandle = 0
    private var uDarkenFactorHandle = 0
    private var uVignetteFactorHandle = 0
    private var uGrayscaleFactorHandle = 0
    private var uAdaptiveBrightnessFactorHandle = 0

    private var blurResolutionHandle = 0
    private var blurRadiusHandle = 0
    private var blurDirectionHandle = 0

    private lateinit var vertexBuffer: FloatBuffer

    private var compositeUnavailable = false
    private var blurScratch: GLFrameBuffer? = null
    private var downsample: GLFrameBuffer? = null

    private var currentLayer: Layer? = null

    private var nextLayer: Layer? = null
    private var crossfadeStartTimeNanos = 0L

    @Volatile private var currentEffects = WallpaperEffects()

    @Volatile private var parallaxIntensity = 0

    @Volatile private var normalOffsetX = 0.5f

    @Volatile private var currentScalingType = ScalingType.FILL

    @Volatile private var adaptiveBrightnessEnabled = false

    @Volatile private var blurFitBackground = false

    private var latestRequest: ImageLoader? = null
    private var appliedLoader: ImageLoader? = null
    private var croppedToViewport = false

    private val mvpMatrix = FloatArray(16)
    private val identityMatrix = FloatArray(16)

    private val loadingScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentLoadJob: Job? = null
    private val loadGeneration = AtomicLong()

    @Synchronized
    override fun onSurfaceCreated(gl: GL10, config: EGLConfig) {
        // New EGL context: old handles are invalid
        currentLoadJob?.cancel()
        loadGeneration.incrementAndGet()
        surfaceWidth = 0
        surfaceHeight = 0
        currentLayer = null
        nextLayer = null
        blurScratch = null
        downsample = null

        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        copyProgram = null
        blurProgram = null
        compileEffects()

        vertexBuffer = GLGeometry.createFloatBuffer(GLGeometry.VERTICES)

        Matrix.setIdentityM(identityMatrix, 0)
    }

    @Synchronized
    override fun onSurfaceChanged(gl: GL10, width: Int, height: Int) {
        if (width == surfaceWidth && height == surfaceHeight) return
        surfaceWidth = width
        surfaceHeight = height
        GLES20.glViewport(0, 0, width, height)
        compositeUnavailable = false
        clearBuffers()
        latestRequest?.let { queueWallpaper(it, skipCrossfade = true) }
    }

    private fun clearBuffers() {
        currentLayer?.clearComposite()
        nextLayer?.clearComposite()
        blurScratch?.recycle()
        blurScratch = null
        downsample?.recycle()
        downsample = null
    }

    override fun onDrawFrame(gl: GL10) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val intensity = parallaxIntensity
        val scaling = currentScalingType
        val composition =
            Composition(
                scaling,
                blurFitBackground && scaling == ScalingType.FIT,
                intensity,
                if (intensity > 0) normalOffsetX else 0.5f,
                liveBlurRadius(currentEffects.activeBlur),
            )
        val progress =
            nextLayer?.let {
                val elapsedMs = (nanoTime() - crossfadeStartTimeNanos) / 1_000_000f
                (elapsedMs / CROSSFADE_DURATION_MS).coerceIn(0f, 1f)
            } ?: 0f
        if (progress == 1f) {
            currentLayer?.recycle()
            currentLayer = nextLayer
            nextLayer = null
        }
        currentLayer?.let { drawPictureWithEffects(it, if (nextLayer == null) 1f else 1f - progress, composition) }
        nextLayer?.let {
            drawPictureWithEffects(it, progress, composition)
            callbacks.requestRender()
        }
        if (blurScratch != null && (composition.blurRadius == 0f || intensity == 0)) {
            blurScratch?.recycle()
            blurScratch = null
        }
        if (downsample != null && (composition.scale < 4 || intensity == 0)) {
            downsample?.recycle()
            downsample = null
        }
    }

    private fun drawPictureWithEffects(layer: Layer, alpha: Float, composition: Composition) {
        val needsComposite = composition.blurRadius > 0f || composition.backdrop
        if (needsComposite && !compositeUnavailable && layer.composition != composition) {
            try {
                if (renderComposite(layer, composition)) {
                    layer.composition = composition
                } else {
                    compositeUnavailable = true
                    clearBuffers()
                    Log.w(TAG, "Offscreen rendering unavailable, GL error: ${GLES20.glGetError()}")
                }
            } finally {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            }
        }
        setEffectUniforms(layer.picture, alpha)
        val incoming = layer === nextLayer
        if (incoming) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        if (!needsComposite || compositeUnavailable) {
            layer.clearComposite()
            calculateMvpMatrix(layer.picture, composition, composition.scaling, flipY = false)
            layer.picture.draw(effectsProgram, mvpMatrix)
        } else {
            checkNotNull(layer.composite).bindTexture()
            effectsProgram.draw(vertexBuffer, identityMatrix)
        }
        if (incoming) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    }

    private fun renderComposite(layer: Layer, composition: Composition): Boolean {
        val target = buffer(layer.composite, composition.scale).also { layer.composite = it } ?: return false
        val source =
            if (composition.scale == 4) {
                buffer(downsample, 2).also { downsample = it } ?: return false
            } else target
        source.bindTarget()
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val copy = copyProgram ?: TextureProgram(GLShaders.COPY_FRAGMENT_SHADER).also { copyProgram = it }
        copy.use()
        fun draw(picture: GLPicture, scaling: ScalingType) {
            calculateMvpMatrix(picture, composition, scaling, flipY = true)
            picture.draw(copy, mvpMatrix)
        }
        if (composition.backdrop && layer.backdrop != null) draw(layer.backdrop, ScalingType.FILL)
        draw(layer.picture, composition.scaling)

        if (composition.blurRadius > 0f) {
            val scratch = buffer(blurScratch, composition.scale).also { blurScratch = it } ?: return false
            if (source !== target) drawPass(copy, target, source)
            val blur = blurProgram ?: compileBlur().also { blurProgram = it }
            blur.use()
            GLES20.glUniform2f(blurResolutionHandle, surfaceWidth.toFloat(), surfaceHeight.toFloat())
            GLES20.glUniform1f(blurRadiusHandle, composition.blurRadius)
            GLES20.glUniform2f(blurDirectionHandle, 1f, 0f)
            drawPass(blur, scratch, target)
            GLES20.glUniform2f(blurDirectionHandle, 0f, 1f)
            drawPass(blur, target, scratch)
        }

        return true
    }

    private fun buffer(previous: GLFrameBuffer?, scale: Int): GLFrameBuffer? {
        val width = (surfaceWidth + scale - 1) / scale
        val height = (surfaceHeight + scale - 1) / scale
        if (previous?.width == width && previous.height == height) return previous
        previous?.recycle()
        return createBuffer(width, height)
    }

    private fun drawPass(program: TextureProgram, target: GLFrameBuffer, source: GLFrameBuffer) {
        target.bindTarget()
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        source.bindTexture()
        program.draw(vertexBuffer, identityMatrix)
    }

    private fun setEffectUniforms(picture: GLPicture, alpha: Float) {
        val effects = currentEffects
        effectsProgram.use()
        GLES20.glUniform1f(uAlphaHandle, alpha)
        GLES20.glUniform1f(uDarkenFactorHandle, effects.activeDarken / 100f)
        GLES20.glUniform1f(uVignetteFactorHandle, effects.activeVignette / 100f)
        GLES20.glUniform1f(uGrayscaleFactorHandle, effects.activeGrayscale / 100f)
        GLES20.glUniform1f(uAdaptiveBrightnessFactorHandle, adaptiveBrightnessFactor(picture))
    }

    private fun calculateMvpMatrix(
        picture: GLPicture,
        composition: Composition,
        scalingType: ScalingType,
        flipY: Boolean,
    ) {
        val viewWidth = surfaceWidth.toFloat()
        val viewHeight = surfaceHeight.toFloat()
        val imageWidth = picture.width.toFloat()
        val imageHeight = picture.height.toFloat()

        val transform =
            GLGeometry.calculateWallpaperTransform(
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                scalingType = scalingType,
                parallaxIntensity = composition.parallaxIntensity,
                normalizedOffsetX = composition.offset,
                frame = picture.frame,
            )

        val halfHeight = if (flipY) -viewHeight / 2f else viewHeight / 2f
        Matrix.orthoM(mvpMatrix, 0, -viewWidth / 2f, viewWidth / 2f, -halfHeight, halfHeight, -1f, 1f)
        Matrix.translateM(mvpMatrix, 0, transform.horizontalOffset, transform.verticalOffset, 0f)
        Matrix.scaleM(
            mvpMatrix,
            0,
            transform.scaledWidth / 2f,
            transform.scaledHeight / 2f,
            1f,
        )
    }

    private fun compileEffects() {
        effectsProgram = TextureProgram(GLShaders.EFFECTS_FRAGMENT_SHADER)
        uAlphaHandle = effectsProgram.uniform("u_alpha")
        uDarkenFactorHandle = effectsProgram.uniform("u_darkenFactor")
        uVignetteFactorHandle = effectsProgram.uniform("u_vignetteFactor")
        uGrayscaleFactorHandle = effectsProgram.uniform("u_grayscaleFactor")
        uAdaptiveBrightnessFactorHandle = effectsProgram.uniform("u_adaptiveBrightnessFactor")
    }

    private fun compileBlur() =
        TextureProgram(GLShaders.BLUR_FRAGMENT_SHADER).apply {
            blurResolutionHandle = uniform("u_resolution")
            blurRadiusHandle = uniform("u_blurRadius")
            blurDirectionHandle = uniform("u_direction")
        }

    @Synchronized
    fun queueWallpaper(imageLoader: ImageLoader, skipCrossfade: Boolean = false) {
        if (!loadingScope.isActive) {
            imageLoader.releasePendingFile()
            return
        }
        if (latestRequest !== imageLoader) latestRequest?.releasePendingFile()
        latestRequest = imageLoader
        val generation = loadGeneration.incrementAndGet()
        currentLoadJob?.cancel()
        val width = surfaceWidth
        val height = surfaceHeight
        if (width <= 0 || height <= 0) return
        val scaling = currentScalingType
        val frame = imageLoader.frame
        val crop =
            (scaling == ScalingType.FILL && frame == WallpaperFrame() || scaling == ScalingType.NONE) &&
                parallaxIntensity == 0 &&
                !adaptiveBrightnessEnabled &&
                currentEffects.activeVignette == 0
        croppedToViewport = crop

        fun report(success: Boolean) {
            loadingScope.launch(Dispatchers.Main) {
                if (loadGeneration.get() != generation) return@launch
                if (success) appliedLoader = imageLoader
                callbacks.onDecodeResult(imageLoader, success)
            }
        }

        if (imageLoader === EmptyImageLoader) {
            val queued = callbacks.queueEventOnGlThread {
                if (loadGeneration.get() == generation) {
                    replaceLayer(null)
                    callbacks.requestRender()
                    report(true)
                }
            }
            if (!queued) report(false)
            return
        }

        currentLoadJob = loadingScope.launch {
            runCatchingCancellable {
                val bitmap = imageLoader.load(width, height, scaling, crop)
                if (bitmap == null) {
                    report(false)
                    return@launch
                }
                if (!isActive) {
                    bitmap.recycle()
                    return@launch
                }

                val sourceBrightness: Float
                val backdrop: Bitmap?
                try {
                    sourceBrightness = if (crop) 0f else BrightnessCalculator.calculateBitmapBrightness(bitmap)
                    backdrop = if (scaling == ScalingType.FIT) createBlurredBackdrop(bitmap) else null
                } catch (e: Throwable) {
                    bitmap.recycle()
                    throw e
                }

                val queued = callbacks.queueEventOnGlThread {
                    if (loadGeneration.get() == generation) {
                        report(uploadBitmap(bitmap, backdrop, sourceBrightness, frame, skipCrossfade))
                    } else {
                        bitmap.recycle()
                        backdrop?.recycle()
                    }
                }
                if (!queued) {
                    report(false)
                    bitmap.recycle()
                    backdrop?.recycle()
                }
            }
                .onFailure {
                    Log.e(TAG, "Error loading wallpaper", it)
                    report(false)
                }
        }
    }

    private fun replaceLayer(layer: Layer?) {
        currentLayer?.recycle()
        nextLayer?.recycle()
        currentLayer = layer
        nextLayer = null
    }

    private fun uploadBitmap(
        bitmap: Bitmap,
        backdrop: Bitmap?,
        sourceBrightness: Float,
        frame: WallpaperFrame,
        skipCrossfade: Boolean,
    ): Boolean {
        try {
            val picture = GLPicture(bitmap, sourceBrightness, frame)
            val layer =
                try {
                    Layer(picture, backdrop?.let { GLPicture(it, sourceBrightness) })
                } catch (e: Throwable) {
                    picture.recycle()
                    throw e
                }

            if (skipCrossfade) {
                replaceLayer(layer)
            } else {
                nextLayer?.recycle()
                nextLayer = layer

                crossfadeStartTimeNanos = nanoTime()
            }

            callbacks.requestRender()
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to upload bitmap to GPU", e)
            return false
        } finally {
            bitmap.recycle()
            backdrop?.recycle()
        }
    }

    @Synchronized
    private fun restoreOverflow() {
        if (croppedToViewport) latestRequest?.let { queueWallpaper(it, skipCrossfade = true) }
    }

    fun updateEffects(effects: WallpaperEffects) {
        if (currentEffects.hasSameEffects(effects)) return
        currentEffects = effects
        if (effects.activeVignette > 0) restoreOverflow()
        callbacks.requestRender()
    }

    fun updateParallax(enabled: Boolean, intensity: Int) {
        val activeIntensity = if (enabled) intensity else 0
        if (parallaxIntensity != activeIntensity) {
            parallaxIntensity = activeIntensity
            if (activeIntensity > 0) restoreOverflow()
            callbacks.requestRender()
        }
    }

    fun setNormalOffsetX(offset: Float) {
        val clampedOffset = offset.coerceIn(0f, 1f)
        if (normalOffsetX != clampedOffset) {
            normalOffsetX = clampedOffset
            if (parallaxIntensity > 0) callbacks.requestRender()
        }
    }

    fun updateAdaptiveBrightness(enabled: Boolean) {
        if (adaptiveBrightnessEnabled != enabled) {
            adaptiveBrightnessEnabled = enabled
            if (enabled) restoreOverflow()
            callbacks.requestRender()
        }
    }

    private fun adaptiveBrightnessFactor(picture: GLPicture): Float =
        if (adaptiveBrightnessEnabled) {
            getAdaptiveBrightnessMultiplier(
                context,
                picture.sourceBrightness,
            )
        } else {
            1f
        }

    fun updateBlurFitBackground(enabled: Boolean) {
        if (blurFitBackground != enabled) {
            blurFitBackground = enabled
            if (currentScalingType == ScalingType.FIT) callbacks.requestRender()
        }
    }

    @Synchronized
    fun updateScalingType(scalingType: ScalingType) {
        if (currentScalingType != scalingType) {
            currentScalingType = scalingType
            latestRequest?.let { queueWallpaper(it, skipCrossfade = true) }
            callbacks.requestRender()
        }
    }

    @Synchronized
    fun cancelPending(loader: ImageLoader) {
        if (latestRequest !== loader) return
        loadGeneration.incrementAndGet()
        currentLoadJob?.cancel()
        loader.releasePendingFile()
        latestRequest = appliedLoader
    }

    @Synchronized
    fun cancelLoading() {
        loadGeneration.incrementAndGet()
        loadingScope.cancel()
        latestRequest?.releasePendingFile()
        latestRequest = null
    }

    private data class Composition(
        val scaling: ScalingType,
        val backdrop: Boolean,
        val parallaxIntensity: Int,
        val offset: Float,
        val blurRadius: Float,
    ) {
        val scale: Int
            get() =
                when {
                    blurRadius >= 4f -> 4
                    blurRadius >= 2f -> 2
                    else -> 1
                }
    }

    private class Layer(val picture: GLPicture, val backdrop: GLPicture?) {
        var composite: GLFrameBuffer? = null
        var composition: Composition? = null

        fun clearComposite() {
            composite?.recycle()
            composite = null
            composition = null
        }

        fun recycle() {
            clearComposite()
            picture.recycle()
            backdrop?.recycle()
        }
    }

    private companion object {
        const val TAG = "PaperizeWallpaperRenderer"

        const val SHADER_SIGMA_PER_RADIUS = 1.815f

        fun liveBlurRadius(percent: Int): Float {
            if (percent == 0) return 0f
            return blurSigma(percent) / SHADER_SIGMA_PER_RADIUS
        }
    }
}

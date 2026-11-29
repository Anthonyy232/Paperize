package com.anthonyla.paperize.service.livewallpaper.renderer
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.core.util.BrightnessCalculator
import com.anthonyla.paperize.core.util.createBlurredBackdrop
import com.anthonyla.paperize.core.util.getAdaptiveBrightnessMultiplier
import com.anthonyla.paperize.core.ScalingType

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.service.livewallpaper.gl.GLPicture
import com.anthonyla.paperize.service.livewallpaper.gl.GLUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicLong
import android.opengl.Matrix
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Settings setters may be called from any thread; GL work runs on the engine's GL thread. */
class PaperizeWallpaperRenderer(
    private val context: Context,
    private val callbacks: Callbacks
) : GLSurfaceView.Renderer {

    companion object {
        private const val TAG = "PaperizeRenderer"

        // Skia turns a RenderEffect blur radius into sigma = 0.57735 * radius + 0.5.
        private const val SKIA_SIGMA_PER_RADIUS = 0.57735f
        private const val SKIA_SIGMA_OFFSET = 0.5f
        // BLUR_FRAGMENT_SHADER's kernel has a sigma of 1.815 radius units.
        private const val SHADER_SIGMA_PER_RADIUS = 1.815f

        /** The shader radius that blurs as much as the static path does at [percent]. */
        private fun liveBlurRadius(percent: Int): Float {
            if (percent == 0) return 0f
            val staticRadius = percent / 100f * Constants.MAX_BLUR_RADIUS
            return (SKIA_SIGMA_PER_RADIUS * staticRadius + SKIA_SIGMA_OFFSET) / SHADER_SIGMA_PER_RADIUS
        }
    }

    interface Callbacks {
        fun queueEventOnGlThread(event: () -> Unit): Boolean
        fun requestRender()
    }

    private val surfaceSize = MutableStateFlow<Pair<Int, Int>?>(null)
    private val surfaceWidth get() = surfaceSize.value?.first ?: 0
    private val surfaceHeight get() = surfaceSize.value?.second ?: 0

    private var blurProgram = 0
    private var effectsProgram = 0

    private var aPositionHandle = 0
    private var aTexCoordHandle = 0
    private var uTextureHandle = 0
    private var uMvpMatrixHandle = 0
    private var uAlphaHandle = 0
    private var uDarkenFactorHandle = 0
    private var uVignetteFactorHandle = 0
    private var uGrayscaleFactorHandle = 0
    private var uAdaptiveBrightnessFactorHandle = 0

    private var blurPositionHandle = 0
    private var blurTexCoordHandle = 0
    private var blurMvpMatrixHandle = 0
    private var blurTextureHandle = 0
    private var blurResolutionHandle = 0
    private var blurRadiusHandle = 0
    private var blurDirectionHandle = 0

    private lateinit var vertexBuffer: FloatBuffer
    private lateinit var texCoordBuffer: FloatBuffer

    private var blurFbo1 = 0
    private var blurTexture1 = 0
    private var blurFbo2 = 0
    private var blurTexture2 = 0

    private var currentLayer: Layer? = null

    private var nextLayer: Layer? = null
    private var crossfadeStartTimeNanos = 0L

    @Volatile private var currentEffects = WallpaperEffects()

    @Volatile private var parallaxEnabled = false

    @Volatile private var parallaxIntensity = 0

    @Volatile private var normalOffsetX = 0.5f

    @Volatile private var currentScalingType = ScalingType.FILL

    @Volatile private var adaptiveBrightnessEnabled = false

    @Volatile private var blurFitBackground = false

    // Retain the latest request, including images still decoding or waiting for upload,
    // so a fold/unfold cannot replace it with the previously displayed wallpaper.
    private var requestedImageLoader: ImageLoader? = null

    private val mvpMatrix = FloatArray(16)
    private val identityMatrix = FloatArray(16)

    private val loadingScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentLoadJob: Job? = null
    private val loadGeneration = AtomicLong()

    override fun onSurfaceCreated(gl: GL10, config: EGLConfig) {
        Log.d(TAG, "onSurfaceCreated")

        // A recreated surface has a new EGL context; old handles no longer belong to it.
        surfaceSize.value = null
        currentLayer = null
        nextLayer = null
        blurFbo1 = 0
        blurFbo2 = 0
        blurTexture1 = 0
        blurTexture2 = 0

        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        compileShaders()

        vertexBuffer = GLGeometry.createFloatBuffer(GLGeometry.VERTICES)
        texCoordBuffer = GLGeometry.createFloatBuffer(GLGeometry.TEX_COORDS)

        Matrix.setIdentityM(identityMatrix, 0)

        Log.d(TAG, "Surface created successfully")
    }

    override fun onSurfaceChanged(gl: GL10, width: Int, height: Int) {
        Log.d(TAG, "onSurfaceChanged: ${width}x${height}")

        val sizeChanged =
            surfaceWidth > 0 &&
                surfaceHeight > 0 &&
                (surfaceWidth != width || surfaceHeight != height)
        surfaceSize.value = width to height

        GLES20.glViewport(0, 0, width, height)

        deleteBlurResources()

        if (sizeChanged || currentLayer == null) {
            synchronized(this) {
                requestedImageLoader?.let { loader ->
                    queueWallpaper(loader, skipCrossfade = true)
                }
            }
        }
    }

    override fun onDrawFrame(gl: GL10) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (surfaceWidth <= 0 || surfaceHeight <= 0) {
            return
        }

        val current = currentLayer
        val next = nextLayer

        if (current == null && next == null) {
            return
        }

        val blurRadius = if (currentEffects.enableBlur) liveBlurRadius(currentEffects.blurPercentage) else 0f

        val crossfadeProgress = if (next != null) {
            val elapsedMs = (System.nanoTime() - crossfadeStartTimeNanos) / 1_000_000f
            (elapsedMs / Constants.CROSSFADE_DURATION_MS).coerceIn(0f, 1f)
        } else {
            0f
        }

        // The current layer stays opaque while the next fades over it; fading both
        // produces a visible brightness dip at the midpoint.
        current?.let { layer ->
            drawPictureWithEffects(layer, 1f, blurRadius)
        }

        next?.let { layer ->
            drawPictureWithEffects(layer, crossfadeProgress, blurRadius)

            if (crossfadeProgress >= 1.0f) {
                currentLayer?.recycle()
                currentLayer = layer
                nextLayer = null

                Log.d(TAG, "Crossfade complete")
            } else {
                callbacks.requestRender()
            }
        }
    }

    private fun drawPictureWithEffects(layer: Layer, alpha: Float, blurRadius: Float) {
        if (blurRadius > Constants.BLUR_MIN_THRESHOLD || showsBackdrop()) {
            drawComposited(layer, alpha, blurRadius)
        } else {
            setEffectUniforms(layer.picture, alpha)
            drawLayer(layer, flipY = false) {
                it.draw(aPositionHandle, aTexCoordHandle, mvpMatrix, uMvpMatrixHandle)
            }
        }
    }

    private fun showsBackdrop() = blurFitBackground && currentScalingType == ScalingType.FIT

    private fun drawLayer(layer: Layer, flipY: Boolean, draw: (GLPicture) -> Unit) {
        if (showsBackdrop()) {
            calculateMvpMatrix(layer.backdrop, mvpMatrix, ScalingType.FILL, flipY)
            draw(layer.backdrop)
        }
        calculateMvpMatrix(layer.picture, mvpMatrix, currentScalingType, flipY)
        draw(layer.picture)
    }

    /**
     * Blur and color effects run on the whole screen, as in static mode, so they cross the edges
     * between a Fit picture and its backdrop instead of outlining the picture.
     * Pass 1: Layer → FBO1, unblurred
     * Pass 2: FBO1 → Horizontal blur → FBO2
     * Pass 3: FBO2 → Vertical blur → FBO1
     * Pass 4: FBO1 → Color effects → Screen
     */
    private fun drawComposited(layer: Layer, alpha: Float, blurRadius: Float) {
        if (blurFbo1 == 0) createBlurFramebuffers(surfaceWidth, surfaceHeight)

        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES20.glUseProgram(blurProgram)
        GLES20.glUniform2f(blurResolutionHandle, surfaceWidth.toFloat(), surfaceHeight.toFloat())
        GLES20.glUniform1i(blurTextureHandle, 0)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, blurFbo1)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUniform1f(blurRadiusHandle, 0f)
        // Each framebuffer-to-framebuffer quad flips the image and three follow, so start upside down.
        drawLayer(layer, flipY = true) {
            it.draw(blurPositionHandle, blurTexCoordHandle, mvpMatrix, blurMvpMatrixHandle)
        }

        GLES20.glUniform1f(blurRadiusHandle, blurRadius)
        drawBlurPass(target = blurFbo2, source = blurTexture1, directionX = 1f, directionY = 0f)
        drawBlurPass(target = blurFbo1, source = blurTexture2, directionX = 0f, directionY = 1f)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        setEffectUniforms(layer.picture, alpha)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurTexture1)
        GLES20.glUniform1i(uTextureHandle, 0)
        drawQuad(aPositionHandle, aTexCoordHandle, uMvpMatrixHandle)
    }

    private fun drawBlurPass(target: Int, source: Int, directionX: Float, directionY: Float) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, source)
        GLES20.glUniform2f(blurDirectionHandle, directionX, directionY)
        drawQuad(blurPositionHandle, blurTexCoordHandle, blurMvpMatrixHandle)
    }

    private fun setEffectUniforms(picture: GLPicture, alpha: Float) {
        GLES20.glUseProgram(effectsProgram)

        GLES20.glUniform1f(uAlphaHandle, alpha)
        GLES20.glUniform1f(
            uDarkenFactorHandle,
            if (currentEffects.enableDarken) currentEffects.darkenPercentage / 100f else 0f
        )
        GLES20.glUniform1f(
            uVignetteFactorHandle,
            if (currentEffects.enableVignette) currentEffects.vignettePercentage / 100f else 0f
        )
        GLES20.glUniform1f(
            uGrayscaleFactorHandle,
            if (currentEffects.enableGrayscale) currentEffects.grayscalePercentage / 100f else 0f
        )
        GLES20.glUniform1f(uAdaptiveBrightnessFactorHandle, adaptiveBrightnessFactor(picture))

    }

    private fun calculateMvpMatrix(picture: GLPicture, matrix: FloatArray, scalingType: ScalingType, flipY: Boolean) {
        val viewWidth = surfaceWidth.toFloat()
        val viewHeight = surfaceHeight.toFloat()
        val imageWidth = picture.width.toFloat()
        val imageHeight = picture.height.toFloat()

        val transform = GLGeometry.calculateWallpaperTransform(
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            scalingType = scalingType,
            parallaxEnabled = parallaxEnabled,
            parallaxIntensity = parallaxIntensity,
            normalizedOffsetX = normalOffsetX
        )

        val halfHeight = if (flipY) -viewHeight / 2f else viewHeight / 2f
        Matrix.orthoM(matrix, 0, -viewWidth / 2f, viewWidth / 2f, -halfHeight, halfHeight, -1f, 1f)
        Matrix.translateM(matrix, 0, transform.horizontalOffset, 0f, 0f)
        // The quad spans -1..1, so scale by half the displayed image dimensions.
        Matrix.scaleM(
            matrix,
            0,
            transform.scaledWidth / 2f,
            transform.scaledHeight / 2f,
            1f
        )
    }

    private fun drawQuad(aPositionHandle: Int, aTexCoordHandle: Int, uMvpMatrixHandle: Int) {
        GLES20.glEnableVertexAttribArray(aPositionHandle)
        GLES20.glEnableVertexAttribArray(aTexCoordHandle)

        GLES20.glUniformMatrix4fv(uMvpMatrixHandle, 1, false, identityMatrix, 0)

        GLES20.glVertexAttribPointer(aPositionHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        GLES20.glVertexAttribPointer(aTexCoordHandle, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPositionHandle)
        GLES20.glDisableVertexAttribArray(aTexCoordHandle)
    }

    private fun compileShaders() {
        blurProgram = GLUtil.createProgram(GLShaders.VERTEX_SHADER, GLShaders.BLUR_FRAGMENT_SHADER)

        effectsProgram = GLUtil.createProgram(GLShaders.VERTEX_SHADER, GLShaders.EFFECTS_FRAGMENT_SHADER)

        aPositionHandle = GLES20.glGetAttribLocation(effectsProgram, "a_position")
        aTexCoordHandle = GLES20.glGetAttribLocation(effectsProgram, "a_texCoord")
        uTextureHandle = GLES20.glGetUniformLocation(effectsProgram, "u_texture")
        uMvpMatrixHandle = GLES20.glGetUniformLocation(effectsProgram, "u_mvpMatrix")
        uAlphaHandle = GLES20.glGetUniformLocation(effectsProgram, "u_alpha")
        uDarkenFactorHandle = GLES20.glGetUniformLocation(effectsProgram, "u_darkenFactor")
        uVignetteFactorHandle = GLES20.glGetUniformLocation(effectsProgram, "u_vignetteFactor")
        uGrayscaleFactorHandle = GLES20.glGetUniformLocation(effectsProgram, "u_grayscaleFactor")
        uAdaptiveBrightnessFactorHandle = GLES20.glGetUniformLocation(effectsProgram, "u_adaptiveBrightnessFactor")

        Log.d(TAG, "Effects uniform locations: alpha=$uAlphaHandle, darken=$uDarkenFactorHandle, " +
                "vignette=$uVignetteFactorHandle, grayscale=$uGrayscaleFactorHandle, adaptiveBrightness=$uAdaptiveBrightnessFactorHandle")

        blurPositionHandle = GLES20.glGetAttribLocation(blurProgram, "a_position")
        blurTexCoordHandle = GLES20.glGetAttribLocation(blurProgram, "a_texCoord")
        blurTextureHandle = GLES20.glGetUniformLocation(blurProgram, "u_texture")
        blurMvpMatrixHandle = GLES20.glGetUniformLocation(blurProgram, "u_mvpMatrix")
        blurResolutionHandle = GLES20.glGetUniformLocation(blurProgram, "u_resolution")
        blurRadiusHandle = GLES20.glGetUniformLocation(blurProgram, "u_blurRadius")
        blurDirectionHandle = GLES20.glGetUniformLocation(blurProgram, "u_direction")

        Log.d(TAG, "Shaders compiled and uniforms cached")
    }

    private fun createBlurFramebuffers(width: Int, height: Int) {
        try {
            val (fbo1, tex1) = createFboWithTexture(width, height)
            blurFbo1 = fbo1
            blurTexture1 = tex1

            val (fbo2, tex2) = createFboWithTexture(width, height)
            blurFbo2 = fbo2
            blurTexture2 = tex2
        } catch (e: Throwable) {
            deleteBlurResources()
            throw e
        }

        Log.d(TAG, "Blur framebuffers created: ${width}x${height}")
    }

    private fun createFboWithTexture(width: Int, height: Int): Pair<Int, Int> {
        val textureIds = IntArray(1)
        GLES20.glGenTextures(1, textureIds, 0)
        val textureId = textureIds[0]

        val fboIds = IntArray(1)
        try {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )

            GLES20.glGenFramebuffers(1, fboIds, 0)
            val fboId = fboIds[0]

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, textureId, 0
            )

            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                throw RuntimeException("Framebuffer not complete: $status")
            }

            return Pair(fboId, textureId)
        } catch (e: Throwable) {
            GLES20.glDeleteFramebuffers(1, fboIds, 0)
            GLES20.glDeleteTextures(1, textureIds, 0)
            throw e
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }
    }

    private fun deleteBlurResources() {
        GLUtil.deleteFramebuffer(blurFbo1)
        GLUtil.deleteFramebuffer(blurFbo2)
        GLUtil.deleteTexture(blurTexture1)
        GLUtil.deleteTexture(blurTexture2)

        blurFbo1 = 0
        blurFbo2 = 0
        blurTexture1 = 0
        blurTexture2 = 0
    }

    /** Thread-safe request; waits for a surface and decodes off the GL thread. */
    @Synchronized
    fun queueWallpaper(imageLoader: ImageLoader, skipCrossfade: Boolean = false) {
        requestedImageLoader = imageLoader
        val generation = loadGeneration.incrementAndGet()
        currentLoadJob?.cancel()

        currentLoadJob = loadingScope.launch {
            try {
                val (width, height) = surfaceSize.filterNotNull().first()

                Log.d(TAG, "Loading wallpaper... (skipCrossfade=$skipCrossfade)")
                val bitmap = imageLoader.load(width, height)

                if (bitmap != null) {
                    Log.d(TAG, "Wallpaper loaded: ${bitmap.width}x${bitmap.height}")

                    if (!isActive) {
                        Log.d(TAG, "Loading cancelled, recycling bitmap")
                        bitmap.recycle()
                        return@launch
                    }

                    val sourceBrightness =
                        BrightnessCalculator.calculateBitmapBrightness(bitmap)
                    val backdrop = createBlurredBackdrop(bitmap)

                    val queued = callbacks.queueEventOnGlThread {
                        if (loadGeneration.get() == generation) {
                            uploadBitmap(bitmap, backdrop, sourceBrightness, skipCrossfade)
                        } else {
                            bitmap.recycle()
                            backdrop.recycle()
                        }
                    }
                    if (!queued) {
                        bitmap.recycle()
                        backdrop.recycle()
                    }
                } else {
                    Log.w(TAG, "Failed to load wallpaper (null bitmap)")
                }
            } catch (e: CancellationException) {
                Log.d(TAG, "Wallpaper loading cancelled")
            } catch (e: Exception) {
                Log.e(TAG, "Error loading wallpaper", e)
            }
        }
    }

    /** Consumes [bitmap] and [backdrop] on the GL thread, then swaps or crossfades to them. */
    private fun uploadBitmap(
        bitmap: Bitmap,
        backdrop: Bitmap,
        sourceBrightness: Float,
        skipCrossfade: Boolean
    ) {
        try {
            val picture = GLPicture(bitmap, sourceBrightness)
            val layer = try {
                Layer(picture, GLPicture(backdrop, sourceBrightness))
            } catch (e: Throwable) {
                picture.recycle()
                throw e
            }

            if (skipCrossfade) {
                currentLayer?.recycle()
                nextLayer?.recycle()
                currentLayer = layer
                nextLayer = null

                Log.d(TAG, "Wallpaper instantly swapped (no crossfade): ${picture.width}x${picture.height}")
            } else {
                nextLayer?.recycle()
                nextLayer = layer

                crossfadeStartTimeNanos = System.nanoTime()
                Log.d(TAG, "Wallpaper uploaded to GPU with crossfade: ${picture.width}x${picture.height}")
            }

            callbacks.requestRender()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to upload bitmap to GPU", e)
        } finally {
            bitmap.recycle()
            backdrop.recycle()
        }
    }

    fun updateEffects(effects: WallpaperEffects) {
        this.currentEffects = effects
        Log.d(TAG, "Effects updated: blur=${effects.enableBlur}/${effects.blurPercentage}, " +
                "darken=${effects.enableDarken}/${effects.darkenPercentage}, " +
                "vignette=${effects.enableVignette}/${effects.vignettePercentage}, " +
                "grayscale=${effects.enableGrayscale}/${effects.grayscalePercentage}")
        callbacks.requestRender()
    }

    fun updateParallax(enabled: Boolean, intensity: Int) {
        if (parallaxEnabled != enabled || parallaxIntensity != intensity) {
            parallaxEnabled = enabled
            parallaxIntensity = intensity
            callbacks.requestRender()
        }
    }

    fun setNormalOffsetX(offset: Float) {
        val clampedOffset = offset.coerceIn(0f, 1f)
        if (normalOffsetX != clampedOffset) {
            normalOffsetX = clampedOffset
            callbacks.requestRender()
        }
    }

    fun updateAdaptiveBrightness(enabled: Boolean) {
        if (adaptiveBrightnessEnabled != enabled) {
            adaptiveBrightnessEnabled = enabled
            Log.d(TAG, "Adaptive brightness updated: $enabled")
            callbacks.requestRender()
        }
    }

    private fun adaptiveBrightnessFactor(picture: GLPicture): Float =
        if (adaptiveBrightnessEnabled) {
            getAdaptiveBrightnessMultiplier(
                context,
                picture.sourceBrightness
            )
        } else {
            1f
        }

    fun updateBlurFitBackground(enabled: Boolean) {
        if (blurFitBackground != enabled) {
            blurFitBackground = enabled
            callbacks.requestRender()
        }
    }

    fun updateScalingType(scalingType: ScalingType) {
        if (currentScalingType != scalingType) {
            currentScalingType = scalingType
            Log.d(TAG, "Scaling type updated: $scalingType")
            callbacks.requestRender()
        }
    }

    @Synchronized
    fun cancelLoading() {
        loadGeneration.incrementAndGet()
        loadingScope.cancel()
        requestedImageLoader = null
    }

    private class Layer(val picture: GLPicture, val backdrop: GLPicture) {
        fun recycle() {
            picture.recycle()
            backdrop.recycle()
        }
    }
}

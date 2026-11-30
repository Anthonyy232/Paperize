package com.anthonyla.paperize.service.livewallpaper.renderer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anthonyla.paperize.service.livewallpaper.gl.GLUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveWallpaperShaderInstrumentedTest {
    private lateinit var display: EGLDisplay
    private lateinit var context: EGLContext
    private lateinit var surface: EGLSurface

    @Before
    fun createGlContext() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        assertTrue(display != EGL14.EGL_NO_DISPLAY)
        assertTrue(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0))

        val configs = arrayOfNulls<EGLConfig>(1)
        val configCount = IntArray(1)
        assertTrue(
            EGL14.eglChooseConfig(
                display,
                intArrayOf(
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_NONE
                ),
                0,
                configs,
                0,
                configs.size,
                configCount,
                0
            )
        )
        val config = requireNotNull(configs.first())
        context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0
        )
        surface = EGL14.eglCreatePbufferSurface(
            display,
            config,
            intArrayOf(EGL14.EGL_WIDTH, SIZE, EGL14.EGL_HEIGHT, SIZE, EGL14.EGL_NONE),
            0
        )
        assertTrue(EGL14.eglMakeCurrent(display, surface, surface, context))
        GLES20.glViewport(0, 0, SIZE, SIZE)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    @After
    fun destroyGlContext() {
        EGL14.eglMakeCurrent(
            display,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_CONTEXT
        )
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }

    @Test
    fun wallpaperConfigSupportsEs2WindowSurfaces() {
        val egl = javax.microedition.khronos.egl.EGLContext.getEGL() as javax.microedition.khronos.egl.EGL10
        val eglDisplay = egl.eglGetCurrentDisplay()
        val config = com.anthonyla.paperize.service.livewallpaper.gl.WallpaperEglConfigChooser()
            .chooseConfig(egl, eglDisplay)
        val attribute = IntArray(1)
        assertTrue(egl.eglGetConfigAttrib(eglDisplay, config, EGL14.EGL_RENDERABLE_TYPE, attribute))
        assertTrue(attribute[0] and EGL14.EGL_OPENGL_ES2_BIT != 0)
        assertTrue(egl.eglGetConfigAttrib(eglDisplay, config, EGL14.EGL_SURFACE_TYPE, attribute))
        assertTrue(attribute[0] and EGL14.EGL_WINDOW_BIT != 0)
    }

    @Test
    fun rendererSurvivesSupersededUploadsCrossfadeResizeAndContextLoss() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val uploads = java.util.concurrent.LinkedBlockingQueue<() -> Unit>()
        var nowNanos = 0L
        var renderRequests = 0
        val renderer = PaperizeWallpaperRenderer(app, object : PaperizeWallpaperRenderer.Callbacks {
            override fun queueEventOnGlThread(event: () -> Unit): Boolean = uploads.offer(event)
            override fun requestRender() { renderRequests++ }
        }, nanoTime = { nowNanos })
        val egl = javax.microedition.khronos.egl.EGLContext.getEGL() as javax.microedition.khronos.egl.EGL10
        val gl = egl.eglGetCurrentContext().gl as javax.microedition.khronos.opengles.GL10
        val config = com.anthonyla.paperize.service.livewallpaper.gl.WallpaperEglConfigChooser()
            .chooseConfig(egl, egl.eglGetCurrentDisplay())
        val file = java.io.File.createTempFile("live-renderer", ".png", app.cacheDir)
        val replacement = java.io.File.createTempFile("live-renderer-next", ".png", app.cacheDir)
        try {
            val bitmap = solidBitmap(Color.WHITE)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val loader = ContentUriImageLoader(app.contentResolver, android.net.Uri.fromFile(file), com.anthonyla.paperize.core.ScalingType.FILL)
            renderer.onSurfaceCreated(gl, config)
            renderer.onSurfaceChanged(gl, SIZE, SIZE)
            renderer.queueWallpaper(loader)
            val staleUpload = checkNotNull(uploads.poll(5, java.util.concurrent.TimeUnit.SECONDS))
            renderer.queueWallpaper(loader)
            val activeUpload = checkNotNull(uploads.poll(5, java.util.concurrent.TimeUnit.SECONDS))
            staleUpload()
            assertEquals(0, renderRequests)
            activeUpload()
            renderer.onDrawFrame(gl)
            nowNanos += java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(com.anthonyla.paperize.core.constants.Constants.CROSSFADE_DURATION_MS.toLong())
            val requestsBeforeFinalFrame = renderRequests
            renderer.onDrawFrame(gl)
            assertEquals(requestsBeforeFinalFrame, renderRequests)
            assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 253)

            renderer.updateEffects(com.anthonyla.paperize.domain.model.WallpaperEffects(
                enableBlur = true, blurPercentage = 50
            ))
            renderer.onDrawFrame(gl)
            assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 253)

            val red = solidBitmap(Color.RED)
            replacement.outputStream().use { red.compress(Bitmap.CompressFormat.PNG, 100, it) }
            red.recycle()
            renderer.queueWallpaper(ContentUriImageLoader(app.contentResolver, android.net.Uri.fromFile(replacement), com.anthonyla.paperize.core.ScalingType.FILL))
            val uploadBeforeResize = checkNotNull(uploads.poll(5, java.util.concurrent.TimeUnit.SECONDS))
            renderer.onSurfaceChanged(gl, SIZE, SIZE - 2)
            uploadBeforeResize()
            checkNotNull(uploads.poll(5, java.util.concurrent.TimeUnit.SECONDS)).invoke()
            renderer.onDrawFrame(gl)
            assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 253)
            assertTrue(Color.green(readPixel(SIZE / 2, SIZE / 2)) <= 2)

            destroyGlContext()
            createGlContext()
            renderer.onSurfaceCreated(gl, config)
            renderer.onSurfaceChanged(gl, SIZE, SIZE)
            checkNotNull(uploads.poll(5, java.util.concurrent.TimeUnit.SECONDS)).invoke()
            renderer.onDrawFrame(gl)
            assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 253)
            assertTrue(Color.green(readPixel(SIZE / 2, SIZE / 2)) <= 2)
            GLUtil.checkGLError("recreated wallpaper surface")
        } finally {
            renderer.cancelLoading()
            file.delete()
            replacement.delete()
        }
    }

    @Test
    fun blurredFitBackgroundFillsTheBarsTheRightWayUpWithAndWithoutBlur() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val uploads = java.util.concurrent.LinkedBlockingQueue<() -> Unit>()
        val renderer = PaperizeWallpaperRenderer(app, object : PaperizeWallpaperRenderer.Callbacks {
            override fun queueEventOnGlThread(event: () -> Unit): Boolean = uploads.offer(event)
            override fun requestRender() = Unit
        })
        val egl = javax.microedition.khronos.egl.EGLContext.getEGL() as javax.microedition.khronos.egl.EGL10
        val gl = egl.eglGetCurrentContext().gl as javax.microedition.khronos.opengles.GL10
        val config = com.anthonyla.paperize.service.livewallpaper.gl.WallpaperEglConfigChooser()
            .chooseConfig(egl, egl.eglGetCurrentDisplay())
        val file = java.io.File.createTempFile("fit-backdrop", ".png", app.cacheDir)
        try {
            // Wide image, red over blue, so Fit leaves bars above and below it.
            val bitmap = Bitmap.createBitmap(SIZE * 2, SIZE, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.BLUE)
                Canvas(this).drawRect(0f, 0f, SIZE * 2f, SIZE / 2f, android.graphics.Paint().apply { color = Color.RED })
            }
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            renderer.onSurfaceCreated(gl, config)
            renderer.onSurfaceChanged(gl, SIZE, SIZE)
            renderer.updateScalingType(com.anthonyla.paperize.core.ScalingType.FIT)
            renderer.queueWallpaper(
                ContentUriImageLoader(
                    app.contentResolver,
                    android.net.Uri.fromFile(file),
                    com.anthonyla.paperize.core.ScalingType.FIT
                ),
                skipCrossfade = true
            )
            checkNotNull(uploads.poll(5, java.util.concurrent.TimeUnit.SECONDS)).invoke()

            renderer.onDrawFrame(gl)
            assertEquals(Color.BLACK, readPixel(SIZE / 2, SIZE - 2))

            renderer.updateBlurFitBackground(true)
            renderer.onDrawFrame(gl)
            assertTopRedBottomBlue()

            renderer.updateEffects(com.anthonyla.paperize.domain.model.WallpaperEffects(enableBlur = true, blurPercentage = 10))
            renderer.onDrawFrame(gl)
            assertTopRedBottomBlue()

            // A vignette over the whole screen leaves no seam where the picture meets the backdrop.
            renderer.updateEffects(com.anthonyla.paperize.domain.model.WallpaperEffects(enableVignette = true, vignettePercentage = 100))
            renderer.onDrawFrame(gl)
            val inside = Color.red(readPixel(SIZE / 2, SIZE * 3 / 4 - 1))
            val outside = Color.red(readPixel(SIZE / 2, SIZE * 3 / 4 + 1))
            assertTrue("inside=$inside outside=$outside", kotlin.math.abs(inside - outside) <= 20)
            GLUtil.checkGLError("blurred fit background")
        } finally {
            renderer.cancelLoading()
            file.delete()
        }
    }

    // glReadPixels counts rows from the bottom of the surface.
    private fun assertTopRedBottomBlue() {
        val top = readPixel(SIZE / 2, SIZE - 2)
        val bottom = readPixel(SIZE / 2, 1)
        assertTrue("Top bar ${Integer.toHexString(top)}", Color.red(top) > 200 && Color.blue(top) < 50)
        assertTrue("Bottom bar ${Integer.toHexString(bottom)}", Color.blue(bottom) > 200 && Color.red(bottom) < 50)
    }

    @Test
    fun liveColorEffectsChangeRenderedPixels() {
        val sourceColor = Color.rgb(200, 100, 40)
        val texture = createTexture(solidBitmap(sourceColor))
        val program = GLUtil.createProgram(GLShaders.VERTEX_SHADER, GLShaders.EFFECTS_FRAGMENT_SHADER)

        try {
            drawEffects(program, texture)
            val baseline = readPixel(SIZE / 2, SIZE / 2)
            assertTrue(Color.red(baseline) in 195..205)
            assertTrue(Color.green(baseline) in 95..105)

            drawEffects(program, texture, darken = 1f)
            assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) <= 2)

            drawEffects(program, texture, grayscale = 1f)
            val gray = readPixel(SIZE / 2, SIZE / 2)
            assertTrue(kotlin.math.abs(Color.red(gray) - Color.green(gray)) <= 2)
            assertTrue(kotlin.math.abs(Color.green(gray) - Color.blue(gray)) <= 2)

            drawEffects(program, texture, adaptiveBrightness = 0.5f)
            val dimmed = readPixel(SIZE / 2, SIZE / 2)
            assertTrue(Color.red(dimmed) in 95..105)

            drawEffects(program, texture, vignette = 1f)
            val center = Color.red(readPixel(SIZE / 2, SIZE / 2))
            val corner = Color.red(readPixel(1, 1))
            assertTrue("Expected vignette corner $corner below center $center", corner < center)
        } finally {
            GLES20.glDeleteProgram(program)
            GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
        }
    }

    @Test
    fun liveBlurShadersSoftenHorizontalAndVerticalBoundaries() {
        val horizontal = boundaryBitmap(horizontalBoundary = true)
        val vertical = boundaryBitmap(horizontalBoundary = false)
        val horizontalTexture = createTexture(horizontal)
        val verticalTexture = createTexture(vertical)

        val blurProgram = GLUtil.createProgram(
            GLShaders.VERTEX_SHADER,
            GLShaders.BLUR_FRAGMENT_SHADER
        )
        try {
            drawBlur(blurProgram, horizontalTexture, 1f, 0f)
            assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) in 10..245)

            drawBlur(blurProgram, verticalTexture, 0f, 1f)
            assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) in 10..245)
        } finally {
            GLES20.glDeleteProgram(blurProgram)
            GLES20.glDeleteTextures(2, intArrayOf(horizontalTexture, verticalTexture), 0)
        }
    }

    @Test
    fun liveBlurSpreadsAnEdgeAsFarAsStaticBlur() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val uploads = java.util.concurrent.LinkedBlockingQueue<() -> Unit>()
        val renderer = PaperizeWallpaperRenderer(app, object : PaperizeWallpaperRenderer.Callbacks {
            override fun queueEventOnGlThread(event: () -> Unit): Boolean = uploads.offer(event)
            override fun requestRender() = Unit
        })
        val egl = javax.microedition.khronos.egl.EGLContext.getEGL() as javax.microedition.khronos.egl.EGL10
        val gl = egl.eglGetCurrentContext().gl as javax.microedition.khronos.opengles.GL10
        val config = com.anthonyla.paperize.service.livewallpaper.gl.WallpaperEglConfigChooser()
            .chooseConfig(egl, egl.eglGetCurrentDisplay())
        val file = java.io.File.createTempFile("blur-edge", ".png", app.cacheDir)
        val static = com.anthonyla.paperize.core.util.processBitmap(
            boundaryBitmap(horizontalBoundary = true), enableBlur = true, blurPercent = 100
        )
        try {
            val edge = boundaryBitmap(horizontalBoundary = true)
            file.outputStream().use { edge.compress(Bitmap.CompressFormat.PNG, 100, it) }
            edge.recycle()
            renderer.onSurfaceCreated(gl, config)
            renderer.onSurfaceChanged(gl, SIZE, SIZE)
            renderer.updateEffects(com.anthonyla.paperize.domain.model.WallpaperEffects(enableBlur = true, blurPercentage = 100))
            renderer.queueWallpaper(
                ContentUriImageLoader(app.contentResolver, android.net.Uri.fromFile(file), com.anthonyla.paperize.core.ScalingType.FILL),
                skipCrossfade = true
            )
            checkNotNull(uploads.poll(5, java.util.concurrent.TimeUnit.SECONDS)).invoke()
            renderer.onDrawFrame(gl)

            for (x in listOf(20, 24, 28, 36, 40, 44)) {
                val live = Color.red(readPixel(x, SIZE / 2))
                val expected = Color.red(static.getPixel(x, SIZE / 2))
                assertTrue("x=$x live=$live static=$expected", kotlin.math.abs(live - expected) <= 16)
            }
        } finally {
            renderer.cancelLoading()
            static.recycle()
            file.delete()
        }
    }

    private fun drawEffects(
        program: Int,
        texture: Int,
        darken: Float = 0f,
        vignette: Float = 0f,
        grayscale: Float = 0f,
        adaptiveBrightness: Float = 1f
    ) {
        prepareDraw(program, texture)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_alpha"), 1f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_darkenFactor"), darken)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_vignetteFactor"), vignette)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_grayscaleFactor"), grayscale)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "u_adaptiveBrightnessFactor"),
            adaptiveBrightness
        )
        finishDraw(program)
    }

    private fun drawBlur(program: Int, texture: Int, x: Float, y: Float) {
        prepareDraw(program, texture)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "u_resolution"), SIZE.toFloat(), SIZE.toFloat())
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_blurRadius"), 4f)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "u_direction"), x, y)
        finishDraw(program)
    }

    private fun prepareDraw(program: Int, texture: Int) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "u_texture"), 0)

        val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        GLES20.glUniformMatrix4fv(
            GLES20.glGetUniformLocation(program, "u_mvpMatrix"),
            1,
            false,
            identity,
            0
        )

        val position = GLES20.glGetAttribLocation(program, "a_position")
        val textureCoordinate = GLES20.glGetAttribLocation(program, "a_texCoord")
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glEnableVertexAttribArray(textureCoordinate)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, floatBuffer(VERTICES))
        GLES20.glVertexAttribPointer(
            textureCoordinate,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            floatBuffer(TEXTURE_COORDINATES)
        )
    }

    private fun finishDraw(program: Int) {
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glFinish()
        GLES20.glDisableVertexAttribArray(GLES20.glGetAttribLocation(program, "a_position"))
        GLES20.glDisableVertexAttribArray(GLES20.glGetAttribLocation(program, "a_texCoord"))
        GLUtil.checkGLError("live wallpaper shader draw")
    }

    private fun createTexture(bitmap: Bitmap): Int {
        val texture = IntArray(1)
        GLES20.glGenTextures(1, texture, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        if (!bitmap.isRecycled) bitmap.recycle()
        return texture[0]
    }

    private fun readPixel(x: Int, y: Int): Int {
        val buffer = ByteBuffer.allocateDirect(4)
        GLES20.glReadPixels(x, y, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        return Color.argb(
            buffer.get(3).toInt() and 0xff,
            buffer.get(0).toInt() and 0xff,
            buffer.get(1).toInt() and 0xff,
            buffer.get(2).toInt() and 0xff
        )
    }

    private fun solidBitmap(color: Int): Bitmap =
        Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun boundaryBitmap(horizontalBoundary: Boolean): Bitmap =
        Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until SIZE) {
                for (x in 0 until SIZE) {
                    val white = if (horizontalBoundary) x >= SIZE / 2 else y >= SIZE / 2
                    setPixel(x, y, if (white) Color.WHITE else Color.BLACK)
                }
            }
        }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(values)
                position(0)
            }

    private companion object {
        const val SIZE = 64
        val VERTICES = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val TEXTURE_COORDINATES = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    }
}

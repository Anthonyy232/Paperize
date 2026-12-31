package com.anthonyla.paperize.service.livewallpaper.renderer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anthonyla.paperize.benchmarkJpeg
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.logPeakMemory
import com.anthonyla.paperize.measureWork
import com.anthonyla.paperize.service.image.processBitmap
import com.anthonyla.paperize.service.livewallpaper.gl.GLFrameBuffer
import com.anthonyla.paperize.service.livewallpaper.gl.GLUtil
import com.anthonyla.paperize.service.livewallpaper.gl.WallpaperEglConfigChooser
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLContext as KhronosEGLContext
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveWallpaperShaderInstrumentedTest {
    private lateinit var display: EGLDisplay
    private lateinit var context: EGLContext
    private lateinit var surface: EGLSurface
    private lateinit var gl: GL10

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val renderWidth = InstrumentationRegistry.getArguments().getString("renderWidth")?.toInt()
    private val files = mutableListOf<File>()
    private val uploads = LinkedBlockingQueue<() -> Unit>()
    private val decodes = LinkedBlockingQueue<Pair<ImageLoader, Boolean>>()
    private var allocations = 0
    private var failAllocation = 0
    private var renderRequests = 0
    private var nowNanos = TimeUnit.SECONDS.toNanos(10)
    private val renderer =
        PaperizeWallpaperRenderer(
            app,
            object : PaperizeWallpaperRenderer.Callbacks {
                override fun queueEventOnGlThread(event: () -> Unit): Boolean = uploads.offer(event)

                override fun requestRender() {
                    renderRequests++
                }

                override fun onDecodeResult(loader: ImageLoader, success: Boolean) {
                    decodes.offer(loader to success)
                }
            },
            nanoTime = { nowNanos },
            createBuffer = { width, height ->
                GLFrameBuffer.create(if (++allocations == failAllocation) 0 else width, height)
            },
        )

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
                    EGL14.EGL_SURFACE_TYPE,
                    EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RENDERABLE_TYPE,
                    EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_RED_SIZE,
                    8,
                    EGL14.EGL_GREEN_SIZE,
                    8,
                    EGL14.EGL_BLUE_SIZE,
                    8,
                    EGL14.EGL_ALPHA_SIZE,
                    8,
                    EGL14.EGL_NONE,
                ),
                0,
                configs,
                0,
                configs.size,
                configCount,
                0,
            )
        )
        val config = requireNotNull(configs.first())
        context =
            EGL14.eglCreateContext(
                display,
                config,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0,
            )
        surface =
            EGL14.eglCreatePbufferSurface(
                display,
                config,
                intArrayOf(
                    EGL14.EGL_WIDTH,
                    renderWidth ?: SIZE,
                    EGL14.EGL_HEIGHT,
                    renderWidth?.let { it * 20 / 9 } ?: SIZE,
                    EGL14.EGL_NONE,
                ),
                0,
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
            EGL14.EGL_NO_CONTEXT,
        )
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }

    @After
    fun releaseRenderer() {
        renderer.cancelLoading()
        files.forEach(File::delete)
    }

    @Test
    fun liveRenderingBenchmark() {
        assumeTrue(renderWidth != null && renderWidth > 0)
        val width = checkNotNull(renderWidth)
        val loader = ContentUriImageLoader(app.contentResolver, Uri.fromFile(benchmarkJpeg(app).also(files::add)))
        createRendererSurface()
        renderer.onSurfaceChanged(gl, width, width * 20 / 9)
        for (crop in listOf(false, true)) {
            val bitmap = checkNotNull(loader.load(width, width * 20 / 9, ScalingType.FILL, cropToViewport = crop))
            android.util.Log.i("PaperizeBench", "live-fill crop=$crop decoded bytes=${bitmap.allocationByteCount}")
            bitmap.recycle()
        }
        fun draw() {
            renderer.onDrawFrame(gl)
            GLES20.glFinish()
        }
        measureWork("live-fill-upload") {
            renderer.queueWallpaper(loader, skipCrossfade = true)
            nextUpload().invoke()
            draw()
        }
        logPeakMemory()
        measureWork("live-fill-frame") { draw() }
        renderer.updateScalingType(ScalingType.FIT)
        nextUpload().invoke()
        measureWork("live-fit-upload") {
            renderer.queueWallpaper(loader, skipCrossfade = true)
            nextUpload().invoke()
            draw()
        }
        renderer.updateBlurFitBackground(true)
        measureWork("live-backdrop-frame") { draw() }
        renderer.updateEffects(WallpaperEffects(enableBlur = true, blurPercentage = 70))
        measureWork("live-blur-frame") { draw() }
        renderer.queueWallpaper(loader)
        nextUpload().invoke()
        measureWork("live-blur-crossfade") {
            nowNanos += TimeUnit.MILLISECONDS.toNanos(10)
            draw()
        }
        renderer.updateParallax(true, 75)
        var offset = 0f
        measureWork("live-blur-pan") {
            offset += 0.01f
            renderer.setNormalOffsetX(offset)
            draw()
        }
        renderer.updateParallax(false, 0)
        measureWork("live-blur-first-frame") {
            renderer.queueWallpaper(loader, skipCrossfade = true)
            nextUpload().invoke()
            draw()
        }
        measureWork("live-blur-transition") {
            renderer.queueWallpaper(loader)
            nextUpload().invoke()
            repeat(10) {
                nowNanos += TimeUnit.MILLISECONDS.toNanos(75)
                draw()
            }
        }
        val before = renderRequests
        repeat(1_000) { renderer.setNormalOffsetX(it / 1_000f) }
        android.util.Log.i("PaperizeBench", "disabled parallax redraw requests=${renderRequests - before}")
        GLUtil.checkGLError("live renderer benchmark")
        logPeakMemory()
    }

    @Test
    fun inactiveEffectsAndLauncherScrollDoNotRequestFrames() {
        createRendererSurface()
        renderer.updateEffects(WallpaperEffects(blurPercentage = 70, enableDarken = true))
        renderer.updateBlurFitBackground(true)
        renderer.updateParallax(false, 80)
        repeat(1_000) { renderer.setNormalOffsetX(it / 1_000f) }
        assertEquals(0, renderRequests)
        renderer.updateParallax(true, 80)
        renderer.setNormalOffsetX(0.25f)
        renderer.setNormalOffsetX(0.25f)
        assertEquals(2, renderRequests)
    }

    @Test
    fun enablingParallaxRestoresTheOffscreenPixelsOfTheCurrentPhoto() {
        val image =
            Bitmap.createBitmap(3 * SIZE, SIZE, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.GREEN)
                Canvas(this).apply {
                    drawRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), Paint().apply { color = Color.RED })
                    drawRect(2f * SIZE, 0f, 3f * SIZE, SIZE.toFloat(), Paint().apply { color = Color.BLUE })
                }
            }
        val loader = pngLoader(image)
        val cropped = checkNotNull(loader.load(SIZE, SIZE, ScalingType.FILL, cropToViewport = true))
        assertEquals(SIZE, cropped.width)
        cropped.recycle()
        createRendererSurface()
        renderer.queueWallpaper(loader, skipCrossfade = true)
        nextUpload().invoke()
        renderer.onDrawFrame(gl)
        assertEquals(Color.GREEN, readPixel(SIZE / 2, SIZE / 2))
        renderer.updateParallax(true, 100)
        nextUpload().invoke()
        renderer.setNormalOffsetX(0f)
        renderer.onDrawFrame(gl)
        assertEquals(Color.RED, readPixel(SIZE / 2, SIZE / 2))
        renderer.setNormalOffsetX(1f)
        renderer.onDrawFrame(gl)
        assertEquals(Color.BLUE, readPixel(SIZE / 2, SIZE / 2))
    }

    @Test
    fun corruptJpegReportsDecodeFailureAndNextWallpaperUploads() {
        createRendererSurface()
        val file = File.createTempFile("corrupt", ".jpg", app.cacheDir).also(files::add)
        file.writeBytes(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0))
        val corrupt = ContentUriImageLoader(app.contentResolver, Uri.fromFile(file))
        renderer.queueWallpaper(corrupt, skipCrossfade = true)
        assertEquals(corrupt to false, decodes.poll(5, TimeUnit.SECONDS))
        val valid = pngLoader(solidBitmap(Color.RED))
        renderer.queueWallpaper(valid, skipCrossfade = true)
        nextUpload().invoke()
        assertEquals(valid to true, decodes.poll(5, TimeUnit.SECONDS))
        renderer.onDrawFrame(gl)
        assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 250)
    }

    @Test
    fun zoomedFillDisplaysTheSelectedHalfAndClearsBothLayersWhenEmptied() {
        createRendererSurface()
        val bottom = pngLoader(boundaryBitmap(horizontalBoundary = false), WallpaperFrame(y = 1f, zoom = 2f))
        renderer.queueWallpaper(bottom, skipCrossfade = true)
        nextUpload().invoke()
        renderer.onDrawFrame(gl)
        assertTrue(Color.red(readPixel(SIZE / 2, SIZE - 8)) >= 250)

        renderer.queueWallpaper(pngLoader(solidBitmap(Color.RED)))
        nextUpload().invoke()
        renderer.queueWallpaper(EmptyImageLoader)
        nextUpload().invoke()
        renderer.onDrawFrame(gl)
        assertEquals(Color.BLACK, readPixel(SIZE / 2, SIZE / 2))
        nowNanos += TimeUnit.MILLISECONDS.toNanos(CROSSFADE_DURATION_MS.toLong())
        renderer.onDrawFrame(gl)
        assertEquals(Color.BLACK, readPixel(SIZE / 2, SIZE / 2))
    }

    @Test
    fun incompleteFramebufferFallsBackUntilResize() {
        createRendererSurface()
        renderer.updateScalingType(ScalingType.FIT)
        renderer.updateBlurFitBackground(true)
        renderer.updateEffects(WallpaperEffects(enableBlur = true, blurPercentage = 60))
        renderer.queueWallpaper(pngLoader(solidBitmap(Color.GREEN)), skipCrossfade = true)
        nextUpload().invoke()
        failAllocation = 2
        repeat(3) {
            renderer.onDrawFrame(gl)
            assertEquals(2, allocations)
            val viewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
            assertEquals(listOf(0, 0, SIZE, SIZE), viewport.toList())
            assertTrue(Color.green(readPixel(SIZE / 2, SIZE / 2)) >= 250)
            GLUtil.checkGLError("fallback")
        }
        renderer.onSurfaceChanged(gl, SIZE - 1, SIZE)
        nextUpload().invoke()
        renderer.onDrawFrame(gl)
        assertTrue(allocations > 2)
        GLUtil.checkGLError("resize")
    }

    @Test
    fun cachedBlurTracksPanEffectsAndBothLayersOfTheFade() {
        val image =
            Bitmap.createBitmap(2 * SIZE, SIZE, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.RED)
                Canvas(this)
                    .drawRect(SIZE.toFloat(), 0f, 2f * SIZE, SIZE.toFloat(), Paint().apply { color = Color.BLUE })
            }
        createRendererSurface()
        val blur = WallpaperEffects(enableBlur = true, blurPercentage = 60)
        renderer.updateEffects(blur)
        renderer.updateParallax(true, 100)
        renderer.setNormalOffsetX(0f)
        renderer.queueWallpaper(pngLoader(image), skipCrossfade = true)
        nextUpload().invoke()
        fun center(): Int {
            renderer.onDrawFrame(gl)
            return readPixel(SIZE / 2, SIZE / 2)
        }
        assertTrue(Color.red(center()) >= 250)
        renderer.setNormalOffsetX(1f)
        assertTrue(Color.blue(center()) >= 250)
        renderer.updateEffects(blur.copy(enableDarken = true, darkenPercentage = 50))
        assertTrue(Color.blue(center()) in 125..130)
        renderer.updateEffects(blur)
        renderer.queueWallpaper(pngLoader(solidBitmap(Color.GREEN)))
        nextUpload().invoke()
        assertTrue(Color.blue(center()) >= 250)
        nowNanos += TimeUnit.MILLISECONDS.toNanos(375)
        val middle = center()
        assertTrue(Color.green(middle) in 125..130 && Color.blue(middle) in 125..130)
        nowNanos += TimeUnit.MILLISECONDS.toNanos(375)
        assertTrue(Color.green(center()) >= 250)
        assertTrue(Color.green(center()) >= 250)
        GLUtil.checkGLError("blurred crossfade")
    }

    @Test
    fun strongBlurPreservesAverageBrightnessOfFineStripes() {
        createRendererSurface()
        for (stripe in listOf(1, 2, 3, 4)) {
            val bitmap = solidBitmap(Color.BLACK)
            for (y in 0 until SIZE) for (x in 0 until SIZE) {
                if ((x / stripe) % 2 == 0) bitmap.setPixel(x, y, Color.WHITE)
            }
            renderer.queueWallpaper(pngLoader(bitmap), skipCrossfade = true)
            nextUpload().invoke()
            for (amount in listOf(25, 35, 50, 70, 100)) {
                renderer.updateEffects(WallpaperEffects(enableBlur = true, blurPercentage = amount))
                renderer.onDrawFrame(gl)
                for (x in 24 until 40) {
                    val value = Color.red(readPixel(x, SIZE / 2))
                    assertTrue("stripe=$stripe blur=$amount x=$x value=$value", value in 116..139)
                }
            }
        }
    }

    @Test
    fun wallpaperConfigSupportsEs2WindowSurfaces() {
        val egl = KhronosEGLContext.getEGL() as EGL10
        val eglDisplay = egl.eglGetCurrentDisplay()
        val config = WallpaperEglConfigChooser().chooseConfig(egl, eglDisplay)
        val attribute = IntArray(1)
        assertTrue(egl.eglGetConfigAttrib(eglDisplay, config, EGL14.EGL_RENDERABLE_TYPE, attribute))
        assertTrue(attribute[0] and EGL14.EGL_OPENGL_ES2_BIT != 0)
        assertTrue(egl.eglGetConfigAttrib(eglDisplay, config, EGL14.EGL_SURFACE_TYPE, attribute))
        assertTrue(attribute[0] and EGL14.EGL_WINDOW_BIT != 0)
    }

    @Test
    fun rendererSurvivesSupersededUploadsCrossfadeResizeAndContextLoss() {
        createRendererSurface()
        val loader = pngLoader(solidBitmap(Color.WHITE))
        renderer.queueWallpaper(loader)
        val staleUpload = nextUpload()
        renderer.queueWallpaper(loader)
        val activeUpload = nextUpload()
        staleUpload()
        assertEquals(0, renderRequests)
        activeUpload()
        val requestsBeforeFade = renderRequests
        renderer.onDrawFrame(gl)
        assertTrue(renderRequests > requestsBeforeFade)
        nowNanos += TimeUnit.MILLISECONDS.toNanos(CROSSFADE_DURATION_MS.toLong())
        val requestsBeforeFinalFrame = renderRequests
        renderer.onDrawFrame(gl)
        assertEquals(requestsBeforeFinalFrame, renderRequests)
        assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 253)

        renderer.updateEffects(WallpaperEffects(enableBlur = true, blurPercentage = 50))
        renderer.onDrawFrame(gl)
        assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 253)

        renderer.queueWallpaper(pngLoader(solidBitmap(Color.RED)))
        val uploadBeforeResize = nextUpload()
        renderer.onSurfaceChanged(gl, SIZE, SIZE - 2)
        uploadBeforeResize()
        nextUpload().invoke()
        renderer.onDrawFrame(gl)
        assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 253)
        assertTrue(Color.green(readPixel(SIZE / 2, SIZE / 2)) <= 2)

        destroyGlContext()
        createGlContext()
        createRendererSurface()
        nextUpload().invoke()
        renderer.onDrawFrame(gl)
        assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) >= 253)
        assertTrue(Color.green(readPixel(SIZE / 2, SIZE / 2)) <= 2)
        GLUtil.checkGLError("recreated wallpaper surface")
    }

    @Test
    fun fitMarginsFadeToBlackAlongsideTheNewPicture() {
        createRendererSurface()
        renderer.updateScalingType(ScalingType.FIT)
        renderer.queueWallpaper(pngLoader(solidBitmap(Color.RED)), skipCrossfade = true)
        nextUpload().invoke()
        val wide = Bitmap.createBitmap(SIZE * 2, SIZE, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        renderer.queueWallpaper(pngLoader(wide))
        nextUpload().invoke()
        renderer.onDrawFrame(gl)
        assertEquals(Color.RED, readPixel(SIZE / 2, SIZE - 2))

        val halfFade = TimeUnit.MILLISECONDS.toNanos(CROSSFADE_DURATION_MS.toLong()) / 2
        nowNanos += halfFade
        renderer.onDrawFrame(gl)
        assertTrue(Color.red(readPixel(SIZE / 2, SIZE - 2)) in 126..129)
        val center = readPixel(SIZE / 2, SIZE / 2)
        assertTrue(Color.red(center) in 126..129 && Color.blue(center) in 126..129)

        nowNanos += halfFade
        renderer.onDrawFrame(gl)
        assertEquals(Color.BLACK, readPixel(SIZE / 2, SIZE - 2))
        assertEquals(Color.BLUE, readPixel(SIZE / 2, SIZE / 2))
    }

    @Test
    fun blurredFitBackgroundFillsTheBarsTheRightWayUpWithAndWithoutBlur() {
        val bitmap =
            Bitmap.createBitmap(SIZE * 2, SIZE, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.BLUE)
                Canvas(this).drawRect(0f, 0f, SIZE * 2f, SIZE / 2f, Paint().apply { color = Color.RED })
            }
        createRendererSurface()
        renderer.updateScalingType(ScalingType.STRETCH)
        renderer.queueWallpaper(pngLoader(bitmap), skipCrossfade = true)
        nextUpload().invoke()
        renderer.onDrawFrame(gl)
        assertTrue(Color.red(readPixel(SIZE / 2, SIZE - 2)) > 200)

        renderer.updateScalingType(ScalingType.FIT)
        nextUpload().invoke()

        renderer.onDrawFrame(gl)
        assertEquals(Color.BLACK, readPixel(SIZE / 2, SIZE - 2))

        renderer.updateBlurFitBackground(true)
        renderer.onDrawFrame(gl)
        assertTopRedBottomBlue()

        renderer.updateEffects(WallpaperEffects(enableBlur = true, blurPercentage = 10))
        renderer.onDrawFrame(gl)
        assertTopRedBottomBlue()

        renderer.updateEffects(WallpaperEffects(enableVignette = true, vignettePercentage = 100))
        renderer.onDrawFrame(gl)
        val inside = Color.red(readPixel(SIZE / 2, SIZE * 3 / 4 - 1))
        val outside = Color.red(readPixel(SIZE / 2, SIZE * 3 / 4 + 1))
        assertTrue("inside=$inside outside=$outside", abs(inside - outside) <= 20)
        GLUtil.checkGLError("blurred fit background")
    }

    // glReadPixels rows start at the bottom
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
            val attached = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_ATTACHED_SHADERS, attached, 0)
            assertEquals(0, attached[0])
            drawEffects(program, texture)
            val baseline = readPixel(SIZE / 2, SIZE / 2)
            assertTrue(Color.red(baseline) in 195..205)
            assertTrue(Color.green(baseline) in 95..105)

            drawEffects(program, texture, darken = 1f)
            assertTrue(Color.red(readPixel(SIZE / 2, SIZE / 2)) <= 2)

            drawEffects(program, texture, grayscale = 1f)
            val gray = readPixel(SIZE / 2, SIZE / 2)
            assertTrue(abs(Color.red(gray) - Color.green(gray)) <= 2)
            assertTrue(abs(Color.green(gray) - Color.blue(gray)) <= 2)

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

        val blurProgram =
            GLUtil.createProgram(
                GLShaders.VERTEX_SHADER,
                GLShaders.BLUR_FRAGMENT_SHADER,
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
        val static =
            processBitmap(
                boundaryBitmap(horizontalBoundary = true),
                WallpaperEffects(enableBlur = true, blurPercentage = 100),
            )
        try {
            createRendererSurface()
            renderer.updateEffects(WallpaperEffects(enableBlur = true, blurPercentage = 100))
            renderer.queueWallpaper(pngLoader(boundaryBitmap(horizontalBoundary = true)), skipCrossfade = true)
            nextUpload().invoke()
            renderer.onDrawFrame(gl)

            for (x in listOf(20, 24, 28, 36, 40, 44)) {
                val live = Color.red(readPixel(x, SIZE / 2))
                val expected = Color.red(static.getPixel(x, SIZE / 2))
                assertTrue("x=$x live=$live static=$expected", abs(live - expected) <= 16)
            }
        } finally {
            static.recycle()
        }
    }

    private fun createRendererSurface() {
        val egl = KhronosEGLContext.getEGL() as EGL10
        gl = egl.eglGetCurrentContext().gl as GL10
        renderer.onSurfaceCreated(gl, WallpaperEglConfigChooser().chooseConfig(egl, egl.eglGetCurrentDisplay()))
        renderer.onSurfaceChanged(gl, SIZE, SIZE)
    }

    private fun nextUpload() = checkNotNull(uploads.poll(5, TimeUnit.SECONDS))

    private fun pngLoader(bitmap: Bitmap, frame: WallpaperFrame = WallpaperFrame()): ContentUriImageLoader {
        val file = File.createTempFile("live-renderer", ".png", app.cacheDir).also(files::add)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return ContentUriImageLoader(app.contentResolver, Uri.fromFile(file), frame)
    }

    private fun drawEffects(
        program: Int,
        texture: Int,
        darken: Float = 0f,
        vignette: Float = 0f,
        grayscale: Float = 0f,
        adaptiveBrightness: Float = 1f,
    ) {
        prepareDraw(program, texture)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_alpha"), 1f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_darkenFactor"), darken)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_vignetteFactor"), vignette)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_grayscaleFactor"), grayscale)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "u_adaptiveBrightnessFactor"),
            adaptiveBrightness,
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
            0,
        )

        val position = GLES20.glGetAttribLocation(program, "a_position")
        val textureCoordinate = GLES20.glGetAttribLocation(program, "a_texCoord")
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glEnableVertexAttribArray(textureCoordinate)
        GLES20.glVertexAttribPointer(
            position,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            GLGeometry.createFloatBuffer(GLGeometry.VERTICES),
        )
        GLES20.glVertexAttribPointer(
            textureCoordinate,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            GLGeometry.createFloatBuffer(GLGeometry.TEX_COORDS),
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
        bitmap.recycle()
        return texture[0]
    }

    private fun readPixel(x: Int, y: Int): Int {
        val buffer = ByteBuffer.allocateDirect(4)
        GLES20.glReadPixels(x, y, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        return Color.argb(
            buffer.get(3).toInt() and 0xff,
            buffer.get(0).toInt() and 0xff,
            buffer.get(1).toInt() and 0xff,
            buffer.get(2).toInt() and 0xff,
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

    private companion object {
        const val SIZE = 64
    }
}

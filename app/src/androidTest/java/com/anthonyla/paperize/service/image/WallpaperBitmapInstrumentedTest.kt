package com.anthonyla.paperize.service.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anthonyla.paperize.benchmarkJpeg
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.logPeakMemory
import com.anthonyla.paperize.measureWork
import com.anthonyla.paperize.service.livewallpaper.renderer.ContentUriImageLoader
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WallpaperBitmapInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val files = mutableListOf<File>()

    @Test
    fun zoomedFillChoosesTheBottomHalfWithoutChangingTheOutputSize() {
        val source = Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.RED)
        source.setPixels(IntArray(10000) { Color.GREEN }, 0, 100, 0, 100, 100, 100)
        val uri = Uri.fromFile(createPng(source))
        source.recycle()

        val result =
            checkNotNull(
                retrieveBitmap(
                    context,
                    uri,
                    100,
                    200,
                    ScalingType.FILL,
                    false,
                    false,
                    WallpaperFrame(y = 1f, zoom = 2f),
                )
            )
        assertEquals(100, result.width)
        assertEquals(200, result.height)
        assertEquals(Color.GREEN, result.getPixel(50, 20))
        result.recycle()
    }

    @After
    fun cleanUp() {
        files.forEach(File::delete)
    }

    @Test
    fun staticRenderingBenchmark() {
        val width = InstrumentationRegistry.getArguments().getString("renderWidth")?.toInt() ?: 0
        assumeTrue(width > 0)
        val height = width * 20 / 9
        val uri = Uri.fromFile(benchmarkJpeg(context).also(files::add))
        fun decode(scaling: ScalingType) =
            checkNotNull(retrieveBitmap(context, uri, width, height, scaling, false, true))
        for (scaling in ScalingType.entries) {
            measureWork("static-$scaling") { decode(scaling).recycle() }
        }
        val icon = ContentUriImageLoader(context.contentResolver, Uri.fromFile(createJpeg(256, 144)))
        fun loadIcon() = checkNotNull(icon.load(width, height, ScalingType.FILL))
        loadIcon().run {
            android.util.Log.i("PaperizeBench", "live 256x144 fill decoded bytes=$allocationByteCount")
            recycle()
        }
        measureWork("live-small-decode") { loadIcon().recycle() }
        val source = decode(ScalingType.FILL)
        try {
            measureWork("fit-backdrop") { createBlurredBackdrop(source).recycle() }
            measureWork("brightness") { BrightnessCalculator.calculateBitmapBrightness(source) }
            val color =
                WallpaperEffects(
                    enableDarken = true,
                    darkenPercentage = 25,
                    enableGrayscale = true,
                    grayscalePercentage = 50,
                )
            for ((name, effects) in
                listOf(
                    "color" to color,
                    "vignette" to WallpaperEffects(enableVignette = true, vignettePercentage = 50),
                    "blur" to color.copy(enableBlur = true, blurPercentage = 50),
                )) {
                measureWork(name) {
                    val bitmap = source.copy(Bitmap.Config.ARGB_8888, true)
                    val result = processBitmap(bitmap, effects)
                    if (result !== bitmap) bitmap.recycle()
                    result.recycle()
                }
            }
            logPeakMemory()
        } finally {
            source.recycle()
        }
        val lockEffects = WallpaperEffects(enableDarken = true, darkenPercentage = 40)
        fun renderPair(reuse: Boolean) {
            val home = decode(ScalingType.FILL)
            if (!reuse) home.recycle()
            val lock = if (reuse) home else decode(ScalingType.FILL)
            val result = processBitmap(lock, lockEffects)
            if (result !== lock) lock.recycle()
            result.recycle()
        }
        measureWork("pair-redecode") { renderPair(reuse = false) }
        measureWork("pair-reuse") { renderPair(reuse = true) }
    }

    @Test
    fun smallLiveImagesAreScaledByTheRenderer() {
        val loader = ContentUriImageLoader(context.contentResolver, Uri.fromFile(createJpeg(256, 144)))
        for (type in ScalingType.entries) {
            val bitmap = checkNotNull(loader.load(1080, 2400, type))
            assertEquals(type.name, 256, bitmap.width)
            assertEquals(type.name, 144, bitmap.height)
            bitmap.recycle()
        }
        val stretched = checkNotNull(loader.load(128, 2400, ScalingType.STRETCH))
        assertEquals(128, stretched.width)
        assertEquals(144, stretched.height)
        stretched.recycle()
    }

    @Test
    fun unscaledCropsKeepTheCenteredPixelsAndCompositeTransparencyOnBlack() {
        for (width in listOf(79, 80)) {
            val source = mutableBitmap(width, 80, Color.TRANSPARENT)
            for (x in 0 until width) source.setPixel(x, 40, Color.rgb(x * 3, 0, 0))
            val uri = Uri.fromFile(createPng(source))
            source.recycle()
            val bitmap = checkNotNull(retrieveBitmap(context, uri, 40, 40, ScalingType.NONE, false, false))
            assertEquals(Color.BLACK, bitmap.getPixel(0, 0))
            for (x in 0 until 40) {
                val expected = (x + (width - 40) / 2f) * 3
                assertTrue(abs(Color.red(bitmap.getPixel(x, 20)) - expected) < 2)
            }
            bitmap.recycle()
        }
    }

    @Test
    fun narrowImagesRetainAtLeastOnePixelInBothDecodePaths() {
        val image = createJpeg(width = 1, height = 1000)
        val uri = Uri.fromFile(image)
        for (scaling in listOf(ScalingType.FIT, ScalingType.NONE)) {
            val live = ContentUriImageLoader(context.contentResolver, uri).load(20, 20, scaling)
            assertNotNull(live)
            assertEquals(1, live?.width)
            assertEquals(if (scaling == ScalingType.FIT) 20 else 40, live?.height)
            live?.recycle()

            val static = retrieveBitmap(context, uri, 20, 20, scaling, false, false)
            assertNotNull(static)
            assertEquals(20, static?.width)
            assertEquals(20, static?.height)
            static?.recycle()
        }
    }

    @Test
    fun truncatedImagesOpenInBothDecodePaths() {
        val source = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val random = Random(0)
        source.setPixels(IntArray(64 * 64) { random.nextInt() }, 0, 64, 0, 0, 64, 64)
        val image = createPng(source)
        source.recycle()
        image.writeBytes(image.readBytes().let { it.copyOf(it.size / 2) })
        val uri = Uri.fromFile(image)

        val static = retrieveBitmap(context, uri, 64, 64, ScalingType.FILL, false, false)
        val live = ContentUriImageLoader(context.contentResolver, uri).load(64, 64, ScalingType.FILL)

        assertNotNull(static)
        assertNotNull(live)
        static?.recycle()
        live?.recycle()
    }

    @Test
    fun imageDecoderAppliesExifRotation() {
        val image = createJpeg(width = 40, height = 20)
        ExifInterface(image).apply {
            setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_ROTATE_90.toString(),
            )
            saveAttributes()
        }

        val result =
            retrieveBitmap(
                context = context,
                wallpaperUri = Uri.fromFile(image),
                width = 20,
                height = 40,
                scaling = ScalingType.FILL,
                preserveSourceOverflow = true,
                blurFitBackground = false,
            )

        assertNotNull(result)
        assertEquals(20, result?.width)
        assertEquals(40, result?.height)
        result?.recycle()
    }

    @Test
    fun staticFillCentersTheCropUnlessHomeScrollingKeepsTheFullWidth() {
        val source = mutableBitmap(400, 200, Color.RED)
        source.setPixel(0, 100, Color.YELLOW)
        source.setPixel(399, 100, Color.CYAN)
        source.setPixel(150, 100, Color.GREEN)
        source.setPixel(249, 100, Color.BLUE)
        val uri = Uri.fromFile(createPng(source))
        source.recycle()

        val centered = checkNotNull(retrieveBitmap(context, uri, 100, 200, ScalingType.FILL, false, false))
        assertEquals(100, centered.width)
        assertEquals(200, centered.height)
        assertEquals(Color.GREEN, centered.getPixel(0, 100))
        assertEquals(Color.BLUE, centered.getPixel(99, 100))
        centered.recycle()

        val left =
            checkNotNull(retrieveBitmap(context, uri, 100, 200, ScalingType.FILL, false, false, WallpaperFrame(0f)))
        val right =
            checkNotNull(retrieveBitmap(context, uri, 100, 200, ScalingType.FILL, false, false, WallpaperFrame(1f)))
        assertEquals(Color.YELLOW, left.getPixel(0, 100))
        assertEquals(Color.CYAN, right.getPixel(99, 100))
        left.recycle()
        right.recycle()

        val scrolling =
            checkNotNull(
                retrieveBitmap(context, uri, 100, 200, ScalingType.FILL, true, false, WallpaperFrame(1f, 1f, 2f))
            )
        assertEquals(400, scrolling.width)
        assertEquals(200, scrolling.height)
        assertEquals(Color.GREEN, scrolling.getPixel(150, 100))
        scrolling.recycle()
    }

    @Test
    fun fitAndNoneAreCentredOnTheCanvasWithTheBackdropOnlyBehindFit() {
        val source =
            Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.RED)
                for (y in 0 until 40) for (x in 20 until 60) setPixel(x, y, Color.GREEN)
            }
        val uri = Uri.fromFile(createPng(source))
        source.recycle()

        for (scaling in listOf(ScalingType.FIT, ScalingType.NONE)) {
            for (backdrop in listOf(false, true)) {
                val case = "$scaling, backdrop $backdrop"
                val result = checkNotNull(retrieveBitmap(context, uri, 40, 80, scaling, false, backdrop))
                try {
                    assertEquals(case, 40, result.width)
                    assertEquals(case, 80, result.height)
                    assertEquals(case, Color.GREEN, result.getPixel(20, 40))
                    val side = if (scaling == ScalingType.FIT) Color.RED else Color.GREEN
                    assertEquals(case, side, result.getPixel(2, 40))
                    val top = result.getPixel(20, 0)
                    if (scaling == ScalingType.FIT && backdrop) {
                        assertTrue(case, Color.green(top) > 128)
                    } else {
                        assertEquals(case, Color.BLACK, top)
                    }
                } finally {
                    result.recycle()
                }
            }
        }
    }

    @Test
    fun blurredBackdropAveragesFineDetailInsteadOfSamplingIt() {
        val source = Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888)
        val checker = IntArray(512 * 256) { i -> if ((i % 512 + i / 512) % 2 == 0) Color.WHITE else Color.BLACK }
        source.setPixels(checker, 0, 512, 0, 0, 512, 256)
        val backdrop = createBlurredBackdrop(source)
        try {
            assertEquals(64, backdrop.width)
            assertEquals(32, backdrop.height)
            for (y in 0 until backdrop.height) {
                for (x in 0 until backdrop.width) {
                    assertTrue("Pixel $x,$y", Color.red(backdrop.getPixel(x, y)) in 100..155)
                }
            }
        } finally {
            source.recycle()
            backdrop.recycle()
        }
    }

    @Test
    fun smallBackdropPreservesEdgesGradientsAndTransparency() {
        for (width in listOf(64, 61, 37, 1)) {
            val height = 43
            val input =
                IntArray(width * height) {
                    val x = it % width
                    val y = it / width
                    Color.argb(if (y < 19) 128 else 255, if (x < width / 2) 255 else 0, 255 * y / height, 64)
                }
            val source = Bitmap.createBitmap(input, width, height, Bitmap.Config.ARGB_8888)
            val blurred = createBlurredBackdrop(source)
            val reference = processBitmap(source, WallpaperEffects(enableBlur = true, blurPercentage = 25))
            try {
                assertTrue(source !== blurred && !source.isRecycled)
                assertEquals(width, blurred.width)
                assertEquals(height, blurred.height)
                var error = 0
                for (y in 0 until height) for (x in 0 until width) {
                    val a = reference.getPixel(x, y)
                    val b = blurred.getPixel(x, y)
                    for (shift in 0..24 step 8) {
                        val diff = abs((a shr shift and 255) - (b shr shift and 255))
                        assertTrue("width=$width pixel=$x,$y shift=$shift difference=$diff", diff <= 8)
                        error += diff
                    }
                }
                assertTrue(error <= 2 * width * height * 4)
            } finally {
                if (reference !== source) reference.recycle()
                blurred.recycle()
                source.recycle()
            }
        }
    }

    @Test
    fun combinedStaticEffectsAllApply() {
        val source = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        for (y in 0 until 96) for (x in 0 until 96) source.setPixel(x, y, if (x < 48) Color.BLACK else Color.RED)

        val result =
            processBitmap(
                source,
                WallpaperEffects(
                    enableDarken = true,
                    darkenPercentage = 50,
                    enableBlur = true,
                    blurPercentage = 60,
                    enableGrayscale = true,
                    grayscalePercentage = 100,
                ),
            )

        val side = result.getPixel(95, 48)
        val boundary = result.getPixel(48, 48)
        assertTrue("Not gray: ${Integer.toHexString(side)}", abs(Color.red(side) - Color.green(side)) <= 2)
        assertTrue("Not darkened: ${Integer.toHexString(side)}", Color.red(side) in 15..40)
        assertTrue("Not blurred: ${Integer.toHexString(boundary)}", Color.red(boundary) in 2 until Color.red(side) - 2)
        source.recycle()
        result.recycle()
    }

    @Test
    fun staticVignetteDarkensEdgesMoreThanCenter() {
        val source = mutableBitmap(96, 96, Color.WHITE)
        val result = processBitmap(source, WallpaperEffects(enableVignette = true, vignettePercentage = 75))

        val center = Color.red(result.getPixel(48, 48))
        val corner = Color.red(result.getPixel(0, 0))
        assertTrue("Expected vignette corner ($corner) below center ($center)", corner < center)
        if (result !== source) source.recycle()
        result.recycle()
    }

    private fun mutableBitmap(width: Int, height: Int, color: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
        }

    private fun createJpeg(width: Int, height: Int): File {
        val file = File.createTempFile("paperize-test-", ".jpg", context.cacheDir)
        files += file
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.MAGENTA)
        file.outputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output))
        }
        bitmap.recycle()
        return file
    }

    private fun createPng(bitmap: Bitmap): File {
        val file = File.createTempFile("paperize-test-", ".png", context.cacheDir)
        files += file
        file.outputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
        return file
    }
}

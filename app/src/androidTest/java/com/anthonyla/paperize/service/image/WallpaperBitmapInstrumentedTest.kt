package com.anthonyla.paperize.service.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.service.livewallpaper.renderer.ContentUriImageLoader
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WallpaperBitmapInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val files = mutableListOf<File>()

    @After
    fun cleanUp() {
        files.forEach(File::delete)
    }

    @Test
    fun narrowImagesRetainAtLeastOnePixelInBothDecodePaths() {
        val image = createJpeg(width = 1, height = 1000)
        val uri = Uri.fromFile(image)
        for (scaling in listOf(ScalingType.FIT, ScalingType.NONE)) {
            val live = ContentUriImageLoader(
                context.contentResolver, uri, scaling
            ).load(20, 20)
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
        val live = ContentUriImageLoader(
            context.contentResolver, uri, ScalingType.FILL
        ).load(64, 64)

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
                ExifInterface.ORIENTATION_ROTATE_90.toString()
            )
            saveAttributes()
        }

        val result = retrieveBitmap(
            context = context,
            wallpaperUri = Uri.fromFile(image),
            width = 20,
            height = 40,
            scaling = ScalingType.FILL,
            preserveSourceOverflow = true,
            blurFitBackground = false
        )

        assertNotNull(result)
        assertEquals(20, result?.width)
        assertEquals(40, result?.height)
        result?.recycle()
    }

    @Test
    fun staticFillRetainsWideSourceOverflow() {
        val image = createJpeg(width = 400, height = 200)

        val scrolling = retrieveBitmap(
            context = context,
            wallpaperUri = Uri.fromFile(image),
            width = 100,
            height = 200,
            scaling = ScalingType.FILL,
            preserveSourceOverflow = true,
            blurFitBackground = false
        )
        val exactCanvas = retrieveBitmap(
            context = context,
            wallpaperUri = Uri.fromFile(image),
            width = 100,
            height = 200,
            scaling = ScalingType.FILL,
            preserveSourceOverflow = false,
            blurFitBackground = false
        )

        assertEquals(400, scrolling?.width)
        assertEquals(200, scrolling?.height)
        assertEquals(100, exactCanvas?.width)
        assertEquals(200, exactCanvas?.height)
        scrolling?.recycle()
        exactCanvas?.recycle()
    }

    @Test
    fun fillKeepsTheChosenPartAndAnOddOverflowStaysWhereItWas() {
        val source = Bitmap.createBitmap(45, 10, Bitmap.Config.ARGB_8888)
        for (y in 0 until 10) for (x in 0 until 45) source.setPixel(x, y, Color.rgb(x, 0, 0))
        val uri = Uri.fromFile(createPng(source))
        source.recycle()

        for ((bias, left) in listOf(0f to 0, 0.5f to (45 - 10) / 2, 1f to 35)) {
            val result = checkNotNull(
                retrieveBitmap(context, uri, 10, 10, ScalingType.FILL, false, false, horizontalBias = bias)
            )
            assertEquals("bias $bias", left to left + 9, Color.red(result.getPixel(0, 5)) to Color.red(result.getPixel(9, 5)))
            result.recycle()
        }
    }

    @Test
    fun fitAndNoneAreCentredOnTheCanvasWithTheBackdropOnlyBehindFit() {
        val source = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888).apply {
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
    fun combinedStaticEffectsAllApply() {
        val source = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        for (y in 0 until 96) for (x in 0 until 96) source.setPixel(x, y, if (x < 48) Color.BLACK else Color.RED)

        val result = processBitmap(
            source,
            WallpaperEffects(
                enableDarken = true, darkenPercentage = 50, enableBlur = true, blurPercentage = 60,
                enableGrayscale = true, grayscalePercentage = 100
            )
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

package com.anthonyla.paperize

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Debug
import android.os.Process
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.random.Random

internal inline fun measureWork(name: String, beforeEach: () -> Unit = {}, action: () -> Unit) {
    val count = InstrumentationRegistry.getArguments().getString("samples")?.toInt() ?: 11
    require(count > 0)
    val times = LongArray(count)
    val allocations = LongArray(count)
    var cpuMs = 0L
    repeat(3) {
        beforeEach()
        action()
    }
    repeat(count) { i ->
        beforeEach()
        val bytes = allocatedBytes()
        val cpu = Process.getElapsedCpuTime()
        val start = System.nanoTime()
        action()
        times[i] = System.nanoTime() - start
        cpuMs += Process.getElapsedCpuTime() - cpu
        allocations[i] = allocatedBytes() - bytes
    }
    times.sort()
    allocations.sort()
    Log.i(
        "PaperizeBench",
        "$name median us=${times[count / 2] / 1000} mean cpu ms=${cpuMs.toDouble() / count} " +
            "median allocated=${allocations[count / 2]}",
    )
}

private fun allocatedBytes() = Debug.getRuntimeStat("art.gc.bytes-allocated")!!.toLong()

internal fun logPeakMemory() {
    val peak = File("/proc/self/status").useLines { lines -> lines.first { it.startsWith("VmHWM:") } }
    Log.i("PaperizeBench", peak)
}

internal fun benchmarkJpeg(context: Context): File {
    val file = File.createTempFile("paperize-benchmark", ".jpg", context.cacheDir)
    val source = Bitmap.createBitmap(4032, 3024, Bitmap.Config.ARGB_8888)
    val random = Random(42)
    val row = IntArray(source.width)
    for (y in 0 until source.height) {
        for (x in row.indices) {
            val grain = random.nextInt(24)
            row[x] = Color.rgb(x / 18 + grain, y / 14 + grain, (x + y) / 32 + grain)
        }
        source.setPixels(row, 0, row.size, 0, y, row.size, 1)
    }
    file.outputStream().use { check(source.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
    source.recycle()
    return file
}

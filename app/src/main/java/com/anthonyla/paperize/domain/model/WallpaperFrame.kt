package com.anthonyla.paperize.domain.model

data class WallpaperFrame(val x: Float = 0.5f, val y: Float = 0.5f, val zoom: Float = 1f) {
    fun toArray() = floatArrayOf(x, y, zoom)

    companion object {
        const val MAX_ZOOM = 4f

        fun fromArray(values: FloatArray): WallpaperFrame? {
            if (values.size != 3) return null
            val (x, y, zoom) = values
            if (x !in 0f..1f || y !in 0f..1f || zoom !in 1f..MAX_ZOOM) return null
            return WallpaperFrame(x, y, zoom)
        }
    }
}

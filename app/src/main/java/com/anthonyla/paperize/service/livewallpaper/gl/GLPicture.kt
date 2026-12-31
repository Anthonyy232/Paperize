package com.anthonyla.paperize.service.livewallpaper.gl

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.service.livewallpaper.renderer.GLGeometry
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.min

internal class GLPicture(
    bitmap: Bitmap,
    val sourceBrightness: Float,
    val frame: WallpaperFrame = WallpaperFrame(),
) {

    val width = bitmap.width
    val height = bitmap.height

    private val tiles: Array<Tile>

    init {
        val tileSize = minOf(GLUtil.getMaxTextureSize(), MAX_TILE_SIZE)

        val cols = ceil(width.toFloat() / tileSize).toInt()
        val rows = ceil(height.toFloat() / tileSize).toInt()

        val partialTiles = ArrayList<Tile>(cols * rows)
        try {
            for (index in 0 until cols * rows) {
                val col = index % cols
                val row = index / cols

                val tileX = col * tileSize
                val tileY = row * tileSize
                val tileWidth = min(tileSize, width - tileX)
                val tileHeight = min(tileSize, height - tileY)

                val left = -1f + (tileX.toFloat() / width) * 2f
                val right = -1f + ((tileX + tileWidth).toFloat() / width) * 2f
                val bottom = 1f - ((tileY + tileHeight).toFloat() / height) * 2f
                val top = 1f - (tileY.toFloat() / height) * 2f

                val vertices =
                    floatArrayOf(
                        left,
                        bottom,
                        right,
                        bottom,
                        left,
                        top,
                        right,
                        top,
                    )

                val vertexBuffer = GLGeometry.createFloatBuffer(vertices)

                val tileBitmap =
                    if (cols == 1 && rows == 1) bitmap
                    else Bitmap.createBitmap(bitmap, tileX, tileY, tileWidth, tileHeight)
                val textureId =
                    try {
                        loadTexture(tileBitmap)
                    } finally {
                        if (tileBitmap !== bitmap) tileBitmap.recycle()
                    }

                partialTiles.add(Tile(textureId, vertexBuffer))
            }
        } catch (e: Throwable) {
            for (tile in partialTiles) {
                GLES20.glDeleteTextures(1, intArrayOf(tile.textureId), 0)
            }
            throw e
        }
        tiles = partialTiles.toTypedArray()
    }

    fun draw(program: TextureProgram, mvpMatrix: FloatArray) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        for (tile in tiles) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tile.textureId)
            program.draw(tile.vertexBuffer, mvpMatrix)
        }
    }

    fun recycle() {
        for (tile in tiles) {
            GLES20.glDeleteTextures(1, intArrayOf(tile.textureId), 0)
        }
    }

    private fun loadTexture(bitmap: Bitmap): Int {
        val textureIds = IntArray(1)
        GLES20.glGenTextures(1, textureIds, 0)
        val textureId = textureIds[0]

        try {
            GLUtil.bindLinearClampedTexture(textureId)

            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)

            GLUtil.checkGLError("texture upload")

            return textureId
        } catch (e: Throwable) {
            GLES20.glDeleteTextures(1, textureIds, 0)
            throw e
        }
    }

    private data class Tile(
        val textureId: Int,
        val vertexBuffer: FloatBuffer,
    )

    private companion object {
        const val MAX_TILE_SIZE = 4096
    }
}

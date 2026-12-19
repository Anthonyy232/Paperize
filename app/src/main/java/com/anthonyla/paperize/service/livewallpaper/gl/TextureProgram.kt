package com.anthonyla.paperize.service.livewallpaper.gl

import android.opengl.GLES20
import com.anthonyla.paperize.service.livewallpaper.renderer.GLGeometry
import com.anthonyla.paperize.service.livewallpaper.renderer.GLShaders
import java.nio.FloatBuffer

internal class TextureProgram(fragment: String) {
    private val id = GLUtil.createProgram(GLShaders.VERTEX_SHADER, fragment)
    private val position = GLES20.glGetAttribLocation(id, "a_position")
    private val texCoord = GLES20.glGetAttribLocation(id, "a_texCoord")
    private val matrix = uniform("u_mvpMatrix")
    private val texCoords = GLGeometry.createFloatBuffer(GLGeometry.TEX_COORDS)

    init {
        use()
        GLES20.glUniform1i(uniform("u_texture"), 0)
    }

    fun use() = GLES20.glUseProgram(id)

    fun uniform(name: String) = GLES20.glGetUniformLocation(id, name)

    fun draw(vertices: FloatBuffer, transform: FloatArray) {
        GLES20.glUniformMatrix4fv(matrix, 1, false, transform, 0)
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glEnableVertexAttribArray(texCoord)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, vertices)
        GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, 0, texCoords)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(position)
        GLES20.glDisableVertexAttribArray(texCoord)
    }
}

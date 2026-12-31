package com.anthonyla.paperize.service.livewallpaper.gl

import android.opengl.GLES20

internal class GLFrameBuffer private constructor(val width: Int, val height: Int) {
    private val texture = IntArray(1)
    private val framebuffer = IntArray(1)

    companion object {
        fun create(width: Int, height: Int): GLFrameBuffer? {
            val buffer = GLFrameBuffer(width, height)
            if (buffer.allocate()) return buffer
            buffer.recycle()
            return null
        }
    }

    private fun allocate(): Boolean {
        GLES20.glGenTextures(1, texture, 0)
        if (texture[0] == 0) return false
        GLUtil.bindLinearClampedTexture(texture[0])
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            width,
            height,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            null,
        )
        GLES20.glGenFramebuffers(1, framebuffer, 0)
        if (framebuffer[0] == 0) return false
        bindTarget()
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            texture[0],
            0,
        )
        return GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
    }

    fun bindTarget() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
        GLES20.glViewport(0, 0, width, height)
    }

    fun bindTexture() {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
    }

    fun recycle() {
        GLES20.glDeleteFramebuffers(1, framebuffer, 0)
        GLES20.glDeleteTextures(1, texture, 0)
    }
}

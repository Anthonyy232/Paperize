package com.anthonyla.paperize.service.livewallpaper.gl

import android.opengl.GLES20

internal class GLFrameBuffer(val width: Int, val height: Int) {
    private val texture = IntArray(1)
    private val framebuffer = IntArray(1)

    init {
        GLES20.glGenTextures(1, texture, 0)
        GLUtil.bindLinearClampedTexture(texture[0])
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
            width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
        )
        GLES20.glGenFramebuffers(1, framebuffer, 0)
        bindTarget()
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, texture[0], 0
        )
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            recycle()
            error("Framebuffer not complete: $status")
        }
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

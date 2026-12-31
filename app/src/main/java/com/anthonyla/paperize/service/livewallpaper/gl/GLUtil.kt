package com.anthonyla.paperize.service.livewallpaper.gl

import android.opengl.GLES20

object GLUtil {

    fun bindLinearClampedTexture(textureId: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun attachShader(program: Int, type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        try {
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val compiled = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
            check(compiled[0] != 0) { "Shader compilation failed:\n${GLES20.glGetShaderInfoLog(shader)}" }
            GLES20.glAttachShader(program, shader)
            return shader
        } finally {
            GLES20.glDeleteShader(shader)
        }
    }

    fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val program = GLES20.glCreateProgram()
        try {
            val vertex = attachShader(program, GLES20.GL_VERTEX_SHADER, vertexSource)
            val fragment = attachShader(program, GLES20.GL_FRAGMENT_SHADER, fragmentSource)
            GLES20.glLinkProgram(program)
            GLES20.glDetachShader(program, vertex)
            GLES20.glDetachShader(program, fragment)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] != 0) { "Program linking failed:\n${GLES20.glGetProgramInfoLog(program)}" }
            return program
        } catch (e: Throwable) {
            GLES20.glDeleteProgram(program)
            throw e
        }
    }

    fun checkGLError(operation: String) {
        val error = GLES20.glGetError()
        check(error == GLES20.GL_NO_ERROR) { "GL error after $operation: 0x${Integer.toHexString(error)}" }
    }

    fun getMaxTextureSize(): Int {
        val maxSize = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxSize, 0)
        return maxSize[0]
    }
}

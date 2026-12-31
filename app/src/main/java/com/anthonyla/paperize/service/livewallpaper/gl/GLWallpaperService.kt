package com.anthonyla.paperize.service.livewallpaper.gl

import android.opengl.EGL14
import android.opengl.GLSurfaceView
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10

abstract class GLWallpaperService : WallpaperService() {

    abstract inner class GLEngine : Engine() {

        @Volatile private var glThread: GLThread? = null
        private var renderer: GLSurfaceView.Renderer? = null

        fun setRenderer(renderer: GLSurfaceView.Renderer) {
            this.renderer = renderer
        }

        fun requestRender() {
            glThread?.requestRender()
        }

        fun queueEvent(runnable: Runnable): Boolean = glThread?.queueEvent(runnable) ?: false

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)

            glThread =
                GLThread(
                        holder = holder,
                        renderer = checkNotNull(renderer) { "Renderer not set" },
                    )
                    .apply { start() }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            glThread?.onWindowResize(width, height)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            glThread?.requestExitAndWait()
            glThread = null
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            if (visible) {
                glThread?.onResume()
            } else {
                glThread?.onPause()
            }
        }
    }

    private class GLThread(
        private val holder: SurfaceHolder,
        private val renderer: GLSurfaceView.Renderer,
    ) : Thread("GLThread") {

        private val eventQueue = ArrayDeque<Runnable>()
        @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") private val lock = Object()

        private var shouldExit = false
        private var paused = false
        private var width = 0
        private var height = 0
        private var requestRender = true
        private var sizeChanged = true

        private val egl = EGLContext.getEGL() as EGL10
        private val eglDisplay = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
        private var eglSurface = EGL10.EGL_NO_SURFACE
        private var eglContext = EGL10.EGL_NO_CONTEXT

        fun requestRender() {
            synchronized(lock) {
                requestRender = true
                lock.notifyAll()
            }
        }

        fun queueEvent(runnable: Runnable): Boolean =
            synchronized(lock) {
                if (shouldExit) return false
                eventQueue.add(runnable)
                requestRender = true
                lock.notifyAll()
                true
            }

        fun onWindowResize(width: Int, height: Int) {
            synchronized(lock) {
                this.width = width
                this.height = height
                sizeChanged = true
                requestRender = true
                lock.notifyAll()
            }
        }

        fun onPause() {
            synchronized(lock) {
                paused = true
                lock.notifyAll()
            }
        }

        fun onResume() {
            synchronized(lock) {
                paused = false
                requestRender = true
                lock.notifyAll()
            }
        }

        fun requestExitAndWait() {
            synchronized(lock) {
                shouldExit = true
                lock.notifyAll()
            }
            join()
        }

        override fun run() {
            try {
                val gl = initGL()

                while (true) {
                    var event: Runnable? = null
                    var newSize: Pair<Int, Int>? = null

                    synchronized(lock) {
                        while (true) {
                            val polled = eventQueue.removeFirstOrNull()
                            if (polled != null) {
                                event = polled
                                break
                            }

                            if (shouldExit) return

                            if (!paused && width > 0 && height > 0 && requestRender) {
                                requestRender = false
                                if (sizeChanged) {
                                    newSize = width to height
                                    sizeChanged = false
                                }
                                break
                            }

                            lock.wait()
                        }
                    }

                    event?.let {
                        it.run()
                        continue
                    }

                    newSize?.let { (width, height) -> renderer.onSurfaceChanged(gl, width, height) }
                    renderer.onDrawFrame(gl)
                    if (!egl.eglSwapBuffers(eglDisplay, eglSurface)) Log.w(TAG, "eglSwapBuffers failed")
                }
            } catch (e: Exception) {
                Log.e(TAG, "GL thread error", e)
            } finally {
                synchronized(lock) {
                    shouldExit = true
                    eventQueue.clear()
                }
                cleanupGL()
            }
        }

        private fun initGL(): GL10 {
            check(egl.eglInitialize(eglDisplay, IntArray(2))) { "eglInitialize failed" }

            val eglConfig = WallpaperEglConfigChooser().chooseConfig(egl, eglDisplay)

            eglContext =
                egl.eglCreateContext(
                    eglDisplay,
                    eglConfig,
                    EGL10.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL10.EGL_NONE),
                )
            check(eglContext != EGL10.EGL_NO_CONTEXT) { "eglCreateContext failed" }

            eglSurface = egl.eglCreateWindowSurface(eglDisplay, eglConfig, holder, null)
            check(eglSurface != EGL10.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }

            check(egl.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent failed" }

            val gl = eglContext.gl as GL10
            renderer.onSurfaceCreated(gl, eglConfig)
            return gl
        }

        private fun cleanupGL() {
            egl.eglMakeCurrent(eglDisplay, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT)
            egl.eglDestroySurface(eglDisplay, eglSurface)
            egl.eglDestroyContext(eglDisplay, eglContext)
            egl.eglTerminate(eglDisplay)
        }
    }

    private companion object {
        const val TAG = "GLWallpaperService"
    }
}

internal class WallpaperEglConfigChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        val colorSpecs =
            listOf(
                intArrayOf(EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8),
                intArrayOf(EGL10.EGL_RED_SIZE, 5, EGL10.EGL_GREEN_SIZE, 6, EGL10.EGL_BLUE_SIZE, 5),
                intArrayOf(),
            )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        for (colors in colorSpecs) {
            val attributes =
                colors +
                    intArrayOf(
                        EGL10.EGL_SURFACE_TYPE,
                        EGL10.EGL_WINDOW_BIT,
                        EGL14.EGL_RENDERABLE_TYPE,
                        EGL14.EGL_OPENGL_ES2_BIT,
                        EGL10.EGL_NONE,
                    )
            if (egl.eglChooseConfig(display, attributes, configs, 1, count) && count[0] > 0) {
                return checkNotNull(configs[0])
            }
        }
        error("No compatible OpenGL ES 2 window config")
    }
}

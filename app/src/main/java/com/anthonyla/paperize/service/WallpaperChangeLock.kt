package com.anthonyla.paperize.service

import kotlinx.coroutines.sync.Mutex
import javax.inject.Inject
import javax.inject.Singleton

/** Held by manual and scheduled changes alike. */
@Singleton
class WallpaperChangeLock @Inject constructor() {
    val mutex = Mutex()
}

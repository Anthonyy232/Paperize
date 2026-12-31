package com.anthonyla.paperize.domain.model

enum class DarkMode {
    FOLLOW_SYSTEM,
    LIGHT,
    DARK,
}

data class AppSettings(
    val darkMode: DarkMode = DarkMode.FOLLOW_SYSTEM,
    val dynamicTheming: Boolean = false,
    val animate: Boolean = true,
    val firstLaunch: Boolean = true,
    val lastSeenVersionCode: Int = 0,
)

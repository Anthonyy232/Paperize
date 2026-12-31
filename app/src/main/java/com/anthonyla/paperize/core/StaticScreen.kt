package com.anthonyla.paperize.core

enum class StaticScreen(val screenType: ScreenType) {
    HOME(ScreenType.HOME),
    LOCK(ScreenType.LOCK),
}

val ScreenType.staticScreens: List<StaticScreen>
    get() =
        when (this) {
            ScreenType.HOME -> listOf(StaticScreen.HOME)
            ScreenType.LOCK -> listOf(StaticScreen.LOCK)
            ScreenType.BOTH -> StaticScreen.entries
            ScreenType.LIVE -> emptyList()
        }

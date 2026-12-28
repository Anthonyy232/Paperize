package com.anthonyla.paperize.core

enum class ScreenType {
    HOME,
    LOCK,
    BOTH,
    LIVE;

    companion object {
        fun fromString(value: String?): ScreenType? = entries.find { it.name.equals(value, ignoreCase = true) }
    }
}

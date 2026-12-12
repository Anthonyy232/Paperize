package com.anthonyla.paperize.presentation.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

internal fun Context.startFirstAvailable(vararg intents: Intent) {
    for (intent in intents) {
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            continue
        }
    }
}

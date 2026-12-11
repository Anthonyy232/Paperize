package com.anthonyla.paperize.presentation.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

@Composable
fun rememberIgnoringBatteryOptimizations(): Boolean {
    val context = LocalContext.current
    val powerManager = context.getSystemService(PowerManager::class.java)
    var ignoring by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        ignoring = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }
    return ignoring
}

fun requestIgnoreBatteryOptimizations(context: Context) {
    val requests = listOf(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    )
    for (request in requests) {
        try {
            context.startActivity(request)
            return
        } catch (_: ActivityNotFoundException) {}
    }
}

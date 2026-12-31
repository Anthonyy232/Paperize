package com.anthonyla.paperize.presentation.screens.settings

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.core.net.toUri
import com.anthonyla.paperize.BuildConfig
import com.anthonyla.paperize.R
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.presentation.common.startFirstAvailable
import com.anthonyla.paperize.presentation.common.theme.AppSpacing

@Composable
internal fun WhatsNewOnUpdate(settings: AppSettings, onSeen: () -> Unit) {
    if (settings.firstLaunch || settings.lastSeenVersionCode >= BuildConfig.VERSION_CODE) return

    var dismissed by rememberSaveable { mutableStateOf(false) }
    if (!dismissed) {
        WhatsNewSheet(
            onDismiss = {
                dismissed = true
                onSeen()
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WhatsNewSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(AppSpacing.large),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.medium),
        ) {
            Text(
                text = stringResource(R.string.whats_new_title, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            ReleaseSection(stringResource(R.string.release_new), stringResource(R.string.highlights_new))
            ReleaseSection(stringResource(R.string.release_improved), stringResource(R.string.highlights_improved))
            ReleaseSection(stringResource(R.string.release_fixed), stringResource(R.string.highlights_fixed))
            TextButton(
                onClick = {
                    val history = "https://github.com/Anthonyy232/Paperize/releases".toUri()
                    context.startFirstAvailable(Intent(Intent.ACTION_VIEW, history))
                }
            ) {
                Text(stringResource(R.string.release_history))
            }
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.got_it))
            }
        }
    }
}

@Composable
private fun ReleaseSection(title: String, changes: String) {
    if (changes.isBlank()) return

    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        changes.lines().forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}

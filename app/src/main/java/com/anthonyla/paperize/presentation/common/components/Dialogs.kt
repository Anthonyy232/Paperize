package com.anthonyla.paperize.presentation.common.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.anthonyla.paperize.R
import com.anthonyla.paperize.presentation.common.theme.AppSpacing

@Composable
fun AddAlbumDialog(
    onAddSubfolders: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    errorMessage: String?,
    isSaving: Boolean,
) {
    var albumName by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(stringResource(R.string.add_album)) },
        text = {
            Column {
                Text(stringResource(R.string.enter_the_name_of_the_album))
                Spacer(modifier = Modifier.height(AppSpacing.small))
                OutlinedTextField(
                    value = albumName,
                    enabled = !isSaving,
                    onValueChange = { albumName = it },
                    label = { Text(stringResource(R.string.album_name)) },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText =
                        if (errorMessage != null) {
                            { Text(errorMessage, color = MaterialTheme.colorScheme.error) }
                        } else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onAddSubfolders, enabled = !isSaving) {
                    Text(stringResource(R.string.add_folder))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(albumName.trim()) },
                enabled = !isSaving && albumName.isNotBlank(),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = stringResource(R.string.confirm),
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

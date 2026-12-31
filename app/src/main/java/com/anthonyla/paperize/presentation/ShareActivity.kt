package com.anthonyla.paperize.presentation

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.IntentCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.data.source.SharedImages
import com.anthonyla.paperize.data.source.importAuthority
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.presentation.common.ImportProgress
import com.anthonyla.paperize.presentation.common.components.ImportProgressDialog
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.presentation.screens.wallpaper.components.AlbumSelectionBottomSheet
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sources = intent.sharedImageUris(importAuthority)
        if (sources.isEmpty()) {
            importFailed()
            return
        }
        setContent {
            val model = hiltViewModel<ShareViewModel>()
            val settings by model.settings.collectAsStateWithLifecycle(AppSettings())
            PaperizeTheme(darkMode = settings.darkMode, dynamicTheming = settings.dynamicTheming) {
                when {
                    model.result != null ->
                        LaunchedEffect(Unit) {
                            if (model.result?.isFailure == true) importFailed() else finish()
                        }
                    model.progress is ImportProgress.Active ->
                        ImportProgressDialog(model.progress) {
                            model.cancelImport()
                            finish()
                        }
                    else ->
                        ShareAlbumPicker(
                            albums = model.albums,
                            onSelect = { model.importInto(it, sources) },
                            onDismiss = ::finish,
                        )
                }
            }
        }
    }

    private fun importFailed() {
        Toast.makeText(this, R.string.import_failed, Toast.LENGTH_LONG).show()
        finish()
    }
}

@Composable
internal fun ShareAlbumPicker(
    albums: Flow<List<AlbumSummary>>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val loaded = albums.collectAsStateWithLifecycle(null).value ?: return
    AlbumSelectionBottomSheet(
        albums = loaded,
        selectedAlbumId = null,
        emptyMessage = stringResource(R.string.share_no_albums_hint),
        onAlbumSelect = { onSelect(it.id) },
        onDismiss = onDismiss,
    )
}

@HiltViewModel
class ShareViewModel
@Inject
constructor(
    repository: AlbumRepository,
    settingsRepository: SettingsRepository,
    private val images: SharedImages,
) : ViewModel() {
    val albums = repository.getAlbumSummariesFlow()
    val settings = settingsRepository.getAppSettingsFlow()
    var progress by mutableStateOf<ImportProgress>(ImportProgress.Idle)
        private set

    var result by mutableStateOf<Result<Unit>?>(null)
        private set

    private var importJob: Job? = null

    fun importInto(albumId: String, sources: List<Uri>) {
        if (importJob != null) return
        progress = ImportProgress.Saving(0, sources.size)
        importJob = viewModelScope.launch {
            result = runCatchingCancellable {
                images.importInto(albumId, sources) { progress = ImportProgress.Saving(it, sources.size) }
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
    }
}

internal fun Intent.sharedImageUris(importAuthority: String): List<Uri> {
    if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return emptyList()
    if (type?.startsWith("image/") != true) return emptyList()
    return try {
        val streams =
            when {
                !hasExtra(Intent.EXTRA_STREAM) -> {
                    val clip = clipData ?: return emptyList()
                    List(clip.itemCount) { clip.getItemAt(it).uri ?: return emptyList() }
                }
                action == Intent.ACTION_SEND ->
                    listOfNotNull(IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java))
                else -> IntentCompat.getParcelableArrayListExtra(this, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            }
        if (action == Intent.ACTION_SEND && streams.size != 1) return emptyList()
        for (uri in streams) {
            val authority = uri.authority?.substringAfterLast('@')
            if (
                uri.scheme != ContentResolver.SCHEME_CONTENT ||
                    authority.isNullOrBlank() ||
                    authority == importAuthority
            )
                return emptyList()
        }
        streams.distinct()
    } catch (_: RuntimeException) {
        emptyList()
    }
}

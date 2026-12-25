package com.metrolist.music.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.constants.AdaptiveScaleMaxKey
import com.metrolist.music.constants.AutoOpenPhotoFrameKey
import com.metrolist.music.constants.LyricsS2tEnabledKey
import com.metrolist.music.mic.WirelessMicController
import com.metrolist.music.photo.FramePhotoQrCode
import com.metrolist.music.photo.FramePhotoReceiver
import com.metrolist.music.playback.audio.VocalReductionController
import com.metrolist.music.ui.component.FRAME_UI_SCALE_DEFAULT
import com.metrolist.music.ui.component.normalizeAdaptiveScaleMax
import com.metrolist.music.ui.component.uiScaleLabel
import com.metrolist.music.ui.screens.frameErrorMessage
import com.metrolist.music.utils.rememberPreference

private enum class TvFrameSettingsPage { LOCAL, TRANSFER, MIC, DISPLAY }

@Composable
internal fun TvPhotoFrameSettingsPanel(
    viewModel: TvPhotoFrameViewModel,
    onDismiss: () -> Unit,
    onBrowsePhotos: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val source by viewModel.source.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val displayError by viewModel.displayError.collectAsStateWithLifecycle()
    val transfer by viewModel.transfer.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val localSources = remember(state.sources) {
        state.sources.filterNot { FramePhotoReceiver.isImportedUri(context, it.uri) }
    }
    val localPhotoCount = remember(state.photos) {
        state.photos.count { !FramePhotoReceiver.isImportedUri(context, it.uri) }
    }
    val importedCount = remember(state.sources) {
        state.sources.count { FramePhotoReceiver.isImportedUri(context, it.uri) }
    }
    var page by rememberSaveable { mutableStateOf(TvFrameSettingsPage.LOCAL) }
    var confirmClearLocal by rememberSaveable { mutableStateOf(false) }
    var confirmClearImported by rememberSaveable { mutableStateOf(false) }
    val (savedUiScaleMax, onUiScaleMaxChange) = rememberPreference(
        AdaptiveScaleMaxKey,
        defaultValue = FRAME_UI_SCALE_DEFAULT,
    )
    val (autoOpenPhotoFrame, onAutoOpenPhotoFrameChange) = rememberPreference(
        AutoOpenPhotoFrameKey,
        defaultValue = false,
    )
    val (lyricsS2tEnabled, onLyricsS2tEnabledChange) = rememberPreference(
        LyricsS2tEnabledKey,
        defaultValue = true,
    )
    val vocalReduction by VocalReductionController.enabled.collectAsStateWithLifecycle()
    val isMonoInput by VocalReductionController.monoInput.collectAsStateWithLifecycle()
    val wirelessMicHost = if (page == TvFrameSettingsPage.MIC) {
        WirelessMicController.hostState.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val isCasting = LocalPlayerConnection.current?.service?.castConnectionHandler?.isCasting?.collectAsStateWithLifecycle()?.value == true
    val vocalDescription = when {
        isCasting -> tvLocalizedString(R.string.photo_frame_vocal_reduction_cast_hint, R.string.photo_frame_vocal_reduction_cast_hint_zh_tw)
        isMonoInput -> tvLocalizedString(R.string.photo_frame_vocal_reduction_mono_hint, R.string.photo_frame_vocal_reduction_mono_hint_zh_tw)
        else -> tvLocalizedString(R.string.photo_frame_vocal_reduction_desc, R.string.photo_frame_vocal_reduction_desc_zh_tw)
    }
    val uiScaleMax = normalizeAdaptiveScaleMax(savedUiScaleMax)
    val firstTabFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { firstTabFocus.requestFocus() }
    }
    LaunchedEffect(source) {
        if (page != TvFrameSettingsPage.DISPLAY && page != TvFrameSettingsPage.MIC) {
            page = if (source == TvPhotoFrameViewModel.Source.TRANSFER) TvFrameSettingsPage.TRANSFER
                else TvFrameSettingsPage.LOCAL
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.9f).fillMaxHeight(0.9f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(tvLocalizedString(R.string.tv_photo_frame_title, R.string.tv_photo_frame_title_zh_tw),
                        style = MaterialTheme.typography.headlineSmall)
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(56.dp).tvFrameFocus(),
                    ) { Icon(painterResource(R.drawable.close), stringResource(R.string.photo_frame_done)) }
                }
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    Column(
                        Modifier.width(220.dp).padding(start = 20.dp, end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsPageButton(
                            tvLocalizedString(R.string.tv_photo_local_title, R.string.tv_photo_local_title_zh_tw),
                            R.drawable.insert_photo,
                            page == TvFrameSettingsPage.LOCAL,
                            Modifier.focusRequester(firstTabFocus),
                        ) {
                            page = TvFrameSettingsPage.LOCAL
                        }
                        SettingsPageButton(tvLocalizedString(R.string.tv_photo_pair_title, R.string.tv_photo_pair_title_zh_tw),
                            R.drawable.upload, page == TvFrameSettingsPage.TRANSFER) {
                            page = TvFrameSettingsPage.TRANSFER
                        }
                        SettingsPageButton(
                            tvLocalizedString(R.string.wireless_mic_title, R.string.wireless_mic_title_zh_tw),
                            R.drawable.mic,
                            page == TvFrameSettingsPage.MIC,
                        ) {
                            page = TvFrameSettingsPage.MIC
                        }
                        SettingsPageButton(stringResource(R.string.photo_frame_display),
                            R.drawable.settings, page == TvFrameSettingsPage.DISPLAY) { page = TvFrameSettingsPage.DISPLAY }
                    }
                    LazyColumn(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 24.dp, bottom = 24.dp),
                    ) {
                        when (page) {
                            TvFrameSettingsPage.LOCAL -> {
                                item {
                                    Text(stringResource(R.string.photo_frame_sources, localPhotoCount), style = MaterialTheme.typography.titleLarge)
                                }
                                item {
                                    Button(onClick = onBrowsePhotos, enabled = state.initialized && !busy,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).tvFrameFocus()) {
                                        Text(stringResource(R.string.photo_browser_browse_device))
                                    }
                                }
                                item {
                                    Button(onClick = {
                                        viewModel.selectSource(TvPhotoFrameViewModel.Source.LOCAL)
                                        onDismiss()
                                    }, enabled = localSources.isNotEmpty(),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).tvFrameFocus()) {
                                        Text(tvLocalizedString(R.string.tv_photo_play_local, R.string.tv_photo_play_local_zh_tw))
                                    }
                                }
                                item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        OutlinedButton(onClick = viewModel::rescan, enabled = localSources.isNotEmpty() && !busy,
                                            modifier = Modifier.weight(1f).heightIn(min = 56.dp).tvFrameFocus()) {
                                            Text(stringResource(R.string.photo_frame_rescan))
                                        }
                                        val canClearLocal = localSources.isNotEmpty() && !busy
                                        OutlinedButton(
                                            onClick = { confirmClearLocal = true },
                                            enabled = canClearLocal,
                                            shape = TvFrameButtonShape,
                                            modifier = Modifier.weight(1f).heightIn(min = 56.dp).tvFrameFocus(),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                            border = BorderStroke(
                                                1.dp,
                                                if (canClearLocal) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                            ),
                                        ) {
                                            Text(stringResource(R.string.photo_frame_clear))
                                        }
                                    }
                                }
                                if (localSources.isEmpty()) item { Text(stringResource(R.string.photo_frame_empty)) }
                                items(localSources, key = { it.uri }) { source ->
                                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(source.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                        IconButton(onClick = { viewModel.removeSource(source.uri) }, enabled = !busy,
                                            modifier = Modifier.size(56.dp).tvFrameFocus()) {
                                            Icon(painterResource(R.drawable.close), stringResource(R.string.photo_frame_remove, source.name))
                                        }
                                    }
                                }
                            }
                            TvFrameSettingsPage.TRANSFER -> {
                                item {
                                    if (transfer.url != null) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            FramePhotoQrCode(
                                                transfer.url!!,
                                                tvLocalizedString(
                                                    R.string.tv_photo_pair_qr_hint,
                                                    R.string.tv_photo_pair_qr_hint_zh_tw,
                                                ),
                                            )
                                            Text(
                                                tvLocalizedString(
                                                    R.string.tv_photo_pair_address,
                                                    R.string.tv_photo_pair_address_zh_tw,
                                                    transfer.url!!,
                                                ),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    } else Text(tvLocalizedString(
                                        if (transfer.error) R.string.tv_photo_pair_error else R.string.tv_photo_pair_waiting,
                                        if (transfer.error) R.string.tv_photo_pair_error_zh_tw else R.string.tv_photo_pair_waiting_zh_tw,
                                    ))
                                }
                                item { Text(tvLocalizedString(R.string.tv_photo_pair_hint, R.string.tv_photo_pair_hint_zh_tw)) }
                                item { Text(tvLocalizedString(R.string.tv_photo_pair_received, R.string.tv_photo_pair_received_zh_tw,
                                    transfer.count)) }
                                item { Text(tvLocalizedString(R.string.tv_photo_pair_stored, R.string.tv_photo_pair_stored_zh_tw,
                                    importedCount)) }
                                item {
                                    Button(onClick = {
                                        viewModel.selectSource(TvPhotoFrameViewModel.Source.TRANSFER)
                                        onDismiss()
                                    }, enabled = importedCount > 0,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).tvFrameFocus()) {
                                        Text(tvLocalizedString(R.string.tv_photo_pair_play, R.string.tv_photo_pair_play_zh_tw))
                                    }
                                }
                                item {
                                    val canClearImported = importedCount > 0
                                    OutlinedButton(
                                        onClick = { confirmClearImported = true },
                                        enabled = canClearImported,
                                        shape = TvFrameButtonShape,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).tvFrameFocus(),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                        border = BorderStroke(
                                            1.dp,
                                            if (canClearImported) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                        ),
                                    ) {
                                        Text(tvLocalizedString(R.string.tv_photo_pair_clear, R.string.tv_photo_pair_clear_zh_tw))
                                    }
                                }
                            }
                            TvFrameSettingsPage.MIC -> {
                                wirelessMicHost?.let { tvWirelessMicHostItems(it) }
                            }
                            TvFrameSettingsPage.DISPLAY -> {
                                item { Text(stringResource(R.string.photo_frame_interval), style = MaterialTheme.typography.titleMedium) }
                                item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(5, 10, 15, 30, 60).forEach { seconds ->
                                            OutlinedButton(
                                                onClick = {
                                                    viewModel.updateSettings(state.settings.copy(intervalSeconds = seconds))
                                                },
                                                enabled = !busy,
                                                shape = TvFrameButtonShape,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).tvFrameFocus(),
                                                border = BorderStroke(
                                                    if (seconds == state.settings.intervalSeconds) 3.dp else 1.dp,
                                                    if (seconds == state.settings.intervalSeconds) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                ),
                                            ) {
                                                Text(stringResource(R.string.photo_frame_seconds, seconds), maxLines = 1)
                                            }
                                        }
                                    }
                                }
                                item { Text(tvLocalizedString(R.string.ui_scale_max, R.string.ui_scale_max_zh_tw), style = MaterialTheme.typography.titleMedium) }
                                item {
                                    Text(tvLocalizedString(R.string.ui_scale_max_desc, R.string.ui_scale_max_desc_zh_tw), style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(1f, 1.5f, 2f, 2.5f, 3f).forEach { value ->
                                            OutlinedButton(
                                                onClick = { onUiScaleMaxChange(value) },
                                                enabled = !busy,
                                                shape = TvFrameButtonShape,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).tvFrameFocus(),
                                                border = BorderStroke(
                                                    if (value == uiScaleMax) 3.dp else 1.dp,
                                                    if (value == uiScaleMax) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                ),
                                            ) {
                                                Text(uiScaleLabel(value), maxLines = 1)
                                            }
                                        }
                                    }
                                }
                                item {
                                    Text(tvLocalizedString(R.string.ui_scale_summary_auto, R.string.ui_scale_summary_auto_zh_tw, uiScaleLabel(uiScaleMax)),
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                }
                                item { SettingsToggle(stringResource(R.string.photo_frame_fill), state.settings.crop, !busy) {
                                    viewModel.updateSettings(state.settings.copy(crop = !state.settings.crop))
                                } }
                                item { SettingsToggle(stringResource(R.string.photo_frame_clock), state.settings.showClock, !busy) {
                                    viewModel.updateSettings(state.settings.copy(showClock = !state.settings.showClock))
                                } }
                                item { SettingsToggle(stringResource(R.string.photo_frame_song_info), state.settings.showSongInfo, !busy) {
                                    viewModel.updateSettings(state.settings.copy(showSongInfo = !state.settings.showSongInfo))
                                } }
                                item { SettingsToggle(stringResource(R.string.photo_frame_lyrics), state.settings.showLyrics, !busy) {
                                    viewModel.updateSettings(state.settings.copy(showLyrics = !state.settings.showLyrics))
                                } }
                                item { SettingsToggle(tvLocalizedString(R.string.photo_frame_s2t, R.string.photo_frame_s2t_zh_tw), lyricsS2tEnabled, !busy) {
                                    onLyricsS2tEnabledChange(!lyricsS2tEnabled)
                                } }
                                item {
                                    SettingsToggle(
                                        label = tvLocalizedString(R.string.photo_frame_vocal_reduction, R.string.photo_frame_vocal_reduction_zh_tw),
                                        selected = vocalReduction,
                                        enabled = !isCasting,
                                        description = vocalDescription,
                                    ) {
                                        VocalReductionController.toggle()
                                    }
                                }
                                item { SettingsToggle(stringResource(R.string.auto_open_photo_frame_on_launch), autoOpenPhotoFrame, true) {
                                    onAutoOpenPhotoFrameChange(!autoOpenPhotoFrame)
                                } }
                            }
                        }
                        val visibleError = displayError
                        if (visibleError != null) item {
                            Text(stringResource(frameErrorMessage(visibleError)), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    if (confirmClearLocal) {
        ConfirmClearDialog(stringResource(R.string.photo_frame_clear),
            stringResource(R.string.photo_frame_clear_confirm),
            onDismiss = { confirmClearLocal = false },
            onConfirm = { confirmClearLocal = false; viewModel.clearLocal() })
    }
    if (confirmClearImported) {
        ConfirmClearDialog(tvLocalizedString(R.string.tv_photo_pair_clear, R.string.tv_photo_pair_clear_zh_tw),
            tvLocalizedString(R.string.tv_photo_pair_clear_confirm, R.string.tv_photo_pair_clear_confirm_zh_tw),
            onDismiss = { confirmClearImported = false },
            onConfirm = { confirmClearImported = false; viewModel.clearImported() })
    }
}

@Composable
private fun SettingsPageButton(
    label: String,
    icon: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        shape = TvFrameButtonShape,
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp).tvFrameFocus(),
        border = BorderStroke(
            if (selected) 3.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp))
        Text(label, Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun SettingsToggle(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    description: String? = null,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = TvFrameButtonShape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).tvFrameFocus(),
        border = BorderStroke(
            if (selected) 3.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label)
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = selected,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
private fun ConfirmClearDialog(title: String, message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { cancelFocus.requestFocus() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = TvFrameButtonShape,
                modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(title)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = TvFrameButtonShape,
                modifier = Modifier.heightIn(min = 48.dp).focusRequester(cancelFocus).tvFrameFocus(),
            ) {
                Text(stringResource(R.string.photo_frame_cancel))
            }
        },
    )
}

internal val TvFrameButtonShape: Shape = RoundedCornerShape(12.dp)

internal fun Modifier.tvFrameFocus(): Modifier = tvFocusRing(shape = TvFrameButtonShape)

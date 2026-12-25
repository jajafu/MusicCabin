package com.metrolist.music.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.constants.LyricsS2tEnabledKey
import com.metrolist.music.mic.WirelessMicController
import com.metrolist.music.photo.FrameCatalogState
import com.metrolist.music.photo.FrameError
import com.metrolist.music.photo.FrameSettings
import com.metrolist.music.photo.FramePhotoQrCode
import com.metrolist.music.photo.FramePhotoReceiver
import com.metrolist.music.playback.audio.VocalReductionController
import com.metrolist.music.ui.component.Material3SettingsGroup
import com.metrolist.music.ui.component.Material3SettingsItem
import com.metrolist.music.utils.rememberPreference
import com.metrolist.music.viewmodels.PhotoFrameViewModel
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoFrameSettingsPanel(
    state: FrameCatalogState,
    busy: Boolean,
    error: FrameError?,
    transfer: PhotoFrameViewModel.TransferState,
    onDismiss: () -> Unit,
    onBrowsePhotos: () -> Unit,
    onRescan: () -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onClearReceived: () -> Unit,
    onCancelScan: () -> Unit,
    onSettings: (FrameSettings) -> Unit,
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var confirmClearReceived by rememberSaveable { mutableStateOf(false) }
    var transferOpen by rememberSaveable { mutableStateOf(false) }
    var wirelessMicOpen by rememberSaveable { mutableStateOf(false) }
    val wirelessMicCount = rememberWirelessMicActiveCount()
    val context = LocalContext.current
    val localSources = remember(state.sources, context) {
        state.sources.filterNot { FramePhotoReceiver.isImportedUri(context, it.uri) }
    }
    val receivedCount = state.sources.size - localSources.size
    val localPhotoCount = remember(state.photos, context) {
        state.photos.count { !FramePhotoReceiver.isImportedUri(context, it.uri) }
    }
    val enabled = state.initialized && !busy
    val compactHeight = LocalConfiguration.current.screenHeightDp < 500
    val copiedLabel = frameTransferString(R.string.frame_transfer_copied, R.string.frame_transfer_copied_zh_tw)
    val tapCopyLabel = frameTransferString(R.string.frame_transfer_tap_copy, R.string.frame_transfer_tap_copy_zh_tw)
    val (lyricsS2tEnabled, onLyricsS2tEnabledChange) = rememberPreference(LyricsS2tEnabledKey, defaultValue = true)
    val vocalReduction by VocalReductionController.enabled.collectAsStateWithLifecycle()
    val isMonoInput by VocalReductionController.monoInput.collectAsStateWithLifecycle()
    val isCasting = LocalPlayerConnection.current?.service?.castConnectionHandler?.isCasting?.collectAsStateWithLifecycle()?.value == true
    val vocalDescription = when {
        isCasting -> frameTransferString(R.string.photo_frame_vocal_reduction_cast_hint, R.string.photo_frame_vocal_reduction_cast_hint_zh_tw)
        isMonoInput -> frameTransferString(R.string.photo_frame_vocal_reduction_mono_hint, R.string.photo_frame_vocal_reduction_mono_hint_zh_tw)
        else -> frameTransferString(R.string.photo_frame_vocal_reduction_desc, R.string.photo_frame_vocal_reduction_desc_zh_tw)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.photo_frame),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(R.drawable.close), stringResource(R.string.close))
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            item {
                Text(
                    frameTransferString(R.string.frame_transfer_intro, R.string.frame_transfer_intro_zh_tw),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = onBrowsePhotos,
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.photo_browser_browse_device))
                    }
                    if (state.sources.isEmpty()) {
                        Text(
                            stringResource(R.string.photo_frame_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                Button(
                    onClick = { wirelessMicOpen = !wirelessMicOpen },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    val micTitle = micLocalizedString(R.string.wireless_mic_title, R.string.wireless_mic_title_zh_tw)
                    val micSummary = if (wirelessMicCount >= 0) {
                        if (wirelessMicCount == 0) {
                            micLocalizedString(R.string.wireless_mic_overlay_waiting, R.string.wireless_mic_overlay_waiting_zh_tw)
                        } else {
                            micLocalizedString(R.string.wireless_mic_overlay_active, R.string.wireless_mic_overlay_active_zh_tw, wirelessMicCount)
                        }
                    } else null
                    Icon(painterResource(R.drawable.mic), contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (micSummary != null) "$micTitle · $micSummary" else micTitle)
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        painterResource(if (wirelessMicOpen) R.drawable.expand_less else R.drawable.expand_more),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (wirelessMicOpen) {
                item {
                    val wirelessMicHost by WirelessMicController.hostState.collectAsStateWithLifecycle()
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        WirelessMicHostSection(hostState = wirelessMicHost, compact = true)
                    }
                }
            }
            item {
                Button(
                    onClick = { transferOpen = !transferOpen },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(frameTransferString(R.string.tv_photo_pair_title, R.string.tv_photo_pair_title_zh_tw))
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        painterResource(if (transferOpen) R.drawable.expand_less else R.drawable.expand_more),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (transferOpen) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(frameTransferString(R.string.frame_transfer_hint, R.string.frame_transfer_hint_zh_tw))
                        if (transfer.url != null) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                FramePhotoQrCode(transfer.url,
                                    frameTransferString(R.string.frame_transfer_qr_hint, R.string.frame_transfer_qr_hint_zh_tw))
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClickLabel = tapCopyLabel) {
                                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("MusicCabin", transfer.url))
                                        Toast.makeText(context, copiedLabel, Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    frameTransferString(R.string.tv_photo_pair_address, R.string.tv_photo_pair_address_zh_tw, transfer.url),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    tapCopyLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else Text(frameTransferString(
                            if (transfer.error) R.string.frame_transfer_error else R.string.tv_photo_pair_waiting,
                            if (transfer.error) R.string.frame_transfer_error_zh_tw else R.string.tv_photo_pair_waiting_zh_tw,
                        ))
                        Text(frameTransferString(R.string.tv_photo_pair_received, R.string.tv_photo_pair_received_zh_tw,
                            transfer.count))
                        Text(frameTransferString(R.string.frame_transfer_stored, R.string.frame_transfer_stored_zh_tw,
                            receivedCount))
                        val canClearReceived = enabled && receivedCount > 0
                        OutlinedButton(
                            onClick = { confirmClearReceived = true },
                            enabled = canClearReceived,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            border = BorderStroke(
                                1.dp,
                                if (canClearReceived) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(frameTransferString(R.string.tv_photo_pair_clear, R.string.tv_photo_pair_clear_zh_tw))
                        }
                    }
                }
            }
            if (busy) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.photo_frame_scanning, state.scanCount))
                    OutlinedButton(onClick = onCancelScan, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.photo_frame_cancel))
                    }
                }
            }
            if (error != null) item {
                Text(stringResource(frameErrorMessage(error)), color = MaterialTheme.colorScheme.error)
            }
            item {
                Material3SettingsGroup(
                    title = stringResource(R.string.photo_frame_display),
                    items = listOf(
                        Material3SettingsItem(
                            title = {
                                FrameIntervalSlider(
                                    intervalSeconds = state.settings.intervalSeconds,
                                    enabled = enabled,
                                ) { intervalSeconds ->
                                    onSettings(state.settings.copy(intervalSeconds = intervalSeconds))
                                }
                            },
                            enabled = enabled,
                        ),
                        Material3SettingsItem(
                            title = { Text(stringResource(R.string.photo_frame_fill)) },
                            description = { Text(stringResource(R.string.photo_frame_fill_desc)) },
                            enabled = enabled,
                            onClick = { onSettings(state.settings.copy(crop = !state.settings.crop)) },
                            trailingContent = {
                                FrameSettingSwitch(R.string.photo_frame_fill, state.settings.crop, enabled) { onSettings(state.settings.copy(crop = it)) }
                            },
                        ),
                        Material3SettingsItem(
                            title = { Text(stringResource(R.string.photo_frame_clock)) },
                            enabled = enabled,
                            onClick = { onSettings(state.settings.copy(showClock = !state.settings.showClock)) },
                            trailingContent = {
                                FrameSettingSwitch(R.string.photo_frame_clock, state.settings.showClock, enabled) { onSettings(state.settings.copy(showClock = it)) }
                            },
                        ),
                        Material3SettingsItem(
                            title = { Text(stringResource(R.string.photo_frame_song_info)) },
                            enabled = enabled,
                            onClick = { onSettings(state.settings.copy(showSongInfo = !state.settings.showSongInfo)) },
                            trailingContent = {
                                FrameSettingSwitch(R.string.photo_frame_song_info, state.settings.showSongInfo, enabled) { onSettings(state.settings.copy(showSongInfo = it)) }
                            },
                        ),
                        Material3SettingsItem(
                            title = { Text(stringResource(R.string.photo_frame_lyrics)) },
                            enabled = enabled,
                            onClick = { onSettings(state.settings.copy(showLyrics = !state.settings.showLyrics)) },
                            trailingContent = {
                                FrameSettingSwitch(R.string.photo_frame_lyrics, state.settings.showLyrics, enabled) { onSettings(state.settings.copy(showLyrics = it)) }
                            },
                        ),
                        Material3SettingsItem(
                            title = { Text(frameTransferString(R.string.photo_frame_s2t, R.string.photo_frame_s2t_zh_tw)) },
                            enabled = enabled && state.settings.showLyrics,
                            onClick = { onLyricsS2tEnabledChange(!lyricsS2tEnabled) },
                            trailingContent = {
                                FrameSettingSwitch(
                                    frameTransferString(R.string.photo_frame_s2t, R.string.photo_frame_s2t_zh_tw),
                                    lyricsS2tEnabled,
                                    enabled && state.settings.showLyrics,
                                ) { onLyricsS2tEnabledChange(it) }
                            },
                        ),
                        Material3SettingsItem(
                            title = { Text(frameTransferString(R.string.photo_frame_vocal_reduction, R.string.photo_frame_vocal_reduction_zh_tw)) },
                            description = { Text(vocalDescription) },
                            enabled = !isCasting,
                            onClick = { VocalReductionController.toggle() },
                            trailingContent = {
                                FrameSettingSwitch(
                                    frameTransferString(R.string.photo_frame_vocal_reduction, R.string.photo_frame_vocal_reduction_zh_tw),
                                    vocalReduction,
                                    !isCasting,
                                ) { VocalReductionController.setEnabled(it) }
                            },
                        ),
                    ),
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(frameTransferString(R.string.frame_transfer_local_count, R.string.frame_transfer_local_count_zh_tw,
                        localPhotoCount), style = MaterialTheme.typography.titleMedium)
                    val canClearAll = enabled && state.sources.isNotEmpty()
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = onRescan, enabled = enabled && localSources.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.photo_frame_rescan))
                        }
                        OutlinedButton(
                            onClick = { confirmClear = true },
                            enabled = canClearAll,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            border = BorderStroke(
                                1.dp,
                                if (canClearAll) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(frameTransferString(R.string.frame_transfer_clear_all, R.string.frame_transfer_clear_all_zh_tw))
                        }
                    }
                }
            }
            items(localSources, key = { "${it.type}:${it.uri}" }) { source ->
                ListItem(
                    headlineContent = { Text(source.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { onRemove(source.uri) }, enabled = enabled) {
                                Icon(painterResource(R.drawable.close), stringResource(R.string.photo_frame_remove, source.name))
                            }
                        }
                    },
                )
            }
            }
            if (!compactHeight) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).heightIn(min = 56.dp),
                ) {
                    Icon(painterResource(R.drawable.check), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.photo_frame_done))
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(frameTransferString(R.string.frame_transfer_clear_all, R.string.frame_transfer_clear_all_zh_tw)) },
            text = { Text(frameTransferString(R.string.frame_transfer_clear_all_confirm,
                R.string.frame_transfer_clear_all_confirm_zh_tw)) },
            confirmButton = {
                Button(
                    onClick = { confirmClear = false; onClear() },
                    enabled = enabled,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(frameTransferString(R.string.frame_transfer_clear_all, R.string.frame_transfer_clear_all_zh_tw))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { confirmClear = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.photo_frame_cancel))
                }
            },
        )
    }
    if (confirmClearReceived) {
        AlertDialog(
            onDismissRequest = { confirmClearReceived = false },
            title = { Text(frameTransferString(R.string.tv_photo_pair_clear, R.string.tv_photo_pair_clear_zh_tw)) },
            text = { Text(frameTransferString(R.string.frame_transfer_clear_confirm, R.string.frame_transfer_clear_confirm_zh_tw)) },
            confirmButton = {
                Button(
                    onClick = { confirmClearReceived = false; onClearReceived() },
                    enabled = enabled,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(frameTransferString(R.string.tv_photo_pair_clear, R.string.tv_photo_pair_clear_zh_tw))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { confirmClearReceived = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.photo_frame_cancel))
                }
            },
        )
    }
}

@Composable
private fun frameTransferString(english: Int, chinese: Int, vararg args: Any): String {
    val locale = LocalConfiguration.current.locales[0].language
    return stringResource(if (locale == "zh") chinese else english, *args)
}

@Composable
private fun FrameIntervalSlider(
    intervalSeconds: Int,
    enabled: Boolean,
    onIntervalChange: (Int) -> Unit,
) {
    val initialIndex = FrameIntervals.indexOf(intervalSeconds).coerceAtLeast(0)
    var sliderPosition by rememberSaveable(intervalSeconds) { mutableFloatStateOf(initialIndex.toFloat()) }
    val selectedIndex = sliderPosition.roundToInt().coerceIn(FrameIntervals.indices)
    val selectedInterval = FrameIntervals[selectedIndex]
    val label = stringResource(R.string.photo_frame_interval)
    val valueLabel = stringResource(R.string.photo_frame_seconds, selectedInterval)

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            value = sliderPosition,
            onValueChange = { next ->
                sliderPosition = next
                val nextInterval = FrameIntervals[next.roundToInt().coerceIn(FrameIntervals.indices)]
                if (nextInterval != intervalSeconds) onIntervalChange(nextInterval)
            },
            onValueChangeFinished = {
                if (selectedInterval != intervalSeconds) onIntervalChange(selectedInterval)
            },
            valueRange = 0f..FrameIntervals.lastIndex.toFloat(),
            steps = FrameIntervals.size - 2,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                stateDescription = valueLabel
            },
        )
    }
}

@Composable
private fun FrameSettingSwitch(label: Int, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    FrameSettingSwitch(stringResource(label), checked, enabled, onCheckedChange)
}

@Composable
private fun FrameSettingSwitch(description: String, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(checked, onCheckedChange, Modifier.semantics { contentDescription = description }, enabled = enabled)
}

private val FrameIntervals = listOf(5, 10, 15, 30, 60)

internal fun frameErrorMessage(error: FrameError): Int = when (error) {
    FrameError.STORAGE -> R.string.photo_frame_storage_error
    FrameError.PERMISSION -> R.string.photo_frame_permission
    FrameError.UNREADABLE -> R.string.photo_frame_unreadable
    FrameError.INVALID_IMAGE -> R.string.photo_frame_invalid_image
    FrameError.MANIFEST -> R.string.photo_frame_manifest_error
}

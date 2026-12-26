/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.music.R
import com.metrolist.music.mic.WirelessMicConstants
import com.metrolist.music.mic.WirelessMicController
import com.metrolist.music.mic.WirelessMicHostEngine
import com.metrolist.music.mic.WirelessMicHostState
import com.metrolist.music.mic.WirelessMicKtvEffect
import com.metrolist.music.mic.WirelessMicVocalPreset
import com.metrolist.music.photo.FramePhotoQrCode
import com.metrolist.music.ui.screens.MicLevelBar
import com.metrolist.music.ui.screens.ktvEffectLabel
import com.metrolist.music.ui.screens.micLocalizedError
import com.metrolist.music.ui.screens.vocalPresetDescription
import com.metrolist.music.ui.screens.vocalPresetLabel
import kotlin.math.roundToInt

/**
 * D-pad friendly Wireless Microphone host controls shared by both
 * [TvPhotoFrameSettingsPanel] and [TvScreen].
 */
internal fun LazyListScope.tvWirelessMicHostItems(
    hostState: WirelessMicHostState,
) {
    item(key = "tv_mic_header") {
        val context = LocalContext.current
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = tvLocalizedString(R.string.wireless_mic_host_desc, R.string.wireless_mic_host_desc_zh_tw),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    if (hostState.running) WirelessMicController.stopHost(context)
                    else WirelessMicController.startHost(context)
                },
                shape = TvFrameButtonShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).tvFrameFocus(),
            ) {
                Icon(
                    painterResource(if (hostState.running) R.drawable.mic_off else R.drawable.mic),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (hostState.running) {
                        tvLocalizedString(R.string.wireless_mic_stop, R.string.wireless_mic_stop_zh_tw)
                    } else {
                        tvLocalizedString(R.string.wireless_mic_host_toggle, R.string.wireless_mic_host_toggle_zh_tw)
                    },
                )
            }
        }
    }

    if (hostState.errorCode != null || !hostState.error.isNullOrBlank()) {
        item(key = "tv_mic_error") {
            val errorText = micLocalizedError(hostState.errorCode, hostState.error)
            if (!errorText.isNullOrBlank()) {
                Text(
                    text = errorText,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }

    if (!hostState.running) return

    item(key = "tv_mic_qr_code") {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                hostState.qrUrl?.let { url ->
                    FramePhotoQrCode(
                        url = url,
                        description = tvLocalizedString(R.string.wireless_mic_qr_hint, R.string.wireless_mic_qr_hint_zh_tw),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = tvLocalizedString(R.string.wireless_mic_pairing_code, R.string.wireless_mic_pairing_code_zh_tw),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = hostState.pairingCode.chunked(3).joinToString(" "),
                        style = MaterialTheme.typography.displaySmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    hostState.hostAddress?.let { addr ->
                        Text(
                            text = tvLocalizedString(R.string.wireless_mic_address, R.string.wireless_mic_address_zh_tw, addr),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (hostState.outputBufferMs > 0f) {
                        val rateLabel = if (hostState.outputSampleRate % 1000 == 0) {
                            "${hostState.outputSampleRate / 1000}"
                        } else {
                            "%.1f".format(hostState.outputSampleRate / 1000f)
                        }
                        val diagText = if (hostState.outputLowLatencyActive) {
                            tvLocalizedString(
                                R.string.wireless_mic_audio_path_low_latency,
                                R.string.wireless_mic_audio_path_low_latency_zh_tw,
                                rateLabel,
                                hostState.outputBufferMs.roundToInt(),
                            )
                        } else {
                            tvLocalizedString(
                                R.string.wireless_mic_audio_path_standard,
                                R.string.wireless_mic_audio_path_standard_zh_tw,
                                rateLabel,
                                hostState.outputBufferMs.roundToInt(),
                            )
                        }
                        Text(
                            text = diagText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (hostState.outputLowLatencyActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    if (hostState.outputBluetoothActive) {
                        Text(
                            text = tvLocalizedString(
                                R.string.wireless_mic_bt_latency_warning,
                                R.string.wireless_mic_bt_latency_warning_zh_tw,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    OutlinedButton(
                        onClick = { WirelessMicController.rotatePairingCode() },
                        shape = TvFrameButtonShape,
                        modifier = Modifier.heightIn(min = 52.dp).tvFrameFocus(),
                    ) {
                        Text(tvLocalizedString(R.string.wireless_mic_rotate_code, R.string.wireless_mic_rotate_code_zh_tw))
                    }
                }
            }
        }
    }

    item(key = "tv_mic_controls") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = tvLocalizedString(
                        R.string.wireless_mic_master_volume,
                        R.string.wireless_mic_master_volume_zh_tw,
                        (hostState.masterVolume * 100f).roundToInt(),
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        val next = ((hostState.masterVolume * 10f).roundToInt() - 1).coerceAtLeast(0) / 10f
                        WirelessMicController.setHostMasterVolume(next)
                    },
                    shape = TvFrameButtonShape,
                    modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                ) {
                    Text("-10%")
                }
                OutlinedButton(
                    onClick = {
                        val maxTenths = (WirelessMicHostEngine.MAX_MASTER_VOLUME * 10f).roundToInt()
                        val next = ((hostState.masterVolume * 10f).roundToInt() + 1).coerceAtMost(maxTenths) / 10f
                        WirelessMicController.setHostMasterVolume(next)
                    },
                    shape = TvFrameButtonShape,
                    modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                ) {
                    Text("+10%")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = tvLocalizedString(
                        R.string.wireless_mic_music_volume,
                        R.string.wireless_mic_music_volume_zh_tw,
                        (hostState.musicVolume * 100f).roundToInt(),
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        val minTenths = (WirelessMicHostState.MIN_MUSIC_VOLUME * 10f).roundToInt()
                        val next = ((hostState.musicVolume * 10f).roundToInt() - 1).coerceAtLeast(minTenths) / 10f
                        WirelessMicController.setHostMusicVolume(next)
                    },
                    shape = TvFrameButtonShape,
                    modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                ) {
                    Text("-10%")
                }
                OutlinedButton(
                    onClick = {
                        val next = ((hostState.musicVolume * 10f).roundToInt() + 1).coerceAtMost(10) / 10f
                        WirelessMicController.setHostMusicVolume(next)
                    },
                    shape = TvFrameButtonShape,
                    modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                ) {
                    Text("+10%")
                }
            }
            Text(
                text = tvLocalizedString(
                    R.string.wireless_mic_vocal_preset,
                    R.string.wireless_mic_vocal_preset_zh_tw,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            listOf(
                listOf(WirelessMicVocalPreset.NATURAL, WirelessMicVocalPreset.STUDIO),
                listOf(WirelessMicVocalPreset.WARM_MAGNETIC, WirelessMicVocalPreset.BRIGHT_CLEAR),
            ).forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowPresets.forEach { preset ->
                        val selected = hostState.vocalPreset == preset
                        OutlinedButton(
                            onClick = { WirelessMicController.setHostVocalPreset(preset) },
                            shape = TvFrameButtonShape,
                            border = BorderStroke(
                                if (selected) 2.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).tvFrameFocus(),
                        ) {
                            Text(
                                text = vocalPresetLabel(preset),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Text(
                text = vocalPresetDescription(hostState.vocalPreset),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = tvLocalizedString(
                    R.string.wireless_mic_ktv_effect,
                    R.string.wireless_mic_ktv_effect_zh_tw,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            listOf(
                listOf(WirelessMicKtvEffect.OFF, WirelessMicKtvEffect.STUDIO),
                listOf(WirelessMicKtvEffect.WARM_PLATE, WirelessMicKtvEffect.KTV_ROOM),
                listOf(WirelessMicKtvEffect.CLASSIC_ECHO, WirelessMicKtvEffect.CONCERT_HALL),
            ).forEach { rowEffects ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowEffects.forEach { effect ->
                        val selected = hostState.ktvEffect == effect
                        OutlinedButton(
                            onClick = { WirelessMicController.setHostKtvEffect(effect) },
                            shape = TvFrameButtonShape,
                            border = BorderStroke(
                                if (selected) 2.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).tvFrameFocus(),
                        ) {
                            Text(
                                text = ktvEffectLabel(effect),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (hostState.ktvEffect != WirelessMicKtvEffect.OFF) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = tvLocalizedString(
                            R.string.wireless_mic_ktv_intensity,
                            R.string.wireless_mic_ktv_intensity_zh_tw,
                            (hostState.ktvIntensity * 100f).roundToInt(),
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            val next = ((hostState.ktvIntensity * 10f).roundToInt() - 1).coerceAtLeast(0) / 10f
                            WirelessMicController.setHostKtvIntensity(next)
                        },
                        shape = TvFrameButtonShape,
                        modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                    ) {
                        Text("-10%")
                    }
                    OutlinedButton(
                        onClick = {
                            val next = ((hostState.ktvIntensity * 10f).roundToInt() + 1).coerceAtMost(10) / 10f
                            WirelessMicController.setHostKtvIntensity(next)
                        },
                        shape = TvFrameButtonShape,
                        modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                    ) {
                        Text("+10%")
                    }
                }
            }
            OutlinedButton(
                onClick = { WirelessMicController.setHostFeedbackGuard(!hostState.feedbackGuardEnabled) },
                shape = TvFrameButtonShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).tvFrameFocus(),
                border = BorderStroke(
                    if (hostState.feedbackGuardEnabled) 2.dp else 1.dp,
                    if (hostState.feedbackGuardEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                ),
            ) {
                val stateWord = if (hostState.feedbackGuardEnabled) "ON" else "OFF"
                val suffix = if (hostState.feedbackNotchCount > 0) " (${hostState.feedbackNotchCount})" else ""
                Text("${tvLocalizedString(R.string.wireless_mic_feedback_guard, R.string.wireless_mic_feedback_guard_zh_tw)}: $stateWord$suffix")
            }
            OutlinedButton(
                onClick = { WirelessMicController.setHostFrequencyShift(!hostState.frequencyShiftEnabled) },
                shape = TvFrameButtonShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).tvFrameFocus(),
                border = BorderStroke(
                    if (hostState.frequencyShiftEnabled) 2.dp else 1.dp,
                    if (hostState.frequencyShiftEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                ),
            ) {
                val stateWord = if (hostState.frequencyShiftEnabled) "ON" else "OFF"
                Text("${tvLocalizedString(R.string.wireless_mic_freq_shift, R.string.wireless_mic_freq_shift_zh_tw)}: $stateWord")
            }
            OutlinedButton(
                onClick = { WirelessMicController.setHostNoiseGate(!hostState.noiseGateEnabled) },
                shape = TvFrameButtonShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).tvFrameFocus(),
                border = BorderStroke(
                    if (hostState.noiseGateEnabled) 2.dp else 1.dp,
                    if (hostState.noiseGateEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                ),
            ) {
                val stateWord = if (hostState.noiseGateEnabled) "ON" else "OFF"
                Text("${tvLocalizedString(R.string.wireless_mic_noise_gate, R.string.wireless_mic_noise_gate_zh_tw)}: $stateWord")
            }
            Text(
                text = tvLocalizedString(R.string.wireless_mic_feedback_tip, R.string.wireless_mic_feedback_tip_zh_tw),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    item(key = "tv_mic_singers_header") {
        Text(
            text = tvLocalizedString(
                R.string.wireless_mic_connected_count,
                R.string.wireless_mic_connected_count_zh_tw,
                hostState.singers.size,
                WirelessMicConstants.MAX_SINGERS,
            ),
            style = MaterialTheme.typography.titleLarge,
        )
    }

    if (hostState.singers.isEmpty()) {
        item(key = "tv_mic_singers_empty") {
            Text(
                text = tvLocalizedString(R.string.wireless_mic_no_singers, R.string.wireless_mic_no_singers_zh_tw),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        items(hostState.singers, key = { it.token }) { singer ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            painterResource(if (singer.muted || singer.senderMuted) R.drawable.mic_off else R.drawable.mic),
                            contentDescription = null,
                            tint = if (singer.muted || singer.senderMuted) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(22.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            val titleText = if (singer.senderMuted && !singer.muted) {
                                "${singer.name} · ${tvLocalizedString(R.string.wireless_mic_muted, R.string.wireless_mic_muted_zh_tw)}"
                            } else {
                                singer.name
                            }
                            Text(titleText, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = tvLocalizedString(
                                    R.string.wireless_mic_metrics,
                                    R.string.wireless_mic_metrics_zh_tw,
                                    singer.latencyMs.roundToInt(),
                                    singer.jitterMs.roundToInt(),
                                    singer.lossPct,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (singer.weak) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { WirelessMicController.setSingerMuted(singer.token, !singer.muted) },
                            shape = TvFrameButtonShape,
                            modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                        ) {
                            Text(
                                if (singer.muted) {
                                    tvLocalizedString(R.string.wireless_mic_unmute, R.string.wireless_mic_unmute_zh_tw)
                                } else {
                                    tvLocalizedString(R.string.wireless_mic_mute, R.string.wireless_mic_mute_zh_tw)
                                },
                            )
                        }
                        OutlinedButton(
                            onClick = { WirelessMicController.kickSinger(singer.token) },
                            shape = TvFrameButtonShape,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.heightIn(min = 48.dp).tvFrameFocus(),
                        ) {
                            Text(tvLocalizedString(R.string.wireless_mic_kick, R.string.wireless_mic_kick_zh_tw))
                        }
                    }
                    MicLevelBar(levelDb = singer.levelDb)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = tvLocalizedString(
                                R.string.wireless_mic_singer_volume,
                                R.string.wireless_mic_singer_volume_zh_tw,
                                (singer.volume * 100f).roundToInt(),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                val next = ((singer.volume * 10f).roundToInt() - 1).coerceAtLeast(0) / 10f
                                WirelessMicController.setSingerVolume(singer.token, next)
                            },
                            shape = TvFrameButtonShape,
                            modifier = Modifier.heightIn(min = 44.dp).tvFrameFocus(),
                        ) {
                            Text("-10%")
                        }
                        OutlinedButton(
                            onClick = {
                                val maxTenths = (WirelessMicHostEngine.MAX_SINGER_VOLUME * 10f).roundToInt()
                                val next = ((singer.volume * 10f).roundToInt() + 1).coerceAtMost(maxTenths) / 10f
                                WirelessMicController.setSingerVolume(singer.token, next)
                            },
                            shape = TvFrameButtonShape,
                            modifier = Modifier.heightIn(min = 44.dp).tvFrameFocus(),
                        ) {
                            Text("+10%")
                        }
                    }
                }
            }
        }
    }
}

/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.R
import com.metrolist.music.mic.ConnectedSingerState
import com.metrolist.music.mic.DiscoveredMicHost
import com.metrolist.music.mic.WirelessMicClientEngine
import com.metrolist.music.mic.WirelessMicClientPhase
import com.metrolist.music.mic.WirelessMicClientState
import com.metrolist.music.mic.WirelessMicConstants
import com.metrolist.music.mic.WirelessMicController
import com.metrolist.music.mic.WirelessMicDiscovery
import com.metrolist.music.mic.WirelessMicError
import com.metrolist.music.mic.WirelessMicHostEngine
import com.metrolist.music.mic.WirelessMicHostState
import com.metrolist.music.mic.WirelessMicKtvEffect
import com.metrolist.music.mic.WirelessMicNetUtils
import com.metrolist.music.mic.WirelessMicVocalPreset
import com.metrolist.music.photo.FramePhotoQrCode
import com.metrolist.music.ui.component.IconButton
import com.metrolist.music.ui.component.InfoLabel
import com.metrolist.music.ui.utils.backToMain
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Dual-mode Wireless Microphone screen for phones, tablets, and Android car head units.
 *
 * - Tab 0 ("Use as mic"): Backseat passenger phone connects to a car head unit, phone, or TV.
 * - Tab 1 ("Receive mics"): Car head unit or phone acts as host receiver for up to 4 singers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WirelessMicScreen(
    navController: NavController,
    initialHost: String = "",
    initialCode: String = "",
    initialMode: String = "",
) {
    val hostState by WirelessMicController.hostState.collectAsStateWithLifecycle()
    val clientState by WirelessMicController.clientState.collectAsStateWithLifecycle()

    val defaultTab = remember(initialHost, initialCode, initialMode) {
        when {
            initialHost.isNotBlank() || initialCode.isNotBlank() -> 0
            initialMode.equals("host", ignoreCase = true) -> 1
            hostState.running -> 1
            else -> 0
        }
    }
    var selectedTab by rememberSaveable(defaultTab, initialHost, initialCode, initialMode) {
        mutableIntStateOf(defaultTab)
    }
    var hostAddress by rememberSaveable(initialHost) {
        mutableStateOf(initialHost.ifBlank { clientState.hostAddress })
    }
    var pairCode by rememberSaveable(initialCode) {
        mutableStateOf(initialCode.filter(Char::isDigit).take(6))
    }
    var singerName by rememberSaveable {
        mutableStateOf(clientState.singerName.ifBlank { Build.MODEL.orEmpty().ifBlank { "Phone" } })
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(micLocalizedString(R.string.wireless_mic_title, R.string.wireless_mic_title_zh_tw)) },
            navigationIcon = {
                IconButton(
                    onClick = navController::navigateUp,
                    onLongClick = navController::backToMain,
                ) {
                    Icon(
                        painterResource(R.drawable.arrow_back),
                        contentDescription = stringResource(R.string.back_button_desc),
                    )
                }
            },
        )
        PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text(micLocalizedString(R.string.wireless_mic_tab_sender, R.string.wireless_mic_tab_sender_zh_tw)) },
                icon = { Icon(painterResource(R.drawable.mic), contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text(micLocalizedString(R.string.wireless_mic_tab_host, R.string.wireless_mic_tab_host_zh_tw)) },
                icon = { Icon(painterResource(R.drawable.volume_up), contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .windowInsetsPadding(
                    LocalPlayerAwareWindowInsets.current.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (selectedTab == 0) {
                WirelessMicSenderSection(
                    clientState = clientState,
                    hostAddress = hostAddress,
                    onHostAddressChange = { hostAddress = it },
                    pairCode = pairCode,
                    onPairCodeChange = { pairCode = it },
                    singerName = singerName,
                    onSingerNameChange = { singerName = it },
                    selfHostAddress = if (hostState.running) hostState.hostAddress else null,
                )
            } else {
                WirelessMicHostSection(hostState = hostState)
            }
        }
    }
}

@Composable
private fun WirelessMicSenderSection(
    clientState: WirelessMicClientState,
    hostAddress: String,
    onHostAddressChange: (String) -> Unit,
    pairCode: String,
    onPairCodeChange: (String) -> Unit,
    singerName: String,
    onSingerNameChange: (String) -> Unit,
    selfHostAddress: String?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var nearbyHosts by remember { mutableStateOf<List<DiscoveredMicHost>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }
    val codeFocus = remember { FocusRequester() }

    val isActive = clientState.phase == WirelessMicClientPhase.LIVE ||
        clientState.phase == WirelessMicClientPhase.CONNECTING

    fun startScan() {
        if (scanning) return
        scanning = true
        scope.launch {
            try {
                val found = WirelessMicDiscovery.discover()
                nearbyHosts = if (selfHostAddress.isNullOrBlank()) {
                    found
                } else {
                    found.filterNot { it.host == selfHostAddress }
                }
            } finally {
                scanning = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!isActive) startScan()
    }

    fun launchConnection() {
        permissionDenied = false
        WirelessMicController.startClient(
            context = context,
            hostAddress = hostAddress,
            pairingCode = pairCode,
            singerName = singerName,
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            launchConnection()
        } else {
            permissionDenied = true
        }
    }

    fun requestConnect() {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            launchConnection()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    if (isActive) {
        val isConnecting = clientState.phase == WirelessMicClientPhase.CONNECTING
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painterResource(if (clientState.muted || clientState.mutedByHost) R.drawable.mic_off else R.drawable.mic),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = if (isConnecting) {
                            micLocalizedString(R.string.wireless_mic_connecting, R.string.wireless_mic_connecting_zh_tw)
                        } else {
                            micLocalizedString(
                                R.string.wireless_mic_live_badge,
                                R.string.wireless_mic_live_badge_zh_tw,
                                clientState.hostName.ifBlank { clientState.hostAddress },
                            )
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                if (clientState.mutedByHost) {
                    Text(
                        text = micLocalizedString(R.string.wireless_mic_muted_by_host, R.string.wireless_mic_muted_by_host_zh_tw),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                MicLevelBar(levelDb = clientState.levelDb)
                if (!isConnecting) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = micLocalizedString(
                                R.string.wireless_mic_metrics,
                                R.string.wireless_mic_metrics_zh_tw,
                                clientState.latencyMs.roundToInt(),
                                clientState.jitterMs.roundToInt(),
                                clientState.lossPct,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        if (clientState.weak) {
                            Text(
                                text = micLocalizedString(R.string.wireless_mic_weak_network, R.string.wireless_mic_weak_network_zh_tw),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = micLocalizedString(
                    R.string.wireless_mic_gain,
                    R.string.wireless_mic_gain_zh_tw,
                    (clientState.gain * 100f).roundToInt(),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = clientState.gain,
                onValueChange = { WirelessMicController.setClientGain(it) },
                valueRange = WirelessMicClientEngine.MIN_CLIENT_GAIN..WirelessMicClientEngine.MAX_CLIENT_GAIN,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(
                onClick = { WirelessMicController.toggleClientMute() },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
            ) {
                Icon(
                    painterResource(if (clientState.muted) R.drawable.mic else R.drawable.mic_off),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (clientState.muted) {
                        micLocalizedString(R.string.wireless_mic_unmute, R.string.wireless_mic_unmute_zh_tw)
                    } else {
                        micLocalizedString(R.string.wireless_mic_mute, R.string.wireless_mic_mute_zh_tw)
                    },
                )
            }
            Button(
                onClick = { WirelessMicController.stopClient(context) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
            ) {
                Text(micLocalizedString(R.string.wireless_mic_disconnect, R.string.wireless_mic_disconnect_zh_tw))
            }
        }
        InfoLabel(text = micLocalizedString(R.string.wireless_mic_feedback_tip, R.string.wireless_mic_feedback_tip_zh_tw))
        return
    }

    // Idle / Error form
    InfoLabel(text = micLocalizedString(R.string.wireless_mic_subtitle, R.string.wireless_mic_subtitle_zh_tw))

    // Nearby hosts section
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = micLocalizedString(R.string.wireless_mic_nearby_hosts, R.string.wireless_mic_nearby_hosts_zh_tw),
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedButton(
            onClick = ::startScan,
            enabled = !scanning,
        ) {
            if (scanning) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(micLocalizedString(R.string.wireless_mic_scan_hosts, R.string.wireless_mic_scan_hosts_zh_tw))
        }
    }

    if (nearbyHosts.isEmpty()) {
        Text(
            text = micLocalizedString(R.string.wireless_mic_no_hosts_found, R.string.wireless_mic_no_hosts_found_zh_tw),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            nearbyHosts.forEach { host ->
                val selected = hostAddress.trim() == host.host
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onHostAddressChange(host.host)
                            runCatching { codeFocus.requestFocus() }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(painterResource(R.drawable.volume_up), contentDescription = null, modifier = Modifier.size(20.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(host.name, style = MaterialTheme.typography.titleSmall)
                            Text(host.host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            text = "${host.singers}/${host.maxSingers}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }

    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

    val parsedHost = WirelessMicNetUtils.normalizeHostPort(hostAddress)
    val codeValid = pairCode.length == 6 && pairCode.all(Char::isDigit)

    OutlinedTextField(
        value = hostAddress,
        onValueChange = onHostAddressChange,
        label = { Text(micLocalizedString(R.string.wireless_mic_host_address_label, R.string.wireless_mic_host_address_label_zh_tw)) },
        placeholder = { Text("192.168.43.1:${WirelessMicConstants.CONTROL_PORT}") },
        singleLine = true,
        isError = hostAddress.isNotBlank() && parsedHost == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { runCatching { codeFocus.requestFocus() } }),
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
        value = pairCode,
        onValueChange = { onPairCodeChange(it.filter(Char::isDigit).take(6)) },
        label = { Text(micLocalizedString(R.string.wireless_mic_pairing_code, R.string.wireless_mic_pairing_code_zh_tw)) },
        singleLine = true,
        isError = pairCode.isNotEmpty() && !codeValid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (parsedHost != null && codeValid) requestConnect() }),
        modifier = Modifier.fillMaxWidth().focusRequester(codeFocus),
    )

    OutlinedTextField(
        value = singerName,
        onValueChange = { onSingerNameChange(it.take(24)) },
        label = { Text(micLocalizedString(R.string.wireless_mic_singer_name_label, R.string.wireless_mic_singer_name_label_zh_tw)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    Button(
        onClick = ::requestConnect,
        enabled = parsedHost != null && codeValid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Icon(painterResource(R.drawable.mic), contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(micLocalizedString(R.string.wireless_mic_connect, R.string.wireless_mic_connect_zh_tw))
    }

    val errorMsg = when {
        permissionDenied -> micLocalizedString(R.string.wireless_mic_permission_required, R.string.wireless_mic_permission_required_zh_tw)
        else -> micLocalizedError(clientState.errorCode, clientState.error)
    }
    if (errorMsg != null) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = errorMsg,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(14.dp),
            )
        }
    }
}

/**
 * Reusable Host Receiver controls embedded in both [WirelessMicScreen] and PhotoFrame settings panels.
 */
@Composable
internal fun WirelessMicHostSection(
    hostState: WirelessMicHostState,
    compact: Boolean = false,
) {
    val context = LocalContext.current
    val copiedLabel = micLocalizedString(R.string.frame_transfer_copied, R.string.frame_transfer_copied_zh_tw)
    val tapCopyLabel = micLocalizedString(R.string.frame_transfer_tap_copy, R.string.frame_transfer_tap_copy_zh_tw)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    if (hostState.running) WirelessMicController.stopHost(context)
                    else WirelessMicController.startHost(context)
                }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = micLocalizedString(R.string.wireless_mic_host_toggle, R.string.wireless_mic_host_toggle_zh_tw),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = micLocalizedString(R.string.wireless_mic_host_desc, R.string.wireless_mic_host_desc_zh_tw),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = hostState.running,
                onCheckedChange = { enabled ->
                    if (enabled) WirelessMicController.startHost(context)
                    else WirelessMicController.stopHost(context)
                },
            )
        }
    }

    val hostErrorMsg = micLocalizedError(hostState.errorCode, hostState.error)
    if (!hostErrorMsg.isNullOrBlank()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = hostErrorMsg,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(14.dp),
            )
        }
    }

    if (!hostState.running) return

    // Pairing info card with QR + 6-digit code
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            hostState.qrUrl?.let { url ->
                FramePhotoQrCode(
                    url = url,
                    description = micLocalizedString(R.string.wireless_mic_qr_hint, R.string.wireless_mic_qr_hint_zh_tw),
                )
            }
            Text(
                text = micLocalizedString(R.string.wireless_mic_qr_hint, R.string.wireless_mic_qr_hint_zh_tw),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = micLocalizedString(R.string.wireless_mic_pairing_code, R.string.wireless_mic_pairing_code_zh_tw),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = hostState.pairingCode.chunked(3).joinToString(" "),
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                OutlinedButton(onClick = { WirelessMicController.rotatePairingCode() }) {
                    Text(micLocalizedString(R.string.wireless_mic_rotate_code, R.string.wireless_mic_rotate_code_zh_tw))
                }
            }
            hostState.hostAddress?.let { addr ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = tapCopyLabel) {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText("MusicCabin Mic", addr))
                            Toast.makeText(context, copiedLabel, Toast.LENGTH_SHORT).show()
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = micLocalizedString(R.string.wireless_mic_address, R.string.wireless_mic_address_zh_tw, addr),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = tapCopyLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (hostState.outputBufferMs > 0f) {
                val rateLabel = if (hostState.outputSampleRate % 1000 == 0) {
                    "${hostState.outputSampleRate / 1000}"
                } else {
                    "%.1f".format(hostState.outputSampleRate / 1000f)
                }
                val diagText = if (hostState.outputLowLatencyActive) {
                    micLocalizedString(
                        R.string.wireless_mic_audio_path_low_latency,
                        R.string.wireless_mic_audio_path_low_latency_zh_tw,
                        rateLabel,
                        hostState.outputBufferMs.roundToInt(),
                    )
                } else {
                    micLocalizedString(
                        R.string.wireless_mic_audio_path_standard,
                        R.string.wireless_mic_audio_path_standard_zh_tw,
                        rateLabel,
                        hostState.outputBufferMs.roundToInt(),
                    )
                }
                Text(
                    text = diagText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hostState.outputLowLatencyActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (hostState.outputBluetoothActive) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = micLocalizedString(
                            R.string.wireless_mic_bt_latency_warning,
                            R.string.wireless_mic_bt_latency_warning_zh_tw,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }

    // Master volume + backing music balance + KTV echo + noise gate
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = micLocalizedString(
                R.string.wireless_mic_master_volume,
                R.string.wireless_mic_master_volume_zh_tw,
                (hostState.masterVolume * 100f).roundToInt(),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            value = hostState.masterVolume,
            onValueChange = { WirelessMicController.setHostMasterVolume(it) },
            valueRange = 0f..WirelessMicHostEngine.MAX_MASTER_VOLUME,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = micLocalizedString(
                R.string.wireless_mic_music_volume,
                R.string.wireless_mic_music_volume_zh_tw,
                (hostState.musicVolume * 100f).roundToInt(),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!compact) {
            Text(
                text = micLocalizedString(
                    R.string.wireless_mic_music_volume_hint,
                    R.string.wireless_mic_music_volume_hint_zh_tw,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = hostState.musicVolume,
            onValueChange = { WirelessMicController.setHostMusicVolume(it) },
            valueRange = WirelessMicHostState.MIN_MUSIC_VOLUME..WirelessMicHostState.MAX_MUSIC_VOLUME,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = micLocalizedString(
                R.string.wireless_mic_vocal_preset,
                R.string.wireless_mic_vocal_preset_zh_tw,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        val vocalPresetPairs = listOf(
            listOf(WirelessMicVocalPreset.NATURAL, WirelessMicVocalPreset.STUDIO),
            listOf(WirelessMicVocalPreset.WARM_MAGNETIC, WirelessMicVocalPreset.BRIGHT_CLEAR),
        )
        vocalPresetPairs.forEach { rowPresets ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowPresets.forEach { preset ->
                    FilterChip(
                        selected = hostState.vocalPreset == preset,
                        onClick = { WirelessMicController.setHostVocalPreset(preset) },
                        label = {
                            Text(
                                text = vocalPresetLabel(preset),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (!compact) {
            Text(
                text = vocalPresetDescription(hostState.vocalPreset),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = micLocalizedString(
                R.string.wireless_mic_ktv_effect,
                R.string.wireless_mic_ktv_effect_zh_tw,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        val effectPairs = listOf(
            listOf(WirelessMicKtvEffect.OFF, WirelessMicKtvEffect.STUDIO),
            listOf(WirelessMicKtvEffect.WARM_PLATE, WirelessMicKtvEffect.KTV_ROOM),
            listOf(WirelessMicKtvEffect.CLASSIC_ECHO, WirelessMicKtvEffect.CONCERT_HALL),
        )
        effectPairs.forEach { rowEffects ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowEffects.forEach { effect ->
                    FilterChip(
                        selected = hostState.ktvEffect == effect,
                        onClick = { WirelessMicController.setHostKtvEffect(effect) },
                        label = {
                            Text(
                                text = ktvEffectLabel(effect),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (hostState.ktvEffect != WirelessMicKtvEffect.OFF) {
            Text(
                text = micLocalizedString(
                    R.string.wireless_mic_ktv_intensity,
                    R.string.wireless_mic_ktv_intensity_zh_tw,
                    (hostState.ktvIntensity * 100f).roundToInt(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = hostState.ktvIntensity,
                onValueChange = { WirelessMicController.setHostKtvIntensity(it) },
                valueRange = 0f..1.0f,
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { WirelessMicController.setHostFeedbackGuard(!hostState.feedbackGuardEnabled) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = micLocalizedString(R.string.wireless_mic_feedback_guard, R.string.wireless_mic_feedback_guard_zh_tw),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (!compact) {
                Text(
                    text = micLocalizedString(R.string.wireless_mic_feedback_guard_desc, R.string.wireless_mic_feedback_guard_desc_zh_tw),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (hostState.feedbackActive || hostState.feedbackNotchCount > 0) {
                val statusText = if (hostState.feedbackGainDb <= -1f) {
                    micLocalizedString(
                        R.string.wireless_mic_feedback_active_cut,
                        R.string.wireless_mic_feedback_active_cut_zh_tw,
                        hostState.feedbackNotchCount,
                        hostState.feedbackGainDb.roundToInt(),
                    )
                } else {
                    micLocalizedString(
                        R.string.wireless_mic_feedback_active,
                        R.string.wireless_mic_feedback_active_zh_tw,
                        hostState.feedbackNotchCount,
                    )
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Switch(
            checked = hostState.feedbackGuardEnabled,
            onCheckedChange = { WirelessMicController.setHostFeedbackGuard(it) },
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { WirelessMicController.setHostFrequencyShift(!hostState.frequencyShiftEnabled) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = micLocalizedString(R.string.wireless_mic_freq_shift, R.string.wireless_mic_freq_shift_zh_tw),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (!compact) {
                Text(
                    text = micLocalizedString(R.string.wireless_mic_freq_shift_desc, R.string.wireless_mic_freq_shift_desc_zh_tw),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = hostState.frequencyShiftEnabled,
            onCheckedChange = { WirelessMicController.setHostFrequencyShift(it) },
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { WirelessMicController.setHostNoiseGate(!hostState.noiseGateEnabled) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = micLocalizedString(R.string.wireless_mic_noise_gate, R.string.wireless_mic_noise_gate_zh_tw),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (!compact) {
                Text(
                    text = micLocalizedString(R.string.wireless_mic_noise_gate_desc, R.string.wireless_mic_noise_gate_desc_zh_tw),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = hostState.noiseGateEnabled,
            onCheckedChange = { WirelessMicController.setHostNoiseGate(it) },
        )
    }

    InfoLabel(text = micLocalizedString(R.string.wireless_mic_feedback_tip, R.string.wireless_mic_feedback_tip_zh_tw))

    Text(
        text = micLocalizedString(
            R.string.wireless_mic_connected_count,
            R.string.wireless_mic_connected_count_zh_tw,
            hostState.singers.size,
            WirelessMicConstants.MAX_SINGERS,
        ),
        style = MaterialTheme.typography.titleMedium,
    )

    if (hostState.singers.isEmpty()) {
        Text(
            text = micLocalizedString(R.string.wireless_mic_no_singers, R.string.wireless_mic_no_singers_zh_tw),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            hostState.singers.forEach { singer ->
                ConnectedSingerCard(singer)
            }
        }
    }
}

@Composable
private fun ConnectedSingerCard(singer: ConnectedSingerState) {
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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painterResource(if (singer.muted || singer.senderMuted) R.drawable.mic_off else R.drawable.mic),
                    contentDescription = null,
                    tint = if (singer.muted || singer.senderMuted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(singer.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = micLocalizedString(
                            R.string.wireless_mic_metrics,
                            R.string.wireless_mic_metrics_zh_tw,
                            singer.latencyMs.roundToInt(),
                            singer.jitterMs.roundToInt(),
                            singer.lossPct,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (singer.weak) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            MicLevelBar(levelDb = singer.levelDb)
            Text(
                text = micLocalizedString(
                    R.string.wireless_mic_singer_volume,
                    R.string.wireless_mic_singer_volume_zh_tw,
                    (singer.volume * 100f).roundToInt(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = singer.volume,
                onValueChange = { WirelessMicController.setSingerVolume(singer.token, it) },
                valueRange = 0f..WirelessMicHostEngine.MAX_SINGER_VOLUME,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { WirelessMicController.setSingerMuted(singer.token, !singer.muted) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (singer.muted) {
                            micLocalizedString(R.string.wireless_mic_unmute, R.string.wireless_mic_unmute_zh_tw)
                        } else {
                            micLocalizedString(R.string.wireless_mic_mute, R.string.wireless_mic_mute_zh_tw)
                        },
                    )
                }
                OutlinedButton(
                    onClick = { WirelessMicController.kickSinger(singer.token) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(micLocalizedString(R.string.wireless_mic_kick, R.string.wireless_mic_kick_zh_tw))
                }
            }
        }
    }
}

@Composable
internal fun MicLevelBar(levelDb: Float, modifier: Modifier = Modifier) {
    val progress = ((levelDb + 60f) / 60f).coerceIn(0f, 1f)
    LinearProgressIndicator(
        progress = { progress },
        modifier = modifier.fillMaxWidth().height(8.dp),
    )
}

/**
 * Returns `-1` when wireless mic host is stopped, or the connected singer count (`0..N`)
 * when running, avoiding 5 Hz recompositions from live audio level / telemetry updates.
 */
@Composable
internal fun rememberWirelessMicActiveCount(): Int {
    val flow = remember {
        WirelessMicController.hostState
            .map { if (it.running) it.singers.size else -1 }
            .distinctUntilChanged()
    }
    val initial = remember {
        val st = WirelessMicController.hostState.value
        if (st.running) st.singers.size else -1
    }
    return flow.collectAsStateWithLifecycle(initialValue = initial).value
}

@Composable
internal fun vocalPresetLabel(preset: WirelessMicVocalPreset): String = when (preset) {
    WirelessMicVocalPreset.NATURAL -> micLocalizedString(R.string.wireless_mic_vocal_preset_natural, R.string.wireless_mic_vocal_preset_natural_zh_tw)
    WirelessMicVocalPreset.STUDIO -> micLocalizedString(R.string.wireless_mic_vocal_preset_studio, R.string.wireless_mic_vocal_preset_studio_zh_tw)
    WirelessMicVocalPreset.WARM_MAGNETIC -> micLocalizedString(R.string.wireless_mic_vocal_preset_warm, R.string.wireless_mic_vocal_preset_warm_zh_tw)
    WirelessMicVocalPreset.BRIGHT_CLEAR -> micLocalizedString(R.string.wireless_mic_vocal_preset_bright, R.string.wireless_mic_vocal_preset_bright_zh_tw)
}

@Composable
internal fun vocalPresetDescription(preset: WirelessMicVocalPreset): String = when (preset) {
    WirelessMicVocalPreset.NATURAL -> micLocalizedString(R.string.wireless_mic_vocal_preset_natural_desc, R.string.wireless_mic_vocal_preset_natural_desc_zh_tw)
    WirelessMicVocalPreset.STUDIO -> micLocalizedString(R.string.wireless_mic_vocal_preset_studio_desc, R.string.wireless_mic_vocal_preset_studio_desc_zh_tw)
    WirelessMicVocalPreset.WARM_MAGNETIC -> micLocalizedString(R.string.wireless_mic_vocal_preset_warm_desc, R.string.wireless_mic_vocal_preset_warm_desc_zh_tw)
    WirelessMicVocalPreset.BRIGHT_CLEAR -> micLocalizedString(R.string.wireless_mic_vocal_preset_bright_desc, R.string.wireless_mic_vocal_preset_bright_desc_zh_tw)
}

@Composable
internal fun ktvEffectLabel(effect: WirelessMicKtvEffect): String = when (effect) {
    WirelessMicKtvEffect.OFF -> micLocalizedString(R.string.wireless_mic_ktv_effect_off, R.string.wireless_mic_ktv_effect_off_zh_tw)
    WirelessMicKtvEffect.STUDIO -> micLocalizedString(R.string.wireless_mic_ktv_effect_studio, R.string.wireless_mic_ktv_effect_studio_zh_tw)
    WirelessMicKtvEffect.WARM_PLATE -> micLocalizedString(R.string.wireless_mic_ktv_effect_plate, R.string.wireless_mic_ktv_effect_plate_zh_tw)
    WirelessMicKtvEffect.KTV_ROOM -> micLocalizedString(R.string.wireless_mic_ktv_effect_room, R.string.wireless_mic_ktv_effect_room_zh_tw)
    WirelessMicKtvEffect.CLASSIC_ECHO -> micLocalizedString(R.string.wireless_mic_ktv_effect_echo, R.string.wireless_mic_ktv_effect_echo_zh_tw)
    WirelessMicKtvEffect.CONCERT_HALL -> micLocalizedString(R.string.wireless_mic_ktv_effect_hall, R.string.wireless_mic_ktv_effect_hall_zh_tw)
}

@Composable
internal fun micLocalizedString(english: Int, chinese: Int, vararg args: Any): String {
    val id = if (LocalConfiguration.current.locales[0]?.language == "zh") chinese else english
    return if (args.isEmpty()) stringResource(id) else stringResource(id, *args)
}

@Composable
internal fun micLocalizedError(errorCode: WirelessMicError?, fallback: String?): String? {
    return when (errorCode) {
        WirelessMicError.INVALID_HOST -> micLocalizedString(R.string.wireless_mic_error_invalid_host, R.string.wireless_mic_error_invalid_host_zh_tw)
        WirelessMicError.WRONG_PAIRING_CODE -> micLocalizedString(R.string.wireless_mic_error_wrong_code, R.string.wireless_mic_error_wrong_code_zh_tw)
        WirelessMicError.HOST_FULL -> micLocalizedString(R.string.wireless_mic_error_host_full, R.string.wireless_mic_error_host_full_zh_tw)
        WirelessMicError.TOO_MANY_ATTEMPTS -> micLocalizedString(R.string.wireless_mic_error_too_many_attempts, R.string.wireless_mic_error_too_many_attempts_zh_tw)
        WirelessMicError.CANNOT_REACH_HOST -> micLocalizedString(R.string.wireless_mic_error_cannot_reach, R.string.wireless_mic_error_cannot_reach_zh_tw)
        WirelessMicError.CONNECTION_FAILED -> micLocalizedString(R.string.wireless_mic_error_connection_failed, R.string.wireless_mic_error_connection_failed_zh_tw)
        WirelessMicError.MIC_UNAVAILABLE -> micLocalizedString(R.string.wireless_mic_error_mic_unavailable, R.string.wireless_mic_error_mic_unavailable_zh_tw)
        WirelessMicError.UDP_FAILED -> micLocalizedString(R.string.wireless_mic_error_udp_failed, R.string.wireless_mic_error_udp_failed_zh_tw)
        WirelessMicError.CANNOT_RESOLVE_HOST -> micLocalizedString(R.string.wireless_mic_error_cannot_resolve, R.string.wireless_mic_error_cannot_resolve_zh_tw)
        WirelessMicError.DISCONNECTED_BY_HOST -> micLocalizedString(R.string.wireless_mic_error_disconnected_by_host, R.string.wireless_mic_error_disconnected_by_host_zh_tw)
        WirelessMicError.HOST_TIMEOUT -> micLocalizedString(R.string.wireless_mic_error_host_timeout, R.string.wireless_mic_error_host_timeout_zh_tw)
        WirelessMicError.PERMISSION_REQUIRED -> micLocalizedString(R.string.wireless_mic_permission_required, R.string.wireless_mic_permission_required_zh_tw)
        WirelessMicError.NO_LAN -> micLocalizedString(R.string.wireless_mic_no_lan, R.string.wireless_mic_no_lan_zh_tw)
        WirelessMicError.START_FAILED -> micLocalizedString(R.string.wireless_mic_error_start_failed, R.string.wireless_mic_error_start_failed_zh_tw)
        null -> fallback?.takeIf { it.isNotBlank() }
    }
}

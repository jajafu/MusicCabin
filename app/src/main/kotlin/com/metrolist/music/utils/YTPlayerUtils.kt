/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.utils

import android.net.ConnectivityManager
import android.net.Uri
import androidx.media3.common.PlaybackException
import com.metrolist.innertube.NewPipeExtractor
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.YouTubeClient
import com.metrolist.innertube.models.YouTubeClient.Companion.WEB_REMIX
import com.metrolist.innertube.models.response.PlayerResponse
import com.metrolist.innertube.strategy.ContentAwareFallbackStrategy
import com.metrolist.innertube.strategy.ContentHints
import com.metrolist.music.constants.AudioQuality
import com.metrolist.music.constants.MusicVideoQuality
import com.metrolist.music.utils.YTPlayerUtils.MAIN_CLIENT
import com.metrolist.music.utils.YTPlayerUtils.validateStatus
import com.metrolist.music.utils.cipher.CipherDeobfuscator
import com.metrolist.music.utils.cipher.FunctionNameExtractor
import com.metrolist.music.utils.cipher.PlayerJsFetcher
import com.metrolist.music.utils.potoken.PoTokenGenerator
import com.metrolist.music.utils.potoken.PoTokenResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import timber.log.Timber

object YTPlayerUtils {
    private const val logTag = "YTPlayerUtils"
    private const val TAG = "YTPlayerUtils"

    private val httpClient = OkHttpClient.Builder()
        .proxy(YouTube.proxy)
        .build()

    private val poTokenGenerator = PoTokenGenerator()

    // Track videoIds whose WEB_REMIX stream URL 403'd on the ExoPlayer GET, so the next resolution
    // falls through to the fallback clients instead of skipping HEAD validation and looping.
    private val webRemixFailedIds = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
    )

    fun markWebRemixFailed(videoId: String) {
        webRemixFailedIds.add(videoId)
    }

    /**
     * Cleared when the cipher recovers (player config refreshed after a stream rejection): the
     * prior WEB_REMIX failures were caused by the stale cipher, so let resolution try WEB_REMIX
     * again instead of staying pinned to a lower fallback client for the rest of the process.
     */
    fun clearWebRemixFailures() {
        webRemixFailedIds.clear()
    }

    // Tracks clients whose stream was cut mid-play (EOF) for a given video, so the next resolution
    // skips them and falls through to the next fallback client (see StreamClientFailureTracker).
    private val streamClientFailures = StreamClientFailureTracker()

    fun markStreamClientFailed(videoId: String, clientName: String) {
        streamClientFailures.markFailed(videoId, clientName)
    }

    // Fire-and-forget scope for the cipher config self-heal triggered when a cipher client fails
    // stream validation during resolution. Only WEB_REMIX skips HEAD validation (so its bad URL
    // 403s on ExoPlayer and hits MusicService's handler); WEB_CREATOR / TVHTML5 / WEB are validated
    // here and never reach ExoPlayer, so without this trigger a WEB_REMIX-disabled user would never
    // self-heal a stale/wrong cipher config. Kept off the resolution coroutine so the (network)
    // refresh never blocks falling through to the next client.
    private val cipherRefreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val MAIN_CLIENT: YouTubeClient = WEB_REMIX
    private val fallbackStrategy = ContentAwareFallbackStrategy()

    /** Client names disabled by the user in Settings → Stream sources. Updated reactively by MusicService. */
    @Volatile
    var disabledStreamClients: Set<String> = emptySet()

    // A stable video id used only to warm the local BotGuard token generator; the token is
    // discarded. PoToken generation is a local WebView computation (no YouTube /player call), so
    // this triggers no network request to YouTube for the video itself.
    private const val POTOKEN_WARMUP_VIDEO_ID = "jNQXAC9IVRw"

    /**
     * Best-effort warm-up of the PoToken/BotGuard generator (BotGuard cold-start is ~2–5s) so the
     * first real playback skips it. Requires a session (visitorData); the caller should gate this on
     * visitorData being ready. The cipher WebView warm-up is separate (CipherDeobfuscator.prewarm)
     * since it needs no session. Failure is swallowed; playback falls back to lazy init unchanged.
     */
    suspend fun prewarmPoToken() {
        val sessionId = YouTube.visitorData ?: return
        if (!MAIN_CLIENT.useWebPoTokens) return
        runCatching {
            withContext(Dispatchers.IO) {
                poTokenGenerator.getWebClientPoToken(POTOKEN_WARMUP_VIDEO_ID, sessionId)
            }
        }.onFailure { Timber.tag(TAG).w(it, "PoToken prewarm skipped: ${it.message}") }
    }

    data class PlaybackData(
        val audioConfig: PlayerResponse.PlayerConfig.AudioConfig?,
        val videoDetails: PlayerResponse.VideoDetails?,
        val playbackTracking: PlayerResponse.PlaybackTracking?,
        val format: PlayerResponse.StreamingData.Format,
        val streamUrl: String,
        val streamExpiresInSeconds: Int,
        val streamClient: String = "unknown",
        val videoFormat: PlayerResponse.StreamingData.Format? = null,
        val videoStreamUrl: String? = null,
        val availableVideoQualities: List<MusicVideoQuality> = emptyList(),
    )

    data class VideoStreamData(
        val format: PlayerResponse.StreamingData.Format,
        val streamUrl: String,
        val streamExpiresInSeconds: Int,
        val streamClient: String = "unknown",
        val audioPlaybackData: PlaybackData? = null,
        val availableVideoQualities: List<MusicVideoQuality> = emptyList(),
    )
    /**
     * Custom player response intended to use for playback.
     * Metadata like audioConfig and videoDetails are from [MAIN_CLIENT].
     * Metadata and stream formats may come from different clients.
     *
     * When [requestedVideoQuality] is non-null, an adaptive video-only stream is also resolved
     * from the same player response when available so MV playback can use [MergingMediaSource]
     * without an extra `/player` round-trip.
     */
    suspend fun playerResponseForPlayback(
        videoId: String,
        playlistId: String? = null,
        audioQuality: AudioQuality,
        connectivityManager: ConnectivityManager,
        contentHints: ContentHints = ContentHints(),
        requestedVideoQuality: MusicVideoQuality? = null,
    ): Result<PlaybackData> = runCatching {
        Timber.tag(TAG).d("=== PLAYER RESPONSE FOR PLAYBACK ===")
        Timber.tag(TAG).d("videoId: $videoId")
        Timber.tag(TAG).d("playlistId: $playlistId")
        Timber.tag(TAG).d("audioQuality: $audioQuality")

        // Check if this is an uploaded/privately owned track
        val isUploadedTrack = contentHints.isUploaded == true ||
            playlistId == "MLPT" || playlistId?.contains("MLPT") == true
        Timber.tag(TAG).d("Content type detection (preliminary):")
        Timber.tag(TAG).d("  isUploadedTrack (from playlistId): $isUploadedTrack")

        val isLoggedIn = YouTube.cookie != null
        Timber.tag(TAG).d("Authentication status: ${if (isLoggedIn) "LOGGED_IN" else "ANONYMOUS"}")

        // Get signature timestamp (same as before for normal content)
        val signatureTimestamp = getSignatureTimestampOrNull(videoId)
        Timber.tag(logTag).d("Signature timestamp: ${signatureTimestamp.timestamp}")

        // Generate PoToken
        var poToken: PoTokenResult? = null
        val sessionId = YouTube.visitorData
        if (MAIN_CLIENT.useWebPoTokens && sessionId != null) {
            Timber.tag(logTag).d("Generating PoToken for WEB_REMIX with sessionId")
            try {
                poToken = poTokenGenerator.getWebClientPoToken(videoId, sessionId)
                if (poToken != null) {
                    Timber.tag(logTag).d("PoToken generated successfully")
                }
            } catch (e: Exception) {
                Timber.tag(logTag).e(e, "PoToken generation failed: ${e.message}")
            }
        }

        // Try WEB_REMIX with signature timestamp and poToken (same as before)
        Timber.tag(logTag).d("Attempting to get player response using MAIN_CLIENT: ${MAIN_CLIENT.clientName}")
        val mainPlayerResponse = YouTube
            .player(videoId, playlistId, MAIN_CLIENT, signatureTimestamp.timestamp, poToken?.playerRequestPoToken)
            .onFailure { Timber.tag(logTag).w(it, "Metadata client failed; continuing with playback fallbacks") }
            .getOrNull()

        // Debug uploaded track response
        if (isUploadedTrack || playlistId?.contains("MLPT") == true) {
            println("[PLAYBACK_DEBUG] Main player response status: ${mainPlayerResponse?.playabilityStatus?.status}")
            println("[PLAYBACK_DEBUG] Playability reason: ${mainPlayerResponse?.playabilityStatus?.reason}")
            println("[PLAYBACK_DEBUG] Video details: title=${mainPlayerResponse?.videoDetails?.title}, videoId=${mainPlayerResponse?.videoDetails?.videoId}")
            println("[PLAYBACK_DEBUG] Streaming data null? ${mainPlayerResponse?.streamingData == null}")
            println("[PLAYBACK_DEBUG] Adaptive formats count: ${mainPlayerResponse?.streamingData?.adaptiveFormats?.size ?: 0}")
        }

        // Check if WEB_REMIX response indicates age-restricted
        val mainStatus = mainPlayerResponse?.playabilityStatus?.status
        val isAgeRestrictedFromResponse = mainStatus in listOf("AGE_CHECK_REQUIRED", "AGE_VERIFICATION_REQUIRED", "LOGIN_REQUIRED", "CONTENT_CHECK_REQUIRED")
        val wasOriginallyAgeRestricted = isAgeRestrictedFromResponse

        var audioConfig = mainPlayerResponse?.playerConfig?.audioConfig
        var videoDetails = mainPlayerResponse?.videoDetails
        var playbackTracking = mainPlayerResponse?.playbackTracking
        var format: PlayerResponse.StreamingData.Format? = null
        var streamUrl: String? = null
        var streamExpiresInSeconds: Int? = null
        var streamPlayerResponse: PlayerResponse? = null

        // Check current status
        val currentStatus = mainPlayerResponse?.playabilityStatus?.status
        val isAgeRestricted = currentStatus in listOf("AGE_CHECK_REQUIRED", "AGE_VERIFICATION_REQUIRED", "LOGIN_REQUIRED", "CONTENT_CHECK_REQUIRED")

        if (isAgeRestricted) {
            Timber.tag(logTag).d("Content is still age-restricted (status: $currentStatus), will try fallback clients")
            Timber.tag(TAG)
                .i("Age-restricted content detected: videoId=$videoId, status=$currentStatus")
        }

        val musicVideoType = mainPlayerResponse?.videoDetails?.musicVideoType.orEmpty()
        val effectiveHints = contentHints.copy(
            isExplicit = contentHints.isExplicit == true || isAgeRestrictedFromResponse,
            isKidsContent = contentHints.isKidsContent
                ?: musicVideoType.contains("KIDS", ignoreCase = true).takeIf { it },
            isLive = contentHints.isLive
                ?: musicVideoType.contains("LIVE", ignoreCase = true).takeIf { it },
            isUploaded = isUploadedTrack,
        )
        val streamClients =
            fallbackStrategy.resolveClients(effectiveHints).let { resolvedClients ->
                // Skip clients whose stream already got cut (EOF) for this video during an
                // earlier attempt; falls back to the full chain when every client was marked.
                streamClientFailures.filterFailed(videoId, resolvedClients) { it.clientName }
            }

        var bestFallbackFormat: PlayerResponse.StreamingData.Format? = null
        var bestFallbackUrl: String? = null
        var bestFallbackExpiry: Int? = null
        var bestFallbackResponse: PlayerResponse? = null
        var bestFallbackClient: String? = null
        var bestFallbackVideoFormat: PlayerResponse.StreamingData.Format? = null
        var bestFallbackVideoUrl: String? = null
        var bestFallbackAvailableVideoQualities: List<MusicVideoQuality> = emptyList()
        var successClient: String? = null
        var resolvedVideoFormat: PlayerResponse.StreamingData.Format? = null
        var resolvedVideoUrl: String? = null
        var resolvedAvailableVideoQualities: List<MusicVideoQuality> = emptyList()

        val hasHighQuality = mainPlayerResponse?.streamingData?.adaptiveFormats?.any { it.audioQuality == "AUDIO_QUALITY_HIGH" } == true

        for ((clientIndex, client) in streamClients.withIndex()) {
            // reset for each client
            format = null
            streamUrl = null
            streamExpiresInSeconds = null
            resolvedVideoFormat = null
            resolvedVideoUrl = null
            resolvedAvailableVideoQualities = emptyList()

            // decide which client to use for streams and load its player response
            val disabledClientName = if (client.clientName == "TVHTML5_SIMPLY") {
                "TVHTML5"
            } else {
                client.clientName
            }
            if (disabledClientName in disabledStreamClients) {
                Timber.tag(logTag).d("Skipping client ${client.clientName} - disabled in stream sources")
                continue
            }

            if (client.loginRequired && !isLoggedIn) {
                Timber.tag(logTag).d("Skipping client ${client.clientName} - requires login")
                continue
            }

            if (client.requirePoToken && poToken == null) {
                Timber.tag(logTag).d("Skipping client ${client.clientName} - requires a PoToken")
                continue
            }

            if (client == MAIN_CLIENT) {
                streamPlayerResponse = mainPlayerResponse
                Timber.tag(logTag).d("Reusing response from metadata client: ${client.clientName}")
            } else {
                Timber.tag(logTag).d("Trying fallback client ${clientIndex + 1}/${streamClients.size}: ${client.clientName}")
                Timber.tag(logTag).d("Fetching player response for fallback client: ${client.clientName}")
                // Only pass poToken for clients that support it
                val clientPoToken = if (client.useWebPoTokens) poToken?.playerRequestPoToken else null
                // Skip signature timestamp for age-restricted (faster), use it for normal content
                val clientSigTimestamp = if (wasOriginallyAgeRestricted) null else signatureTimestamp.timestamp
                streamPlayerResponse =
                    YouTube.player(videoId, playlistId, client, clientSigTimestamp, clientPoToken)
                        .onFailure {
                            Timber.tag(logTag).e(it, "player() request FAILED for %s", client.clientName)
                        }.getOrNull()
            }

            // process current client response
            if (streamPlayerResponse?.playabilityStatus?.status == "OK") {
                Timber.tag(logTag).d("Player response status OK for client: ${client.clientName}")
                videoDetails = videoDetails ?: streamPlayerResponse.videoDetails
                playbackTracking = playbackTracking ?: streamPlayerResponse.playbackTracking

                // Skip NewPipe for age-restricted content (NewPipe doesn't use our auth)
                val responseToUse = if (wasOriginallyAgeRestricted) {
                    Timber.tag(logTag).d("Skipping NewPipe for age-restricted content")
                    streamPlayerResponse
                } else {
                    // Try to get streams using newPipePlayer method
                    val newPipeResponse = YouTube.newPipePlayer(videoId, streamPlayerResponse)
                    newPipeResponse ?: streamPlayerResponse
                }

                if (audioConfig == null) {
                    audioConfig = responseToUse.playerConfig?.audioConfig

                    if (audioConfig != null) {
                        Timber.tag(logTag).d("AudioConfig obtained from response of client: ${client.clientName}")
                    } else {
                        Timber.tag(logTag).d("No audioConfig found in responseToUse.")
                    }
                }

                format =
                    findFormat(
                        responseToUse,
                        audioQuality,
                        connectivityManager,
                    )

                if (format == null) {
                    Timber.tag(logTag).d("No suitable format found for client: ${client.clientName}")
                    continue
                }

                Timber.tag(logTag).d("Format found: ${format.mimeType}, bitrate: ${format.bitrate}")

                streamUrl = findUrlOrNull(format, videoId, responseToUse, skipNewPipe = wasOriginallyAgeRestricted)
                if (streamUrl == null) {
                    Timber.tag(logTag).d("Stream URL not found for format")
                    continue
                }

                // Apply n-transform for throttle parameter handling
                val currentClient = client

                val musicVideoType = streamPlayerResponse.videoDetails?.musicVideoType

                Timber.tag(TAG).d("=== N-TRANSFORM DECISION ===")
                Timber.tag(TAG).d("Content type analysis:")
                Timber.tag(TAG).d("  musicVideoType: $musicVideoType")
                Timber.tag(TAG).d("  isUploadedTrack (from playlistId): $isUploadedTrack")
                Timber.tag(TAG).d("  wasOriginallyAgeRestricted: $wasOriginallyAgeRestricted")
                Timber.tag(TAG).d("Client analysis:")
                Timber.tag(TAG).d("  currentClient: ${currentClient.clientName}")
                Timber.tag(TAG).d("  useWebPoTokens: ${currentClient.useWebPoTokens}")

                // Apply n-transform and PoToken for web clients (WEB, WEB_REMIX, WEB_CREATOR, TVHTML5)
                val needsNTransform = currentClient.useWebPoTokens ||
                    currentClient.clientName in listOf("WEB", "WEB_REMIX", "WEB_CREATOR", "TVHTML5")

                Timber.tag(TAG).d("N-transform decision:")
                Timber.tag(TAG).d("  needsNTransform: $needsNTransform")
                Timber.tag(TAG).d("  Reason: useWebPoTokens=${currentClient.useWebPoTokens}, " +
                    "clientInList=${currentClient.clientName in listOf("WEB", "WEB_REMIX", "WEB_CREATOR", "TVHTML5")}")

                if (needsNTransform) {
                    try {
                        Timber.tag(TAG).d("Applying n-transform to stream URL...")
                        Timber.tag(TAG).d("  Original URL length: ${streamUrl.length}")
                        Timber.tag(TAG).d("  Original URL preview: ${streamUrl.take(100)}...")

                        val originalUrl = streamUrl
                        // Use CipherDeobfuscator for n-transform (fixed implementation)
                        streamUrl = CipherDeobfuscator.transformNParamInUrl(streamUrl)

                        Timber.tag(TAG).d("  Transformed URL length: ${streamUrl.length}")
                        Timber.tag(TAG).d("  URL changed: ${originalUrl != streamUrl}")

                        // Append pot= parameter with streaming data poToken
                        val needsPoToken = currentClient.useWebPoTokens && poToken?.streamingDataPoToken != null
                        Timber.tag(TAG).d("PoToken decision:")
                        Timber.tag(TAG).d("  needsPoToken: $needsPoToken")
                        Timber.tag(TAG).d("  hasStreamingDataPoToken: ${poToken?.streamingDataPoToken != null}")

                        if (needsPoToken) {
                            Timber.tag(TAG).d("Appending pot= parameter to stream URL")
                            val separator = if ("?" in streamUrl) "&" else "?"
                            streamUrl = "${streamUrl}${separator}pot=${Uri.encode(poToken.streamingDataPoToken)}"
                            Timber.tag(TAG).d("  Final URL length (with pot): ${streamUrl.length}")
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e // request superseded/cancelled — abort cleanly, don't validate an un-transformed URL
                    } catch (e: Exception) {
                        Timber.tag(TAG).e(e, "N-transform or pot append failed: ${e.message}")
                        Timber.tag(TAG).e("Stack trace: ${e.stackTraceToString().take(500)}")
                        // Continue with original URL
                    }
                } else {
                    Timber.tag(TAG).d("Skipping n-transform (not required for this client/content)")
                }

                streamExpiresInSeconds = streamPlayerResponse.streamingData?.expiresInSeconds
                if (streamExpiresInSeconds == null) {
                    Timber.tag(logTag).d("Stream expiration time not found")
                    continue
                }

                Timber.tag(logTag).d("Stream expires in: $streamExpiresInSeconds seconds")

                fun scoreFallbackQuality(quality: String?): Int = when (quality) {
                    "AUDIO_QUALITY_HIGH" -> 3
                    "AUDIO_QUALITY_MEDIUM" -> 2
                    "AUDIO_QUALITY_LOW" -> 1
                    else -> 0
                }

                fun scoreFallbackCodec(mimeType: String): Int = when {
                    mimeType.contains("opus", ignoreCase = true) -> 2
                    mimeType.contains("mp4a", ignoreCase = true) -> 1
                    else -> 0
                }

                if (audioQuality == AudioQuality.HIGH && format.audioQuality != "AUDIO_QUALITY_HIGH" && hasHighQuality) {
                    val isBetter = bestFallbackFormat == null ||
                        compareValuesBy(
                            format, bestFallbackFormat,
                            { scoreFallbackQuality(it.audioQuality) },
                            { it.audioChannels ?: 2 },
                            { scoreFallbackCodec(it.mimeType) },
                            { it.bitrate }
                        ) > 0
                    if (isBetter) {
                        Timber.tag(logTag).d("Saving fallback format: ${format.mimeType}, bitrate: ${format.bitrate}")
                        bestFallbackFormat = format
                        bestFallbackUrl = streamUrl
                        bestFallbackExpiry = streamExpiresInSeconds
                        bestFallbackResponse = streamPlayerResponse
                        bestFallbackClient = currentClient.clientName
                        if (requestedVideoQuality != null && !isRangeRestrictedVideoClient(currentClient)) {
                            val candidateVideo = resolveAdaptiveVideoFromResponse(
                                responseToUse = responseToUse,
                                videoId = videoId,
                                targetQuality = requestedVideoQuality,
                                client = currentClient,
                                poToken = poToken,
                                skipNewPipe = wasOriginallyAgeRestricted,
                                validateTail = true,
                                allowHeadFallback = currentClient.clientName != "WEB_REMIX",
                            )
                            bestFallbackVideoFormat = candidateVideo?.first
                            bestFallbackVideoUrl = candidateVideo?.second
                            bestFallbackAvailableVideoQualities =
                                if (candidateVideo != null) {
                                    availableVideoQualities(responseToUse.streamingData?.adaptiveFormats.orEmpty())
                                } else {
                                    emptyList()
                                }
                        }
                    }
                    continue
                }

                if (clientIndex == streamClients.lastIndex) {
                    /** skip [validateStatus] for last client */
                    Timber.tag(logTag).d("Using last fallback client without validation: ${client.clientName}")
                    Timber.tag(TAG)
                        .i("Playback: client=${currentClient.clientName}, videoId=$videoId")
                    successClient = currentClient.clientName
                    if (requestedVideoQuality != null && !isRangeRestrictedVideoClient(currentClient)) {
                        val candidateVideo = resolveAdaptiveVideoFromResponse(
                            responseToUse = responseToUse,
                            videoId = videoId,
                            targetQuality = requestedVideoQuality,
                            client = currentClient,
                            poToken = poToken,
                            skipNewPipe = wasOriginallyAgeRestricted,
                            validateTail = true,
                            allowHeadFallback = currentClient.clientName != "WEB_REMIX",
                        )
                        resolvedVideoFormat = candidateVideo?.first
                        resolvedVideoUrl = candidateVideo?.second
                        resolvedAvailableVideoQualities =
                            if (candidateVideo != null) {
                                availableVideoQualities(responseToUse.streamingData?.adaptiveFormats.orEmpty())
                            } else {
                                emptyList()
                            }
                    }
                    break
                }

                // WEB_REMIX authenticated CDN URLs can 403 on HEAD yet serve fine on the byte-range
                // GET that ExoPlayer makes. Skip HEAD validation for the main client and let ExoPlayer
                // try directly, UNLESS this videoId already 403'd on GET (markWebRemixFailed) — then
                // fall through to the fallback clients. Saves a validateStatus round-trip per resolve.
                if (shouldSkipWebRemixValidation(
                        clientName = currentClient.clientName,
                        webRemixPreviouslyFailed = webRemixFailedIds.contains(videoId),
                        musicVideoType = musicVideoType,
                    )
                ) {
                    Timber.tag(logTag).d("WEB_REMIX — skipping HEAD validation, letting ExoPlayer try directly")
                    Timber.tag(TAG).i("Playback: client=${currentClient.clientName}, videoId=$videoId")
                    successClient = currentClient.clientName
                    if (requestedVideoQuality != null) {
                        val candidateVideo = resolveAdaptiveVideoFromResponse(
                            responseToUse = responseToUse,
                            videoId = videoId,
                            targetQuality = requestedVideoQuality,
                            client = currentClient,
                            poToken = poToken,
                            skipNewPipe = wasOriginallyAgeRestricted,
                            validateTail = true,
                            allowHeadFallback = false,
                        )
                        resolvedVideoFormat = candidateVideo?.first
                        resolvedVideoUrl = candidateVideo?.second
                        resolvedAvailableVideoQualities =
                            if (candidateVideo != null) {
                                availableVideoQualities(responseToUse.streamingData?.adaptiveFormats.orEmpty())
                            } else {
                                emptyList()
                            }
                    }
                    break
                }

                if (validateStatus(streamUrl)) {
                    // working stream found
                    Timber.tag(logTag).d("Stream validated successfully with client: ${currentClient.clientName}")
                    // Log for release builds
                    Timber.tag(TAG).i("Playback: client=${currentClient.clientName}, videoId=$videoId")
                    successClient = currentClient.clientName
                    if (requestedVideoQuality != null && !isRangeRestrictedVideoClient(currentClient)) {
                        val candidateVideo = resolveAdaptiveVideoFromResponse(
                            responseToUse = responseToUse,
                            videoId = videoId,
                            targetQuality = requestedVideoQuality,
                            client = currentClient,
                            poToken = poToken,
                            skipNewPipe = wasOriginallyAgeRestricted,
                            validateTail = true,
                        )
                        resolvedVideoFormat = candidateVideo?.first
                        resolvedVideoUrl = candidateVideo?.second
                        resolvedAvailableVideoQualities =
                            if (candidateVideo != null) {
                                availableVideoQualities(responseToUse.streamingData?.adaptiveFormats.orEmpty())
                            } else {
                                emptyList()
                            }
                    }
                    break
                } else {
                    Timber.tag(logTag).d("Stream validation failed for client: ${currentClient.clientName}")
                    // A cipher client failing validation can mean a wrong-but-non-throwing signature
                    // from a stale/wrong player config — caught here at resolution, so it never
                    // reaches ExoPlayer and MusicService's 403 handler never fires. Ask the cipher to
                    // re-fetch its config (rate-limited, off this coroutine); if it changes, the
                    // cipher rebuilds its WebView and the next resolution returns to this client — no
                    // app restart. This is what covers WEB_CREATOR/TVHTML5/WEB-only users.
                    if (needsNTransform) {
                        cipherRefreshScope.launch {
                            if (CipherDeobfuscator.onStreamRejected()) clearWebRemixFailures()
                        }
                    }
                }
            } else {
                Timber.tag(logTag).d("Player response status not OK: ${streamPlayerResponse?.playabilityStatus?.status}, reason: ${streamPlayerResponse?.playabilityStatus?.reason}")
            }
        }

        if (audioQuality == AudioQuality.HIGH && format?.audioQuality != "AUDIO_QUALITY_HIGH" && bestFallbackFormat != null) {
            Timber.tag(logTag).d("Using best fallback format: ${bestFallbackFormat.mimeType}, bitrate: ${bestFallbackFormat.bitrate}")
            format = bestFallbackFormat
            streamUrl = bestFallbackUrl
            streamExpiresInSeconds = bestFallbackExpiry
            streamPlayerResponse = bestFallbackResponse
            successClient = bestFallbackClient
            resolvedVideoFormat = bestFallbackVideoFormat
            resolvedVideoUrl = bestFallbackVideoUrl
            resolvedAvailableVideoQualities = bestFallbackAvailableVideoQualities
        }

        if (streamPlayerResponse == null) {
            Timber.tag(logTag).e("Bad stream player response - all clients failed")
            if (isUploadedTrack) {
                println("[PLAYBACK_DEBUG] FAILURE: All clients failed for uploaded track videoId=$videoId")
            }
            throw Exception("Bad stream player response")
        }

        if (streamPlayerResponse.playabilityStatus.status != "OK") {
            val errorReason = streamPlayerResponse.playabilityStatus.reason
            // YouTube often surfaces generic reasons (e.g. "error 2000") for restricted or
            // unavailable streams; Metrolist cannot recover those without official playback.
            Timber.tag(logTag).e("Playability status not OK: $errorReason")
            if (isUploadedTrack) {
                println("[PLAYBACK_DEBUG] FAILURE: Playability not OK for uploaded track - status=${streamPlayerResponse.playabilityStatus.status}, reason=$errorReason")
            }
            throw PlaybackException(
                errorReason,
                null,
                PlaybackException.ERROR_CODE_REMOTE_ERROR
            )
        }

        if (streamExpiresInSeconds == null) {
            Timber.tag(logTag).e("Missing stream expire time")
            throw Exception("Missing stream expire time")
        }

        if (format == null) {
            Timber.tag(logTag).e("Could not find format")
            throw Exception("Could not find format")
        }

        if (streamUrl == null) {
            Timber.tag(logTag).e("Could not find stream url")
            throw Exception("Could not find stream url")
        }

        Timber.tag(logTag).d("Successfully obtained playback data with format: ${format.mimeType}, bitrate: ${format.bitrate}")
        if (isUploadedTrack) {
            println("[PLAYBACK_DEBUG] SUCCESS: Got playback data for uploaded track - format=${format.mimeType}, streamUrl=${streamUrl.take(100)}...")
        }
        PlaybackData(
            audioConfig,
            videoDetails,
            playbackTracking,
            format,
            streamUrl,
            streamExpiresInSeconds,
            streamClient = successClient ?: "unknown",
            videoFormat = resolvedVideoFormat,
            videoStreamUrl = resolvedVideoUrl,
            availableVideoQualities = resolvedAvailableVideoQualities,
        )
    }.onFailure { e ->
        println("[PLAYBACK_DEBUG] EXCEPTION during playback for videoId=$videoId: ${e::class.simpleName}: ${e.message}")
        e.printStackTrace()
    }
    /**
     * Clients capable of serving full-range adaptive video-only streams (480p–1080p) without
     * YouTube's mid-stream GVS PoToken 403 cutoff.
     *
     * Note: MOBILE (ANDROID) moved to SABR with no direct adaptive URLs, and IOS / ANDROID_VR
     * without GVS PoToken serve HTTP 206 for the opening ~1 MB and then 403 on mid/end ranges.
     * VISIONOS works unauthenticated across full ranges, while WEB_REMIX / TVHTML5 / WEB_CREATOR
     * provide authenticated & cipher/PoToken fallback.
     */
    private val adaptiveVideoClients: List<Pair<YouTubeClient, String>> =
        listOf(
            YouTubeClient.VISIONOS to YouTubeClient.ORIGIN_YOUTUBE_MUSIC,
            YouTubeClient.VISIONOS to YouTubeClient.ORIGIN_YOUTUBE,
            YouTubeClient.WEB_REMIX to YouTubeClient.ORIGIN_YOUTUBE_MUSIC,
            YouTubeClient.TVHTML5 to YouTubeClient.ORIGIN_YOUTUBE_MUSIC,
            YouTubeClient.TVHTML5_SIMPLY to YouTubeClient.ORIGIN_YOUTUBE_MUSIC,
            YouTubeClient.WEB_CREATOR to YouTubeClient.ORIGIN_YOUTUBE_MUSIC,
        )

    private fun isRangeRestrictedVideoClient(client: YouTubeClient): Boolean =
        client.clientName == "IOS" || client.clientName == "ANDROID_VR"

    private suspend fun applyWebClientUrlTransforms(
        rawUrl: String,
        client: YouTubeClient,
        poToken: PoTokenResult?,
    ): String {
        val needsNTransform = client.useWebPoTokens ||
            client.clientName in listOf("WEB", "WEB_REMIX", "WEB_CREATOR", "TVHTML5")
        if (!needsNTransform) return rawUrl

        return try {
            var transformed = CipherDeobfuscator.transformNParamInUrl(rawUrl)
            val needsPoToken = client.useWebPoTokens && poToken?.streamingDataPoToken != null
            if (needsPoToken) {
                val separator = if ("?" in transformed) "&" else "?"
                transformed = "${transformed}${separator}pot=${Uri.encode(poToken.streamingDataPoToken)}"
            }
            transformed
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Video URL n-transform or pot append failed: ${e.message}")
            rawUrl
        }
    }

    private suspend fun resolveAdaptiveVideoFromResponse(
        responseToUse: PlayerResponse,
        videoId: String,
        targetQuality: MusicVideoQuality,
        client: YouTubeClient,
        poToken: PoTokenResult?,
        skipNewPipe: Boolean,
        validateTail: Boolean,
        allowHeadFallback: Boolean = true,
    ): Pair<PlayerResponse.StreamingData.Format, String>? {
        val adaptiveFormats = responseToUse.streamingData?.adaptiveFormats.orEmpty()
        val videoFormat = selectAdaptiveVideoFormat(adaptiveFormats, targetQuality) ?: return null
        val rawUrl = findUrlOrNull(videoFormat, videoId, responseToUse, skipNewPipe = skipNewPipe) ?: return null
        val finalUrl = applyWebClientUrlTransforms(rawUrl, client, poToken)
        if (validateTail && !validateTailRangeStatus(finalUrl, videoFormat.contentLength, allowHeadFallback)) {
            Timber.tag(TAG).w(
                "MV playback: tail range validation failed for client=${client.clientName} itag=${videoFormat.itag}",
            )
            return null
        }
        Timber.tag(TAG).i(
            "MV adaptive video resolved: itag=${videoFormat.itag}, ${videoFormat.width}x${videoFormat.height}, " +
                "fps=${videoFormat.fps}, mime=${videoFormat.mimeType.substringBefore(';')}, client=${client.clientName}",
        )
        return videoFormat to finalUrl
    }

    /**
     * Resolves an adaptive video-only stream for a music video (paired with ExoPlayer's audio source
     * via MergingMediaSource). When [audioQuality] and [connectivityManager] are also supplied,
     * opportunistically resolves the audio stream from the exact same [PlayerResponse] so the
     * parallel audio loader hits cache instead of issuing a second `/player` call.
     */
    suspend fun playerResponseForVideoStream(
        videoId: String,
        targetQuality: MusicVideoQuality = MusicVideoQuality.P480,
        contentHints: ContentHints = ContentHints(),
        audioQuality: AudioQuality? = null,
        connectivityManager: ConnectivityManager? = null,
    ): Result<VideoStreamData> = runCatching {
        Timber.tag(TAG).i("MV video stream: resolving adaptive stream for $videoId (target=${targetQuality.label})")
        val isLoggedIn = YouTube.cookie != null
        val sessionId = YouTube.visitorData
        // Fetch STS and PoToken lazily only when a client requires them so VISIONOS resolves
        // immediately without blocking 2+ seconds on BotGuard/WebView startup.
        var signatureTimestamp: SignatureTimestampResult? = null
        var poTokenLoaded = false
        var poToken: PoTokenResult? = null

        val candidates = streamClientFailures.filterFailed(videoId, adaptiveVideoClients) { it.first.clientName }
        var lastFailure: Throwable? = null

        for ((client, apiOrigin) in candidates) {
            val disabledClientName = if (client.clientName == "TVHTML5_SIMPLY") "TVHTML5" else client.clientName
            if (disabledClientName in disabledStreamClients) continue
            if (client.loginRequired && !isLoggedIn) continue
            if (contentHints.isExplicit == true && !client.loginSupported && client != YouTubeClient.VISIONOS) continue

            if (client.useWebPoTokens && !poTokenLoaded) {
                poTokenLoaded = true
                if (sessionId != null) {
                    runCatching {
                        poToken = poTokenGenerator.getWebClientPoToken(videoId, sessionId)
                    }.onFailure { Timber.tag(TAG).w(it, "MV video stream: PoToken generation failed") }
                }
            }
            if (client.requirePoToken && poToken == null) continue

            if (client.useSignatureTimestamp && signatureTimestamp == null) {
                signatureTimestamp = getSignatureTimestampOrNull(videoId)
            }

            val clientPoToken = if (client.useWebPoTokens) poToken?.playerRequestPoToken else null
            val clientSigTimestamp = if (client.useSignatureTimestamp) signatureTimestamp?.timestamp else null

            val response = YouTube.player(
                videoId = videoId,
                client = client,
                signatureTimestamp = clientSigTimestamp,
                poToken = clientPoToken,
                apiOrigin = apiOrigin,
            ).onFailure {
                Timber.tag(TAG).w(it, "MV video stream: ${client.clientName}@$apiOrigin request failed for $videoId")
            }.getOrNull() ?: continue

            if (response.playabilityStatus.status != "OK") {
                Timber.tag(TAG).w(
                    "MV video stream: ${client.clientName}@$apiOrigin status=${response.playabilityStatus.status} " +
                        "reason=${response.playabilityStatus.reason}",
                )
                lastFailure = PlaybackException(
                    response.playabilityStatus.reason ?: "Video unavailable",
                    null,
                    PlaybackException.ERROR_CODE_REMOTE_ERROR,
                )
                continue
            }

            val skipHead = shouldSkipWebRemixValidation(
                clientName = client.clientName,
                webRemixPreviouslyFailed = webRemixFailedIds.contains(videoId),
                musicVideoType = response.videoDetails?.musicVideoType,
            )
            val resolved = resolveAdaptiveVideoFromResponse(
                responseToUse = response,
                videoId = videoId,
                targetQuality = targetQuality,
                client = client,
                poToken = poToken,
                skipNewPipe = contentHints.isExplicit == true,
                validateTail = true,
                allowHeadFallback = !skipHead,
            ) ?: continue

            val expiresInSeconds = response.streamingData?.expiresInSeconds ?: continue
            val availableQualities =
                availableVideoQualities(response.streamingData?.adaptiveFormats.orEmpty())
            val audioPlayback =
                if (audioQuality != null && connectivityManager != null) {
                    val audioFmt = findFormat(response, audioQuality, connectivityManager)
                    val audioRawUrl = audioFmt?.let {
                        findUrlOrNull(it, videoId, response, skipNewPipe = contentHints.isExplicit == true)
                    }
                    val audioUrl = audioRawUrl?.let { applyWebClientUrlTransforms(it, client, poToken) }
                    val audioContentLength = audioFmt?.contentLength
                    val audioValid = audioFmt != null && audioUrl != null && audioContentLength != null &&
                        validateTailRangeStatus(audioUrl, audioContentLength, allowHeadFallback = !skipHead)
                    if (audioValid) {
                        PlaybackData(
                            audioConfig = response.playerConfig?.audioConfig,
                            videoDetails = response.videoDetails,
                            playbackTracking = response.playbackTracking,
                            format = audioFmt,
                            streamUrl = audioUrl,
                            streamExpiresInSeconds = expiresInSeconds,
                            streamClient = client.clientName,
                            videoFormat = resolved.first,
                            videoStreamUrl = resolved.second,
                            availableVideoQualities = availableQualities,
                        )
                    } else {
                        null
                    }
                } else {
                    null
                }

            return@runCatching VideoStreamData(
                format = resolved.first,
                streamUrl = resolved.second,
                streamExpiresInSeconds = expiresInSeconds,
                streamClient = "${client.clientName}@${if (apiOrigin == YouTubeClient.ORIGIN_YOUTUBE) "WWW" else "YTM"}",
                audioPlaybackData = audioPlayback,
                availableVideoQualities = availableQualities,
            )
        }

        throw lastFailure ?: Exception("No adaptive video stream client succeeded")
    }.onFailure {
        Timber.tag(TAG).w(it, "MV video stream: resolution failed for $videoId")
    }

    /**
     * Picks the best adaptive video-only format for [targetQuality], tuned for low-power car head
     * units (such as Unisoc UIS7862):
     * - Strictly avoids AV1 (`av01`) whenever H.264 (`avc1`) or VP9 (`vp9`/`vp09`) is available,
     *   because UIS7862 lacks AV1 hardware decoding and falls back to heavy CPU software decode.
     * - Picks the highest available resolution <= [targetQuality.maxHeight]; if every format is
     *   higher than the target, falls back to the lowest available resolution.
     * - At the chosen resolution, prefers H.264 > VP9 > others, SDR over HDR, and <= 30fps over
     *   60fps to halve VPU/memory bandwidth and mobile data usage.
     */
    internal fun availableVideoQualities(
        formats: List<PlayerResponse.StreamingData.Format>,
    ): List<MusicVideoQuality> {
        val byItag = linkedMapOf<Int, MusicVideoQuality>()
        for (quality in MusicVideoQuality.entries) {
            val selected = selectAdaptiveVideoFormat(formats, quality) ?: continue
            if (selected.itag in byItag) continue
            val resolution = minOf(selected.width ?: 0, selected.height ?: 0)
            val bestTier =
                MusicVideoQuality.entries.firstOrNull { it.maxHeight >= resolution }
                    ?: MusicVideoQuality.entries.last()
            byItag[selected.itag] = bestTier
        }
        return byItag.values.distinct().sortedBy { it.maxHeight }
    }

    internal fun selectAdaptiveVideoFormat(
        formats: List<PlayerResponse.StreamingData.Format>,
        targetQuality: MusicVideoQuality,
    ): PlayerResponse.StreamingData.Format? {
        val videoFormats = formats.filter { fmt ->
            fmt.mimeType.startsWith("video/", ignoreCase = true) &&
                (fmt.width ?: 0) > 0 &&
                (fmt.height ?: 0) > 0
        }
        if (videoFormats.isEmpty()) return null

        fun isAv1(mimeType: String): Boolean = mimeType.contains("av01", ignoreCase = true)

        fun codecScore(mimeType: String): Int = when {
            mimeType.contains("avc1", ignoreCase = true) -> 3
            mimeType.contains("vp9", ignoreCase = true) || mimeType.contains("vp09", ignoreCase = true) -> 2
            isAv1(mimeType) -> 0
            else -> 1
        }

        fun isHdr(mimeType: String): Boolean =
            mimeType.contains("vp09.02", ignoreCase = true) || mimeType.contains("hev1", ignoreCase = true)

        fun effectiveResolution(fmt: PlayerResponse.StreamingData.Format): Int =
            minOf(fmt.width ?: 0, fmt.height ?: 0)

        // Prefer hardware-decodable codecs whenever present so AV1 never steals a resolution tier.
        val hardwareFriendly = videoFormats.filterNot { isAv1(it.mimeType) }.ifEmpty { videoFormats }

        val targetResolution = hardwareFriendly
            .map(::effectiveResolution)
            .filter { it <= targetQuality.maxHeight }
            .maxOrNull()
            ?: hardwareFriendly.minOf(::effectiveResolution)

        val candidatesAtResolution = hardwareFriendly.filter { effectiveResolution(it) == targetResolution }
        return candidatesAtResolution.maxWithOrNull(
            compareBy<PlayerResponse.StreamingData.Format> { codecScore(it.mimeType) }
                .thenBy { if (isHdr(it.mimeType)) 0 else 1 }
                .thenBy { if ((it.fps ?: 30) <= 30) 1 else 0 }
                .thenBy { if (!it.url.isNullOrEmpty()) 1 else 0 }
                .thenBy { it.bitrate }
        )
    }

    /**
     * Player response intended for metadata / playback-tracking retrieval.
     * Stream URLs of this response might not work so don't use them.
     */
    suspend fun playerResponseForMetadata(
        videoId: String,
        playlistId: String? = null,
    ): Result<PlayerResponse> {
        Timber.tag(logTag).d("Fetching metadata player response for videoId: $videoId using MAIN_CLIENT: ${MAIN_CLIENT.clientName}")
        val signatureTimestamp = getSignatureTimestampOrNull(videoId)
        val sessionId = YouTube.visitorData
        var poToken: PoTokenResult? = null
        if (MAIN_CLIENT.useWebPoTokens && sessionId != null) {
            try {
                poToken = poTokenGenerator.getWebClientPoToken(videoId, sessionId)
            } catch (_: Exception) { }
        }
        return YouTube.player(videoId, playlistId, WEB_REMIX, signatureTimestamp.timestamp, poToken?.playerRequestPoToken)
            .onSuccess { Timber.tag(logTag).d("Successfully fetched metadata player response") }
            .onFailure { Timber.tag(logTag).e(it, "Failed to fetch metadata player response") }
    }

    private fun findFormat(
        playerResponse: PlayerResponse,
        audioQuality: AudioQuality,
        connectivityManager: ConnectivityManager,
    ): PlayerResponse.StreamingData.Format? {
        Timber.tag(logTag).d("Finding format with audioQuality: $audioQuality, network metered: ${connectivityManager.isActiveNetworkMetered}")

        val adaptiveFormats = playerResponse.streamingData?.adaptiveFormats ?: return null

        val audioCapableFormats = adaptiveFormats.filter { it.isAudio }
        if (audioCapableFormats.isEmpty()) return null

        val maxBitrate = audioCapableFormats.maxOfOrNull { it.bitrate } ?: return null

        fun scoreCodec(mimeType: String): Int = when {
            mimeType.contains("opus", ignoreCase = true) -> 2
            mimeType.contains("mp4a", ignoreCase = true) -> 1
            else -> 0
        }

        val format = when (audioQuality) {
            AudioQuality.HIGH -> {
                audioCapableFormats.maxWithOrNull(
                    compareBy<PlayerResponse.StreamingData.Format> { format ->
                        when (format.audioQuality) {
                            "AUDIO_QUALITY_HIGH" -> 3
                            "AUDIO_QUALITY_MEDIUM" -> 2
                            "AUDIO_QUALITY_LOW" -> 1
                            else -> 0
                        }
                    }.thenBy { it.audioChannels ?: 2 }
                        .thenBy { scoreCodec(it.mimeType) }
                        .thenBy { it.bitrate }
                )
            }

            AudioQuality.LOW -> {
                val cappedFormats = audioCapableFormats.filter { it.bitrate <= 128000 }
                val lowFormat = cappedFormats
                    .filter { it.isOriginal }
                    .maxByOrNull { it.bitrate }
                    ?: cappedFormats.maxByOrNull { it.bitrate }
                    ?: audioCapableFormats
                        .filter { it.isOriginal }
                        .minByOrNull { kotlin.math.abs(it.bitrate.toDouble() - 128000.0) }
                    ?: audioCapableFormats.maxByOrNull { it.bitrate }

                if (lowFormat != null) {
                    Timber.tag(logTag).d("Selected LOW format: itag=${lowFormat.itag}, bitrate: ${lowFormat.bitrate}")
                }

                lowFormat
            }

            AudioQuality.AUTO -> {
                val targetBitrate = if (connectivityManager.isActiveNetworkMetered) 128000.0 else maxBitrate.toDouble()
                val cappedFormats = audioCapableFormats.filter { it.bitrate <= targetBitrate }
                val autoFormat = cappedFormats
                    .filter { it.isOriginal }
                    .maxByOrNull { it.bitrate }
                    ?: cappedFormats.maxByOrNull { it.bitrate }
                    ?: audioCapableFormats
                        .filter { it.isOriginal }
                        .minByOrNull { kotlin.math.abs(it.bitrate - targetBitrate) }
                    ?: audioCapableFormats.maxByOrNull { it.bitrate }

                if (autoFormat != null) {
                    Timber.tag(logTag).d("Selected AUTO format: itag=${autoFormat.itag}, bitrate: ${autoFormat.bitrate}")
                }

                autoFormat
            }
        }

        if (format != null) {
            Timber.tag(logTag).d("Selected format: itag=${format.itag}, mimeType=${format.mimeType}, bitrate=${format.bitrate}, audioQuality label: ${format.audioQuality}")
        } else {
            Timber.tag(logTag).d("No suitable audio format found")
        }

        return format
    }
    /**
     * Validates a 1-byte GET range near the end of an adaptive stream so we catch clients
     * (like unauthenticated iOS / ANDROID_VR) whose URLs pass HEAD/opening bytes but 403 mid-video.
     * Uses byte-range GET rather than HEAD so WEB_REMIX URLs (which 403 on HEAD) can be checked too.
     */
    private fun validateTailRangeStatus(
        url: String,
        contentLength: Long?,
        allowHeadFallback: Boolean = true,
    ): Boolean {
        val lastByte = contentLength?.takeIf { it > 1L }?.minus(1L)
            ?: return if (allowHeadFallback) validateStatus(url) else true
        return try {
            val requestBuilder = okhttp3.Request.Builder()
                .get()
                .url(url)
                .header("Range", "bytes=$lastByte-$lastByte")
            YouTube.cookie?.let { cookie ->
                requestBuilder.addHeader("Cookie", cookie)
            }
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val ok = response.isSuccessful
                Timber.tag(logTag).d("Video tail-range validation: ${if (ok) "OK" else "FAILED"} (${response.code})")
                ok
            }
        } catch (e: Exception) {
            Timber.tag(logTag).w(e, "Video tail-range validation threw")
            false
        }
    }

    /**
     * Checks if the stream url returns a successful status.
     * If this returns true the url is likely to work.
     * If this returns false the url might cause an error during playback.
     */
    private fun validateStatus(url: String): Boolean {
        Timber.tag(logTag).d("Validating stream URL status")
        try {
            val requestBuilder = okhttp3.Request.Builder()
                .head()
                .url(url)

            // Add authentication cookie for privately owned tracks
            YouTube.cookie?.let { cookie ->
                requestBuilder.addHeader("Cookie", cookie)
                println("[PLAYBACK_DEBUG] Added cookie to validation request")
            }

            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val isSuccessful = response.isSuccessful
                Timber.tag(logTag).d(
                    "Stream URL validation result: ${if (isSuccessful) "Success" else "Failed"} (${response.code})",
                )
                return isSuccessful
            }
        } catch (e: Exception) {
            Timber.tag(logTag).e(e, "Stream URL validation failed with exception")
            reportException(e)
        }
        return false
    }
    data class SignatureTimestampResult(
        val timestamp: Int?,
        val isAgeRestricted: Boolean
    )

    private suspend fun getSignatureTimestampOrNull(videoId: String): SignatureTimestampResult {
        Timber.tag(logTag).d("Getting signature timestamp for videoId: $videoId")

        // Prefer the STS of the player the cipher actually deciphers with. The STS decides which
        // player generation YouTube mints the signatureCipher for; during A/B rollouts NewPipe's
        // independently fetched player can be a DIFFERENT generation, and a sig minted for one
        // player but deciphered by another 403s on the CDN. NewPipe is kept for age-restriction
        // detection and as the STS source only when the cipher player fetch fails.
        val cipherSts = try {
            CipherDeobfuscator.signatureTimestamp()
                ?.also { Timber.tag(logTag).d("Signature timestamp from cipher player: $it") }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // cooperative cancellation: don't swallow, let the playback coroutine unwind
        } catch (e: Exception) {
            Timber.tag(logTag).e(e, "Cipher player STS fetch failed")
            null
        }

        val result = NewPipeExtractor.getSignatureTimestamp(videoId)
        return result.fold(
            onSuccess = { timestamp ->
                val chosen = cipherSts ?: timestamp
                Timber.tag(logTag).d("Signature timestamp resolved: cipher=$cipherSts newpipe=$timestamp -> using $chosen")
                SignatureTimestampResult(chosen, isAgeRestricted = false)
            },
            onFailure = { error ->
                val isAgeRestricted = error.message?.contains("age-restricted", ignoreCase = true) == true ||
                    error.cause?.message?.contains("age-restricted", ignoreCase = true) == true
                when {
                    isAgeRestricted -> {
                        Timber.tag(logTag).d("Age-restricted content detected from NewPipe")
                        Timber.tag(TAG).i("Age-restricted detected early via NewPipe: videoId=$videoId")
                    }
                    cipherSts != null -> {
                        // Non-fatal: the cipher player's STS already covers us, so NewPipe is just
                        // a fallback here — don't report its failure as an exception (avoids noise).
                        Timber.tag(logTag).w("NewPipe STS unavailable, using cipher player STS: ${error.message}")
                    }
                    else -> {
                        Timber.tag(logTag).e(error, "Failed to get signature timestamp via NewPipe")
                        reportException(error)
                    }
                }
                // The cipher player's STS is exactly the one the cipher will decipher with.
                Timber.tag(logTag).d("Signature timestamp resolved: cipher=$cipherSts (NewPipe failed)")
                SignatureTimestampResult(cipherSts, isAgeRestricted)
            }
        )
    }

    private suspend fun findUrlOrNull(
        format: PlayerResponse.StreamingData.Format,
        videoId: String,
        playerResponse: PlayerResponse,
        skipNewPipe: Boolean = false
    ): String? {
        Timber.tag(logTag).d("Finding stream URL for format: ${format.mimeType}, videoId: $videoId, skipNewPipe: $skipNewPipe")

        // First check if format already has a URL
        if (!format.url.isNullOrEmpty()) {
            Timber.tag(logTag).d("Using URL from format directly")
            return format.url
        }

        // Try custom cipher deobfuscation for signatureCipher formats
        val signatureCipher = format.signatureCipher ?: format.cipher
        if (!signatureCipher.isNullOrEmpty()) {
            Timber.tag(logTag).d("Format has signatureCipher, using custom deobfuscation")
            val customDeobfuscatedUrl = CipherDeobfuscator.deobfuscateStreamUrl(signatureCipher, videoId)
            if (customDeobfuscatedUrl != null) {
                Timber.tag(logTag).d("Stream URL obtained via custom cipher deobfuscation")
                return customDeobfuscatedUrl
            }
            Timber.tag(logTag).d("Custom cipher deobfuscation failed")
        }

        // Always try NewPipe signature deobfuscation - it doesn't need auth,
        // it just applies the cipher algorithm from player.js.
        // This is critical for privately-owned tracks where skipNewPipe is true.
        val deobfuscatedUrl = NewPipeExtractor.getStreamUrl(format, videoId)
        if (deobfuscatedUrl != null) {
            Timber.tag(logTag).d("Stream URL obtained via NewPipe deobfuscation")
            return deobfuscatedUrl
        }

        // Skip StreamInfo fallback for age-restricted or private content
        // (StreamInfo fetch may fail without auth for these)
        if (skipNewPipe) {
            Timber.tag(logTag).d("Skipping StreamInfo fallback for age-restricted/private content")
            return null
        }

        // Fallback: try to get URL from StreamInfo
        Timber.tag(logTag).d("Trying StreamInfo fallback for URL")
        val streamUrls = YouTube.getNewPipeStreamUrls(videoId)
        if (streamUrls.isNotEmpty()) {
            val streamUrl = streamUrls.find { it.first == format.itag }?.second
            if (streamUrl != null) {
                Timber.tag(logTag).d("Stream URL obtained from StreamInfo")
                return streamUrl
            }

            // If exact itag not found, try to find any audio stream
            val audioStream = streamUrls.find { urlPair ->
                playerResponse.streamingData?.adaptiveFormats?.any {
                    it.itag == urlPair.first && it.isAudio
                } == true
            }?.second

            if (audioStream != null) {
                Timber.tag(logTag).d("Audio stream URL obtained from StreamInfo (different itag)")
                return audioStream
            }
        }

        Timber.tag(logTag).e("Failed to get stream URL")
        return null
    }

    fun forceRefreshForVideo(videoId: String) {
        Timber.tag(logTag).d("Force refreshing for videoId: $videoId")
    }
}

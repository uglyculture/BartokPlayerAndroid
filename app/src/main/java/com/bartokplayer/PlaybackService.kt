package com.bartokplayer

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlin.math.min

class PlaybackService : MediaSessionService() {

    companion object {
        // Custom session commands sent by the UI controller.
        const val CMD_TIME_TRAVEL = "com.bartokplayer.TIME_TRAVEL"
        const val CMD_GO_LIVE = "com.bartokplayer.GO_LIVE"
        // Bundle keys.
        const val KEY_START_MS = "startMs"        // TIME_TRAVEL arg: absolute epoch ms to start from
        const val KEY_IS_LIVE = "isLive"          // MediaMetadata extra: live vs AOD
        const val KEY_WINDOW_START = "windowStartMs" // MediaMetadata extra: AOD window start (epoch ms)
    }

    private var mediaSession: MediaSession? = null
    private var streamUrls: List<String> = emptyList()
    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val probeTimeoutMs = 6000L                 // hard per-probe deadline (covers DNS hangs)
    private val bufferingProgressCheckMs = 8000L      // re-check buffering progress this often
    private val minBufferProgressMs = 1000L           // need >=1s of new data per window, else treat as stalled
    private val maxRetryDurationMs = 60_000L          // stop the restart loop once recovery gap exceeds 60s
    private val offlineFallbackMs = 5 * 60_000L       // single fresh re-attempt long after giving up
    private val stabilityResetMs = 30_000L            // clear adaptive buffer escalation after this much stable playback
    private var retryStartTime = 0L
    private var bufferingTimeoutRunnable: Runnable? = null
    private var stabilityResetRunnable: Runnable? = null
    private var recorderStopRunnable: Runnable? = null
    // Debounce the "stop the recorder on pause" reaction. A transient playWhenReady false→true
    // toggle during GO_LIVE would otherwise kill the recorder we just started, freezing the ring
    // and making ExoPlayer loop the buffered tail forever (the June 30 11:00 2-second loop).
    private val recorderStopDebounceMs = 800L
    private var lastBufferLoopRecoveryMs = 0L
    private var raceJob: Job? = null
    @Volatile private var inRetryState = false
    private var consecutiveRetryFailures = 0

    // --- Playback source state ---
    // LIVE/BUFFER_PAST read from the local DVR ring (LiveBuffer); ARCHIVE streams the AOD CDN.
    private enum class PlaybackMode { LIVE, BUFFER_PAST, ARCHIVE }
    @Volatile private var playbackMode = PlaybackMode.LIVE
    private fun isBufferMode() = playbackMode == PlaybackMode.LIVE || playbackMode == PlaybackMode.BUFFER_PAST
    // Absolute epoch time (ms) of the currently-loaded source's position 0.
    private var windowStartMs = 0L
    private var liveEdgeRunnable: Runnable? = null

    private var liveBuffer: LiveBuffer? = null

    // Live-edge extension tuning (TIME_TRAVEL only).
    private val liveEdgeCheckMs = 15_000L       // poll cadence for "near end of file?"
    private val liveEdgeThresholdMs = 30_000L   // within this much of the file end → try to extend
    private val liveEdgeMinNewMs = 30_000L      // need at least this much newly-recorded audio to re-anchor
    private val liveEdgeWaitMs = 20_000L        // otherwise wait this long for the archive to grow
    // The CDN archive lags real time by ~30s; requesting end=now returns 404. Stay this far behind.
    private val liveLagMs = 60_000L
    // Targets newer than (now - this) can't be served well by AOD (it lags ~60s and near-live windows
    // are tiny and rebuffer constantly), so route them to the local ring instead — clamped to whatever
    // it currently holds. Covers all short rewinds around the live edge.
    private val ringPreferMs = liveLagMs + 60_000L
    // The CDN builds the concatenated mp3 on demand, so time-to-first-byte grows with window length
    // (~4s for 1h, ~8s for 3h — enough to trip the buffering-stall check). Cap the window so far-back
    // jumps start quickly; extendAtLiveEdge re-anchors to keep playing past the window end.
    private val maxWindowMs = 45 * 60_000L

    private lateinit var adaptiveLoadControl: AdaptiveLoadControl

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastPlaybackReadyTime = 0L
    private var playbackStartCount = 0

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        DebugLogger.init(this)
        DebugLogger.i("=== PlaybackService.onCreate ===")

        streamUrls = loadStreamUrls()
        DebugLogger.i("Loaded ${streamUrls.size} stream URLs:")
        streamUrls.forEachIndexed { i, url -> DebugLogger.i("  [$i] $url") }

        adaptiveLoadControl = AdaptiveLoadControl()

        // Single live downloader feeding a local ring; ExoPlayer reads it via livebuffer:// URIs.
        // Archive (https) media items fall through to the HTTP source.
        // filesDir (not cacheDir, which the OS can evict out from under a running recorder).
        // MP3-only: the ring assumes one CBR MP3 format (for byte↔time mapping and MP3's
        // self-syncing seek). Recording the OGG fallback into it produced an unplayable ring.
        val bufferUrls = streamUrls.filter { it.contains(".mp3", ignoreCase = true) }
            .ifEmpty { streamUrls }
        liveBuffer = LiveBuffer(File(filesDir, "live_buffer.ring"), bufferUrls)
        val dataSourceFactory = DvrDataSourceFactory(liveBuffer!!, DefaultHttpDataSource.Factory())

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(adaptiveLoadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
            )
            // Hold a partial WakeLock + WifiLock while playing so the CPU and WiFi radio stay
            // alive in the background. Without this, Doze powers down WiFi and the socket dies,
            // which was the dominant cause of background dropouts in the logs.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setHandleAudioBecomingNoisy(true)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                DebugLogger.e("onPlayerError: code=${error.errorCode}, " +
                        "codeName=${error.errorCodeName}, msg=${error.message}", error)
                error.cause?.let {
                    DebugLogger.e("  cause: ${it.javaClass.simpleName}: ${it.message}")
                }
                if (!player.playWhenReady) {
                    DebugLogger.w("  Ignoring error: playWhenReady=false")
                    return
                }
                if (playbackMode == PlaybackMode.ARCHIVE) {
                    DebugLogger.i("  AOD error — recovering at playhead")
                    recoverAod(player)
                    return
                }
                // Buffer mode: local ring reads shouldn't network-error; re-open at the playhead
                // (the recorder owns live reconnects).
                DebugLogger.i("  Buffer error — re-opening at playhead")
                recoverBuffer(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val stateName = playbackStateName(playbackState)
                val bufferedMs = player.bufferedPosition - player.currentPosition
                DebugLogger.i("onPlaybackStateChanged: $stateName " +
                        "(buffered=${bufferedMs}ms, position=${player.currentPosition}ms, " +
                        "playWhenReady=${player.playWhenReady})")

                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        cancelStabilityReset()
                        scheduleBufferingCheck(player)
                    }
                    Player.STATE_READY -> {
                        cancelBufferingTimeout()
                        val now = System.currentTimeMillis()
                        if (lastPlaybackReadyTime > 0) {
                            val gap = now - lastPlaybackReadyTime
                            DebugLogger.i("  Time since last READY: ${gap}ms")
                        }
                        lastPlaybackReadyTime = now
                        playbackStartCount++
                        DebugLogger.i("  Playback ready (#$playbackStartCount). Retry timer reset.")
                        retryStartTime = 0L
                        inRetryState = false
                        consecutiveRetryFailures = 0
                        scheduleStabilityReset()
                    }
                    Player.STATE_ENDED -> {
                        if (playbackMode == PlaybackMode.ARCHIVE) {
                            DebugLogger.i("  AOD reached end of window — extending at live edge")
                            extendAtLiveEdge(player)
                        } else {
                            // Ring reads block at the tail, so this only happens if the recorder went
                            // away. Re-open at the playhead.
                            DebugLogger.w("  Buffer ENDED unexpectedly — re-opening at playhead")
                            recoverBuffer(player)
                        }
                    }
                    Player.STATE_IDLE -> {
                        DebugLogger.i("  Player IDLE")
                        cancelBufferingTimeout()
                    }
                    else -> cancelBufferingTimeout()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val reasonName = playWhenReadyReasonName(reason)
                DebugLogger.i("onPlayWhenReadyChanged: $playWhenReady, reason=$reasonName")
                if (!playWhenReady) {
                    adaptiveLoadControl.resetBuffer()
                    cancelBufferingTimeout()
                    cancelStabilityReset()
                    cancelLiveEdgeExtension()
                    inRetryState = false
                    consecutiveRetryFailures = 0
                    retryStartTime = 0L
                    // Stop downloading the live stream while paused/stopped (saves bandwidth);
                    // it restarts on the next play. Debounced so a transient toggle during a
                    // GO_LIVE / source switch can't tear the recorder down mid-start.
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                        scheduleRecorderStop(player)
                    }
                } else {
                    // Playback (re)wanted — never let a pending stop kill the recorder now.
                    cancelRecorderStop()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                DebugLogger.i("onIsPlayingChanged: $isPlaying " +
                        "(state=${playbackStateName(player.playbackState)}, " +
                        "playWhenReady=${player.playWhenReady})")
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                DebugLogger.i("onMediaItemTransition: uri=${mediaItem?.localConfiguration?.uri}, " +
                        "reason=$reason")
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                DebugLogger.d("onPositionDiscontinuity: reason=$reason, " +
                        "old=${oldPosition.positionMs}ms, new=${newPosition.positionMs}ms")
                // Frozen-ring watchdog: if buffer playback jumps backward on its own (the extractor
                // looping the buffered tail because the recorder died and the ring stopped growing),
                // force a clean recorder restart at the live edge instead of looping forever.
                if (isBufferMode() && player.playWhenReady &&
                    reason == Player.DISCONTINUITY_REASON_INTERNAL &&
                    oldPosition.positionMs - newPosition.positionMs > 1000L
                ) {
                    val now = System.currentTimeMillis()
                    if (now - lastBufferLoopRecoveryMs > 5000L) {
                        lastBufferLoopRecoveryMs = now
                        DebugLogger.w("Buffer looped backward (frozen ring) — restarting recorder at live edge")
                        liveBuffer?.stop()
                        goLive(player)
                    }
                }
            }
        })

        // No initial media item: live now plays from the local ring, set up on the first GO_LIVE.

        val intent = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent ?: Intent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(pendingIntent)
            .setCallback(SessionCallback())
            .build()

        registerNetworkCallback()
        logAudioFocusState()
        logBatteryOptimization()
        DebugLogger.i("=== PlaybackService.onCreate complete ===")
        DebugLogger.i("Log file: ${DebugLogger.getLogFilePath()}")
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        DebugLogger.i("=== PlaybackService.onDestroy ===")
        DebugLogger.i("Total playback-ready count this session: $playbackStartCount")
        handler.removeCallbacksAndMessages(null)
        raceJob?.cancel()
        serviceScope.cancel()
        unregisterNetworkCallback()
        liveBuffer?.stop()
        mediaSession?.run {
            player.release()
            release()
        }
        super.onDestroy()
    }

    private suspend fun raceStreamUrls(): String? {
        if (streamUrls.isEmpty()) return null
        DebugLogger.i("raceStreamUrls: probing ${streamUrls.size} URLs in parallel")

        val results = Array<Boolean>(streamUrls.size) { false }
        val timings = LongArray(streamUrls.size)

        withContext(Dispatchers.IO) {
            val jobs = streamUrls.mapIndexed { index, url ->
                launch {
                    val start = System.currentTimeMillis()
                    // Hard per-probe deadline: connectTimeout/readTimeout do NOT cover DNS
                    // resolution, so a probe can otherwise block ~90s when the network is down.
                    // withTimeoutOrNull cancels probeStream, which disconnects the connection and
                    // unblocks the stuck connect()/read().
                    val reachable = withTimeoutOrNull(probeTimeoutMs) { probeStream(url) } ?: false
                    val elapsed = System.currentTimeMillis() - start
                    results[index] = reachable
                    timings[index] = elapsed
                    DebugLogger.i("  probe[$index] ${if (reachable) "OK" else "FAIL"} " +
                            "in ${elapsed}ms: $url")
                }
            }
            jobs.forEach { it.join() }
        }

        for (i in results.indices) {
            if (results[i]) {
                DebugLogger.i("raceStreamUrls: winner = [$i] ${streamUrls[i]}")
                return streamUrls[i]
            }
        }
        DebugLogger.w("raceStreamUrls: ALL probes failed!")
        return null
    }

    private suspend fun probeStream(url: String): Boolean = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("Range", "bytes=0-1")
            }
            connection = conn
            // When this coroutine is cancelled (per-probe or whole-race timeout), disconnect()
            // unblocks a connect()/read() stuck on DNS resolution or a dead socket. Without this
            // the blocking call lived on as a zombie long after the race reported NONE.
            coroutineContext[Job]?.invokeOnCompletion { conn.disconnect() }
            conn.connect()
            val code = conn.responseCode
            val byte = conn.inputStream.use { it.read() }
            val ok = code in 200..399 && byte >= 0
            if (!ok) {
                DebugLogger.d("  probe detail: code=$code, byte=$byte for $url")
            }
            ok
        } catch (ex: Exception) {
            DebugLogger.d("  probe exception for $url: ${ex.javaClass.simpleName}: ${ex.message}")
            false
        } finally {
            connection?.disconnect()
        }
    }

    private fun restartWithRace(player: Player) {
        if (streamUrls.isEmpty()) return

        inRetryState = true
        cancelStabilityReset()

        val now = System.currentTimeMillis()
        if (retryStartTime == 0L) {
            retryStartTime = now
            DebugLogger.i("restartWithRace: first retry attempt started")
        } else {
            val elapsed = now - retryStartTime
            DebugLogger.i("restartWithRace: retry elapsed=${elapsed}ms / max=${maxRetryDurationMs}ms")
            if (elapsed > maxRetryDurationMs) {
                // Recovery gap exceeded 60s: stop hammering the stream with restarts. Halt playback
                // but keep playWhenReady=true so onAvailable() resumes the moment the network returns;
                // also schedule one delayed fresh attempt as a fallback.
                DebugLogger.w("restartWithRace: recovery gap exceeded ${maxRetryDurationMs}ms — " +
                        "stopping restart loop. Will resume on network return or in ${offlineFallbackMs}ms.")
                cancelBufferingTimeout()
                retryStartTime = 0L
                player.stop()
                handler.postDelayed({
                    if (player.playWhenReady && inRetryState) restartWithRace(player)
                }, offlineFallbackMs)
                return
            }
        }

        adaptiveLoadControl.onStreamBreak()

        cancelBufferingTimeout()
        raceJob?.cancel()
        raceJob = serviceScope.launch {
            DebugLogger.i("restartWithRace: launching race with 10s timeout")
            val raceStart = System.currentTimeMillis()
            val bestUrl = withTimeoutOrNull(10_000L) { raceStreamUrls() }
            val raceElapsed = System.currentTimeMillis() - raceStart
            DebugLogger.i("restartWithRace: race completed in ${raceElapsed}ms, " +
                    "result=${bestUrl ?: "NONE"}")

            if (bestUrl != null && player.playWhenReady) {
                consecutiveRetryFailures = 0
                DebugLogger.i("restartWithRace: switching to $bestUrl")
                player.stop()
                player.setMediaItem(createMediaItem(bestUrl))
                player.prepare()
                player.play()
            } else if (player.playWhenReady) {
                consecutiveRetryFailures++
                val backoff = min(3000L * consecutiveRetryFailures, 15_000L)
                DebugLogger.w("restartWithRace: no URL available (failure #$consecutiveRetryFailures), " +
                        "scheduling retry in ${backoff}ms")
                handler.postDelayed({
                    if (player.playWhenReady) restartWithRace(player)
                }, backoff)
            }
        }
    }

    private fun cancelBufferingTimeout() {
        if (bufferingTimeoutRunnable != null) {
            DebugLogger.d("cancelBufferingTimeout: clearing pending timeout")
        }
        bufferingTimeoutRunnable?.let { handler.removeCallbacks(it) }
        bufferingTimeoutRunnable = null
    }

    /**
     * Detects a genuinely stalled download instead of blindly restarting after a fixed timeout.
     * While buffering, if the buffer is still growing (data is arriving) we keep waiting — slow
     * networks recover on their own. We only restart when the buffer fails to advance, which means
     * the connection is actually dead. This avoids tearing down a healthy-but-slow stream.
     */
    private fun scheduleBufferingCheck(player: Player) {
        cancelBufferingTimeout()
        val startBuffered = player.totalBufferedDuration
        bufferingTimeoutRunnable = Runnable {
            if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                val nowBuffered = player.totalBufferedDuration
                val progress = nowBuffered - startBuffered
                if (progress >= minBufferProgressMs) {
                    DebugLogger.i("  Still buffering but data is arriving (+${progress}ms, " +
                            "buffered=${nowBuffered}ms) — continuing to wait.")
                    scheduleBufferingCheck(player)
                } else {
                    DebugLogger.w("  Buffering stalled: only +${progress}ms over " +
                            "${bufferingProgressCheckMs}ms (buffered=${nowBuffered}ms).")
                    when (playbackMode) {
                        PlaybackMode.ARCHIVE -> recoverAod(player)
                        // Buffer underrun = the recorder is reconnecting; keep waiting rather than
                        // tearing down, playback resumes when the ring starts filling again.
                        else -> {
                            DebugLogger.i("  Buffer underrun — waiting for recorder")
                            scheduleBufferingCheck(player)
                        }
                    }
                }
            } else {
                DebugLogger.d("  Buffering check fired but state resolved: " +
                        "${playbackStateName(player.playbackState)}")
            }
        }.also { handler.postDelayed(it, bufferingProgressCheckMs) }
    }

    /**
     * After playback has been stable for [stabilityResetMs], clear the adaptive buffer escalation so
     * a few isolated dropouts hours apart don't permanently inflate the required start buffer.
     */
    private fun scheduleStabilityReset() {
        cancelStabilityReset()
        stabilityResetRunnable = Runnable {
            adaptiveLoadControl.resetBuffer()
        }.also { handler.postDelayed(it, stabilityResetMs) }
    }

    private fun cancelStabilityReset() {
        stabilityResetRunnable?.let { handler.removeCallbacks(it) }
        stabilityResetRunnable = null
    }

    private fun createMediaItem(url: String): MediaItem {
        return MediaItem.Builder()
            .setUri(url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Bartók Rádió")
                    .setArtist("Magyar Rádió")
                    .setExtras(Bundle().apply {
                        putBoolean(KEY_IS_LIVE, true)
                        putLong(KEY_WINDOW_START, 0L)
                    })
                    .build()
            )
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .build()
            )
            .build()
    }

    /**
     * AOD (time-travel) media item. Finite file (no live configuration). Publishes the absolute
     * window start so the controller can map currentPosition → wall-clock time.
     */
    private fun createAodMediaItem(url: String, startMs: Long): MediaItem {
        return MediaItem.Builder()
            .setUri(url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Bartók Rádió")
                    .setArtist("Visszajátszás")
                    .setExtras(Bundle().apply {
                        putBoolean(KEY_IS_LIVE, false)
                        putLong(KEY_WINDOW_START, startMs)
                    })
                    .build()
            )
            .build()
    }

    /** Local DVR ring media item (livebuffer:// uri). [startMs] is the wall-clock at position 0. */
    private fun createBufferMediaItem(uri: android.net.Uri, startMs: Long, isLive: Boolean): MediaItem {
        return MediaItem.Builder()
            .setUri(uri)
            .setMimeType(androidx.media3.common.MimeTypes.AUDIO_MPEG)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Bartók Rádió")
                    .setArtist(if (isLive) "Élő adás" else "Visszajátszás")
                    .setExtras(Bundle().apply {
                        putBoolean(KEY_IS_LIVE, isLive)
                        putLong(KEY_WINDOW_START, startMs)
                    })
                    .build()
            )
            .build()
    }

    /**
     * Time-travel primitive. Loads a fresh AOD mp3 that begins at [targetAbsoluteMs] and ends at
     * "now", anchoring the player's position 0 to that absolute instant. All navigation
     * (jump buttons, scrub, program taps, live-edge re-anchor) funnels through here. Because the
     * CDN ignores Range requests, encoding the seek point in the URL avoids re-downloading.
     */
    private fun loadAod(player: Player, targetAbsoluteMs: Long) {
        // The archive isn't available right up to the present; requesting end=now 404s. Pull the
        // window end back behind the live edge, and keep start a bit before that so end > start.
        val liveEnd = System.currentTimeMillis() - liveLagMs
        val start = targetAbsoluteMs.coerceAtMost(liveEnd - 5_000L)
        // Cap the window so the CDN starts streaming quickly; extendAtLiveEdge continues past it.
        val end = min(start + maxWindowMs, liveEnd)
        val url = AodUrl.url(start, end)
        DebugLogger.i("loadAod: start=$start end=$end (window ${(end - start) / 1000}s) url=$url")

        // Keep the live recorder running so the buffer stays warm for an instant return to ÉLŐ.
        ensureRecorder()
        playbackMode = PlaybackMode.ARCHIVE
        windowStartMs = start
        cancelBufferingTimeout()
        cancelStabilityReset()
        cancelLiveEdgeExtension()
        raceJob?.cancel()
        inRetryState = false
        retryStartTime = 0L

        player.setMediaItem(createAodMediaItem(url, start))
        player.prepare()
        player.playWhenReady = true
        player.play()
        scheduleLiveEdgeExtension(player)
    }

    private fun ensureRecorder() {
        // Starting the recorder implies we want it alive — drop any debounced stop still pending.
        cancelRecorderStop()
        liveBuffer?.ensureStarted()
    }

    /**
     * Stop the live recorder after a short delay, but only if playback is still not wanted when the
     * delay elapses. Debouncing here is what breaks the June 30 loop: a GO_LIVE that momentarily
     * toggles playWhenReady false→true no longer stops the recorder out from under itself.
     */
    private fun scheduleRecorderStop(player: Player) {
        cancelRecorderStop()
        recorderStopRunnable = Runnable {
            recorderStopRunnable = null
            if (!player.playWhenReady) liveBuffer?.stop()
        }.also { handler.postDelayed(it, recorderStopDebounceMs) }
    }

    private fun cancelRecorderStop() {
        recorderStopRunnable?.let { handler.removeCallbacks(it) }
        recorderStopRunnable = null
    }

    /** Play "live" from the local ring (near the write head). */
    private fun goLive(player: Player) {
        val lb = liveBuffer ?: return
        ensureRecorder()
        cancelLiveEdgeExtension()
        val open = lb.openEdge()
        DebugLogger.i("goLive: buffer edge uri=${open.uri} start=${open.startMs}")
        playbackMode = PlaybackMode.LIVE
        windowStartMs = open.startMs
        playSource(player, createBufferMediaItem(open.uri, open.startMs, isLive = true))
    }

    /** Play recent history from the local ring at an absolute time. */
    private fun playBufferAt(player: Player, targetMs: Long) {
        val lb = liveBuffer ?: return
        ensureRecorder()
        cancelLiveEdgeExtension()
        val open = lb.openAtTime(targetMs)
        DebugLogger.i("playBufferAt: target=$targetMs uri=${open.uri} start=${open.startMs}")
        playbackMode = PlaybackMode.BUFFER_PAST
        windowStartMs = open.startMs
        playSource(player, createBufferMediaItem(open.uri, open.startMs, isLive = false))
    }

    /**
     * Buffer read error recovery. Returns to the live edge (which restarts/recreates the ring via
     * ensureRecorder) with a bounded backoff — this also breaks any error loop, since a genuine read
     * failure would otherwise re-fire on every re-open at the same byte.
     */
    private fun recoverBuffer(player: Player) {
        consecutiveRetryFailures++
        // Repeated buffer failures mean the ring itself is bad (e.g. an incompatible stream got
        // recorded into it). Reset the recorder so the next goLive rebuilds a clean ring instead of
        // re-opening the same corrupt one forever.
        if (consecutiveRetryFailures >= 3) {
            DebugLogger.w("recoverBuffer: ${consecutiveRetryFailures} failures — resetting recorder/ring")
            liveBuffer?.stop()
        }
        val backoff = min(1000L * consecutiveRetryFailures, 8000L)
        DebugLogger.w("recoverBuffer: returning to live edge in ${backoff}ms (failure #$consecutiveRetryFailures)")
        cancelBufferingTimeout()
        handler.postDelayed({
            if (isBufferMode() && player.playWhenReady) goLive(player)
        }, backoff)
    }

    private fun playSource(player: Player, item: MediaItem) {
        cancelBufferingTimeout()
        raceJob?.cancel()
        inRetryState = false
        retryStartTime = 0L
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
        player.play()
    }

    /** Recover an AOD stall/error by re-anchoring at the current playhead with a bounded backoff. */
    private fun recoverAod(player: Player) {
        val currentAbs = windowStartMs + player.currentPosition.coerceAtLeast(0L)
        consecutiveRetryFailures++
        val backoff = min(2000L * consecutiveRetryFailures, 10_000L)
        DebugLogger.w("recoverAod: re-anchor at $currentAbs in ${backoff}ms (failure #$consecutiveRetryFailures)")
        cancelBufferingTimeout()
        handler.postDelayed({
            if (playbackMode == PlaybackMode.ARCHIVE && player.playWhenReady) loadAod(player, currentAbs)
        }, backoff)
    }

    /**
     * Called when AOD playback reaches (or nears) the end of the loaded window. If enough new audio
     * has been recorded since the window was built, re-anchor at the playhead to pick it up;
     * otherwise we've caught the live edge — wait for the archive to grow and retry.
     */
    private fun extendAtLiveEdge(player: Player) {
        if (playbackMode != PlaybackMode.ARCHIVE || !player.playWhenReady) return
        val now = System.currentTimeMillis()
        val currentAbs = windowStartMs + player.currentPosition.coerceAtLeast(0L)
        // If the playhead has caught up into the local ring's coverage, hand off to the DVR and ride
        // it smoothly to live — instead of fetching ever-smaller AOD windows that rebuffer every few
        // seconds near the edge (the "breaks every 8s" report).
        if (liveBuffer?.hasTime(currentAbs) == true) {
            DebugLogger.i("extendAtLiveEdge: caught ring coverage — handing off to DVR ring")
            playBufferAt(player, currentAbs)
            return
        }
        // Only re-anchor when there's a worthwhile amount of *reachable* new archive. AOD lags ~60s,
        // so measuring against `now` (not the reachable edge) built tiny windows that ended instantly.
        val reachableNew = (now - liveLagMs) - currentAbs
        if (reachableNew >= liveEdgeMinNewMs) {
            DebugLogger.i("extendAtLiveEdge: ${reachableNew / 1000}s reachable new audio — re-anchoring")
            loadAod(player, currentAbs)
        } else {
            DebugLogger.i("extendAtLiveEdge: only ${reachableNew}ms reachable new — waiting ${liveEdgeWaitMs}ms")
            handler.postDelayed({ extendAtLiveEdge(player) }, liveEdgeWaitMs)
        }
    }

    private fun scheduleLiveEdgeExtension(player: Player) {
        cancelLiveEdgeExtension()
        liveEdgeRunnable = Runnable {
            if (playbackMode == PlaybackMode.ARCHIVE && player.playWhenReady) {
                val dur = player.duration
                val pos = player.currentPosition
                if (dur != C.TIME_UNSET && dur - pos <= liveEdgeThresholdMs) {
                    extendAtLiveEdge(player)
                } else {
                    scheduleLiveEdgeExtension(player)
                }
            }
        }.also { handler.postDelayed(it, liveEdgeCheckMs) }
    }

    private fun cancelLiveEdgeExtension() {
        liveEdgeRunnable?.let { handler.removeCallbacks(it) }
        liveEdgeRunnable = null
    }

    /** Handles the custom session commands sent by the UI (time-travel / go-live). */
    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_TIME_TRAVEL, Bundle.EMPTY))
                .add(SessionCommand(CMD_GO_LIVE, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val player = session.player
            when (customCommand.customAction) {
                CMD_TIME_TRAVEL -> {
                    val startMs = args.getLong(KEY_START_MS, 0L)
                    DebugLogger.i("onCustomCommand: TIME_TRAVEL startMs=$startMs")
                    if (startMs > 0L) {
                        val lb = liveBuffer
                        val now = System.currentTimeMillis()
                        // Ring for anything it holds, and for targets too close to the live edge for
                        // AOD to serve — playBufferAt clamps to the oldest buffered sample, so a short
                        // rewind right after going live plays from there instead of dropping into the
                        // AOD dead zone (the every-8s rebuffer loop). Older targets → archive.
                        if (lb != null && (lb.hasTime(startMs) || startMs > now - ringPreferMs)) {
                            playBufferAt(player, startMs)
                        } else {
                            loadAod(player, startMs)
                        }
                    }
                }
                CMD_GO_LIVE -> {
                    DebugLogger.i("onCustomCommand: GO_LIVE")
                    goLive(player)
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun loadStreamUrls(): List<String> {
        return try {
            assets.open("streams.txt").bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() && !it.trimStart().startsWith('#') }.toList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun registerNetworkCallback() {
        try {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    DebugLogger.i("NETWORK: available (${describeNetwork(cm, network)})")
                    triggerResumeIfRetrying("network available")
                }
                override fun onLost(network: Network) {
                    DebugLogger.w("NETWORK: lost")
                }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val downKbps = caps.linkDownstreamBandwidthKbps
                    val upKbps = caps.linkUpstreamBandwidthKbps
                    DebugLogger.d("NETWORK: capabilities changed — down=${downKbps}kbps, up=${upKbps}kbps, " +
                            "wifi=${caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)}, " +
                            "cell=${caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)}")
                    // onAvailable does NOT fire when an existing network (e.g. WiFi) merely regains
                    // connectivity, only onCapabilitiesChanged does. Treat a validated link here as a
                    // resume signal too, so a WiFi blip recovers in seconds instead of waiting for the
                    // multi-minute offline fallback.
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                        triggerResumeIfRetrying("network validated")
                    }
                }
            }.also { cm.registerNetworkCallback(request, it) }
            // Log current state
            val active = cm.activeNetwork
            if (active != null) {
                DebugLogger.i("NETWORK: current = ${describeNetwork(cm, active)}")
            } else {
                DebugLogger.w("NETWORK: no active network!")
            }
        } catch (ex: Exception) {
            DebugLogger.e("Failed to register network callback", ex)
        }
    }

    /**
     * Called when the network becomes usable again. If we're mid-recovery (including after the
     * restart loop gave up and is waiting out the offline fallback), kick off a fresh race
     * immediately. Guarded by raceJob so the flood of onCapabilitiesChanged callbacks can't stack
     * up overlapping restarts.
     */
    private fun triggerResumeIfRetrying(reason: String) {
        // Live reconnects are now owned by the LiveBuffer recorder, and AOD recovers via recoverAod;
        // the legacy race only runs if inRetryState was set (it no longer is for playback).
        if (!inRetryState || raceJob?.isActive == true) return
        handler.post {
            val p = mediaSession?.player ?: return@post
            if (inRetryState && p.playWhenReady && raceJob?.isActive != true) {
                DebugLogger.i("NETWORK: usable ($reason) during retry — triggering fresh restartWithRace")
                retryStartTime = 0L
                consecutiveRetryFailures = 0
                restartWithRace(p)
            }
        }
    }

    private fun unregisterNetworkCallback() {
        try {
            networkCallback?.let {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(it)
            }
        } catch (_: Exception) {}
    }

    private fun describeNetwork(cm: ConnectivityManager, network: Network): String {
        val caps = cm.getNetworkCapabilities(network) ?: return "unknown"
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Other"
        }
        return "$type (down=${caps.linkDownstreamBandwidthKbps}kbps)"
    }

    @Suppress("DEPRECATION")
    private fun logAudioFocusState() {
        try {
            val am = getSystemService(AudioManager::class.java)
            DebugLogger.i("AUDIO: mode=${am.mode}, " +
                    "musicActive=${am.isMusicActive}, " +
                    "speakerOn=${am.isSpeakerphoneOn}, " +
                    "btScoOn=${am.isBluetoothScoOn}")
        } catch (ex: Exception) {
            DebugLogger.e("Failed to log audio state", ex)
        }
    }

    private fun logBatteryOptimization() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            val ignoringOptimizations = pm.isIgnoringBatteryOptimizations(packageName)
            DebugLogger.i("BATTERY: ignoringOptimizations=$ignoringOptimizations")
            if (!ignoringOptimizations) {
                DebugLogger.w("BATTERY: App is NOT exempt from battery optimization — " +
                        "this may cause playback stops in background!")
            }
        } catch (ex: Exception) {
            DebugLogger.e("Failed to check battery optimization", ex)
        }
    }

    private fun playbackStateName(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "UNKNOWN($state)"
    }

    private fun playWhenReadyReasonName(reason: Int): String = when (reason) {
        Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "USER_REQUEST"
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "AUDIO_FOCUS_LOSS"
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "AUDIO_BECOMING_NOISY"
        Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "REMOTE"
        Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "END_OF_MEDIA_ITEM"
        Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "SUPPRESSED_TOO_LONG"
        else -> "UNKNOWN($reason)"
    }

    /**
     * Extends DefaultLoadControl to make the playback start buffer adaptive.
     * Each stream break increases the required buffer before playback starts by 2 seconds (so the
     * player builds a larger cushion after repeated interruptions), capped at [MAX_START_BUFFER_US]
     * so the requirement always stays reachable. Resets on manual stop and after a stretch of stable
     * playback (see scheduleStabilityReset), so isolated dropouts don't permanently inflate it.
     */
    @UnstableApi
    private class AdaptiveLoadControl : DefaultLoadControl(
        defaultAllocator,
        DEFAULT_MIN_BUFFER_MS,
        DEFAULT_MAX_BUFFER_MS,
        DEFAULT_BUFFER_FOR_PLAYBACK_MS,
        DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        DEFAULT_TARGET_BUFFER_BYTES,
        DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS,
        DEFAULT_BACK_BUFFER_DURATION_MS,
        DEFAULT_RETAIN_BACK_BUFFER_FROM_KEYFRAME
    ) {
        companion object {
            private val defaultAllocator =
                androidx.media3.exoplayer.upstream.DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
            private const val STEP_US = 2_000_000L // +2 seconds per break
            private val INITIAL_PLAYBACK_US = Util.msToUs(DEFAULT_BUFFER_FOR_PLAYBACK_MS.toLong())
            private val INITIAL_REBUFFER_US = Util.msToUs(DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS.toLong())
            // Cap the adaptive *start* buffer low enough that it can always be filled within a couple
            // of buffering-progress windows. The old cap (the 50s min-buffer) let the required start
            // buffer climb past what could ever be buffered before the stall check fired, producing an
            // unrecoverable restart loop.
            private val MAX_START_BUFFER_US = Util.msToUs(10_000L)
        }

        @Volatile
        private var breakCount = 0
        private var lastDiagLogMs = 0L

        fun onStreamBreak() {
            breakCount++
            val cappedUs = min(INITIAL_PLAYBACK_US + breakCount * STEP_US, MAX_START_BUFFER_US)
            DebugLogger.i("ADAPTIVE: Stream break #$breakCount — " +
                    "playback start buffer now: ${cappedUs / 1_000_000.0}s " +
                    "(cap ${MAX_START_BUFFER_US / 1_000_000}s)")
        }

        fun resetBuffer() {
            if (breakCount > 0) {
                DebugLogger.i("ADAPTIVE: buffer reset (was break #$breakCount)")
                breakCount = 0
            }
        }

        override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
            val bufferedDurationUs = Util.getPlayoutDurationForMediaDuration(
                parameters.bufferedDurationUs, parameters.playbackSpeed
            )
            val adaptivePlaybackUs = min(INITIAL_PLAYBACK_US + breakCount * STEP_US, MAX_START_BUFFER_US)
            val adaptiveRebufferUs = min(INITIAL_REBUFFER_US + breakCount * STEP_US, MAX_START_BUFFER_US)
            var minBufferDurationUs = if (parameters.rebuffering) adaptiveRebufferUs else adaptivePlaybackUs
            if (parameters.targetLiveOffsetUs != C.TIME_UNSET) {
                minBufferDurationUs = min(parameters.targetLiveOffsetUs / 2, minBufferDurationUs)
            }
            val shouldStart = minBufferDurationUs <= 0 || bufferedDurationUs >= minBufferDurationUs
            // shouldStartPlayback is polled ~100x/sec; throttle the diagnostic to once a second so it
            // doesn't bury the rest of the log (it was the bulk of the 10 MB captured).
            if (parameters.rebuffering || !shouldStart) {
                val now = System.currentTimeMillis()
                if (now - lastDiagLogMs >= 1000L) {
                    lastDiagLogMs = now
                    DebugLogger.d("shouldStartPlayback: buffered=${bufferedDurationUs / 1000}ms, " +
                            "required=${minBufferDurationUs / 1000}ms, rebuffering=${parameters.rebuffering}, " +
                            "start=$shouldStart, breaks=$breakCount")
                }
            }
            return shouldStart
        }
    }
}

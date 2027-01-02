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
import androidx.media3.common.ForwardingPlayer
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
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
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
        const val KEY_END_MS = "endMs"            // TIME_TRAVEL arg: play only up to here, then pause
        const val KEY_SEEK = "seek"               // TIME_TRAVEL arg: a step or resume, not a new choice
        const val KEY_IS_LIVE = "isLive"          // MediaMetadata extra: live vs AOD
        const val KEY_WINDOW_START = "windowStartMs" // MediaMetadata extra: AOD window start (epoch ms)
        const val KEY_SOURCE_STATUS = "sourceStatus" // session extra: why the audio is stuck/stuttering, or absent
        // Settings (shared with MainActivity).
        const val PREFS_NAME = "bartok_prefs"
        const val KEY_SIMPLE_BUFFERING = "simple_buffering"
        // Simple buffering is the default. Read it through this constant everywhere — the service
        // and the settings UI must agree, and a mismatch would show the switch in the wrong
        // position. Users who explicitly toggled it keep their stored choice.
        const val DEFAULT_SIMPLE_BUFFERING = true
        // Progressive default is 3; a WiFi↔cellular handoff regularly outlasts that.
        private const val LIVE_LOAD_RETRIES = 6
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
    private var stalledBufferChecks = 0

    // --- Playback source state ---
    // LIVE/BUFFER_PAST read from the local DVR ring (LiveBuffer); LIVE_DIRECT plays the stream URL
    // straight from the network (simple buffering); ARCHIVE streams the AOD CDN.
    private enum class PlaybackMode { LIVE, BUFFER_PAST, LIVE_DIRECT, ARCHIVE }
    @Volatile private var playbackMode = PlaybackMode.LIVE
    private fun isBufferMode() = playbackMode == PlaybackMode.LIVE || playbackMode == PlaybackMode.BUFFER_PAST
    private fun isLiveMode() = playbackMode == PlaybackMode.LIVE || playbackMode == PlaybackMode.LIVE_DIRECT

    // Wall-clock moment live last went quiet — paused, or held silent by a transient audio-focus
    // loss such as a phone call. 0 while it plays. A plain resume would play out whatever ExoPlayer
    // buffered back then (it keeps loading while paused, up to MAX_BUFFER_MS = 90s), and in simple
    // mode the socket behind that buffer has usually been dropped by the server long since.
    private var liveSilentSinceMs = 0L
    // Shorter pauses resume in place (seamless, just time-shifted); longer ones re-open live.
    private val liveResumeStaleMs = 30_000L
    // Live that opens on audio more than this much older than it should be (now minus the lead) is
    // stale. Healthy, the ring's edge is current to within a second or two, and a stalled connection
    // either catches up or is replaced by LiveBuffer's standby within seconds of the player running
    // dry; a pause is what exceeds it — the phone suspends the recorder with the CPU once the player
    // drops its wake lock, so the ring stops at the moment of the pause.
    private val liveEdgeStaleMs = 15_000L

    // --- Buffering strategy ---
    // true (default) = simple: ExoPlayer plays the live URL directly. Low latency, no recorder and
    //   no ring file; a network blip is audible, and each one buys a bigger cushion via the
    //   AdaptiveLoadControl ladder. Rewinds have no ring to read, so they all go to the AOD archive.
    // false = the DVR ring: one recorder feeds a local ring and playback runs a few tens of seconds
    //   behind the write head, so recorder reconnects pass unheard — at the cost of that lead
    //   showing up as latency. Also what makes sub-minute rewinds exact.
    @Volatile private var simpleBuffering = DEFAULT_SIMPLE_BUFFERING
    private lateinit var prefs: android.content.SharedPreferences
    // Field (not a lambda passed inline): SharedPreferences keeps only a weak reference to the
    // listener, so an unheld one is collected and the setting silently stops taking effect.
    private val prefListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key != KEY_SIMPLE_BUFFERING) return@OnSharedPreferenceChangeListener
            val enabled = p.getBoolean(KEY_SIMPLE_BUFFERING, DEFAULT_SIMPLE_BUFFERING)
            if (enabled == simpleBuffering) return@OnSharedPreferenceChangeListener
            simpleBuffering = enabled
            DebugLogger.i("SETTINGS: simple buffering = $enabled")
            // Re-enter live through the newly selected path so the change is audible immediately.
            // ARCHIVE is unaffected (it never reads the ring), so leave it playing.
            val player = mediaSession?.player ?: return@OnSharedPreferenceChangeListener
            if (playbackMode != PlaybackMode.ARCHIVE && player.playWhenReady) goLive(player)
        }
    // Absolute epoch time (ms) of the currently-loaded source's position 0.
    private var windowStartMs = 0L
    private var liveEdgeRunnable: Runnable? = null
    // The starred subprogramme being played by itself, if any. Outlives the source: a long one spans
    // several archive windows, and errors re-open it.
    private var singlePiece: SinglePiece? = null
    private var pieceEndRunnable: Runnable? = null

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
    // Shortest AOD window worth building. Must stay comfortably above liveEdgeMinNewMs (30s).
    private val minAodWindowMs = 120_000L

    private lateinit var adaptiveLoadControl: AdaptiveLoadControl

    // --- Source status for the UI ---
    // Why the audio is stuck or stuttering, as one line the controller shows (session extras) in
    // place of a bare spinner — e.g. the provider's servers being down (Nov 16).
    private val statusCheckMs = 2_000L
    private val stuckBeforeStatusMs = 6_000L      // silent this long before blaming the source
    private val slowRatio = 0.9                   // delivered below this × real time → it stutters
    private val slowClearRatio = 0.95             // …and the line stays until it's back above this
    private val recentBreakMs = 90_000L           // …said only once it has actually stuttered
    private var statusRunnable: Runnable? = null
    private var publishedStatus: String? = null
    private var stuckSinceMs = 0L                 // playback wanted but silent since; 0 while it plays
    private var lastAudibleBreakMs = 0L
    private var slowShown = false                 // hysteresis: the "slow" line blinked on and off
    // Last failed ExoPlayer load (archive, simple mode); the ring's recorder keeps its own.
    @Volatile private var lastLoadError: Pair<Long, Throwable>? = null
    // (wall ms, buffered position ms) per check for the current item: how fast audio arrives.
    private val deliverySamples = ArrayDeque<Pair<Long, Long>>()
    private var deliveryItem: MediaItem? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    // Resumes playback when the Bluetooth speaker that dropped out comes back (walked out of range).
    private var speakerWatcher: SpeakerReturnWatcher? = null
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

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        SavedAudio.load(this)
        simpleBuffering = prefs.getBoolean(KEY_SIMPLE_BUFFERING, DEFAULT_SIMPLE_BUFFERING)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        DebugLogger.i("Buffering strategy: ${if (simpleBuffering) "SIMPLE (direct stream)" else "DVR ring"}")

        adaptiveLoadControl = AdaptiveLoadControl()

        speakerWatcher = SpeakerReturnWatcher(
            this, handler,
            onWaitChanged = ::onSpeakerWaitChanged,
            onReturned = ::resumeOnSpeakerReturn
        ).also { it.start() }

        // Single live downloader feeding a local ring; ExoPlayer reads it via livebuffer:// URIs.
        // Archive (https) media items fall through to the HTTP source.
        // filesDir (not cacheDir, which the OS can evict out from under a running recorder).
        // MP3-only: the ring assumes one CBR MP3 format (for byte↔time mapping and MP3's
        // self-syncing seek). Recording the OGG fallback into it produced an unplayable ring.
        val bufferUrls = streamUrls.filter { it.contains(".mp3", ignoreCase = true) }
            .ifEmpty { streamUrls }
        liveBuffer = LiveBuffer(File(filesDir, "live_buffer.ring"), bufferUrls)
        val dataSourceFactory = DvrDataSourceFactory(liveBuffer!!, SavedAudio.withCode(DefaultHttpDataSource.Factory()))

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                // Retry a failed live load in place rather than surfacing an error that forces a
                // full teardown: reconnecting the HTTP source keeps the player's buffer and
                // position, which is the difference between a hiccup and a restart.
                DefaultMediaSourceFactory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(LIVE_LOAD_RETRIES))
            )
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

        // Load errors ExoPlayer retries quietly are still the best clue to why nothing plays.
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean
            ) {
                lastLoadError = System.currentTimeMillis() to error
            }
        })

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                lastLoadError = System.currentTimeMillis() to error
                DebugLogger.e("onPlayerError: code=${error.errorCode}, " +
                        "codeName=${error.errorCodeName}, msg=${error.message}", error)
                error.cause?.let {
                    DebugLogger.e("  cause: ${it.javaClass.simpleName}: ${it.message}")
                }
                if (!player.playWhenReady) {
                    DebugLogger.w("  Ignoring error: playWhenReady=false")
                    return
                }
                when (playbackMode) {
                    PlaybackMode.ARCHIVE -> {
                        DebugLogger.i("  AOD error — recovering at playhead")
                        recoverAod(player)
                    }
                    // Simple mode: the socket *is* the playback source, so a network error means
                    // reconnect — pick the best-responding URL and start over.
                    PlaybackMode.LIVE_DIRECT -> {
                        DebugLogger.i("  Direct stream error — restarting with URL race")
                        restartWithRace(player)
                    }
                    // Buffer mode: local ring reads shouldn't network-error; re-open at the playhead
                    // (the recorder owns live reconnects).
                    else -> {
                        DebugLogger.i("  Buffer error — re-opening at playhead")
                        recoverBuffer(player)
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val stateName = playbackStateName(playbackState)
                val bufferedMs = player.bufferedPosition - player.currentPosition
                DebugLogger.i("onPlaybackStateChanged: $stateName " +
                        "(buffered=${bufferedMs}ms, position=${player.currentPosition}ms, " +
                        "playWhenReady=${player.playWhenReady})")
                updateRingStarvation(player)

                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        cancelStabilityReset()
                        if (player.playWhenReady && player.currentPosition > 0) {
                            lastAudibleBreakMs = System.currentTimeMillis()
                        }
                        // A stall part-way into buffer playback is an audible break. Raise the lead
                        // the next live open starts with; a cold start (position 0) isn't a break,
                        // which is what keeps play instant.
                        if (isBufferMode() && player.playWhenReady && player.currentPosition > 0) {
                            liveBuffer?.escalateLead()
                        }
                        // Same bargain in simple mode, minus the ring: the break is already silent,
                        // so spend a little more of it and come back with a bigger cushion.
                        if (playbackMode == PlaybackMode.LIVE_DIRECT && player.playWhenReady &&
                            player.currentPosition > 0
                        ) {
                            adaptiveLoadControl.onStreamBreak()
                        }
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
                        DebugLogger.i("  Playback ready (#$playbackStartCount)" +
                                (liveBuffer?.let { " lead=${it.leadSeconds()}s" } ?: "") +
                                ". Retry timer reset.")
                        retryStartTime = 0L
                        inRetryState = false
                        consecutiveRetryFailures = 0
                        stalledBufferChecks = 0
                        scheduleStabilityReset()
                    }
                    Player.STATE_ENDED -> {
                        if (playbackMode == PlaybackMode.ARCHIVE) {
                            DebugLogger.i("  AOD reached end of window — extending at live edge")
                            extendAtLiveEdge(player)
                        } else if (playbackMode == PlaybackMode.LIVE_DIRECT) {
                            // A live stream only "ends" when the server closed the connection.
                            DebugLogger.w("  Direct stream ENDED — restarting with URL race")
                            restartWithRace(player)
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
                        // Idle without an error is a stop; idle from an error is re-opened instead.
                        if (player.playerError == null) {
                            // On purpose (e.g. the sleep timer ran out): a returning speaker
                            // mustn't start it again.
                            speakerWatcher?.cancel("playback stopped")
                            // A stop that leaves playWhenReady set (a STOP media key, e.g. from a
                            // Bluetooth device) still means stopped. Left like that, nothing paused
                            // the recorder — it ran on for two hours, the status line claiming a
                            // retry, and the stale ring was what live opened on next (Nov 30 20:28).
                            // Our own stops before a reconnect keep playback wanted, deliberately.
                            if (player.playWhenReady && !inRetryState && raceJob?.isActive != true) {
                                DebugLogger.i("  Stopped with playback still wanted — completing the stop")
                                player.playWhenReady = false
                            }
                        }
                    }
                    else -> cancelBufferingTimeout()
                }
                // Clears the status line the moment sound is back.
                refreshSourceStatus(player)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val reasonName = playWhenReadyReasonName(reason)
                DebugLogger.i("onPlayWhenReadyChanged: $playWhenReady, reason=$reasonName")
                updateRingStarvation(player)
                if (playWhenReady) startStatusChecks() else stopStatusChecks()
                if (playWhenReady) watchPieceEnd(player) else cancelPieceEndWatch()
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
                        scheduleRecorderStop(player, recorderStopDebounceMs)
                    } else if (playbackMode == PlaybackMode.LIVE) {
                        // Headphones out, focus taken: kept briefly so a quick resume continues in
                        // place. Past liveResumeStaleMs a resume re-opens live anyway, and meanwhile
                        // the recorder only downloads in bursts whenever the phone wakes.
                        scheduleRecorderStop(player, liveResumeStaleMs)
                    }
                    if (isLiveMode() && liveSilentSinceMs == 0L) {
                        liveSilentSinceMs = System.currentTimeMillis()
                    }
                    // The output went away under us — typically the Bluetooth speaker dropping out
                    // of range. Wait for it to come back. (Before Media3 hears of the pause: the
                    // foreground decision it is about to make depends on this.)
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                        speakerWatcher?.onBecameNoisy()
                    }
                } else {
                    speakerWatcher?.cancel("playback resumed")
                    // Playback (re)wanted — never let a pending stop kill the recorder now.
                    cancelRecorderStop()
                    // Staleness was already judged by LiveResumePlayer before this resume got here.
                    if (player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                        liveSilentSinceMs = 0L
                    }
                }
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                DebugLogger.i("onPlaybackSuppressionReasonChanged: $playbackSuppressionReason")
                if (!player.playWhenReady) return
                if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                    // e.g. a phone call: playWhenReady stays true, so no pause event marks this.
                    if (isLiveMode() && liveSilentSinceMs == 0L) {
                        liveSilentSinceMs = System.currentTimeMillis()
                    }
                    return
                }
                // Focus is back. ExoPlayer resumes by itself — from the buffer it held before the
                // call, which after a long call is minutes behind and its socket long dead.
                if (liveResumeIsStale()) {
                    DebugLogger.i("Suppression over after ${silentSeconds()}s — re-opening live " +
                            "instead of the stale buffer")
                    goLive(player)
                } else {
                    liveSilentSinceMs = 0L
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

        mediaSession = MediaSession.Builder(this, LiveResumePlayer(player))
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
        speakerWatcher?.stop()
        raceJob?.cancel()
        serviceScope.cancel()
        if (::prefs.isInitialized) prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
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

        // Simple mode already escalated when the break became audible (STATE_BUFFERING); counting
        // the restart too would climb the ladder twice for one event.
        if (!simpleBuffering) adaptiveLoadControl.onStreamBreak()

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
        val startRingBytes = liveBuffer?.writtenBytes() ?: 0L
        bufferingTimeoutRunnable = Runnable {
            if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                val nowBuffered = player.totalBufferedDuration
                val progress = nowBuffered - startBuffered
                if (progress >= minBufferProgressMs) {
                    DebugLogger.i("  Still buffering but data is arriving (+${progress}ms, " +
                            "buffered=${nowBuffered}ms) — continuing to wait.")
                    stalledBufferChecks = 0
                    scheduleBufferingCheck(player)
                } else {
                    DebugLogger.w("  Buffering stalled: only +${progress}ms over " +
                            "${bufferingProgressCheckMs}ms (buffered=${nowBuffered}ms).")
                    when (playbackMode) {
                        PlaybackMode.ARCHIVE -> recoverAod(player)
                        // Simple mode has no ring to ride out the gap. A restart throws away the
                        // cushion and costs a full reconnect, and ExoPlayer is retrying the load
                        // in place meanwhile, so give it a second window before tearing down.
                        PlaybackMode.LIVE_DIRECT -> {
                            stalledBufferChecks++
                            if (stalledBufferChecks >= 2) {
                                stalledBufferChecks = 0
                                DebugLogger.w("  Direct stream stalled twice — restarting with URL race")
                                restartWithRace(player)
                            } else {
                                DebugLogger.i("  Direct stream stalled (window #$stalledBufferChecks) " +
                                        "— letting the in-place retry try once more")
                                scheduleBufferingCheck(player)
                            }
                        }
                        // Buffer underrun = the recorder's connection went quiet. Keep waiting rather
                        // than tearing down: LiveBuffer either gets the stall replayed by the server
                        // or switches to its standby connection, and playback resumes from the ring.
                        // (Kicking the connection from here, as this used to after 16s, threw away
                        // the audio the server was holding for it.)
                        else -> {
                            val ringGrewMs = ((liveBuffer?.writtenBytes() ?: 0L) - startRingBytes) *
                                    1000L / LiveBuffer.BYTES_PER_SEC
                            if (ringGrewMs >= minBufferProgressMs) {
                                DebugLogger.i("  Buffer underrun but ring is filling (+${ringGrewMs}ms) " +
                                        "— waiting for the player to catch up")
                            } else {
                                DebugLogger.i("  Buffer underrun, ring not growing — recorder waiting " +
                                        "on its connection (a standby takes over once connected)")
                            }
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
        // Not in simple mode: that cushion was paid for in dead air the user already heard, and on a
        // 1x-throttled stream it cannot be re-earned for free — dropping it after 30 stable seconds
        // means paying the same silence again at the next blip. (LiveBuffer's lead likewise never
        // de-escalates within a session.) A manual stop still resets it, via resetBuffer().
        if (simpleBuffering) return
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
        // Pull the start back far enough that the window is worth loading. `end` is capped at the
        // archive edge, so clamping start to just short of it collapsed both ends together and
        // produced a 5-second file (field log 2026-08-19 15:15:18) that played out at once and then
        // re-anchored every ~45s. extendAtLiveEdge only re-anchors without waiting when at least
        // liveEdgeMinNewMs of new archive exists, and the reachable-new figure it sees equals the
        // window length — so keeping the window well above that threshold is what makes AOD
        // self-sustaining near the edge.
        val saved = SavedAudio.isOn && SavedAudio.isGone(SavedAudio.startFor(targetAbsoluteMs))
        val start = if (saved) SavedAudio.startFor(targetAbsoluteMs)
            else targetAbsoluteMs.coerceAtMost(liveEnd - minAodWindowMs)
        // Cap the window so the CDN starts streaming quickly; extendAtLiveEdge continues past it.
        // What the radio no longer has comes from our own copies, if that option is on.
        val end = min(start + maxWindowMs, if (saved) SavedAudio.midnightAfter(start) else liveEnd)
        val url = if (saved) SavedAudio.url(start, end) else AodUrl.url(start, end)
        DebugLogger.i("loadAod: start=$start end=$end (window ${(end - start) / 1000}s) url=$url")

        // The archive is a finite file the CDN serves faster than 1x, so it wants the ring
        // profile's quick thresholds, not the live cushion ladder.
        adaptiveLoadControl.setSimpleMode(false)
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
        // A saved window is played to its end (STATE_ENDED): extending early near midnight would
        // open ever shorter pieces of the same day.
        if (!saved) scheduleLiveEdgeExtension(player)
    }

    /**
     * Tell the ring whether the player sits silent waiting on it. Until it does, LiveBuffer keeps
     * waiting on a quiet connection (losing nothing); from then on, waiting is audible.
     */
    private fun updateRingStarvation(player: Player) {
        liveBuffer?.setPlayerStarved(
            player.playbackState == Player.STATE_BUFFERING && player.playWhenReady && isBufferMode()
        )
    }

    /** Judge the source every [statusCheckMs] while playback is wanted. */
    private fun startStatusChecks() {
        if (statusRunnable != null) return
        statusRunnable = object : Runnable {
            override fun run() {
                val player = mediaSession?.player ?: return
                sampleDelivery(player)
                refreshSourceStatus(player)
                handler.postDelayed(this, statusCheckMs)
            }
        }.also { handler.postDelayed(it, statusCheckMs) }
    }

    private fun stopStatusChecks() {
        statusRunnable?.let { handler.removeCallbacks(it) }
        statusRunnable = null
        resetSourceStatus()
    }

    private fun resetSourceStatus() {
        stuckSinceMs = 0L
        slowShown = false
        lastLoadError = null
        deliverySamples.clear()
        deliveryItem = null
        publishStatus(null)
    }

    private fun sampleDelivery(player: Player) {
        val item = player.currentMediaItem
        val now = System.currentTimeMillis()
        val buffered = player.bufferedPosition
        // A new item, or the buffered position jumping back (a re-open), starts the measurement over.
        if (item !== deliveryItem || (deliverySamples.isNotEmpty() && buffered < deliverySamples.last().second)) {
            deliverySamples.clear()
            deliveryItem = item
        }
        deliverySamples.addLast(now to buffered)
        while (deliverySamples.size > 1 && now - deliverySamples.first().first > 30_000L) {
            deliverySamples.removeFirst()
        }
    }

    /**
     * Seconds of audio that arrived per second over roughly the last [spanMs], from how fast the
     * player's buffered position advances (any source); null until there's enough to judge.
     */
    private fun deliveryRatio(spanMs: Long): Double? {
        val last = deliverySamples.lastOrNull() ?: return null
        val first = deliverySamples.firstOrNull { last.first - it.first <= spanMs } ?: return null
        val wallMs = last.first - first.first
        if (wallMs < spanMs * 2 / 3) return null
        return (last.second - first.second).toDouble() / wallMs
    }

    private fun refreshSourceStatus(player: Player) {
        val now = System.currentTimeMillis()
        val state = player.playbackState
        val stuck = player.playWhenReady && state != Player.STATE_READY && state != Player.STATE_ENDED
        if (!stuck) stuckSinceMs = 0L else if (stuckSinceMs == 0L) stuckSinceMs = now
        publishStatus(if (player.playWhenReady) judgeSource(now) else pausedStatus())
    }

    /** The one thing worth saying while paused: that a dropped speaker coming back will resume it. */
    private fun pausedStatus(): String? = speakerWatcher?.waitingFor?.let { SourceStatus.speakerGone(it) }

    private fun judgeSource(now: Long): String? {
        val source = if (playbackMode == PlaybackMode.ARCHIVE) SourceStatus.ARCHIVE else SourceStatus.LIVE
        if (stuckSinceMs != 0L && now - stuckSinceMs >= stuckBeforeStatusMs) {
            if (!hasInternet()) return SourceStatus.NO_NETWORK
            // Still trickling in: the source isn't down, it's slower than it plays.
            val recent = deliveryRatio(6_000L)
            if (recent != null && recent >= 0.2) {
                return SourceStatus.slow(source, deliveryRatio(30_000L) ?: recent)
            }
            return SourceStatus.stuck(source, stuckReason(now))
        }
        // Playing, but it stalled lately and audio keeps arriving too slowly for it to last. Raised
        // only when both windows agree (right after a gap the long one still dips while the source is
        // fine again), then held until delivery has clearly recovered — near the threshold it used to
        // blink on and off every couple of seconds (field log, Nov 17).
        val long = deliveryRatio(30_000L)
        val recent = deliveryRatio(10_000L)
        slowShown = when {
            long == null || now - lastAudibleBreakMs >= recentBreakMs -> false
            slowShown -> long < slowClearRatio
            else -> recent != null && long < slowRatio && recent < slowRatio
        }
        return if (slowShown && long != null) SourceStatus.slow(source, long) else null
    }

    private fun stuckReason(now: Long): String {
        if (isBufferMode()) {
            val lb = liveBuffer ?: return SourceStatus.NOT_RESPONDING
            lb.recentError(30_000L)?.let { return SourceStatus.reason(it) }
            return if (lb.hasOpenConnection()) SourceStatus.NO_DATA else SourceStatus.NOT_RESPONDING
        }
        lastLoadError?.takeIf { now - it.first <= 30_000L }?.let { return SourceStatus.reason(it.second) }
        return SourceStatus.NOT_RESPONDING
    }

    private fun hasInternet(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun publishStatus(status: String?) {
        if (status == publishedStatus) return
        publishedStatus = status
        DebugLogger.i("UI status: ${status ?: "(cleared)"}")
        mediaSession?.setSessionExtras(Bundle().apply { status?.let { putString(KEY_SOURCE_STATUS, it) } })
    }

    private fun ensureRecorder() {
        // Simple buffering owns no ring — guarded here so every caller (goLive, loadAod, …) is
        // covered by one check.
        if (simpleBuffering) return
        // Starting the recorder implies we want it alive — drop any debounced stop still pending.
        cancelRecorderStop()
        liveBuffer?.ensureStarted()
    }

    /**
     * Stop the live recorder after a short delay, but only if playback is still not wanted when the
     * delay elapses. Debouncing here is what breaks the June 30 loop: a GO_LIVE that momentarily
     * toggles playWhenReady false→true no longer stops the recorder out from under itself.
     */
    private fun scheduleRecorderStop(player: Player, delayMs: Long) {
        cancelRecorderStop()
        recorderStopRunnable = Runnable {
            recorderStopRunnable = null
            if (!player.playWhenReady) liveBuffer?.stop()
        }.also { handler.postDelayed(it, delayMs) }
    }

    private fun cancelRecorderStop() {
        recorderStopRunnable?.let { handler.removeCallbacks(it) }
        recorderStopRunnable = null
    }

    /** Play "live" — from the local ring, or straight off the network in simple mode. */
    private fun goLive(player: Player) {
        singlePiece = null
        cancelPieceEndWatch()
        if (simpleBuffering) {
            goLiveDirect(player)
            return
        }
        val lb = liveBuffer ?: return
        adaptiveLoadControl.setSimpleMode(false)
        ensureRecorder()
        cancelLiveEdgeExtension()
        var open = lb.openEdge()
        // "Live" is a lead behind the last byte written. A recorder that slept with the phone while
        // paused holds an edge from the moment of the pause, and the edge would replay that old tail
        // before any new audio. How recently it wrote proves nothing: woken by the same tap that
        // resumes, its standby may have written a moment ago (Nov 30 22:30: 26s of audio from two
        // hours earlier). So judge the audio itself, and record a fresh ring if it's stale (older
        // history is still reachable from the archive).
        val staleMs = System.currentTimeMillis() - lb.leadSeconds() * 1000L - open.startMs
        if (staleMs > liveEdgeStaleMs) {
            DebugLogger.i("goLive: the ring's edge is ${staleMs / 1000}s older than live — " +
                    "restarting the recorder instead of playing it")
            lb.stop()
            ensureRecorder()
            open = lb.openEdge()
        }
        DebugLogger.i("goLive: buffer edge uri=${open.uri} start=${open.startMs}")
        playbackMode = PlaybackMode.LIVE
        windowStartMs = open.startMs
        playSource(player, createBufferMediaItem(open.uri, open.startMs, isLive = true))
    }

    /**
     * Simple buffering: hand the live URL to ExoPlayer directly. No recorder, no ring, no live lead
     * — latency is just the player's start buffer, which is the whole point of this mode. The first
     * URL is used rather than racing all of them, so pressing play is immediate; a failure falls
     * through to [restartWithRace], which does pick the best-responding one.
     */
    private fun goLiveDirect(player: Player) {
        val url = streamUrls.firstOrNull() ?: return
        adaptiveLoadControl.setSimpleMode(true)
        // Free the recorder and its socket — in this mode nothing reads the ring.
        cancelRecorderStop()
        liveBuffer?.stop()
        cancelLiveEdgeExtension()
        playbackMode = PlaybackMode.LIVE_DIRECT
        windowStartMs = 0L
        DebugLogger.i("goLiveDirect: simple buffering — playing $url directly")
        playSource(player, createMediaItem(url))
    }

    /** Play recent history from the local ring at an absolute time. */
    private fun playBufferAt(player: Player, targetMs: Long) {
        val lb = liveBuffer ?: return
        adaptiveLoadControl.setSimpleMode(false)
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
        // A fresh source is by definition not stale. Cleared first: the playWhenReady=true below
        // goes through LiveResumePlayer when [player] is the session's, and must not re-enter goLive.
        liveSilentSinceMs = 0L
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
        if (!simpleBuffering && liveBuffer?.hasTime(currentAbs) == true) {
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

    /** Pauses at the end of [singlePiece]. Re-checked, as buffering makes the end come later. */
    private fun watchPieceEnd(player: Player) {
        cancelPieceEndWatch()
        val piece = singlePiece ?: return
        if (!player.playWhenReady) return
        val wait = piece.checkAgainIn(windowStartMs + player.currentPosition.coerceAtLeast(0L))
        if (wait == null) {
            DebugLogger.i("The single piece is over — pausing")
            player.pause()
            return
        }
        pieceEndRunnable = Runnable { watchPieceEnd(player) }.also { handler.postDelayed(it, wait) }
    }

    private fun cancelPieceEndWatch() {
        pieceEndRunnable?.let { handler.removeCallbacks(it) }
        pieceEndRunnable = null
    }

    /** From the ring or the archive, whichever can serve [startMs]. */
    private fun playFrom(player: Player, startMs: Long) {
        val lb = liveBuffer
        val now = System.currentTimeMillis()
        // Ring for anything it holds, and for targets too close to the live edge for
        // AOD to serve — playBufferAt clamps to the oldest buffered sample, so a short
        // rewind right after going live plays from there instead of dropping into the
        // AOD dead zone (the every-8s rebuffer loop). Older targets → archive.
        // Simple buffering keeps no ring, so every rewind goes to the archive.
        if (!simpleBuffering && lb != null &&
            (lb.hasTime(startMs) || startMs > now - ringPreferMs)
        ) {
            playBufferAt(player, startMs)
        } else {
            loadAod(player, startMs)
        }
        watchPieceEnd(player)
    }

    private fun silentSeconds(): Long =
        if (liveSilentSinceMs == 0L) 0L else (System.currentTimeMillis() - liveSilentSinceMs) / 1000L

    /**
     * True if resuming live now would play stale audio: it has been silent past [liveResumeStaleMs],
     * or — ring mode — the recorder was stopped on pause, so the source behind the buffer is dead
     * whatever the duration (resuming used to play the tail out, error, then recover to live).
     */
    private fun liveResumeIsStale(): Boolean {
        if (liveSilentSinceMs == 0L || !isLiveMode()) return false
        if (playbackMode == PlaybackMode.LIVE && liveBuffer?.isRunning() != true) return true
        return System.currentTimeMillis() - liveSilentSinceMs >= liveResumeStaleMs
    }

    /**
     * Media3 (1.5) leaves the foreground the moment playback pauses. While a dropped speaker may
     * still come back, stay in it: from the background, Android 12+ can refuse to re-enter the
     * foreground and Android 15+ refuses audio focus outright, so the resume minutes later would
     * fail without a sound. Bounded by SpeakerReturnWatcher.WAIT_MS.
     */
    @OptIn(UnstableApi::class)
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        super.onUpdateNotification(session, startInForegroundRequired || speakerWatcher?.isWaiting == true)
    }

    private fun onSpeakerWaitChanged() {
        val session = mediaSession ?: return
        val player = session.player
        refreshSourceStatus(player)
        // Media3 only re-decides the foreground on player events, and a wait that ends while still
        // paused (the speaker never came back) brings none — release the foreground here. Paused, so
        // Media3's own answer would be "not required" too.
        if (!player.playWhenReady && speakerWatcher?.isWaiting != true) {
            onUpdateNotification(session, false)
        }
    }

    /** The speaker that dropped out is back: carry on as if it had never left. */
    private fun resumeOnSpeakerReturn() {
        val player = mediaSession?.player ?: return
        publishStatus(null)
        if (player.playWhenReady) return
        val playheadMs = windowStartMs + player.currentPosition.coerceAtLeast(0L)
        when {
            // Still loaded: a plain resume, through LiveResumePlayer — so live that went stale while
            // the speaker was away re-opens at the live edge instead of replaying the old buffer, and
            // the archive continues where it paused.
            player.playbackState != Player.STATE_IDLE -> player.play()
            // An error while paused (ignored then) left the player idle: re-open where it stood.
            playbackMode == PlaybackMode.ARCHIVE -> loadAod(player, playheadMs)
            playbackMode == PlaybackMode.BUFFER_PAST -> playBufferAt(player, playheadMs)
            else -> goLive(player)
        }
    }

    /**
     * The player the session exposes, so every resume path — notification, lock screen, headset and
     * Bluetooth buttons, the UI's MediaController — passes through here. A resume of stale live
     * re-opens the live edge instead of continuing from the old buffer.
     */
    @OptIn(UnstableApi::class)
    private inner class LiveResumePlayer(private val exo: ExoPlayer) : ForwardingPlayer(exo) {
        override fun play() {
            if (!replayIfOver() && !reopenIfStale()) super.play()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (!playWhenReady || !replayIfOver() && !reopenIfStale()) super.setPlayWhenReady(playWhenReady)
        }

        private fun replayIfOver(): Boolean {
            val piece = singlePiece?.takeIf { it.isOver && !exo.playWhenReady } ?: return false
            DebugLogger.i("Resume after the end of a single piece — playing it again")
            playFrom(exo, piece.restart())
            return true
        }

        private fun reopenIfStale(): Boolean {
            if (exo.playWhenReady || !liveResumeIsStale()) return false
            DebugLogger.i("Resume after ${silentSeconds()}s paused (${playbackMode.name}) — " +
                    "re-opening live instead of the stale buffer")
            goLive(exo)
            return true
        }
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
            // A newly chosen source is judged afresh; the old one's troubles aren't its own.
            resetSourceStatus()
            when (customCommand.customAction) {
                CMD_TIME_TRAVEL -> {
                    val startMs = args.getLong(KEY_START_MS, 0L)
                    val endMs = args.getLong(KEY_END_MS, 0L)
                    DebugLogger.i("onCustomCommand: TIME_TRAVEL startMs=$startMs endMs=$endMs")
                    if (startMs > 0L) {
                        val within = if (endMs > startMs) {
                            singlePiece = SinglePiece(startMs, endMs)
                            startMs
                        } else {
                            singlePiece?.jump(startMs, seek = args.getBoolean(KEY_SEEK))
                        }
                        if (within == null) singlePiece = null
                        playFrom(player, within ?: startMs)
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
        // Headroom above the largest live lead (45s): once the ring hands the lead over, it lives
        // here, and the default 50s ceiling would clip it.
        MAX_BUFFER_MS,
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
            private const val MAX_BUFFER_MS = 90_000
            private const val STEP_US = 2_000_000L // +2 seconds per break
            private val INITIAL_PLAYBACK_US = Util.msToUs(DEFAULT_BUFFER_FOR_PLAYBACK_MS.toLong())
            private val INITIAL_REBUFFER_US = Util.msToUs(DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS.toLong())
            // Cap the adaptive *start* buffer low enough that it can always be filled within a couple
            // of buffering-progress windows. The old cap (the 50s min-buffer) let the required start
            // buffer climb past what could ever be buffered before the stall check fired, producing an
            // unrecoverable restart loop.
            private val MAX_START_BUFFER_US = Util.msToUs(10_000L)

            // --- Simple buffering ---
            // Measured on both mr3hq and mr3 (2026-08-19): the servers hand out ~1.5s of burst on
            // connect and then throttle to exactly 1x forever. So the cushion the player carries is
            // fixed at whatever it waited for *before* starting — it cannot grow during playback,
            // any more than the ring's lead can. ExoPlayer's stock 2.5s start therefore meant a
            // permanent 2.5s cushion, which a WiFi↔cellular handoff blows straight through.
            //
            // A rebuffer is silence we are already paying for, so that is when we buy more: each
            // audible break climbs this ladder and the new cushion is held for the rest of the
            // session. First play stays near-instant — the low latency is the point of this mode.
            private val SIMPLE_START_US = Util.msToUs(3_000L)
            private val SIMPLE_REBUFFER_LADDER_US = longArrayOf(
                Util.msToUs(8_000L), Util.msToUs(16_000L), Util.msToUs(25_000L)
            )
        }

        @Volatile
        private var breakCount = 0
        @Volatile
        private var simpleMode = false
        private var lastDiagLogMs = 0L

        /** Switch between the DVR-ring numbers and the simple-buffering ladder. */
        fun setSimpleMode(enabled: Boolean) {
            if (simpleMode == enabled) return
            simpleMode = enabled
            breakCount = 0
            DebugLogger.i("ADAPTIVE: ${if (enabled) "simple" else "ring"} buffering profile")
        }

        /** Cushion required to resume after a break, in simple mode. */
        private fun simpleRebufferUs(): Long =
            SIMPLE_REBUFFER_LADDER_US[(breakCount - 1).coerceIn(0, SIMPLE_REBUFFER_LADDER_US.size - 1)]

        fun onStreamBreak() {
            breakCount++
            if (simpleMode) {
                DebugLogger.i("ADAPTIVE: break #$breakCount — cushion after resume now " +
                        "${simpleRebufferUs() / 1_000_000.0}s (this is also the added latency)")
            } else {
                val cappedUs = min(INITIAL_PLAYBACK_US + breakCount * STEP_US, MAX_START_BUFFER_US)
                DebugLogger.i("ADAPTIVE: Stream break #$breakCount — " +
                        "playback start buffer now: ${cappedUs / 1_000_000.0}s " +
                        "(cap ${MAX_START_BUFFER_US / 1_000_000}s)")
            }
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
            var minBufferDurationUs: Long
            if (simpleMode) {
                minBufferDurationUs =
                    if (parameters.rebuffering) simpleRebufferUs() else SIMPLE_START_US
                // Deliberately skipping the targetLiveOffset clamp below: it is meant for HLS/DASH
                // live windows, and halving a cushion we just paid for in dead air would undo the
                // entire point of the ladder.
            } else {
                val adaptivePlaybackUs = min(INITIAL_PLAYBACK_US + breakCount * STEP_US, MAX_START_BUFFER_US)
                val adaptiveRebufferUs = min(INITIAL_REBUFFER_US + breakCount * STEP_US, MAX_START_BUFFER_US)
                minBufferDurationUs = if (parameters.rebuffering) adaptiveRebufferUs else adaptivePlaybackUs
                if (parameters.targetLiveOffsetUs != C.TIME_UNSET) {
                    minBufferDurationUs = min(parameters.targetLiveOffsetUs / 2, minBufferDurationUs)
                }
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

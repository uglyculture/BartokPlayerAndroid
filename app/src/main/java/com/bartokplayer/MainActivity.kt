package com.bartokplayer

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

/** A saved point to resume archive (AOD) playback from, restored on the next app launch. */
data class ArchiveResume(val positionMs: Long, val title: String)

class MainActivity : ComponentActivity() {

    private var mediaController: MediaController? = null
    // A start time (epoch ms) from a shared/opened AOD link, applied once the controller connects.
    private val pendingDeepLink = mutableStateOf<Long?>(null)
    private var pendingBtAction: (() -> Unit)? = null
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val bluetoothPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) pendingBtAction?.invoke()
            pendingBtAction = null
        }

    private val prefs by lazy { getSharedPreferences("bartok_prefs", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SavedAudio.load(this)

        handleDeepLink(intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            BartokPlayerTheme {
                var isPlaying by remember { mutableStateOf(false) }
                var isBuffering by remember { mutableStateOf(false) }
                // Why the audio is stuck or stuttering, when the service can tell (session extras).
                var sourceStatus by remember { mutableStateOf<String?>(null) }
                var currentProgram by remember { mutableStateOf<ProgramInfo?>(null) }
                var nextProgram by remember { mutableStateOf<ProgramInfo?>(null) }
                // Schedule cached per Budapest calendar day; playPrograms = the playhead's day (drives
                // the scrubber + cards), listPrograms = the day shown in the swipeable list.
                val scheduleCache = remember { androidx.compose.runtime.mutableStateMapOf<String, List<ProgramInfo>>() }
                var playPrograms by remember { mutableStateOf<List<ProgramInfo>>(emptyList()) }
                var listDayOffset by remember { mutableIntStateOf(0) }
                var favorites by remember { mutableStateOf(FavoritesStore.load(this@MainActivity, prefs)) }
                // Time-travel (AOD) state, mirrored from the service via MediaMetadata extras.
                var isLive by remember { mutableStateOf(true) }
                var windowStartMs by remember { mutableLongStateOf(0L) }
                var playheadMs by remember { mutableLongStateOf(0L) }
                var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
                // Resume-last-archive (#3): loaded once from prefs; a live start clears it, so the
                // offer only appears when the previous session ended in the archive.
                var resumeArchive by remember { mutableStateOf(loadArchiveResume(prefs)) }
                val clearArchiveResume = {
                    prefs.edit().remove("last_archive_ms").remove("last_archive_title").apply()
                    resumeArchive = null
                }

                val budapestTz = remember { java.util.TimeZone.getTimeZone("Europe/Budapest") }
                fun dayKey(ms: Long): String =
                    SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = budapestTz }.format(java.util.Date(ms))
                suspend fun programsForDay(ms: Long): List<ProgramInfo> {
                    val key = dayKey(ms)
                    scheduleCache[key]?.let { return it }
                    return ProgramSchedule.fetch(java.util.Date(ms)).programs.also { scheduleCache[key] = it }
                }
                var btConnected by remember { mutableStateOf(false) }
                var btConnecting by remember { mutableStateOf(false) }
                var sleepTimerSeconds by remember { mutableIntStateOf(0) }
                val fadeDurationSeconds = 180 // 3 minutes

                // Persisted state
                var btDeviceName by remember { mutableStateOf(prefs.getString("bt_device_name", null)) }
                var btDeviceAddress by remember { mutableStateOf(prefs.getString("bt_device_address", null)) }
                // Collapsed by default (moon only); expanding is transient per session.
                var sleepTimerExpanded by remember { mutableStateOf(false) }
                var autoConnectBt by remember { mutableStateOf(prefs.getBoolean("auto_connect_bt", false)) }
                var autoStartPlay by remember { mutableStateOf(prefs.getBoolean("auto_start_play", false)) }
                var showListDescriptions by remember { mutableStateOf(prefs.getBoolean("show_list_descriptions", true)) }
                // Buffering strategy. The service watches this key and re-enters live on change.
                var simpleBuffering by remember {
                    mutableStateOf(
                        prefs.getBoolean(
                            PlaybackService.KEY_SIMPLE_BUFFERING,
                            PlaybackService.DEFAULT_SIMPLE_BUFFERING
                        )
                    )
                }
                var showBtPicker by remember { mutableStateOf(false) }
                // Battery-optimization exemption keeps the background service from being killed
                // (the logs showed ~daily process restarts). Prompt once, unless already exempt or
                // the user opted out.
                var showBatteryDialog by remember {
                    mutableStateOf(
                        !isIgnoringBatteryOptimizations() &&
                            !prefs.getBoolean("battery_prompt_suppressed", false)
                    )
                }

                // Monitor Bluetooth connection state
                DisposableEffect(btDeviceAddress) {
                    val savedAddress = btDeviceAddress
                    if (savedAddress == null) {
                        btConnected = false
                        btConnecting = false
                        return@DisposableEffect onDispose {}
                    }

                    // Check initial A2DP connection state
                    checkA2dpConnectionState(savedAddress) { connected ->
                        btConnected = connected
                    }

                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            } else {
                                @Suppress("DEPRECATION")
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                            }
                            if (device?.address != savedAddress) return
                            when (intent.action) {
                                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                                    btConnected = true
                                    btConnecting = false
                                }
                                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                                    btConnected = false
                                    btConnecting = false
                                }
                            }
                        }
                    }
                    val filter = IntentFilter().apply {
                        addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                        addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                    }
                    registerReceiver(receiver, filter)

                    onDispose { unregisterReceiver(receiver) }
                }

                // Sleep timer countdown with volume fade
                LaunchedEffect(sleepTimerSeconds) {
                    if (sleepTimerSeconds <= 0) return@LaunchedEffect
                    var remaining = sleepTimerSeconds
                    while (remaining > 0 && isActive) {
                        delay(1000L)
                        remaining--
                        sleepTimerSeconds = remaining
                        // Fade volume in the last 3 minutes
                        if (remaining < fadeDurationSeconds) {
                            val volume = remaining.toFloat() / fadeDurationSeconds
                            mediaController?.volume = volume
                        }
                    }
                    if (remaining == 0) {
                        mediaController?.stop()
                        mediaController?.playWhenReady = false
                        mediaController?.volume = 1f
                        isPlaying = false
                        isBuffering = false
                    }
                }

                // Fetch schedule periodically
                LaunchedEffect(Unit) {
                    while (isActive) {
                        val schedule = ProgramSchedule.fetch()
                        currentProgram = schedule.current
                        nextProgram = schedule.next
                        scheduleCache[dayKey(System.currentTimeMillis())] = schedule.programs
                        delay(5 * 60 * 1000L)
                    }
                }

                // Works found by the recognition server: finished programmes per day, and the pieces
                // announced so far in the one on air.
                val recognisedDays = remember { mutableStateMapOf<String, List<RecognisedProgram>>() }
                var recognisedNow by remember { mutableStateOf<RecognisedProgram?>(null) }
                suspend fun loadRecognised(ms: Long) {
                    if (!RecognisedWorks.isEnabled) return
                    val key = dayKey(ms)
                    RecognisedWorks.fetchDay(key)?.let { recognisedDays[key] = it }
                }
                fun withRecognised(program: ProgramInfo): ProgramInfo {
                    if (!RecognisedWorks.isEnabled) return program
                    val day = recognisedDays[dayKey(program.start.time)].orEmpty()
                    return RecognisedWorks.complete(program, day, recognisedNow)
                }
                // Only while the app is on screen; the playing day is re-read now and then because
                // a programme's full list appears a few minutes after it ends.
                LaunchedEffect(Unit) {
                    if (!RecognisedWorks.isEnabled) return@LaunchedEffect
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        var round = 0
                        while (isActive) {
                            // On air, a new title should appear as soon as the server knows it.
                            val everySeconds = if (isLive) 5 else 30
                            RecognisedWorks.fetchNow(listeningLive = isLive && isPlaying)?.let { recognisedNow = it }
                            if (round++ % (300 / everySeconds) == 0) {
                                loadRecognised(if (isLive) System.currentTimeMillis() else playheadMs)
                            }
                            delay(everySeconds * 1000L)
                        }
                    }
                }

                // Programs for the playhead's day — drives the scrubber + "Most szól" card. Re-fetches
                // only when the day changes (the key is the day string, not the ticking playhead).
                val playDayMs = if (isLive) nowMs else playheadMs
                LaunchedEffect(dayKey(playDayMs)) {
                    val dayMs = if (isLive) System.currentTimeMillis() else playheadMs
                    playPrograms = programsForDay(dayMs)
                    loadRecognised(dayMs)
                }

                // Favorites saved before descriptions were stored: fill them in from their day's
                // schedule, one fetch per day. Once per entry — a program found without a description
                // is saved as "" — while a failed fetch (offline) leaves it for the next launch.
                LaunchedEffect(Unit) {
                    delay(5_000L)   // let playback and today's schedule go first
                    val days = favorites.filter { it.description == null }.groupBy { dayKey(it.startMs) }
                    for ((_, dayFavs) in days) {
                        val programs = ProgramSchedule.fetch(java.util.Date(dayFavs.first().startMs)).programs
                        if (programs.isEmpty()) continue
                        // Match on title too: the schedule gets revised after the fact (a 12:00:00
                        // Népzene later reads 12:04:49), and whatever now starts at the old time is a
                        // different program. Same title, nearest start (within an hour) wins.
                        val found = dayFavs.associate { f ->
                            f.startMs to (programs
                                .filter { it.title == f.title && abs(it.start.time - f.startMs) <= 3_600_000L }
                                .minByOrNull { abs(it.start.time - f.startMs) }
                                ?.description ?: "")
                        }
                        // Re-read the state: the user may have starred/removed some meanwhile.
                        favorites = favorites.map { f ->
                            if (f.description == null) found[f.startMs]?.let { f.copy(description = it) } ?: f
                            else f
                        }
                        FavoritesStore.save(this@MainActivity, favorites)
                    }
                }

                // Subprogrammes starred before their programme's list was complete get the final times
                // as soon as that is loaded.
                LaunchedEffect(Unit) {
                    snapshotFlow { recognisedDays.toMap() to scheduleCache.toMap() }.collect { (days, schedules) ->
                        val open = favorites.filter { it.program != null && !it.settled }
                        if (open.isEmpty()) return@collect
                        val programs = open.map { dayKey(it.program!!.startMs) }.distinct()
                            .filter { it in days }.flatMap { schedules[it].orEmpty() }.map(::withRecognised)
                        val settled = FavoriteWorks.settle(favorites, programs)
                        if (settled != favorites) {
                            favorites = settled
                            FavoritesStore.save(this@MainActivity, favorites)
                        }
                    }
                }
                // On launch, load the days of recent ones; for older ones the server has no more to say.
                LaunchedEffect(Unit) {
                    if (!RecognisedWorks.isEnabled) return@LaunchedEffect
                    delay(5_000L)
                    val now = System.currentTimeMillis()
                    favorites.mapNotNull { f -> f.program?.takeIf { !f.settled } }
                        .filter { it.endMs in (now - 14 * 86_400_000L)..now }
                        .distinctBy { dayKey(it.startMs) }
                        .forEach {
                            programsForDay(it.startMs)
                            loadRecognised(it.startMs)
                        }
                }

                // The day list reaches back as far as there is audio: the radio's, or our own copies.
                var oldestDayOffset by remember { mutableIntStateOf(-185) }
                LaunchedEffect(SavedAudio.isOn) {
                    val first = if (SavedAudio.isOn) SavedAudio.firstDayOffset() else null
                    oldestDayOffset = minOf(-185, first ?: -185)
                }

                // Populate the cache for the shown day and prefetch its neighbours so swiping animates
                // with content already loaded.
                fun dayMsFor(off: Int) = System.currentTimeMillis() + off.toLong() * 86_400_000L
                LaunchedEffect(listDayOffset) {
                    programsForDay(dayMsFor(listDayOffset))
                    programsForDay(dayMsFor(listDayOffset + 1))
                    programsForDay(dayMsFor(listDayOffset - 1))
                    loadRecognised(dayMsFor(listDayOffset))
                    for (off in listOf(listDayOffset + 1, listDayOffset - 1)) {
                        if (dayKey(dayMsFor(off)) !in recognisedDays) loadRecognised(dayMsFor(off))
                    }
                }
                val getDayPrograms: (Int) -> List<ProgramInfo> = { off ->
                    scheduleCache[dayKey(dayMsFor(off))].orEmpty().map(::withRecognised)
                }
                val getDayLabel: (Int) -> String = { off ->
                    val ms = dayMsFor(off)
                    val weekday = SimpleDateFormat("EEEE", Locale("hu")).apply { timeZone = budapestTz }
                        .format(java.util.Date(ms)).replaceFirstChar { it.uppercase() }
                    when (off) {
                        0 -> "Ma · $weekday"
                        -1 -> "Tegnap · $weekday"
                        1 -> "Holnap · $weekday"
                        else -> "$weekday · " + SimpleDateFormat("MMM d.", Locale("hu"))
                            .apply { timeZone = budapestTz }.format(java.util.Date(ms))
                    }
                }

                // Tick wall-clock + AOD playhead. Media3 doesn't push continuous position updates,
                // so we poll while connected. nowMs also drives the live "current program" lookup.
                LaunchedEffect(Unit) {
                    while (isActive) {
                        nowMs = System.currentTimeMillis()
                        val c = mediaController
                        if (c != null && !isLive) {
                            playheadMs = windowStartMs + c.currentPosition.coerceAtLeast(0L)
                        }
                        delay(500L)
                    }
                }

                // Persist the archive playhead so it can be resumed next launch (#3). Only while
                // time-shifted; going live clears the saved point (see clearArchiveResume).
                LaunchedEffect(Unit) {
                    while (isActive) {
                        delay(3000L)
                        if (!isLive && playheadMs > 0L) {
                            val title = ProgramSchedule.programAt(playPrograms, playheadMs)?.title ?: ""
                            prefs.edit()
                                .putLong("last_archive_ms", playheadMs)
                                .putString("last_archive_title", title)
                                .apply()
                        }
                    }
                }

                // Connect to playback service
                DisposableEffect(Unit) {
                    val token = SessionToken(
                        this@MainActivity,
                        ComponentName(this@MainActivity, PlaybackService::class.java)
                    )
                    val future = MediaController.Builder(this@MainActivity, token)
                        .setListener(object : MediaController.Listener {
                            override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                                sourceStatus = extras.getString(PlaybackService.KEY_SOURCE_STATUS)
                            }
                        })
                        .buildAsync()
                    future.addListener({
                        try {
                            val controller = future.get()
                            mediaController = controller
                            isPlaying = controller.isPlaying
                            isBuffering = controller.playbackState == Player.STATE_BUFFERING
                            sourceStatus = controller.sessionExtras.getString(PlaybackService.KEY_SOURCE_STATUS)
                            controller.mediaMetadata.extras?.let { extras ->
                                isLive = extras.getBoolean(PlaybackService.KEY_IS_LIVE, true)
                                windowStartMs = extras.getLong(PlaybackService.KEY_WINDOW_START, 0L)
                            }
                            controller.addListener(object : Player.Listener {
                                override fun onIsPlayingChanged(playing: Boolean) {
                                    isPlaying = playing
                                }

                                override fun onPlaybackStateChanged(state: Int) {
                                    isBuffering = state == Player.STATE_BUFFERING
                                }

                                // The service can move the window by itself: past the end of a long
                                // one, or back to the start of a starred piece.
                                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                                    val extras = mediaItem?.mediaMetadata?.extras ?: return
                                    isLive = extras.getBoolean(PlaybackService.KEY_IS_LIVE, true)
                                    windowStartMs = extras.getLong(PlaybackService.KEY_WINDOW_START, 0L)
                                }

                                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                                    val extras = mediaMetadata.extras ?: return
                                    isLive = extras.getBoolean(PlaybackService.KEY_IS_LIVE, true)
                                    windowStartMs = extras.getLong(PlaybackService.KEY_WINDOW_START, 0L)
                                }
                            })
                        } catch (_: Exception) {}
                    }, MoreExecutors.directExecutor())

                    onDispose {
                        mediaController?.release()
                        mediaController = null
                    }
                }

                // Re-check BT connection state while "Connecting..."
                LaunchedEffect(btConnecting) {
                    if (!btConnecting) return@LaunchedEffect
                    val address = btDeviceAddress ?: return@LaunchedEffect
                    // Poll every 2s for up to 15s to catch the actual connection
                    repeat(7) {
                        delay(2000L)
                        checkA2dpConnectionState(address) { connected ->
                            if (connected) {
                                btConnected = true
                                btConnecting = false
                            }
                        }
                        if (btConnected) return@LaunchedEffect
                    }
                    // Timed out — stop showing "Connecting..."
                    if (!btConnected) btConnecting = false
                }

                // Captured once: did this launch open a shared link? Kept stable so auto-play can't
                // race the (async) deep-link handler and override it with GO_LIVE.
                val startedFromDeepLink = remember { pendingDeepLink.value != null }

                // Apply a shared/opened AOD link once the controller is ready → jump to that archive.
                LaunchedEffect(pendingDeepLink.value) {
                    val startMs = pendingDeepLink.value ?: return@LaunchedEffect
                    while (mediaController == null) delay(100L)
                    isLive = false
                    windowStartMs = startMs
                    playheadMs = startMs
                    sendTimeTravel(startMs)
                    pendingDeepLink.value = null
                }

                // Auto-connect BT and auto-start once on fresh app launch (not on every foreground)
                LaunchedEffect(Unit) {
                    // Wait for MediaController to be ready
                    while (mediaController == null) delay(100L)

                    if (autoConnectBt) {
                        val address = btDeviceAddress
                        if (address != null && !btConnected) {
                            val hasPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) {
                                btConnecting = true
                                connectBluetoothDevice(address)
                            }
                        }
                    }

                    // Don't auto-start live if a shared link is about to open the archive.
                    if (autoStartPlay && !startedFromDeepLink) {
                        val controller = mediaController
                        if (controller != null && !controller.isPlaying && controller.playbackState != Player.STATE_BUFFERING) {
                            sendGoLive()
                        }
                    }
                }

                // Battery optimization prompt
                if (showBatteryDialog) {
                    BatteryOptimizationDialog(
                        onOpenSettings = {
                            showBatteryDialog = false
                            openBatteryOptimizationSettings()
                        },
                        onDismiss = { showBatteryDialog = false },
                        onDontAskAgain = {
                            showBatteryDialog = false
                            prefs.edit().putBoolean("battery_prompt_suppressed", true).apply()
                        }
                    )
                }

                // Bluetooth device picker dialog
                if (showBtPicker) {
                    BluetoothDevicePickerDialog(
                        onDeviceSelected = { name, address ->
                            btDeviceName = name
                            btDeviceAddress = address
                            prefs.edit()
                                .putString("bt_device_name", name)
                                .putString("bt_device_address", address)
                                .apply()
                            showBtPicker = false
                        },
                        onDismiss = { showBtPicker = false },
                        getPairedDevices = { getPairedBluetoothDevices() }
                    )
                }

                val scope = rememberCoroutineScope()
                // A piece starred on air has no end yet. Its programme may know it by now; if not, the
                // piece plays to the end of the programme at most.
                suspend fun endOf(fav: Favorite): Long {
                    if (fav.endMs > fav.startMs) return fav.endMs
                    val program = fav.program ?: return 0L
                    val known = withTimeoutOrNull(3_000L) {
                        loadRecognised(program.startMs)
                        programsForDay(program.startMs).firstOrNull { FavoriteWorks.isIn(fav, it) }
                            ?.let { FavoriteWorks.endOf(fav, withRecognised(it)) }
                    }
                    return known ?: program.endMs
                }
                val starredWorks = remember {
                    object : StarredWorks {
                        override val all get() = favorites
                        override fun toggle(program: ProgramInfo, startMs: Long) {
                            val starred = FavoriteWorks.starred(program, favorites)[startMs]
                            favorites = if (starred != null) {
                                favorites.filterNot { it.key == starred.key }
                            } else {
                                favorites + (FavoriteWorks.create(program, startMs) ?: return)
                            }.sortedByDescending { it.startMs }
                            FavoritesStore.save(this@MainActivity, favorites)
                        }
                    }
                }

                CompositionLocalProvider(LocalStarredWorks provides starredWorks) { BartokPlayerScreen(
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    sourceStatus = sourceStatus,
                    currentProgram = currentProgram,
                    nextProgram = nextProgram,
                    btConnected = btConnected,
                    btConnecting = btConnecting,
                    sleepTimerSeconds = sleepTimerSeconds,
                    sleepTimerExpanded = sleepTimerExpanded,
                    btDeviceName = btDeviceName,
                    autoConnectBt = autoConnectBt,
                    autoStartPlay = autoStartPlay,
                    showListDescriptions = showListDescriptions,
                    simpleBuffering = simpleBuffering,
                    onSimpleBufferingToggle = { enabled ->
                        simpleBuffering = enabled
                        // The service's pref listener does the switching; nothing to send here.
                        prefs.edit().putBoolean(PlaybackService.KEY_SIMPLE_BUFFERING, enabled).apply()
                    },
                    onAutoConnectBtToggle = { enabled ->
                        autoConnectBt = enabled
                        prefs.edit().putBoolean("auto_connect_bt", enabled).apply()
                    },
                    onAutoStartPlayToggle = { enabled ->
                        autoStartPlay = enabled
                        prefs.edit().putBoolean("auto_start_play", enabled).apply()
                    },
                    onShowListDescriptionsToggle = { enabled ->
                        showListDescriptions = enabled
                        prefs.edit().putBoolean("show_list_descriptions", enabled).apply()
                    },
                    onSleepTimerToggle = { sleepTimerExpanded = !sleepTimerExpanded },
                    onSleepTimer = { minutes ->
                        val controller = mediaController ?: return@BartokPlayerScreen
                        sleepTimerExpanded = false
                        // A new choice replaces a running countdown, so undo any fade it had begun.
                        controller.volume = 1f
                        if (minutes == 0) {
                            sleepTimerSeconds = 0
                        } else {
                            sleepTimerSeconds = minutes * 60
                            // Start playback if not already playing (keep the current mode if playing)
                            if (!controller.isPlaying && controller.playbackState != Player.STATE_BUFFERING) {
                                sendGoLive()
                            }
                        }
                    },
                    onConnectBt = {
                        val address = btDeviceAddress
                        if (address == null) {
                            // No device configured — open picker
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT)
                                    != PackageManager.PERMISSION_GRANTED
                                ) {
                                    pendingBtAction = { showBtPicker = true }
                                    bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                    return@BartokPlayerScreen
                                }
                            }
                            showBtPicker = true
                        } else {
                            // Device configured — connect
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT)
                                    != PackageManager.PERMISSION_GRANTED
                                ) {
                                    pendingBtAction = {
                                        btConnecting = true
                                        connectBluetoothDevice(address)
                                    }
                                    bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                    return@BartokPlayerScreen
                                }
                            }
                            btConnecting = true
                            connectBluetoothDevice(address)
                        }
                    },
                    onChangeBtDevice = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT)
                                != PackageManager.PERMISSION_GRANTED
                            ) {
                                pendingBtAction = { showBtPicker = true }
                                bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                return@BartokPlayerScreen
                            }
                        }
                        showBtPicker = true
                    },
                    onPlayStop = {
                        val controller = mediaController ?: return@BartokPlayerScreen
                        if (isPlaying || isBuffering) {
                            if (isLive) {
                                // Live: stop outright (frees the stream + recorder).
                                controller.stop()
                                controller.playWhenReady = false
                            } else {
                                // Archive: pause, keeping the position so it resumes where it
                                // stopped (#5).
                                controller.pause()
                            }
                            isPlaying = false
                            isBuffering = false
                        } else if (!isLive) {
                            // Resuming archive playback.
                            if (controller.playbackState != Player.STATE_IDLE &&
                                controller.currentMediaItem != null
                            ) {
                                // Still loaded → continue exactly where it was paused (#5).
                                controller.play()
                            } else {
                                // A long pause dropped the AOD source (the player went IDLE and lost
                                // its item) — reload the archive at the saved playhead instead of
                                // falling back to live.
                                val resumeMs = if (playheadMs > 0L) playheadMs
                                    else resumeArchive?.positionMs ?: 0L
                                if (resumeMs > 0L) {
                                    windowStartMs = resumeMs
                                    playheadMs = resumeMs
                                    sendTimeTravel(resumeMs, seek = true)
                                } else {
                                    isLive = true
                                    clearArchiveResume()
                                    sendGoLive()
                                }
                            }
                        } else {
                            // Starting live from stopped: if auto-connect is on and the saved BT device
                            // isn't connected, try to reconnect it (it may have dropped while idle).
                            if (autoConnectBt && !btConnected && !btConnecting) {
                                val address = btDeviceAddress
                                val hasPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                                if (address != null && hasPerm) {
                                    btConnecting = true
                                    connectBluetoothDevice(address)
                                }
                            }
                            isLive = true
                            clearArchiveResume()
                            sendGoLive()
                        }
                    },
                    isLive = isLive,
                    playheadMs = playheadMs,
                    nowMs = nowMs,
                    playPrograms = playPrograms.map(::withRecognised),
                    listDayOffset = listDayOffset,
                    oldestDayOffset = oldestDayOffset,
                    getDayPrograms = getDayPrograms,
                    getDayLabel = getDayLabel,
                    onDayChange = { delta -> listDayOffset = (listDayOffset + delta).coerceIn(oldestDayOffset, LAST_DAY_OFFSET) },
                    onJumpToday = { listDayOffset = 0 },
                    onShowPlayDay = {
                        // Open the list on the day of what's playing, so it can focus that program.
                        val focusMs = if (isLive) System.currentTimeMillis() else playheadMs
                        val zone = budapestTz.toZoneId()
                        val date = java.time.Instant.ofEpochMilli(focusMs).atZone(zone).toLocalDate()
                        listDayOffset = dayOffsetFor(date, System.currentTimeMillis(), zone).coerceIn(oldestDayOffset, LAST_DAY_OFFSET)
                    },
                    onTimeTravel = { startMs ->
                        // Optimistic UI update: MediaMetadata.equals() ignores the extras bundle, so
                        // onMediaMetadataChanged does NOT fire on AOD→AOD jumps (title/artist are
                        // identical). Update locally so the scrubber and program highlight follow.
                        isLive = false
                        windowStartMs = startMs
                        playheadMs = startMs
                        sendTimeTravel(startMs)
                    },
                    onPlayFavorite = { fav ->
                        scope.launch {
                            val endMs = if (fav.program == null) 0L else endOf(fav)
                            isLive = false
                            windowStartMs = fav.startMs
                            playheadMs = fav.startMs
                            sendTimeTravel(fav.startMs, endMs)
                        }
                    },
                    onGoLive = {
                        isLive = true
                        clearArchiveResume()
                        sendGoLive()
                    },
                    onSeekBy = { deltaMs ->
                        // Additive seeking (#2/#4): back is relative to the current playhead when
                        // shifted (so −5p taps stack), forward is capped at the live edge.
                        val base = if (isLive) nowMs else playheadMs
                        val target = base + deltaMs
                        val liveEdge = System.currentTimeMillis() - 1500L
                        if (target >= liveEdge) {
                            isLive = true
                            clearArchiveResume()
                            sendGoLive()
                        } else {
                            isLive = false
                            windowStartMs = target
                            playheadMs = target
                            sendTimeTravel(target, seek = true)
                        }
                    },
                    resumeArchive = resumeArchive,
                    onResumeArchive = {
                        val r = resumeArchive
                        if (r != null) {
                            isLive = false
                            windowStartMs = r.positionMs
                            playheadMs = r.positionMs
                            resumeArchive = null
                            sendTimeTravel(r.positionMs)
                        }
                    },
                    onDismissResume = { clearArchiveResume() },
                    favorites = favorites,
                    isFavorite = { program -> favorites.any { it.program == null && it.startMs == program.start.time } },
                    onToggleFavorite = { program ->
                        favorites = if (favorites.any { it.program == null && it.startMs == program.start.time }) {
                            favorites.filterNot { it.program == null && it.startMs == program.start.time }
                        } else {
                            favorites + Favorite(
                                program.title, program.start.time, program.end.time, program.description
                            )
                        }.sortedByDescending { it.startMs }
                        FavoritesStore.save(this@MainActivity, favorites)
                    },
                    onRemoveFavorite = { fav ->
                        favorites = favorites.filterNot { it.key == fav.key }
                        FavoritesStore.save(this@MainActivity, favorites)
                    },
                    onRestoreFavorite = { fav ->
                        if (favorites.none { it.key == fav.key }) {
                            favorites = (favorites + fav).sortedByDescending { it.startMs }
                            FavoritesStore.save(this@MainActivity, favorites)
                        }
                    },
                    onShareFavorite = { fav -> shareFavorite(fav) }
                ) }
            }
        }
    }

    // A shared link can arrive while the activity is already running (singleTop) — handle it too.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    /**
     * If [intent] opened or shared an AOD link, extract its start time so the UI can jump there once
     * the controller is connected (see the LaunchedEffect on pendingDeepLink).
     */
    private fun handleDeepLink(intent: Intent?) {
        intent ?: return
        val text = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        AodUrl.parseStartMs(text)?.let { pendingDeepLink.value = it }
    }

    /** Share a favorite as text plus a direct, playable archive (AOD) link for its time window. */
    private fun shareFavorite(fav: Favorite) {
        val tz = java.util.TimeZone.getTimeZone("Europe/Budapest")
        val dateFmt = SimpleDateFormat("yyyy. MMMM d., EEEE", Locale("hu")).apply { timeZone = tz }
        val timeFmt = SimpleDateFormat("HH:mm", Locale("hu")).apply { timeZone = tz }
        val endMs = fav.endMs.takeIf { it > fav.startMs } ?: fav.program?.endMs ?: fav.endMs
        val text = buildString {
            append(fav.title).append('\n')
            fav.program?.let { append(it.title).append('\n') }
            append("Bartók Rádió — ")
            append(dateFmt.format(java.util.Date(fav.startMs))).append(' ')
            append(timeFmt.format(java.util.Date(fav.startMs)))
            append('–').append(timeFmt.format(java.util.Date(endMs))).append('\n')
            append(AodUrl.url(fav.startMs, endMs))
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, fav.title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(sendIntent, "Megosztás"))
        } catch (_: Exception) {
            Toast.makeText(this, "Megosztás nem elérhető", Toast.LENGTH_SHORT).show()
        }
    }

    /** Last-session archive playhead, if the app was last playing the archive (not live). */
    private fun loadArchiveResume(prefs: SharedPreferences): ArchiveResume? {
        val ms = prefs.getLong("last_archive_ms", 0L)
        if (ms <= 0L) return null
        return ArchiveResume(ms, prefs.getString("last_archive_title", "") ?: "")
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    /**
     * Opens the system battery-optimization list so the user can mark the app "Don't optimize".
     * Uses ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS (no special permission, Play-policy safe)
     * and falls back to the app details page if that activity is missing.
     */
    private fun openBatteryOptimizationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null)
                    )
                )
            } catch (_: Exception) {
                Toast.makeText(this, "Beállítások nem elérhetők", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Switch the service back to the live stream (also resets PlaybackMode.LIVE service-side). */
    private fun sendGoLive() {
        mediaController?.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_GO_LIVE, Bundle.EMPTY),
            Bundle.EMPTY
        )
    }

    /**
     * Jump playback to an absolute wall-clock time (epoch ms) in the AOD archive, to play only up to
     * [endMs] if that is set. A [seek] stays within such a piece.
     */
    private fun sendTimeTravel(startMs: Long, endMs: Long = 0L, seek: Boolean = false) {
        mediaController?.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_TIME_TRAVEL, Bundle.EMPTY),
            Bundle().apply {
                putLong(PlaybackService.KEY_START_MS, startMs)
                putLong(PlaybackService.KEY_END_MS, endMs)
                putBoolean(PlaybackService.KEY_SEEK, seek)
            }
        )
    }

    @Suppress("MissingPermission")
    private fun connectBluetoothDevice(address: String) {
        val bluetoothManager = getSystemService(BluetoothManager::class.java)
        val adapter = bluetoothManager?.adapter ?: run {
            Toast.makeText(this, "Bluetooth nem elérhető", Toast.LENGTH_SHORT).show()
            return
        }

        if (!adapter.isEnabled) {
            Toast.makeText(this, "Bluetooth kikapcsolva", Toast.LENGTH_SHORT).show()
            return
        }

        val device = try {
            adapter.getRemoteDevice(address)
        } catch (_: Exception) {
            Toast.makeText(this, "Eszköz nem található", Toast.LENGTH_SHORT).show()
            return
        }

        adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val a2dp = proxy as BluetoothA2dp
                if (a2dp.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED) {
                    // Already connected — broadcast receiver will handle state
                    adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy)
                    return
                }
                try {
                    val connectMethod = BluetoothA2dp::class.java.getMethod("connect", BluetoothDevice::class.java)
                    connectMethod.invoke(a2dp, device)
                } catch (_: Exception) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Csatlakozás sikertelen", Toast.LENGTH_SHORT).show()
                    }
                }
                adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy)
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.A2DP)
    }

    @Suppress("MissingPermission")
    private fun checkA2dpConnectionState(address: String, callback: (Boolean) -> Unit) {
        val bluetoothManager = getSystemService(BluetoothManager::class.java)
        val adapter = bluetoothManager?.adapter ?: return
        if (!adapter.isEnabled) return
        val device = try { adapter.getRemoteDevice(address) } catch (_: Exception) { return }

        adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val connected = proxy.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED
                runOnUiThread { callback(connected) }
                adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy)
            }
            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.A2DP)
    }

    @Suppress("MissingPermission")
    private fun getPairedBluetoothDevices(): List<Pair<String, String>> {
        val bluetoothManager = getSystemService(BluetoothManager::class.java)
        val adapter = bluetoothManager?.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return adapter.bondedDevices
            ?.mapNotNull { device ->
                val name = device.name ?: return@mapNotNull null
                name to device.address
            }
            ?: emptyList()
    }
}

// --- Theme ---

internal val Cyan = Color(0xFF00BCD4)
internal val DarkBackground = Color(0xFF121212)
internal val CardBackground = Color(0xFF1E1E1E)
internal val DimText = Color(0xFF888888)
private val GreenAccent = Color(0xFF4CAF50)
internal val YellowAccent = Color(0xFFFFCA28)
private val WarningOrange = Color(0xFFFFA726)

private val DarkColorScheme = darkColorScheme(
    primary = Cyan,
    onPrimary = Color.Black,
    surface = DarkBackground,
    background = DarkBackground,
    onSurface = Color.White,
    onBackground = Color.White,
    surfaceVariant = CardBackground
)

@Composable
fun BartokPlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColorScheme, content = content)
}

// --- UI ---

@Composable
fun BartokPlayerScreen(
    isPlaying: Boolean,
    isBuffering: Boolean,
    sourceStatus: String?,
    currentProgram: ProgramInfo?,
    nextProgram: ProgramInfo?,
    btConnected: Boolean,
    btConnecting: Boolean,
    sleepTimerSeconds: Int,
    sleepTimerExpanded: Boolean,
    btDeviceName: String?,
    autoConnectBt: Boolean,
    autoStartPlay: Boolean,
    showListDescriptions: Boolean,
    simpleBuffering: Boolean,
    onSimpleBufferingToggle: (Boolean) -> Unit,
    onAutoConnectBtToggle: (Boolean) -> Unit,
    onAutoStartPlayToggle: (Boolean) -> Unit,
    onShowListDescriptionsToggle: (Boolean) -> Unit,
    onSleepTimerToggle: () -> Unit,
    onSleepTimer: (Int) -> Unit,
    onConnectBt: () -> Unit,
    onChangeBtDevice: () -> Unit,
    onPlayStop: () -> Unit,
    isLive: Boolean,
    playheadMs: Long,
    nowMs: Long,
    playPrograms: List<ProgramInfo>,
    listDayOffset: Int,
    oldestDayOffset: Int,
    getDayPrograms: (Int) -> List<ProgramInfo>,
    getDayLabel: (Int) -> String,
    onDayChange: (Int) -> Unit,
    onJumpToday: () -> Unit,
    onShowPlayDay: () -> Unit,
    onTimeTravel: (Long) -> Unit,
    onGoLive: () -> Unit,
    onSeekBy: (Long) -> Unit,
    resumeArchive: ArchiveResume?,
    onResumeArchive: () -> Unit,
    onDismissResume: () -> Unit,
    favorites: List<Favorite>,
    isFavorite: (ProgramInfo) -> Boolean,
    onToggleFavorite: (ProgramInfo) -> Unit,
    onPlayFavorite: (Favorite) -> Unit,
    onRemoveFavorite: (Favorite) -> Unit,
    onRestoreFavorite: (Favorite) -> Unit,
    onShareFavorite: (Favorite) -> Unit
) {
    var showSettings by remember { mutableStateOf(false) }
    var showFavorites by remember { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    // What the search page looks for; a tap on a name anywhere fills it in.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchRole by rememberSaveable { mutableStateOf<SearchRole?>(null) }
    var searchScope by rememberSaveable { mutableStateOf(SearchScope.WORKS) }
    val searchName: (SearchRole, String) -> Unit = { role, name ->
        searchQuery = name
        searchRole = role
        showSearch = true
    }

    // The program the top card shows: when time-shifted, the one at the playhead; live → the
    // schedule's current program.
    val playingProgram = if (isLive) currentProgram
        else ProgramSchedule.programAt(playPrograms, playheadMs)

    // The day list is always there. The default view is that list with everything except the
    // current program's card blacked out; a swipe scrolls the list itself — the card moves with the
    // finger, as the list item it is — and the rest fades in the moment the drag starts. Closing
    // fades it back out and scrolls the card home.
    var scheduleExpanded by remember { mutableStateOf(false) }
    val scheduleReveal = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val setScheduleExpanded: (Boolean) -> Unit = { expand ->
        if (expand != scheduleExpanded) {
            scheduleExpanded = expand
            // The default view always shows the playing day; closing returns to it.
            if (!expand) onShowPlayDay()
            scope.launch {
                scheduleReveal.animateTo(if (expand) 1f else 0f, tween(if (expand) 220 else 200))
            }
        }
    }
    BackHandler(enabled = scheduleExpanded) { setScheduleExpanded(false) }

    // While collapsed, keep the list on the playing day — a jump from favorites can land elsewhere.
    val focusMs = if (isLive) nowMs else playheadMs
    val focusDay = remember(focusMs / 60_000L) {
        SimpleDateFormat("yyyyMMdd", Locale.US).format(java.util.Date(focusMs))
    }
    LaunchedEffect(focusDay, scheduleExpanded) {
        if (!scheduleExpanded) onShowPlayDay()
    }

    if (showSettings) {
        SettingsDialog(
            autoStartPlay = autoStartPlay,
            autoConnectBt = autoConnectBt,
            btDeviceName = btDeviceName,
            simpleBuffering = simpleBuffering,
            onAutoStartPlayToggle = onAutoStartPlayToggle,
            onAutoConnectBtToggle = onAutoConnectBtToggle,
            onSimpleBufferingToggle = onSimpleBufferingToggle,
            onChangeBtDevice = onChangeBtDevice,
            onDismiss = { showSettings = false }
        )
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        val playingActive = isPlaying || isBuffering
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
          // Content area above the fixed playback bar (weight fills the remaining height).
          Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
           CompositionLocalProvider(LocalNameSearch provides searchName) {
            // Resume-last-archive offer (#3): shown only when idle (not already playing live) and
            // a saved archive point exists. Rides just above the card, outside the blackout.
            val resume = resumeArchive?.takeIf { isLive && !playingActive }
            DaySchedule(
                expanded = scheduleExpanded,
                reveal = { scheduleReveal.value },
                onUserDrag = { setScheduleExpanded(true) },
                // Double-tapping the current program's card zooms back in on it.
                onFocusDoubleTap = { setScheduleExpanded(false) },
                focusProgram = playingProgram,
                focusMs = focusMs,
                nowMs = nowMs,
                listDayOffset = listDayOffset,
                oldestDayOffset = oldestDayOffset,
                getDayPrograms = getDayPrograms,
                getDayLabel = getDayLabel,
                onDayChange = onDayChange,
                onJumpToday = onJumpToday,
                // Picking a program to play zooms back in on it.
                onTimeTravel = { ms ->
                    onTimeTravel(ms)
                    setScheduleExpanded(false)
                },
                isFavorite = isFavorite,
                onToggleFavorite = onToggleFavorite,
                showDescriptions = showListDescriptions,
                onToggleDescriptions = onShowListDescriptionsToggle,
                focusCard = { program ->
                    NowProgramCard(
                        program = program,
                        isLive = isLive,
                        focusMs = focusMs,
                        nowMs = nowMs,
                        onTimeTravel = onTimeTravel,
                        isFavorite = isFavorite(program),
                        onToggleFavorite = { onToggleFavorite(program) }
                    )
                },
                aboveFocus = resume?.let { r ->
                    {
                        ResumeArchiveCard(
                            resume = r,
                            onResume = onResumeArchive,
                            onDismiss = onDismissResume
                        )
                        Spacer(Modifier.height(16.dp))
                    }
                }
            )
           }
          }  // end content area

            // Fixed bottom bar: utilities + scrubber + transport, over a faint logo watermark.
            PlaybackBar(
                scheduleExpanded = scheduleExpanded,
                onSetScheduleExpanded = setScheduleExpanded,
                isLive = isLive,
                simpleBuffering = simpleBuffering,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                sourceStatus = sourceStatus,
                playheadMs = playheadMs,
                nowMs = nowMs,
                playPrograms = playPrograms,
                onSeekBy = onSeekBy,
                onPlayStop = onPlayStop,
                onTimeTravel = onTimeTravel,
                onGoLive = onGoLive,
                favoritesEmpty = favorites.isEmpty(),
                onOpenSearch = { showSearch = true }.takeIf { RecognisedWorks.isEnabled },
                onOpenFavorites = { showFavorites = true },
                onOpenSettings = { showSettings = true },
                btConnected = btConnected,
                btConnecting = btConnecting,
                btDeviceName = btDeviceName,
                onConnectBt = onConnectBt,
                sleepTimerSeconds = sleepTimerSeconds,
                sleepTimerExpanded = sleepTimerExpanded,
                onSleepTimerToggle = onSleepTimerToggle,
                onSleepTimer = onSleepTimer
            )
        }

        // Favorites: a full page over everything (Surface stacks its children like a Box).
        AnimatedVisibility(
            visible = showFavorites,
            enter = slideInVertically { it / 8 } + fadeIn(),
            exit = slideOutVertically { it / 8 } + fadeOut()
        ) {
            FavoritesScreen(
                favorites = favorites,
                nowMs = nowMs,
                onPlay = { fav -> showFavorites = false; onPlayFavorite(fav) },
                onRemove = onRemoveFavorite,
                onRestore = onRestoreFavorite,
                onShare = onShareFavorite,
                onDismiss = { showFavorites = false }
            )
        }

        AnimatedVisibility(
            visible = showSearch,
            enter = slideInVertically { it / 8 } + fadeIn(),
            exit = slideOutVertically { it / 8 } + fadeOut()
        ) {
            SearchScreen(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                role = searchRole,
                onRoleChange = { searchRole = it },
                scope = searchScope,
                onScopeChange = { searchScope = it },
                nowMs = nowMs,
                onPlay = { ms -> showSearch = false; onTimeTravel(ms) },
                onDismiss = { showSearch = false }
            )
        }
    }
}

/**
 * "Teljes műsor" toggle along the top edge of the fixed bottom bar, like a sheet handle. Tap
 * toggles; a vertical drag up expands and a drag down collapses.
 */
@Composable
fun ScheduleRevealHandle(expanded: Boolean, onSetExpanded: (Boolean) -> Unit) {
    // Read through rememberUpdatedState: pointerInput(Unit) keeps its first lambda forever.
    val currentOnSetExpanded by rememberUpdatedState(onSetExpanded)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSetExpanded(!expanded) }
            .pointerInput(Unit) {
                var dy = 0f
                detectVerticalDragGestures(
                    onDragStart = { dy = 0f },
                    onDragEnd = {
                        if (dy < -24f) currentOnSetExpanded(true)
                        else if (dy > 24f) currentOnSetExpanded(false)
                    }
                ) { _, amount -> dy += amount }
            }
            .padding(bottom = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .width(32.dp)
                .height(3.dp)
                .background(DimText, RoundedCornerShape(2.dp))
        )
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (expanded) "Műsor elrejtése" else "Teljes műsor",
                fontSize = 12.sp,
                color = DimText
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                tint = DimText,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Fixed bottom bar: the utility row (favorites, Bluetooth, sleep timer, settings), the live/behind
 * indicator + ÉLŐ button, the program scrubber, and the transport controls — over a faint logo
 * watermark. Pinned to the bottom of the screen; the current program + schedule scroll above.
 */
@Composable
fun PlaybackBar(
    scheduleExpanded: Boolean,
    onSetScheduleExpanded: (Boolean) -> Unit,
    isLive: Boolean,
    simpleBuffering: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    sourceStatus: String?,
    playheadMs: Long,
    nowMs: Long,
    playPrograms: List<ProgramInfo>,
    onSeekBy: (Long) -> Unit,
    onPlayStop: () -> Unit,
    onTimeTravel: (Long) -> Unit,
    onGoLive: () -> Unit,
    favoritesEmpty: Boolean,
    onOpenSearch: (() -> Unit)?,
    onOpenFavorites: () -> Unit,
    onOpenSettings: () -> Unit,
    btConnected: Boolean,
    btConnecting: Boolean,
    btDeviceName: String?,
    onConnectBt: () -> Unit,
    sleepTimerSeconds: Int,
    sleepTimerExpanded: Boolean,
    onSleepTimerToggle: () -> Unit,
    onSleepTimer: (Int) -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val timeFormatSec = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val focusMs = if (isLive) nowMs else playheadMs
    val focusProgram = ProgramSchedule.programAt(playPrograms, focusMs)
    val playingActive = isPlaying || isBuffering

    Surface(color = CardBackground, shadowElevation = 8.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
            ScheduleRevealHandle(expanded = scheduleExpanded, onSetExpanded = onSetScheduleExpanded)

            // Utilities: favorites, settings, Bluetooth, sleep timer.
            val btTint = when {
                btConnected -> GreenAccent
                btConnecting -> YellowAccent
                else -> Cyan
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onOpenSearch != null) {
                    IconButton(onClick = onOpenSearch, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "Keresés az archívumban",
                            tint = Cyan,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                IconButton(onClick = onOpenFavorites, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = "Kedvencek",
                        tint = if (favoritesEmpty) DimText else YellowAccent,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(onClick = onConnectBt, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (btDeviceName != null) Icons.Filled.BluetoothAudio else Icons.Filled.Bluetooth,
                        contentDescription = "Bluetooth",
                        tint = btTint,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(onClick = onSleepTimerToggle, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Bedtime,
                        contentDescription = "Alvásidőzítő",
                        tint = if (sleepTimerSeconds > 0 || sleepTimerExpanded) YellowAccent else DimText,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "Beállítások",
                        tint = DimText,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                // Sleep-timer countdown pinned to the right of the utility row while active.
                if (sleepTimerSeconds > 0) {
                    Text(
                        text = String.format(Locale.US, "%d:%02d", sleepTimerSeconds / 60, sleepTimerSeconds % 60),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = YellowAccent
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(onClick = { onSleepTimer(0) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Időzítő törlése", tint = DimText, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Sleep-timer minute options when expanded — also during a countdown, where a pick
            // restarts it with the new length.
            if (sleepTimerExpanded) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 10, 15, 20, 30).forEach { mins ->
                        FilterChip(
                            selected = false,
                            onClick = { onSleepTimer(mins) },
                            label = { Text("${mins}m", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Color(0xFF2A2A2A),
                                labelColor = DimText
                            ),
                            border = null
                        )
                    }
                }
            }

            // Why the audio is stuck or stuttering — e.g. the provider's server is down — instead of
            // an unexplained spinner. Keeps the last text while it fades out.
            val lastStatus = remember { mutableStateOf("") }
            SideEffect { if (sourceStatus != null) lastStatus.value = sourceStatus }
            AnimatedVisibility(visible = sourceStatus != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.WarningAmber,
                        contentDescription = null,
                        tint = WarningOrange,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = sourceStatus ?: lastStatus.value,
                        fontSize = 13.sp,
                        color = WarningOrange,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Live / behind-live indicator + ÉLŐ button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isLive) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.RadioButtonChecked,
                            contentDescription = null,
                            tint = GreenAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("ÉLŐ", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = GreenAccent)
                    }
                } else {
                    val onCurrentProgram = focusProgram != null &&
                        nowMs >= focusProgram.start.time && nowMs < focusProgram.end.time
                    val behind = ((nowMs - playheadMs).coerceAtLeast(0L) / 1000L)
                    val behindText = if (behind >= 3600L) {
                        String.format(Locale.US, "−%d:%02d:%02d", behind / 3600, (behind % 3600) / 60, behind % 60)
                    } else {
                        String.format(Locale.US, "−%d:%02d", behind / 60, behind % 60)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.FastRewind,
                            contentDescription = null,
                            tint = YellowAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (onCurrentProgram) "Visszajátszás $behindText" else "Visszajátszás",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = YellowAccent
                        )
                    }
                }
                Button(
                    onClick = onGoLive,
                    shape = RoundedCornerShape(12.dp),
                    enabled = !isLive,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLive) CardBackground else Cyan,
                        contentColor = if (isLive) DimText else Color.Black,
                        disabledContainerColor = Color(0xFF2A2A2A),
                        disabledContentColor = DimText
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text("ÉLŐ", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Scrubber across the program currently under the playhead
            if (focusProgram != null) {
                val progStart = focusProgram.start.time
                val progEnd = focusProgram.end.time
                val span = (progEnd - progStart).coerceAtLeast(1L)
                val fraction = ((focusMs - progStart).toFloat() / span).coerceIn(0f, 1f)
                // The right edge of the playable range within this program (can't seek the future).
                val playableFraction = ((nowMs - progStart).toFloat() / span).coerceIn(0f, 1f)

                Spacer(Modifier.height(6.dp))
                Text(
                    text = focusProgram.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val separators = remember(focusProgram) {
                    DescriptionTimes.parse(focusProgram).separators
                }
                if (separators.isNotEmpty()) {
                    SeparatorStepper(separators, focusMs, nowMs, onTimeTravel)
                }
                // While dragging, follow the finger locally; only jump (reload AOD) on release.
                var dragValue by remember { mutableStateOf<Float?>(null) }
                BoxWithConstraints {
                    Slider(
                        value = dragValue ?: fraction,
                        onValueChange = { dragValue = it },
                        onValueChangeFinished = {
                            dragValue?.let { f ->
                                val capped = f.coerceAtMost(playableFraction)
                                onTimeTravel(progStart + (capped * span).toLong())
                            }
                            dragValue = null
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Cyan,
                            activeTrackColor = Cyan,
                            inactiveTrackColor = Color(0xFF333333)
                        )
                    )
                    val thumbRadius = 10.dp
                    // A tick where each subprogramme starts.
                    separators.forEach { item ->
                        val at = (item.startMs - progStart).toFloat() / span
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = thumbRadius + (maxWidth - thumbRadius * 2) * at - 0.5.dp)
                                .width(1.dp)
                                .height(10.dp)
                                .background(DimText)
                        )
                    }
                    if (!isLive) {
                        val markerX = thumbRadius + (maxWidth - thumbRadius * 2) * playableFraction
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = markerX - 1.dp)
                                .width(2.dp)
                                .height(18.dp)
                                .background(GreenAccent)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(timeFormat.format(focusProgram.start), fontSize = 11.sp, color = DimText)
                    // Current playhead with second precision while playing the archive.
                    if (!isLive) {
                        Text(
                            text = timeFormatSec.format(java.util.Date(playheadMs)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Cyan
                        )
                    }
                    Text(timeFormat.format(focusProgram.end), fontSize = 11.sp, color = DimText)
                }
            }

            Spacer(Modifier.height(8.dp))

            // Transport: skip-back / play-stop-pause / skip-forward
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Neither short rewind works from the live edge in simple buffering. With no ring to
                // read, they go to the AOD archive, which lags ~60s — so loadAod clamps *both* the
                // window start and its end onto that edge and hands back a file a few seconds long.
                // It plays out almost immediately and then re-anchors every ~45s, one reconnect gap
                // each time (field log 2026-08-19 15:15). Riding the archive edge is simply not a
                // place AOD can serve; the ring is what used to cover this zone. Both are exact once
                // time-shifted, since the seek is then relative to the playhead rather than to now.
                val liveRewindBlocked = simpleBuffering && isLive
                SeekButton(
                    label = "−60",
                    icon = Icons.Filled.FastRewind,
                    enabled = !liveRewindBlocked,
                    onClick = { onSeekBy(-60_000L) }
                )
                SeekButton(
                    label = "−15",
                    icon = Icons.Filled.FastRewind,
                    enabled = !liveRewindBlocked,
                    onClick = { onSeekBy(-15_000L) }
                )
                FilledIconButton(
                    onClick = onPlayStop,
                    modifier = Modifier.size(64.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (isPlaying) Color(0xFF333333) else Cyan,
                        contentColor = if (isPlaying) Cyan else Color.Black
                    )
                ) {
                    Icon(
                        imageVector = when {
                            !playingActive -> Icons.Filled.PlayArrow  // stopped/paused → resume
                            isLive -> Icons.Filled.Stop                // playing live → stop
                            else -> Icons.Filled.Pause                 // playing archive → pause
                        },
                        contentDescription = when {
                            !playingActive -> "Play"
                            isLive -> "Stop"
                            else -> "Pause"
                        },
                        modifier = Modifier.size(32.dp)
                    )
                }
                SeekButton(label = "+15", icon = Icons.Filled.FastForward, enabled = !isLive, onClick = { onSeekBy(15_000L) })
                SeekButton(label = "+60", icon = Icons.Filled.FastForward, enabled = !isLive, onClick = { onSeekBy(60_000L) })
            }
            }  // end content Column
    }
}

/** The subprogramme under the playhead, between buttons that step to the previous / next one. */
@Composable
private fun SeparatorStepper(
    separators: List<Separator>,
    focusMs: Long,
    nowMs: Long,
    onTimeTravel: (Long) -> Unit
) {
    val current = separators.getOrNull(separators.indexAt(focusMs))
    val previous = separators.previousFrom(focusMs)
    val next = separators.nextFrom(focusMs, nowMs)
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { previous?.let { onTimeTravel(it.startMs) } },
            enabled = previous != null,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                Icons.Filled.SkipPrevious,
                contentDescription = "Előző műsorszám",
                tint = if (previous != null) Cyan else Color(0xFF3A3A3A)
            )
        }
        Text(
            text = current?.let { (if (it.isGuess) "~ " else "") + it.playingTitle }.orEmpty(),
            fontSize = 12.sp,
            color = DimText,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = { next?.let { onTimeTravel(it.startMs) } },
            enabled = next != null,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                Icons.Filled.SkipNext,
                contentDescription = "Következő műsorszám",
                tint = if (next != null) Cyan else Color(0xFF3A3A3A)
            )
        }
    }
}

/**
 * The current program's card — the default view, and the focused item of [DaySchedule], so it
 * looks identical whether the rest of the day is showing or not.
 */
@Composable
fun NowProgramCard(
    program: ProgramInfo,
    isLive: Boolean,
    focusMs: Long,
    nowMs: Long,
    onTimeTravel: (Long) -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit
) {
    val contact = remember(program) { program.contact() }
    // Only while it's on air — writing in to a show that already ended goes nowhere.
    val onAir = nowMs >= program.start.time && nowMs < program.end.time
    ProgramCard(
        label = if (isLive) "Most" else "Most szól",
        program = program,
        focusMs = focusMs,
        nowMs = nowMs,
        onTimeTravel = onTimeTravel,
        accentColor = YellowAccent,
        isFavorite = isFavorite,
        onToggleFavorite = onToggleFavorite,
        contact = contact.takeIf { onAir && !it.isEmpty }
    )
}

/**
 * The day list behind the main view. It is always there: collapsed ([expanded] false) it sits
 * scrolled to the playing program, whose [focusCard] is the only thing drawn — the header and every
 * other program draw at [reveal] alpha (0 = blacked out) and ignore taps. A drag scrolls this list
 * for real, so the card moves with the finger, and reports [onUserDrag] so the rest fades in. Once
 * collapsed again it scrolls back to the card. Expanded: swipe left/right (or the chevrons) to
 * change day.
 */
@Composable
fun DaySchedule(
    expanded: Boolean,
    reveal: () -> Float,
    onUserDrag: () -> Unit,
    focusProgram: ProgramInfo?,
    focusMs: Long,
    nowMs: Long,
    listDayOffset: Int,
    oldestDayOffset: Int,
    getDayPrograms: (Int) -> List<ProgramInfo>,
    getDayLabel: (Int) -> String,
    onDayChange: (Int) -> Unit,
    onJumpToday: () -> Unit,
    onTimeTravel: (Long) -> Unit,
    isFavorite: (ProgramInfo) -> Boolean,
    onToggleFavorite: (ProgramInfo) -> Unit,
    showDescriptions: Boolean,
    onToggleDescriptions: (Boolean) -> Unit,
    focusCard: @Composable (ProgramInfo) -> Unit,
    aboveFocus: (@Composable () -> Unit)? = null,
    onFocusDoubleTap: () -> Unit = {}
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val currentOnDayChange by rememberUpdatedState(onDayChange)
    val currentOnUserDrag by rememberUpdatedState(onUserDrag)
    val currentOnFocusDoubleTap by rememberUpdatedState(onFocusDoubleTap)
    val blackout = Modifier.graphicsLayer { alpha = reveal() }

    var showCalendar by remember { mutableStateOf(false) }
    if (showCalendar) {
        DayCalendar(
            offset = listDayOffset,
            oldestOffset = oldestDayOffset,
            onPick = { onDayChange(it - listDayOffset) },
            onDismiss = { showCalendar = false }
        )
    }

    AnimatedContent(
        targetState = listDayOffset,
        transitionSpec = {
            val dir = if (targetState > initialState) 1 else -1
            (slideInHorizontally { w -> dir * w } + fadeIn()) togetherWith
                (slideOutHorizontally { w -> -dir * w } + fadeOut())
        },
        modifier = Modifier
            .fillMaxSize()
            .then(
                // Changing day only makes sense with the day showing.
                if (expanded) Modifier.pointerInput(Unit) {
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = {
                            val threshold = 56.dp.toPx()
                            if (total > threshold) currentOnDayChange(-1)        // swipe right → earlier day
                            else if (total < -threshold) currentOnDayChange(1)   // swipe left → later day
                        }
                    ) { _, dragAmount -> total += dragAmount }
                } else Modifier
            ),
        label = "daySchedule"
    ) { offset ->
        val dayPrograms = getDayPrograms(offset).ifEmpty {
            // Collapsed before this day's list has loaded: the card alone still shows.
            if (!expanded && focusProgram != null) listOf(focusProgram) else emptyList()
        }
        // Match the card's program by start; fall back to whatever covers the focus instant (the
        // live card comes from a separate fetch than this day's cached list).
        val focusIndex = remember(dayPrograms, focusProgram?.start, focusMs) {
            dayPrograms.indexOfFirst { it.start == focusProgram?.start }.takeIf { it >= 0 }
                ?: dayPrograms.indexOfFirst { focusMs >= it.start.time && focusMs < it.end.time }
        }
        // The resume offer rides on the card's item; with no schedule at all it gets its own.
        val showAbove = aboveFocus != null && (focusIndex >= 0 || dayPrograms.isEmpty())
        // Item 0 is the header, so program i is item i + 1. The anchor is the first item of the
        // collapsed view: the card's (resume offer included).
        val hasAnchor = focusIndex >= 0 || showAbove
        val anchor = 1 + focusIndex.coerceAtLeast(0)
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = if (hasAnchor) anchor else 0)

        // Collapsed, the view stays pinned to the card: animated home after closing, and onward
        // when the playing program changes. Expanded on a day that was still loading, focus it once.
        var focusedOnce by remember { mutableStateOf(hasAnchor) }
        LaunchedEffect(expanded, anchor, hasAnchor) {
            if (!hasAnchor) return@LaunchedEffect
            val atAnchor = listState.firstVisibleItemIndex == anchor &&
                listState.firstVisibleItemScrollOffset == 0
            if (!expanded && !atAnchor) listState.animateScrollToItem(anchor)
            else if (expanded && !focusedOnce) listState.scrollToItem(anchor)
            focusedOnce = true
        }
        // A finger on the list is what opens it.
        LaunchedEffect(listState) {
            listState.interactionSource.interactions.collect {
                if (it is DragInteraction.Start) currentOnUserDrag()
            }
        }
        // Which program's details are open. Tapping a row toggles it; one at a time, per day.
        // Closed with the list, so nothing invisible is left tappable.
        var expandedStart by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(expanded) { if (!expanded) expandedStart = null }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 16.dp)
        ) {
            item {
                ScheduleDayHeader(
                    dayLabel = getDayLabel(offset),
                    isToday = offset == 0,
                    interactive = expanded,
                    onDayChange = onDayChange,
                    onOpenCalendar = { showCalendar = true },
                    onJumpToday = onJumpToday,
                    showDescriptions = showDescriptions,
                    onToggleDescriptions = onToggleDescriptions,
                    modifier = blackout
                )
            }
            if (dayPrograms.isEmpty()) {
                if (showAbove) item { Column { aboveFocus?.invoke() } }
                item {
                    Text(
                        "Műsoradat betöltése…",
                        fontSize = 12.sp,
                        color = DimText,
                        modifier = blackout.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
            itemsIndexed(dayPrograms) { index, program ->
                if (index == focusIndex) {
                    Column {
                        if (showAbove) aboveFocus?.invoke()
                        // The card's own buttons (star, SMS / e-mail) consume their taps first,
                        // so only a double tap on the card itself lands here.
                        Box(
                            modifier = Modifier.pointerInput(Unit) {
                                detectTapGestures(onDoubleTap = { currentOnFocusDoubleTap() })
                            }
                        ) {
                            focusCard(program)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                } else {
                    val rowExpanded = expandedStart == program.start.time
                    ScheduleRow(
                        program = program,
                        timeFormat = timeFormat,
                        nowMs = nowMs,
                        isFuture = program.start.time > nowMs,
                        expanded = rowExpanded,
                        interactive = expanded,
                        onToggleExpanded = {
                            expandedStart = if (rowExpanded) null else program.start.time
                        },
                        showDescriptions = showDescriptions,
                        onTimeTravel = onTimeTravel,
                        isFavorite = isFavorite(program),
                        onToggleFavorite = { onToggleFavorite(program) },
                        modifier = blackout
                    )
                }
            }
        }
    }
}

/** Day navigation (chevrons, day label, "Ma") and the "show descriptions" switch. */
@Composable
private fun ScheduleDayHeader(
    dayLabel: String,
    isToday: Boolean,
    interactive: Boolean,
    onDayChange: (Int) -> Unit,
    onOpenCalendar: () -> Unit,
    onJumpToday: () -> Unit,
    showDescriptions: Boolean,
    onToggleDescriptions: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.ChevronLeft,
                contentDescription = "Előző nap",
                tint = DimText,
                modifier = Modifier.size(22.dp).clickable(enabled = interactive) { onDayChange(-1) }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The date opens a calendar, for days too far to step to.
                Row(
                    modifier = Modifier
                        .background(Color(0xFF2A2A2A), RoundedCornerShape(8.dp))
                        .clickable(enabled = interactive, onClickLabel = "Naptár") { onOpenCalendar() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.CalendarMonth,
                        contentDescription = null,
                        tint = Cyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(dayLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                // Jump straight back to today when viewing another day — a clearly labelled
                // "Ma" button so it's obvious (new #2).
                if (!isToday) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .background(Color(0xFF2A2A2A), RoundedCornerShape(8.dp))
                            .clickable(enabled = interactive) { onJumpToday() }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Today,
                            contentDescription = null,
                            tint = Cyan,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Ma", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Cyan)
                    }
                }
            }
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = "Következő nap",
                tint = DimText,
                modifier = Modifier.size(22.dp).clickable(enabled = interactive) { onDayChange(1) }
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = interactive) { onToggleDescriptions(!showDescriptions) },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Műsorleírások", fontSize = 13.sp, color = DimText)
            Switch(
                checked = showDescriptions,
                onCheckedChange = onToggleDescriptions.takeIf { interactive },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Cyan,
                    checkedTrackColor = Cyan.copy(alpha = 0.4f)
                )
            )
        }
    }
}

/**
 * One program in the day list. Tapping reveals the full description, a play button (past
 * programs only) and the favorite toggle — it never starts playback by itself.
 */
@Composable
private fun ScheduleRow(
    program: ProgramInfo,
    timeFormat: SimpleDateFormat,
    nowMs: Long,
    isFuture: Boolean,
    expanded: Boolean,
    interactive: Boolean,
    onToggleExpanded: () -> Unit,
    showDescriptions: Boolean,
    onTimeTravel: (Long) -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    // The 16dp inset lines the rows up with the text inside the focus card.
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = interactive) { onToggleExpanded() }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = timeFormat.format(program.start),
                fontSize = 12.sp,
                color = DimText,
                modifier = Modifier.width(44.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = program.title,
                    fontSize = 13.sp,
                    color = if (isFuture) Color(0xFF555555) else Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                // Collapsed preview (optional, capped). The full text shows in the expanded
                // section below.
                val preview = program.form?.summary ?: program.details?.summary?.takeIf { it.isNotEmpty() } ?: program.description
                if (showDescriptions && !expanded && preview.isNotBlank()) {
                    Text(
                        text = preview,
                        fontSize = 11.sp,
                        color = if (isFuture) Color(0xFF555555) else DimText,
                        lineHeight = 14.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // A form has a column for times itself.
                    .padding(start = if (program.form != null) 16.dp else 68.dp, end = 16.dp, bottom = 8.dp)
            ) {
                if (program.description.isNotBlank() || program.recognised.isNotEmpty() || program.details != null) {
                    ProgramDescription(
                        program = program,
                        focusMs = null,
                        nowMs = nowMs,
                        onTimeTravel = onTimeTravel,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!isFuture) {
                        Button(
                            onClick = { onTimeTravel(program.start.time) },
                            colors = ButtonDefaults.buttonColors(containerColor = Cyan),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Lejátszás", fontSize = 13.sp, color = Color.Black)
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = if (isFavorite) "Eltávolítás a kedvencekből" else "Hozzáadás a kedvencekhez",
                        tint = if (isFavorite) YellowAccent else DimText,
                        modifier = Modifier
                            .size(22.dp)
                            .clickable { onToggleFavorite() }
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    autoStartPlay: Boolean,
    autoConnectBt: Boolean,
    btDeviceName: String?,
    simpleBuffering: Boolean,
    onAutoStartPlayToggle: (Boolean) -> Unit,
    onAutoConnectBtToggle: (Boolean) -> Unit,
    onSimpleBufferingToggle: (Boolean) -> Unit,
    onChangeBtDevice: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Beállítások") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // Auto-play
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Automatikus lejátszás", fontSize = 15.sp, color = Color.White)
                        Text("Indítás az alkalmazás megnyitásakor", fontSize = 12.sp, color = DimText)
                    }
                    Switch(
                        checked = autoStartPlay,
                        onCheckedChange = onAutoStartPlayToggle,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Cyan,
                            checkedTrackColor = Cyan.copy(alpha = 0.3f),
                            uncheckedThumbColor = DimText,
                            uncheckedTrackColor = CardBackground
                        )
                    )
                }

                // Auto-connect BT — only if a device is configured
                if (btDeviceName != null) {
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Automatikus BT csatlakozás", fontSize = 15.sp, color = Color.White)
                            Text("Csatlakozás a $btDeviceName eszközhöz indításkor", fontSize = 12.sp, color = DimText)
                        }
                        Switch(
                            checked = autoConnectBt,
                            onCheckedChange = onAutoConnectBtToggle,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Cyan,
                                checkedTrackColor = Cyan.copy(alpha = 0.3f),
                                uncheckedThumbColor = DimText,
                                uncheckedTrackColor = CardBackground
                            )
                        )
                    }
                }

                // Buffering strategy
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Egyszerű pufferelés", fontSize = 15.sp, color = Color.White)
                        Text(
                            if (simpleBuffering)
                                "Azonnali indítás; minden kimaradás után nő a puffer (max 25 mp)"
                            else
                                "Nagy puffer: a kimaradásokat elnyeli, de késleltet",
                            fontSize = 12.sp,
                            color = DimText
                        )
                    }
                    Switch(
                        checked = simpleBuffering,
                        onCheckedChange = onSimpleBufferingToggle,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Cyan,
                            checkedTrackColor = Cyan.copy(alpha = 0.3f),
                            uncheckedThumbColor = DimText,
                            uncheckedTrackColor = CardBackground
                        )
                    )
                }

                SavedAudioSetting()

                // Bluetooth device selection
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Bluetooth eszköz", fontSize = 15.sp, color = Color.White)
                        Text(
                            btDeviceName ?: "Nincs kiválasztva",
                            fontSize = 12.sp,
                            color = DimText
                        )
                    }
                    TextButton(onClick = {
                        onDismiss()
                        onChangeBtDevice()
                    }) {
                        Text(if (btDeviceName != null) "Módosítás" else "Kiválasztás", color = Cyan)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Kész") }
        },
        containerColor = CardBackground
    )
}

@Composable
fun BatteryOptimizationDialog(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    onDontAskAgain: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Háttérben lejátszás") },
        text = {
            Column {
                Text(
                    "Az akkumulátor-optimalizálás leállíthatja a lejátszást, amikor a képernyő ki van " +
                        "kapcsolva. A folyamatos, megszakítás nélküli lejátszáshoz kapcsold ki az " +
                        "optimalizálást a Bartók Rádió esetében.",
                    fontSize = 14.sp,
                    color = Color.White
                )
                Spacer(Modifier.height(12.dp))
                TextButton(
                    onClick = onDontAskAgain,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                ) {
                    Text("Ne kérdezd újra", color = DimText, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onOpenSettings) { Text("Beállítások megnyitása", color = Cyan) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Most nem", color = DimText) }
        },
        containerColor = CardBackground
    )
}

@Composable
fun BluetoothDevicePickerDialog(
    onDeviceSelected: (name: String, address: String) -> Unit,
    onDismiss: () -> Unit,
    getPairedDevices: () -> List<Pair<String, String>>
) {
    val devices = remember { getPairedDevices() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bluetooth eszköz kiválasztása") },
        text = {
            if (devices.isEmpty()) {
                Text("Nem található párosított eszköz.\nPárosítsd az eszközt az Android beállításokban.", color = DimText)
            } else {
                LazyColumn {
                    items(devices) { (name, address) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onDeviceSelected(name, address) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.BluetoothAudio,
                                contentDescription = null,
                                tint = Cyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(name, fontSize = 15.sp, color = Color.White)
                                Text(address, fontSize = 11.sp, color = DimText)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Mégse") }
        },
        containerColor = CardBackground
    )
}

private enum class FavoriteSort { DATE, TITLE }

/** A favorite plus its search-folded text, computed once per list rather than on every keystroke. */
private class FavoriteEntry(val fav: Favorite) {
    val description = fav.description.orEmpty()
    val foldedTitle = foldForSearch(fav.title)
    val foldedDescription = foldForSearch(description)
    val programTitle = fav.program?.title.orEmpty()
    val foldedProgramTitle = foldForSearch(programTitle)
}

/**
 * Lowercases and strips accents one char at a time, so "muzsikalo" finds "Muzsikáló" — and the
 * result stays index-aligned with the input, which is what lets matches be highlighted in place.
 */
private fun foldForSearch(s: String): String {
    val sb = StringBuilder(s.length)
    for (ch in s) {
        val base = if (ch.code < 128) ch
            else java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFD)[0]
        sb.append(base.lowercaseChar())
    }
    return sb.toString()
}

/** [text] with every occurrence of [terms] marked; [folded] must be foldForSearch(text). */
private fun highlight(text: String, folded: String, terms: List<String>): AnnotatedString =
    buildAnnotatedString {
        append(text)
        val match = SpanStyle(color = Color.Black, background = YellowAccent)
        for (t in terms) {
            var i = folded.indexOf(t)
            while (i >= 0) {
                addStyle(match, i, i + t.length)
                i = folded.indexOf(t, i + t.length)
            }
        }
    }

/** Collapsed preview: the description lines a search hit (so you see why it matched), else its opening. */
private fun previewLines(entry: FavoriteEntry, terms: List<String>): String {
    val lines = entry.description.lines().filter { it.isNotBlank() }
    if (terms.isNotEmpty()) {
        val hits = lines.filter { line ->
            val folded = foldForSearch(line)
            terms.any { folded.contains(it) }
        }
        if (hits.isNotEmpty()) return hits.take(3).joinToString("\n")
    }
    return lines.take(3).joinToString("\n")
}

/**
 * Favorites as a full page, built to stay usable at a hundred-plus entries: search across titles
 * *and* descriptions (accent-insensitive, every word must match, hits highlighted), newest first
 * under month headers or A–Z by title, full titles, and each broadcast's description — a preview
 * (or the lines that matched) with the whole text a tap away. Removing offers an undo.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FavoritesScreen(
    favorites: List<Favorite>,
    nowMs: Long,
    onPlay: (Favorite) -> Unit,
    onRemove: (Favorite) -> Unit,
    onRestore: (Favorite) -> Unit,
    onShare: (Favorite) -> Unit,
    onDismiss: () -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val close = {
        keyboard?.hide()
        onDismiss()
    }
    BackHandler { close() }

    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(FavoriteSort.DATE) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val entries = remember(favorites) { favorites.map { FavoriteEntry(it) } }
    val terms = remember(query) {
        foldForSearch(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
    }
    val collator = remember { java.text.Collator.getInstance(Locale("hu")) }
    val monthFmt = remember { SimpleDateFormat("yyyy. LLLL", Locale("hu")) }
    val shown = remember(entries, terms, sort) {
        val hits = entries.filter { e ->
            terms.all { t -> 
                e.foldedTitle.contains(t) || e.foldedDescription.contains(t) || e.foldedProgramTitle.contains(t)
            }
        }
        when (sort) {
            FavoriteSort.DATE -> hits.sortedByDescending { it.fav.startMs }
            FavoriteSort.TITLE -> hits.sortedWith(
                compareBy<FavoriteEntry, String>(collator) { it.fav.title }
                    .thenByDescending { it.fav.startMs }
            )
        }
    }
    // Month headers when sorted by date; an A–Z list reads fine as one run.
    val groups: List<Pair<String?, List<FavoriteEntry>>> = remember(shown, sort) {
        if (sort == FavoriteSort.DATE) {
            shown.groupBy { monthFmt.format(java.util.Date(it.fav.startMs)) }.toList()
        } else {
            listOf(null to shown)
        }
    }
    // A new search or order starts from the top; scrolling the results puts the keyboard away.
    LaunchedEffect(terms, sort) { listState.scrollToItem(0) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) keyboard?.hide()
    }

    Surface(modifier = Modifier.fillMaxSize(), color = DarkBackground) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 12.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = close) {
                        Icon(Icons.Filled.Close, contentDescription = "Bezárás", tint = Color.White)
                    }
                    Text("Kedvencek", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    if (favorites.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text("${favorites.size}", fontSize = 14.sp, color = DimText)
                    }
                    Spacer(Modifier.weight(1f))
                    if (favorites.size > 1) {
                        SortChip("Dátum", sort == FavoriteSort.DATE) { sort = FavoriteSort.DATE }
                        Spacer(Modifier.width(6.dp))
                        SortChip("Cím", sort == FavoriteSort.TITLE) { sort = FavoriteSort.TITLE }
                    }
                }

                if (favorites.isNotEmpty()) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        singleLine = true,
                        placeholder = { Text("Keresés címben és leírásban…", fontSize = 14.sp) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = DimText) },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Keresés törlése", tint = DimText)
                                }
                            }
                        } else null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Cyan,
                            unfocusedBorderColor = Color(0xFF333333),
                            cursorColor = Cyan,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedPlaceholderColor = DimText,
                            unfocusedPlaceholderColor = DimText
                        )
                    )
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    // Bottom room so the undo snackbar never hides the last entry.
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when {
                        favorites.isEmpty() -> item {
                            Text(
                                "Még nincs kedvenced.\nCsillagozd meg a műsort vagy egy művet a listában vagy a kártyán.",
                                color = DimText,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp)
                            )
                        }
                        shown.isEmpty() -> item {
                            Text(
                                "Nincs találat erre: „${query.trim()}”",
                                color = DimText,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp)
                            )
                        }
                        terms.isNotEmpty() -> item {
                            Text(
                                "${shown.size} találat",
                                color = DimText,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                    groups.forEach { (header, group) ->
                        if (header != null) {
                            stickyHeader(key = "month-$header") {
                                Text(
                                    text = header,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Cyan,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(DarkBackground)
                                        .padding(start = 4.dp, top = 6.dp, bottom = 4.dp)
                                )
                            }
                        }
                        items(group, key = { it.fav.key }) { entry ->
                            val fav = entry.fav
                            val expanded = expandedKey == fav.key
                            FavoriteItem(
                                entry = entry,
                                terms = terms,
                                nowMs = nowMs,
                                expanded = expanded,
                                onToggleExpanded = {
                                    expandedKey = if (expanded) null else fav.key
                                },
                                onPlay = {
                                    keyboard?.hide()
                                    onPlay(fav)
                                },
                                onShare = { onShare(fav) },
                                onRemove = {
                                    onRemove(fav)
                                    if (expanded) expandedKey = null
                                    scope.launch {
                                        snackbar.currentSnackbarData?.dismiss()
                                        val result = snackbar.showSnackbar(
                                            message = "Eltávolítva: ${fav.title}",
                                            actionLabel = "Visszavonás",
                                            duration = SnackbarDuration.Long
                                        )
                                        if (result == SnackbarResult.ActionPerformed) onRestore(fav)
                                    }
                                },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(16.dp)
            )
        }
    }
}

@Composable
private fun SortChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color(0xFF2A2A2A),
            labelColor = DimText,
            selectedContainerColor = Cyan.copy(alpha = 0.25f),
            selectedLabelColor = Cyan
        ),
        border = null
    )
}

/**
 * One favorite: when it aired, its full title, for a subprogramme also its programme's, and its description — three lines collapsed (the
 * matching ones while searching), all of it expanded, along with share and remove. The play button
 * is always there; a favorite that hasn't aired yet can't be played.
 */
@Composable
private fun FavoriteItem(
    entry: FavoriteEntry,
    terms: List<String>,
    nowMs: Long,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fav = entry.fav
    val dayFmt = remember { SimpleDateFormat("MMM d., EEEE", Locale("hu")) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val yearFmt = remember { SimpleDateFormat("yyyy", Locale.US) }
    val isFuture = fav.startMs > nowMs
    val dateLine = remember(fav, isFuture) {
        val start = java.util.Date(fav.startMs)
        buildString {
            val year = yearFmt.format(start)
            if (year != yearFmt.format(java.util.Date())) append(year).append(". ")
            append(dayFmt.format(start)).append(" · ").append(timeFmt.format(start))
            if (fav.endMs > fav.startMs) append('–').append(timeFmt.format(java.util.Date(fav.endMs)))
            if (isFuture) append(" · még nem hangzott el")
        }
    }
    val title = remember(entry, terms) { highlight(fav.title, entry.foldedTitle, terms) }
    val programTitle = remember(entry, terms) { highlight(entry.programTitle, entry.foldedProgramTitle, terms) }
    val body = remember(entry, terms, expanded) {
        if (expanded) {
            highlight(entry.description, entry.foldedDescription, terms)
        } else {
            val preview = previewLines(entry, terms)
            highlight(preview, foldForSearch(preview), terms)
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBackground)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded)
                .padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            FilledIconButton(
                onClick = onPlay,
                enabled = !isFuture,
                modifier = Modifier.size(40.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = Cyan,
                    contentColor = Color.Black,
                    disabledContainerColor = Color(0xFF2A2A2A),
                    disabledContentColor = DimText
                )
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Lejátszás", modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(dateLine, fontSize = 11.sp, color = if (isFuture) YellowAccent else DimText)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    lineHeight = 20.sp
                )
                if (programTitle.isNotEmpty()) {
                    Text(programTitle, fontSize = 12.sp, color = Cyan, lineHeight = 16.sp)
                }
                if (body.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = body,
                        fontSize = 12.sp,
                        color = DimText,
                        lineHeight = 16.sp,
                        maxLines = if (expanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (expanded) {
                    Row(modifier = Modifier.padding(top = 4.dp)) {
                        TextButton(onClick = onShare, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Icon(Icons.Filled.Share, contentDescription = null, tint = Cyan, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Megosztás", fontSize = 13.sp, color = Cyan)
                        }
                        TextButton(onClick = onRemove, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Icon(Icons.Filled.Star, contentDescription = null, tint = YellowAccent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Eltávolítás", fontSize = 13.sp, color = DimText)
                        }
                    }
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "Kevesebb" else "Részletek",
                tint = DimText,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(20.dp)
            )
        }
    }
}

/** Compact transport skip button (icon over a short label, e.g. "−15" / "+60"). */
@Composable
private fun SeekButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(46.dp),
        shape = RoundedCornerShape(12.dp),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = CardBackground,
            contentColor = Cyan,
            disabledContainerColor = Color(0xFF1A1A1A),
            disabledContentColor = Color(0xFF3A3A3A)
        )
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, lineHeight = 10.sp)
        }
    }
}

/** "Continue where you left off" offer for the last archive program (#3). */
@Composable
fun ResumeArchiveCard(
    resume: ArchiveResume,
    onResume: () -> Unit,
    onDismiss: () -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onResume() },
        colors = CardDefaults.cardColors(containerColor = CardBackground)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Cyan,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Folytatás", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Cyan)
                Text(
                    text = if (resume.title.isNotBlank()) resume.title else "Archív felvétel",
                    fontSize = 14.sp,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = timeFormat.format(java.util.Date(resume.positionMs)) + "-tól",
                    fontSize = 11.sp,
                    color = DimText
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Elvetés",
                    tint = DimText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun ProgramCard(
    label: String,
    program: ProgramInfo,
    focusMs: Long,
    nowMs: Long,
    onTimeTravel: (Long) -> Unit,
    accentColor: Color,
    showDescription: Boolean = true,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    contact: ProgramContact? = null
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBackground)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${timeFormat.format(program.start)} – ${timeFormat.format(program.end)}",
                    fontSize = 12.sp,
                    color = DimText,
                    modifier = Modifier.weight(1f)
                )
                if (onToggleFavorite != null) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = if (isFavorite) "Eltávolítás a kedvencekből" else "Hozzáadás a kedvencekhez",
                        tint = if (isFavorite) YellowAccent else DimText,
                        modifier = Modifier
                            .size(22.dp)
                            .clickable { onToggleFavorite() }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            // "Mesterek órája - Giuseppe Patanè vezényel" reads better as a series and an episode.
            val series = program.details?.takeIf { it.showTitle.isNotEmpty() && it.episodeTitle.isNotEmpty() }
            val form = program.form
            if (form != null && form.title.isNotEmpty() && form.series.isNotEmpty()) {
                Text(form.series, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Cyan)
            }
            Text(
                text = form?.title?.ifEmpty { form.series }?.takeIf { it.isNotEmpty() } ?: series?.showTitle ?: program.title,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            if (series != null) Text(series.episodeTitle, fontSize = 15.sp, color = Color.White)
            // The piece playing, here too because the list below can be long.
            val parsed = remember(program) { DescriptionTimes.parse(program).separators }
            // Who performs throughout stands in the description below, if that is shown.
            val shown = remember(program, showDescription) {
                program.details?.takeIf { showDescription }
                    ?.let { RepeatedPerformers.hide(it, parsed, program.recognisedAll) }
            }
            val pieces = shown?.separators ?: parsed
            pieces.getOrNull(pieces.indexAt(focusMs))?.let { piece ->
                Spacer(Modifier.height(6.dp))
                val position = if (form != null) FormLayout.position(form, program.recognisedAll, focusMs)
                    else ProgramPosition.at(program, pieces, focusMs)
                position?.let { (number, count) ->
                    Text("Mű: $number / $count", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = YellowAccent)
                }
                val block = form?.let { FormLayout.find(it.blocks, piece.startMs) }
                if (block != null) {
                    PlayingBlock(program, block, piece)
                    return@let
                }
                Row {
                    Text(
                        text = (if (piece.isGuess) "~ " else "") + piece.playingTitle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Cyan,
                        modifier = Modifier.weight(1f)
                    )
                    WorkStar(program, piece, piece.startMs in starredStarts(program))
                }
                if (piece.detail.isNotEmpty()) {
                    Text(piece.detail, fontSize = 12.sp, color = DimText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                // The presenter gives only the title; the description also has the movements and the recording.
                val listed = (shown?.details ?: program.details)?.works.orEmpty()
                ProgramPosition.places(listed, pieces)[pieces.indexOf(piece)]?.let {
                    WorkDetails(listed[it.work], it.part, 12.sp, 16.sp)
                }
            }
            // Above the description: that can run to dozens of lines, and these should be in reach.
            if (contact != null) {
                Spacer(Modifier.height(8.dp))
                ProgramContactRow(contact = contact, subject = program.title)
            }
            if (showDescription && (program.description.isNotBlank() || program.recognised.isNotEmpty() || program.details != null)) {
                Spacer(Modifier.height(8.dp))
                // The currently-playing program always shows its full description.
                ProgramDescription(
                    program = program,
                    focusMs = focusMs,
                    nowMs = nowMs,
                    onTimeTravel = onTimeTravel,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

/**
 * A programme's description, with the subprogrammes it lists times for as rows that jump there.
 * [focusMs] is the playhead when this programme is the one playing, which highlights its current
 * item; null otherwise.
 */
@Composable
private fun ProgramDescription(
    program: ProgramInfo,
    focusMs: Long?,
    nowMs: Long,
    onTimeTravel: (Long) -> Unit,
    fontSize: TextUnit,
    lineHeight: TextUnit
) {
    if (program.form != null) {
        ProgramFormView(program, program.form, focusMs, nowMs, onTimeTravel)
        return
    }
    val parsed = remember(program) { DescriptionTimes.parse(program) }

    @Composable
    fun Prose(text: String) {
        if (text.isBlank()) return
        Text(
            // Format numbered items onto new lines (same as Windows version)
            text = text.replace(Regex(",\\s+(\\d+\\.\\s+\\S)"), "\n$1"),
            fontSize = fontSize,
            color = DimText,
            lineHeight = lineHeight
        )
    }

    if (program.details == null) {
        Column {
            Prose(parsed.intro)
            if (parsed.separators.isNotEmpty()) {
                SeparatorList(program, parsed.separators, focusMs, nowMs, onTimeTravel, fontSize, lineHeight)
            }
            Prose(parsed.outro)
        }
        return
    }

    var showOriginal by remember(program.start) { mutableStateOf(false) }
    val (details, separators) = remember(program) {
        RepeatedPerformers.hide(program.details, parsed.separators, program.recognisedAll)
    }
    val places = remember(program) { ProgramPosition.places(details.works, separators) }
    // One list, if every item with a time is one of the listed works. Otherwise the items with times
    // come first, and the listed works after them if some may be missing there.
    val oneList = details.works.isNotEmpty() && places.none { it == null } &&
        separators.all { it.followedBy.isEmpty() }
    Column {
        Prose(details.subtitle)
        details.performance.forEach { CreditText(it, fontSize, lineHeight) }
        if (!oneList && separators.isNotEmpty()) {
            SeparatorList(program, separators, focusMs, nowMs, onTimeTravel, fontSize, lineHeight, details.works, places)
        }
        if (oneList || details.works.size > separators.sumOf { 1 + it.followedBy.size }) {
            if (!oneList && separators.isNotEmpty()) {
                Text("A meghirdetett művek:", fontSize = fontSize, color = DimText)
            }
            ListedWorks(program, details.works, separators, places, focusMs, nowMs, onTimeTravel, fontSize, lineHeight)
        }
        details.staff.forEach { CreditText(it, fontSize, lineHeight) }
        details.notes.forEach { Prose(it) }
        if (program.description.isNotBlank()) {
            // The fields come from a language model, so the station's own words stay in reach.
            Text(
                text = if (showOriginal) "Eredeti leírás elrejtése" else "Eredeti leírás",
                fontSize = 11.sp,
                color = Cyan,
                modifier = Modifier.clickable { showOriginal = !showOriginal }.padding(vertical = 6.dp)
            )
            if (showOriginal) Prose(program.description)
        }
    }
}

/**
 * Subprogrammes with their start times; tapping one that has already been broadcast plays from
 * there. Works from any list of [Separator]s, wherever their times came from.
 */
@Composable
private fun SeparatorList(
    program: ProgramInfo,
    separators: List<Separator>,
    focusMs: Long?,
    nowMs: Long,
    onTimeTravel: (Long) -> Unit,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    listed: List<ListedWork> = emptyList(),
    places: List<ProgramPosition.Place?> = emptyList()
) {
    val timeFormat = remember { SimpleDateFormat("H:mm", Locale.getDefault()) }
    val current = if (focusMs == null) -1 else separators.indexAt(focusMs)
    val starred = starredStarts(program)

    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        separators.forEachIndexed { index, item ->
            val aired = item.startMs <= nowMs
            val color = when {
                index == current -> Cyan
                aired -> Color.White
                else -> Color(0xFF555555)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = aired) { onTimeTravel(item.startMs) }
                    // Works of a concert sit under it.
                    .padding(start = if (item.group != null) 12.dp else 0.dp, top = 6.dp, bottom = 6.dp)
            ) {
                Text(
                    text = (if (item.isGuess) "~" else "") + timeFormat.format(java.util.Date(item.startMs)),
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    color = if (aired) Cyan else color,
                    modifier = Modifier.width(44.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontWeight = if (index == current) FontWeight.SemiBold else FontWeight.Normal,
                        color = color
                    )
                    if (item.detail.isNotEmpty()) {
                        Text(item.detail, fontSize = fontSize, lineHeight = lineHeight, color = DimText)
                    }
                    places.getOrNull(index)?.let { WorkDetails(listed[it.work], it.part, fontSize, lineHeight) }
                    item.followedBy.forEach {
                        Text("utána: $it", fontSize = fontSize, lineHeight = lineHeight, color = color)
                    }
                }
                WorkStar(program, item, item.startMs in starred)
            }
        }
        if (separators.any { it.isGuess }) {
            Text("~ bizonytalan időpont", fontSize = 11.sp, color = DimText)
        }
    }
}

/**
 * SMS / e-mail shortcuts to the programme on air, taken from the contacts in its description.
 * Several addresses (Muzsikáló reggel also lists its quiz's) are offered in a menu.
 */
@Composable
fun ProgramContactRow(contact: ProgramContact, subject: String) {
    val context = LocalContext.current
    var emailMenuOpen by remember { mutableStateOf(false) }

    fun launch(intent: Intent, missingApp: String) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, missingApp, Toast.LENGTH_SHORT).show()
        }
    }

    fun sendEmail(address: String) = launch(
        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(address))
            putExtra(Intent.EXTRA_SUBJECT, subject)
        },
        "Nincs levelezőalkalmazás"
    )

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        contact.smsNumber?.let { number ->
            ContactChip(icon = Icons.Filled.Sms, label = "SMS") {
                launch(
                    Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)),
                    "Nincs SMS-alkalmazás"
                )
            }
        }
        if (contact.emails.isNotEmpty()) {
            Box {
                ContactChip(icon = Icons.Filled.Email, label = "E-mail") {
                    if (contact.emails.size == 1) sendEmail(contact.emails.first())
                    else emailMenuOpen = true
                }
                DropdownMenu(
                    expanded = emailMenuOpen,
                    onDismissRequest = { emailMenuOpen = false }
                ) {
                    contact.emails.forEach { address ->
                        DropdownMenuItem(
                            text = { Text(address, fontSize = 14.sp) },
                            onClick = {
                                emailMenuOpen = false
                                sendEmail(address)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Cyan,
                modifier = Modifier.size(16.dp)
            )
        },
        colors = AssistChipDefaults.assistChipColors(
            containerColor = Color(0xFF2A2A2A),
            labelColor = Color.White
        ),
        border = null
    )
}

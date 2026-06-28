package com.bartokplayer

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var mediaController: MediaController? = null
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
                var currentProgram by remember { mutableStateOf<ProgramInfo?>(null) }
                var nextProgram by remember { mutableStateOf<ProgramInfo?>(null) }
                // Schedule cached per Budapest calendar day; playPrograms = the playhead's day (drives
                // the scrubber + cards), listPrograms = the day shown in the swipeable list.
                val scheduleCache = remember { androidx.compose.runtime.mutableStateMapOf<String, List<ProgramInfo>>() }
                var playPrograms by remember { mutableStateOf<List<ProgramInfo>>(emptyList()) }
                var listDayOffset by remember { mutableIntStateOf(0) }
                var favorites by remember { mutableStateOf(FavoritesStore.load(prefs)) }
                // Time-travel (AOD) state, mirrored from the service via MediaMetadata extras.
                var isLive by remember { mutableStateOf(true) }
                var windowStartMs by remember { mutableLongStateOf(0L) }
                var playheadMs by remember { mutableLongStateOf(0L) }
                var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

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

                // Programs for the playhead's day — drives the scrubber + "Most szól" card. Re-fetches
                // only when the day changes (the key is the day string, not the ticking playhead).
                val playDayMs = if (isLive) nowMs else playheadMs
                LaunchedEffect(dayKey(playDayMs)) {
                    playPrograms = programsForDay(if (isLive) System.currentTimeMillis() else playheadMs)
                }

                // Populate the cache for the shown day and prefetch its neighbours so swiping animates
                // with content already loaded.
                fun dayMsFor(off: Int) = System.currentTimeMillis() + off.toLong() * 86_400_000L
                LaunchedEffect(listDayOffset) {
                    programsForDay(dayMsFor(listDayOffset))
                    programsForDay(dayMsFor(listDayOffset + 1))
                    programsForDay(dayMsFor(listDayOffset - 1))
                }
                val getDayPrograms: (Int) -> List<ProgramInfo> = { off ->
                    scheduleCache[dayKey(dayMsFor(off))] ?: emptyList()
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

                // Connect to playback service
                DisposableEffect(Unit) {
                    val token = SessionToken(
                        this@MainActivity,
                        ComponentName(this@MainActivity, PlaybackService::class.java)
                    )
                    val future = MediaController.Builder(this@MainActivity, token).buildAsync()
                    future.addListener({
                        try {
                            val controller = future.get()
                            mediaController = controller
                            isPlaying = controller.isPlaying
                            isBuffering = controller.playbackState == Player.STATE_BUFFERING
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

                    if (autoStartPlay) {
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

                BartokPlayerScreen(
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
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
                        if (minutes == 0) {
                            sleepTimerSeconds = 0
                            controller.volume = 1f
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
                            controller.stop()
                            controller.playWhenReady = false
                            isPlaying = false
                            isBuffering = false
                        } else {
                            // Starting from stopped: if auto-connect is on and the saved BT device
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
                            sendGoLive()
                        }
                    },
                    isLive = isLive,
                    playheadMs = playheadMs,
                    nowMs = nowMs,
                    playPrograms = playPrograms,
                    listDayOffset = listDayOffset,
                    getDayPrograms = getDayPrograms,
                    getDayLabel = getDayLabel,
                    onDayChange = { delta -> listDayOffset = (listDayOffset + delta).coerceIn(-185, 14) },
                    onJumpToday = { listDayOffset = 0 },
                    onTimeTravel = { startMs ->
                        // Optimistic UI update: MediaMetadata.equals() ignores the extras bundle, so
                        // onMediaMetadataChanged does NOT fire on AOD→AOD jumps (title/artist are
                        // identical). Update locally so the scrubber and program highlight follow.
                        isLive = false
                        windowStartMs = startMs
                        playheadMs = startMs
                        sendTimeTravel(startMs)
                    },
                    onGoLive = {
                        isLive = true
                        sendGoLive()
                    },
                    favorites = favorites,
                    isFavorite = { program -> favorites.any { it.startMs == program.start.time } },
                    onToggleFavorite = { program ->
                        favorites = if (favorites.any { it.startMs == program.start.time }) {
                            favorites.filterNot { it.startMs == program.start.time }
                        } else {
                            favorites + Favorite(program.title, program.start.time, program.end.time)
                        }.sortedByDescending { it.startMs }
                        FavoritesStore.save(prefs, favorites)
                    },
                    onRemoveFavorite = { fav ->
                        favorites = favorites.filterNot { it.startMs == fav.startMs }
                        FavoritesStore.save(prefs, favorites)
                    }
                )
            }
        }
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

    /** Jump playback to an absolute wall-clock time (epoch ms) in the AOD archive. */
    private fun sendTimeTravel(startMs: Long) {
        mediaController?.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_TIME_TRAVEL, Bundle.EMPTY),
            Bundle().apply { putLong(PlaybackService.KEY_START_MS, startMs) }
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

private val Cyan = Color(0xFF00BCD4)
private val DarkBackground = Color(0xFF121212)
private val CardBackground = Color(0xFF1E1E1E)
private val DimText = Color(0xFF888888)
private val GreenAccent = Color(0xFF4CAF50)
private val YellowAccent = Color(0xFFFFCA28)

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
    getDayPrograms: (Int) -> List<ProgramInfo>,
    getDayLabel: (Int) -> String,
    onDayChange: (Int) -> Unit,
    onJumpToday: () -> Unit,
    onTimeTravel: (Long) -> Unit,
    onGoLive: () -> Unit,
    favorites: List<Favorite>,
    isFavorite: (ProgramInfo) -> Boolean,
    onToggleFavorite: (ProgramInfo) -> Unit,
    onRemoveFavorite: (Favorite) -> Unit
) {
    var showSettings by remember { mutableStateOf(false) }
    var showFavorites by remember { mutableStateOf(false) }

    if (showFavorites) {
        FavoritesDialog(
            favorites = favorites,
            onPlay = { fav -> showFavorites = false; onTimeTravel(fav.startMs) },
            onRemove = onRemoveFavorite,
            onDismiss = { showFavorites = false }
        )
    }

    if (showSettings) {
        SettingsDialog(
            autoStartPlay = autoStartPlay,
            autoConnectBt = autoConnectBt,
            btDeviceName = btDeviceName,
            onAutoStartPlayToggle = onAutoStartPlayToggle,
            onAutoConnectBtToggle = onAutoConnectBtToggle,
            onChangeBtDevice = onChangeBtDevice,
            onDismiss = { showSettings = false }
        )
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: favorites (left corner), title (center), settings (right corner)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showFavorites = true }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = "Kedvencek",
                        tint = if (favorites.isEmpty()) DimText else YellowAccent,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text(
                    text = "Bartók Rádió",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = Cyan,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { showSettings = true }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "Settings",
                        tint = DimText,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Play/Stop button
            FilledIconButton(
                onClick = onPlayStop,
                modifier = Modifier.size(68.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (isPlaying) Color(0xFF333333) else Cyan,
                    contentColor = if (isPlaying) Cyan else Color.Black
                )
            ) {
                Icon(
                    imageVector = if (isPlaying || isBuffering) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Stop" else "Play",
                    modifier = Modifier.size(34.dp)
                )
            }

            Spacer(Modifier.height(8.dp))

            // Status
            Text(
                text = when {
                    isBuffering -> "Pufferelés..."
                    isPlaying -> "Lejátszás"
                    else -> "Lejátszás leállítva"
                },
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = when {
                    isBuffering -> YellowAccent
                    isPlaying -> GreenAccent
                    else -> DimText
                }
            )

            Spacer(Modifier.height(14.dp))

            // Secondary controls: Bluetooth + sleep-timer moon in one row.
            val btButtonColor = when {
                btConnected -> GreenAccent
                btConnecting -> YellowAccent
                else -> Cyan
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onConnectBt,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CardBackground,
                        contentColor = btButtonColor
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = if (btDeviceName != null) Icons.Filled.BluetoothAudio else Icons.Filled.Bluetooth,
                        contentDescription = "Connect Bluetooth",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(btDeviceName ?: "Bluetooth", fontSize = 14.sp)
                }
                FilledIconButton(
                    onClick = onSleepTimerToggle,
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = CardBackground,
                        contentColor = if (sleepTimerSeconds > 0 || sleepTimerExpanded) YellowAccent else DimText
                    )
                ) {
                    Icon(Icons.Filled.Bedtime, contentDescription = "Alvásidőzítő", modifier = Modifier.size(20.dp))
                }
            }

            // Sleep-timer detail: active countdown, or the minute options when expanded.
            if (sleepTimerSeconds > 0) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = String.format(Locale.US, "%d:%02d", sleepTimerSeconds / 60, sleepTimerSeconds % 60),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = YellowAccent
                    )
                    Spacer(Modifier.width(10.dp))
                    FilledIconButton(
                        onClick = { onSleepTimer(0) },
                        modifier = Modifier.size(26.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color(0xFF333333),
                            contentColor = DimText
                        )
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Időzítő törlése", modifier = Modifier.size(15.dp))
                    }
                }
            } else if (sleepTimerExpanded) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 10, 15, 20, 30).forEach { mins ->
                        FilterChip(
                            selected = false,
                            onClick = { onSleepTimer(mins) },
                            label = { Text("${mins}m", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CardBackground,
                                labelColor = DimText
                            ),
                            border = null
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // When time-shifted, show the program at the playhead (what's actually playing), not the
            // live program. Live → the schedule's current/next.
            val playingProgram = if (isLive) currentProgram
                else ProgramSchedule.programAt(playPrograms, playheadMs)

            if (playingProgram != null) {
                ProgramCard(
                    label = if (isLive) "Most" else "Most szól",
                    program = playingProgram,
                    accentColor = YellowAccent,
                    isFavorite = isFavorite(playingProgram),
                    onToggleFavorite = { onToggleFavorite(playingProgram) }
                )
            }

            Spacer(Modifier.height(24.dp))

            TimeTravelPanel(
                isLive = isLive,
                playheadMs = playheadMs,
                nowMs = nowMs,
                playPrograms = playPrograms,
                listDayOffset = listDayOffset,
                getDayPrograms = getDayPrograms,
                getDayLabel = getDayLabel,
                onDayChange = onDayChange,
                onJumpToday = onJumpToday,
                onTimeTravel = onTimeTravel,
                onGoLive = onGoLive,
                isFavorite = isFavorite,
                onToggleFavorite = onToggleFavorite,
                showDescriptions = showListDescriptions,
                onToggleDescriptions = onShowListDescriptionsToggle
            )

            Spacer(Modifier.height(24.dp))
        }
    }
}

private const val MINUTE_MS = 60_000L

/**
 * Time-travel ("Visszajátszás") controls: a live/behind-live indicator, quick-jump chips, a
 * scrubber spanning the program currently under the playhead, the live button, and a tappable
 * list of the day's programs. All navigation reports an absolute epoch time via [onTimeTravel].
 */
@Composable
fun TimeTravelPanel(
    isLive: Boolean,
    playheadMs: Long,
    nowMs: Long,
    playPrograms: List<ProgramInfo>,
    listDayOffset: Int,
    getDayPrograms: (Int) -> List<ProgramInfo>,
    getDayLabel: (Int) -> String,
    onDayChange: (Int) -> Unit,
    onJumpToday: () -> Unit,
    onTimeTravel: (Long) -> Unit,
    onGoLive: () -> Unit,
    isFavorite: (ProgramInfo) -> Boolean,
    onToggleFavorite: (ProgramInfo) -> Unit,
    showDescriptions: Boolean,
    onToggleDescriptions: (Boolean) -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    // The instant we treat as "where the user is": live → now, otherwise the AOD playhead.
    val focusMs = if (isLive) nowMs else playheadMs
    val focusProgram = ProgramSchedule.programAt(playPrograms, focusMs)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBackground)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header: mode indicator + LIVE button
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
                    // The "behind live" counter only makes sense while shifted within the program
                    // that is airing now; for an older program it's a huge, meaningless number, so
                    // just show "Visszajátszás".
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
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text("ÉLŐ", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(12.dp))

            // Scrubber across the program currently under the playhead
            if (focusProgram != null) {
                val progStart = focusProgram.start.time
                val progEnd = focusProgram.end.time
                val span = (progEnd - progStart).coerceAtLeast(1L)
                val fraction = ((focusMs - progStart).toFloat() / span).coerceIn(0f, 1f)
                // The right edge of the playable range within this program (can't seek the future).
                val playableFraction = ((nowMs - progStart).toFloat() / span).coerceIn(0f, 1f)

                Text(
                    text = focusProgram.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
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
                    // While shifted, mark where "live now" sits in this program so the gap to live
                    // is visible. (At the live edge the thumb already sits here, so only show it shifted.)
                    if (!isLive) {
                        val thumbRadius = 10.dp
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
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(timeFormat.format(focusProgram.start), fontSize = 11.sp, color = DimText)
                    Text(timeFormat.format(focusProgram.end), fontSize = 11.sp, color = DimText)
                }
            }

            Spacer(Modifier.height(12.dp))

            // Quick-jump chips
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Vissza:", fontSize = 13.sp, color = DimText)
                listOf(1, 5, 15).forEach { mins ->
                    FilterChip(
                        selected = false,
                        onClick = { onTimeTravel(nowMs - mins * MINUTE_MS) },
                        label = { Text("−${mins}p", fontSize = 13.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color(0xFF2A2A2A),
                            labelColor = Cyan
                        ),
                        border = null
                    )
                }
            }

            // "Show descriptions" toggle — moved here from the Settings menu so it sits right
            // above the schedule it controls.
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleDescriptions(!showDescriptions) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Műsorleírások", fontSize = 13.sp, color = Color.White)
                Switch(
                    checked = showDescriptions,
                    onCheckedChange = onToggleDescriptions,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Cyan,
                        checkedTrackColor = Cyan.copy(alpha = 0.4f)
                    )
                )
            }

            // Tappable day schedule — swipe (or tap the chevrons) left/right to change the day.
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onDragEnd = {
                                val threshold = 56.dp.toPx()
                                if (total > threshold) onDayChange(-1)        // swipe right → earlier day
                                else if (total < -threshold) onDayChange(1)   // swipe left → later day
                            }
                        ) { _, dragAmount -> total += dragAmount }
                    }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.ChevronLeft,
                        contentDescription = "Előző nap",
                        tint = DimText,
                        modifier = Modifier.size(22.dp).clickable { onDayChange(-1) }
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(getDayLabel(listDayOffset), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        // Jump straight back to today when viewing another day.
                        if (listDayOffset != 0) {
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Filled.Today,
                                contentDescription = "Ugrás a mai napra",
                                tint = Cyan,
                                modifier = Modifier.size(20.dp).clickable { onJumpToday() }
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Filled.ChevronRight,
                        contentDescription = "Következő nap",
                        tint = DimText,
                        modifier = Modifier.size(22.dp).clickable { onDayChange(1) }
                    )
                }
                Spacer(Modifier.height(4.dp))
                // Slide the schedule in/out in the swipe direction so day changes are obvious.
                AnimatedContent(
                    targetState = listDayOffset,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally { w -> dir * w } + fadeIn()) togetherWith
                            (slideOutHorizontally { w -> -dir * w } + fadeOut())
                    },
                    label = "daySchedule"
                ) { offset ->
                    val dayPrograms = getDayPrograms(offset)
                    // Which program's details are open. Tapping a row toggles it; only one expands at
                    // a time. Reset whenever the day changes (keyed on offset).
                    var expandedStart by remember(offset) { mutableStateOf<Long?>(null) }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (dayPrograms.isEmpty()) {
                            Text(
                                "Műsoradat betöltése…",
                                fontSize = 12.sp,
                                color = DimText,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        } else {
                            dayPrograms.forEach { program ->
                                val isFuture = program.start.time > nowMs
                                val isFocused = program == focusProgram
                                val expanded = expandedStart == program.start.time
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    // Tapping a row only reveals/hides details — it does NOT start playback.
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                expandedStart = if (expanded) null else program.start.time
                                            }
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = timeFormat.format(program.start),
                                            fontSize = 12.sp,
                                            color = if (isFocused) Cyan else DimText,
                                            modifier = Modifier.width(44.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = program.title,
                                                fontSize = 13.sp,
                                                fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Normal,
                                                color = when {
                                                    isFocused -> Cyan
                                                    isFuture -> Color(0xFF555555)
                                                    else -> Color.White
                                                },
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            // Collapsed preview (optional, capped). The full text shows
                                            // in the expanded section below.
                                            if (showDescriptions && !expanded && program.description.isNotBlank()) {
                                                Text(
                                                    text = program.description,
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
                                    // Expanded details: full description + a play button (past only) and
                                    // a favorite toggle.
                                    if (expanded) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 52.dp, bottom = 8.dp)
                                        ) {
                                            if (program.description.isNotBlank()) {
                                                Text(
                                                    text = program.description,
                                                    fontSize = 12.sp,
                                                    color = DimText,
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
                                                val starred = isFavorite(program)
                                                Icon(
                                                    imageVector = if (starred) Icons.Filled.Star else Icons.Filled.StarBorder,
                                                    contentDescription = if (starred) "Eltávolítás a kedvencekből" else "Hozzáadás a kedvencekhez",
                                                    tint = if (starred) YellowAccent else DimText,
                                                    modifier = Modifier
                                                        .size(22.dp)
                                                        .clickable { onToggleFavorite(program) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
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
    onAutoStartPlayToggle: (Boolean) -> Unit,
    onAutoConnectBtToggle: (Boolean) -> Unit,
    onChangeBtDevice: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Beállítások") },
        text = {
            Column {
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

@Composable
fun FavoritesDialog(
    favorites: List<Favorite>,
    onPlay: (Favorite) -> Unit,
    onRemove: (Favorite) -> Unit,
    onDismiss: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MMM d. HH:mm", Locale("hu")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kedvencek") },
        text = {
            if (favorites.isEmpty()) {
                Text(
                    "Még nincs csillagozott műsor.\nCsillagozd meg a műsort a listában vagy a kártyán.",
                    color = DimText,
                    fontSize = 14.sp
                )
            } else {
                Column(
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    favorites.forEach { fav ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPlay(fav) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = "Lejátszás",
                                tint = Cyan,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    fav.title,
                                    fontSize = 14.sp,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    fmt.format(java.util.Date(fav.startMs)),
                                    fontSize = 11.sp,
                                    color = DimText
                                )
                            }
                            Icon(
                                imageVector = Icons.Filled.Star,
                                contentDescription = "Eltávolítás a kedvencekből",
                                tint = YellowAccent,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .size(20.dp)
                                    .clickable { onRemove(fav) }
                            )
                        }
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
fun ProgramCard(
    label: String,
    program: ProgramInfo,
    accentColor: Color,
    showDescription: Boolean = true,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null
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
            Text(
                text = program.title,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            if (showDescription && program.description.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                // Format numbered items onto new lines (same as Windows version)
                val formatted = program.description
                    .replace(Regex(",\\s+(\\d+\\.\\s+\\S)"), "\n$1")
                // The currently-playing program always shows its full description.
                Text(
                    text = formatted,
                    fontSize = 13.sp,
                    color = DimText,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

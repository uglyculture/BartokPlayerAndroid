package com.bartokplayer

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Days that the radio has already deleted from its archive, played from our own copies (BartokAI,
 * server/saved.py). Optional and off by default: the recordings are the radio's, so the server plays
 * them only for those who enter its listening code.
 */
object SavedAudio {
    /** From this age on the radio's archive links answer 404 (seen on 2026-12-30 and 31). */
    const val RADIO_KEEPS_DAYS = 180L

    private const val TAG = "SavedAudio"
    private const val KEY_ON = "saved_audio_on"
    private const val KEY_CODE = "saved_audio_code"
    private const val HEADER = "X-Listening-Code"
    // A saved day can end a few seconds before midnight; from here on the next day is played.
    private const val DAY_TAIL_MS = 10_000L
    private val budapest: ZoneId = ZoneId.of("Europe/Budapest")

    enum class Answer { OK, WRONG_CODE, UNAVAILABLE }

    val isOffered: Boolean get() = BuildConfig.SERVER_URL.isNotEmpty()

    /** Compose state, also read by the playback service, which runs in the same process. */
    var isOn by mutableStateOf(false)
        private set

    @Volatile private var code = ""

    fun load(context: Context) {
        val prefs = prefs(context)
        code = prefs.getString(KEY_CODE, "").orEmpty()
        isOn = isOffered && code.isNotEmpty() && prefs.getBoolean(KEY_ON, false)
    }

    fun turnOff(context: Context) {
        isOn = false
        prefs(context).edit().putBoolean(KEY_ON, false).apply()
    }

    /** Turns it on if the server accepts [typed], or the code that was accepted before. */
    suspend fun turnOn(context: Context, typed: String? = null): Answer {
        val wanted = typed?.let(::cleanCode) ?: code
        if (wanted.isEmpty()) return Answer.WRONG_CODE
        val answer = when (request("/audio/code", wanted)?.first) {
            204 -> Answer.OK
            403 -> Answer.WRONG_CODE
            else -> Answer.UNAVAILABLE
        }
        if (answer == Answer.OK) {
            code = wanted
            prefs(context).edit().putString(KEY_CODE, wanted).putBoolean(KEY_ON, true).apply()
            isOn = true
        }
        return answer
    }

    /** The first saved day, as days from today (negative); null if unknown. */
    suspend fun firstDayOffset(): Int? =
        request("/kept", null)?.takeIf { it.first == 200 }?.let { parseFirstDay(it.second, LocalDate.now(budapest)) }

    fun parseFirstDay(json: String, today: LocalDate): Int? = try {
        val kept = JSONObject(json)
        if (kept.isNull("first_day")) null
        else ChronoUnit.DAYS.between(today, LocalDate.parse(kept.getString("first_day"))).toInt()
    } catch (_: Exception) {
        null
    }

    fun cleanCode(typed: String): String = typed.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }

    /** Whether the radio itself no longer plays the moment [atMs]. */
    fun isGone(atMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        ChronoUnit.DAYS.between(day(atMs), day(nowMs)) >= RADIO_KEEPS_DAYS

    /** Where to start playing for [atMs]: past the last seconds of a day, which may not be saved. */
    fun startFor(atMs: Long): Long = midnightAfter(atMs).let { if (it - atMs <= DAY_TAIL_MS) it else atMs }

    /** Every day is a file of its own, so a window ends at midnight at the latest. */
    fun midnightAfter(atMs: Long): Long = day(atMs).plusDays(1).atStartOfDay(budapest).toInstant().toEpochMilli()

    fun url(startMs: Long, endMs: Long): String =
        "${BuildConfig.SERVER_URL}/audio/${startMs / 1000}-${endMs / 1000}.mp3"

    /** Adds the code to requests for saved audio, and to no others: the radio must not get it. */
    @OptIn(UnstableApi::class)
    fun withCode(http: DataSource.Factory): DataSource.Factory = ResolvingDataSource.Factory(http) { spec ->
        if (isOffered && spec.uri.toString().startsWith("${BuildConfig.SERVER_URL}/audio/")) {
            spec.withAdditionalHeaders(mapOf(HEADER to code))
        } else spec
    }

    private fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(budapest).toLocalDate()

    private fun prefs(context: Context) = context.getSharedPreferences(PlaybackService.PREFS_NAME, Context.MODE_PRIVATE)

    private suspend fun request(path: String, code: String?): Pair<Int, String>? = withContext(Dispatchers.IO) {
        try {
            val conn = URL(BuildConfig.SERVER_URL + path).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            code?.let { conn.setRequestProperty(HEADER, it) }
            try {
                val status = conn.responseCode
                status to if (status == 200) conn.inputStream.bufferedReader().use { it.readText() } else ""
            } finally {
                conn.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$path: $e")
            null
        }
    }
}

/** The switch in the settings. Turning it on asks for the code the first time. */
@Composable
fun SavedAudioSetting() {
    if (!SavedAudio.isOffered) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by rememberSaveable { mutableStateOf(false) }
    var typed by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    fun turnOn(code: String?) {
        checking = true
        problem = null
        scope.launch {
            val answer = SavedAudio.turnOn(context, code)
            checking = false
            asking = answer != SavedAudio.Answer.OK
            if (code != null || answer == SavedAudio.Answer.UNAVAILABLE) problem = when (answer) {
                SavedAudio.Answer.OK -> null
                SavedAudio.Answer.WRONG_CODE -> "Ez a kód nem jó"
                SavedAudio.Answer.UNAVAILABLE -> "A szerver most nem elérhető"
            }
        }
    }

    Spacer(Modifier.height(16.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Mentett napok", fontSize = 15.sp, color = Color.White)
            Text("Fél évnél régebbi adások a saját mentésből, kóddal", fontSize = 12.sp, color = DimText)
        }
        Switch(
            checked = SavedAudio.isOn,
            enabled = !checking,
            onCheckedChange = { on -> if (on) turnOn(null) else SavedAudio.turnOff(context) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Cyan,
                checkedTrackColor = Cyan.copy(alpha = 0.3f),
                uncheckedThumbColor = DimText,
                uncheckedTrackColor = CardBackground
            )
        )
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Mentett napok") },
            text = {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it; problem = null },
                    label = { Text("Hallgatási kód") },
                    singleLine = true,
                    isError = problem != null,
                    supportingText = problem?.let { { Text(it) } }
                )
            },
            confirmButton = {
                TextButton(onClick = { turnOn(typed) }, enabled = !checking && typed.isNotBlank()) { Text("Bekapcsolás") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Mégse") } }
        )
    }
}

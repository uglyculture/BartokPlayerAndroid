package com.bartokplayer

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock

/**
 * Brings playback back when the Bluetooth speaker it was playing on returns: the listener walks out
 * of range, the link drops, and a few minutes later they're back and the speaker reconnects.
 *
 * When the speaker drops, Android pauses us (AUDIO_BECOMING_NOISY, so the music doesn't carry on out
 * of the phone itself). [onBecameNoisy] then starts a wait: if that same device turns up as an audio
 * output again within [WAIT_MS], [onReturned] fires. Re-making the link is up to the phone and the
 * speaker (most speakers page their last phone for a while after a link loss); an ordinary app
 * can't open an A2DP connection itself.
 *
 * Main thread only.
 */
class SpeakerReturnWatcher(
    context: Context,
    private val handler: Handler,
    /** A wait began, was confirmed, or ended without a resume: refresh foreground state and status. */
    private val onWaitChanged: () -> Unit,
    /** The awaited speaker is back. The wait has already ended when this runs. */
    private val onReturned: () -> Unit,
) {
    companion object {
        /** How long after the drop a returning speaker still resumes playback. */
        const val WAIT_MS = 10 * 60_000L
        // AudioService holds a dropped Bluetooth output back for ~1s after the noisy broadcast so
        // players can pause before audio reroutes to the phone; this covers that and a slow callback.
        private const val CONFIRM_MS = 4_000L
        // A removal this shortly before the noisy broadcast still counts as its cause.
        private const val RECENT_REMOVAL_MS = 5_000L

        private val BLUETOOTH_OUTPUT_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
    }

    /** One Bluetooth output. [key] survives reconnects (the device id doesn't); [name] is for people. */
    private data class Output(val key: String, val name: String)

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var registered = false
    private val recentRemovals = mutableMapOf<String, Pair<Output, Long>>()

    // Non-null while waiting: the Bluetooth outputs whose return resumes playback, by key.
    private var awaited: Map<String, Output>? = null
    private var waitStartMs = 0L
    // False for the first [CONFIRM_MS], while it isn't yet known that a Bluetooth output really left.
    private var confirmed = false

    /** True while a returning speaker would resume playback. Keeps the service in the foreground. */
    val isWaiting: Boolean get() = awaited != null

    /** Name(s) of the speaker being waited for, once the drop is confirmed, for the status line. */
    val waitingFor: String?
        get() = awaited?.takeIf { confirmed }?.values?.joinToString { it.name }

    private val confirmRunnable = Runnable { confirm() }
    private val expireRunnable = Runnable { expire() }

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            // Registration also reports every output already present, which is logged the same way.
            val added = addedDevices.mapNotNull { bluetoothOutput(it) }
            added.forEach { DebugLogger.i("SPEAKER: Bluetooth output present: ${it.name} (${it.key})") }
            val wait = awaited ?: return
            val back = added.firstOrNull { it.key in wait } ?: return
            val awayS = (SystemClock.elapsedRealtime() - waitStartMs) / 1000
            // The expiry runnable runs on uptime, which stands still while the phone sleeps; hold the
            // promise to the wall-clock window here.
            if (awayS * 1000 > WAIT_MS) {
                expire()
                return
            }
            DebugLogger.i("SPEAKER: ${back.name} is back after ${awayS}s — resuming playback")
            end()
            onReturned()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val now = SystemClock.elapsedRealtime()
            for (device in removedDevices) {
                val output = bluetoothOutput(device) ?: continue
                DebugLogger.i("SPEAKER: Bluetooth output removed: ${output.name} (${output.key})")
                recentRemovals[output.key] = output to now
                // The removal trails the noisy broadcast; make sure it's among what we wait for.
                val wait = awaited
                if (wait != null && !confirmed && output.key !in wait) awaited = wait + (output.key to output)
            }
            recentRemovals.values.removeAll { now - it.second > RECENT_REMOVAL_MS }
        }
    }

    fun start() {
        if (registered) return
        audioManager?.registerAudioDeviceCallback(callback, handler) ?: return
        registered = true
    }

    fun stop() {
        if (registered) audioManager?.unregisterAudioDeviceCallback(callback)
        registered = false
        end()
    }

    /**
     * The player was just paused because the audio output went away. If a Bluetooth output is behind
     * it, wait for that output to come back.
     */
    fun onBecameNoisy() {
        val now = SystemClock.elapsedRealtime()
        // The departing output is normally still listed at this point (see CONFIRM_MS); take the
        // recent removals too in case it went first.
        val candidates = LinkedHashMap<String, Output>()
        currentBluetoothOutputs().forEach { candidates[it.key] = it }
        recentRemovals.values
            .filter { now - it.second <= RECENT_REMOVAL_MS }
            .forEach { candidates[it.first.key] = it.first }
        if (candidates.isEmpty()) {
            DebugLogger.i("SPEAKER: output lost, but no Bluetooth output was involved — not waiting")
            return
        }
        end()
        awaited = candidates
        waitStartMs = now
        confirmed = false
        handler.postDelayed(confirmRunnable, CONFIRM_MS)
        handler.postDelayed(expireRunnable, WAIT_MS)
        onWaitChanged()
    }

    /** Playback was resumed or stopped some other way: a returning speaker no longer resumes it. */
    fun cancel(why: String) {
        if (awaited == null) return
        DebugLogger.i("SPEAKER: no longer waiting for the speaker ($why)")
        end()
        onWaitChanged()
    }

    /** Keep only the candidates that actually left; if none did, this wasn't a Bluetooth drop. */
    private fun confirm() {
        val wait = awaited ?: return
        val present = currentBluetoothOutputs().map { it.key }.toSet()
        val gone = wait.filterKeys { it !in present }
        if (gone.isEmpty()) {
            DebugLogger.i("SPEAKER: no Bluetooth output disconnected — not waiting")
            end()
            onWaitChanged()
            return
        }
        awaited = gone
        confirmed = true
        DebugLogger.i("SPEAKER: ${gone.values.joinToString { it.name }} disconnected — resuming if it " +
                "reconnects within ${WAIT_MS / 60_000} min")
        onWaitChanged()
    }

    private fun expire() {
        if (awaited == null) return
        DebugLogger.i("SPEAKER: not back within ${WAIT_MS / 60_000} min — staying paused")
        end()
        onWaitChanged()
    }

    private fun end() {
        handler.removeCallbacks(confirmRunnable)
        handler.removeCallbacks(expireRunnable)
        awaited = null
        confirmed = false
    }

    private fun currentBluetoothOutputs(): List<Output> =
        audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.mapNotNull { bluetoothOutput(it) }
            .orEmpty()

    private fun bluetoothOutput(device: AudioDeviceInfo): Output? {
        if (!device.isSink || device.type !in BLUETOOTH_OUTPUT_TYPES) return null
        val name = device.productName?.toString().orEmpty()
        // The MAC address (possibly anonymised, but consistently) identifies the speaker across
        // reconnects; the product name stands in where the address isn't available.
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) device.address.orEmpty() else ""
        val key = address.ifEmpty { name }.ifEmpty { return null }
        return Output(key, name.ifEmpty { address })
    }
}

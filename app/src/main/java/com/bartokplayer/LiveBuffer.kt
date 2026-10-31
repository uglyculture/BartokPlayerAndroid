package com.bartokplayer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min

/**
 * Local DVR / timeshift buffer for the live Bartók stream.
 *
 * A single recorder thread holds the only connection to the live stream and appends bytes into a
 * fixed-size **ring file**. ExoPlayer plays from that ring through [LiveBufferDataSource] — at the
 * tail for "live", or seeked back for the recent past. Total network use equals one live stream
 * (the recorder is the sole downloader; the player reads local disk).
 *
 * The stream is 320 kbps CBR (40000 bytes/s), so byte offset ↔ wall-clock time is linear; a sparse
 * (byte, wall-clock) index keeps the mapping accurate across reconnect gaps. Like the archive path,
 * a "seek" is done by re-opening the source at the target byte (MP3 is self-syncing), rather than
 * seeking inside one source.
 */
@UnstableApi
class LiveBuffer(
    private val ringFile: java.io.File,
    private val streamUrls: List<String>
) {
    companion object {
        const val SCHEME = "livebuffer"
        const val BYTES_PER_SEC = 40_000L                 // 320 kbps CBR
        private const val RING_SECONDS = 15 * 60L         // 15-minute buffer
        val RING_BYTES = RING_SECONDS * BYTES_PER_SEC     // ~36 MB
        private const val SAFETY_SECONDS = 30L            // keep the read head this far from the overwrite frontier
        private val USABLE_BYTES = RING_BYTES - SAFETY_SECONDS * BYTES_PER_SEC
        // How far behind the write head "live" plays. The lead is the only thing that makes a
        // recorder reconnect inaudible, and it survives stalls (the recorder only ever appends, so
        // the reader stays the same number of *bytes* behind). It starts at ~0 so pressing play is
        // instant, and escalates after each audible break — see [escalateLead].
        private val LEAD_SECONDS = longArrayOf(4L, 20L, 45L)
        private const val MARK_INTERVAL_BYTES = BYTES_PER_SEC // add a time mark ~once per second
    }

    private data class Mark(val byte: Long, val wallMs: Long)

    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()

    @Volatile private var writePos = 0L            // total logical bytes ever written (monotonic)
    @Volatile private var running = false
    private var recorderThread: Thread? = null
    private var writer: RandomAccessFile? = null
    private val marks = ArrayDeque<Mark>()
    private var lastMarkByte = -MARK_INTERVAL_BYTES
    @Volatile private var leadIndex = 0
    private var refillTargetBytes = 0L              // one-shot: hold reads back until the lead is rebuilt
    @Volatile private var activeConnection: HttpURLConnection? = null

    /** Absolute time (ms) corresponding to a logical byte position, via the (byte,time) index. */
    fun timeAtLogical(pos: Long): Long = lock.withLock {
        val m = floorMarkByByte(pos) ?: return System.currentTimeMillis()
        m.wallMs + ((pos - m.byte) * 1000L) / BYTES_PER_SEC
    }

    private fun logicalAtTimeLocked(t: Long): Long {
        val m = floorMarkByTime(t) ?: return writePos
        return m.byte + ((t - m.wallMs) * BYTES_PER_SEC) / 1000L
    }

    private fun floorByteLocked(): Long = max(0L, writePos - USABLE_BYTES)

    /** True if [ms] currently sits inside the retained buffer window. */
    fun hasTime(ms: Long): Boolean = lock.withLock {
        if (writePos <= 0L) return false
        val oldest = timeAtLogicalLocked(floorByteLocked())
        val newest = timeAtLogicalLocked(writePos)
        ms in oldest..newest
    }

    private fun timeAtLogicalLocked(pos: Long): Long {
        val m = floorMarkByByteLocked(pos) ?: return System.currentTimeMillis()
        return m.wallMs + ((pos - m.byte) * 1000L) / BYTES_PER_SEC
    }

    /** Current live lead in seconds — how far behind the write head "live" plays. */
    fun leadSeconds(): Long = LEAD_SECONDS[leadIndex]

    /** Total bytes recorded so far. Lets the player tell "recorder dead" from "ring still filling". */
    fun writtenBytes(): Long = writePos

    /**
     * Grow the live lead after an audible break, and arm a one-shot refill so the stall we're
     * already in rebuilds the ring to the new lead before playback resumes. Costs one longer
     * silence now in exchange for absorbing every recorder gap shorter than the new lead for the
     * rest of the session. Returns false once the ladder is exhausted.
     */
    fun escalateLead(): Boolean {
        if (leadIndex >= LEAD_SECONDS.size - 1) return false
        leadIndex++
        lock.withLock { refillTargetBytes = leadSeconds() * BYTES_PER_SEC }
        DebugLogger.i("LiveBuffer: live lead raised to ${leadSeconds()}s — rebuilding buffer before resume")
        return true
    }

    /**
     * Drop the recorder's current connection so [recordLoop] reconnects immediately. The player
     * calls this when it has been starved across two check windows *and* the ring stopped growing:
     * a half-open socket or a hung DNS/connect can outlast the read timeout by a long way.
     */
    fun forceReconnect() {
        val conn = activeConnection ?: return
        DebugLogger.w("LiveBuffer: forcing recorder reconnect")
        // Off the caller's thread: this is invoked from the player callback on main, and closing a
        // socket that is mid-handshake is not guaranteed to return promptly.
        Thread({ try { conn.disconnect() } catch (_: Exception) {} }, "LiveBufferKick").start()
    }

    /** Open spec for "live": [leadSeconds] behind the write head (clamped to what the ring holds). */
    fun openEdge(): Open = lock.withLock {
        val byte = max(floorByteLocked(), writePos - leadSeconds() * BYTES_PER_SEC).coerceAtLeast(0L)
        Open(uriFor(byte), timeAtLogicalLocked(byte))
    }

    /** Open spec for an absolute time, clamped into the retained window. */
    fun openAtTime(ms: Long): Open = lock.withLock {
        val byte = logicalAtTimeLocked(ms).coerceIn(floorByteLocked(), writePos)
        Open(uriFor(byte), timeAtLogicalLocked(byte))
    }

    data class Open(val uri: Uri, val startMs: Long)

    private fun uriFor(byte: Long): Uri = Uri.parse("$SCHEME://$byte")

    // --- Recorder ---------------------------------------------------------------------------

    fun isRunning(): Boolean = running

    /** Start the recorder if it isn't running, or if the ring file disappeared under it. */
    fun ensureStarted() {
        if (running && ringFile.exists()) return
        if (running) {
            DebugLogger.w("LiveBuffer: ring file vanished — restarting recorder")
            stop()
        }
        start()
    }

    fun start() {
        if (running) return
        lock.withLock {
            writePos = 0L
            marks.clear()
            lastMarkByte = -MARK_INTERVAL_BYTES
            // A fresh ring has nothing to hold back for; a stale latch here would stall the first
            // play by a full lead, which is exactly the instant start we want to keep.
            refillTargetBytes = 0L
        }
        writer = RandomAccessFile(ringFile, "rw")   // creates the file
        running = true
        recorderThread = Thread({ recordLoop() }, "LiveBufferRecorder").apply {
            isDaemon = true
            start()
        }
        DebugLogger.i("LiveBuffer: recorder started (ring ${RING_BYTES / 1_000_000}MB) at ${ringFile.absolutePath}")
    }

    fun stop() {
        if (!running) return
        running = false
        recorderThread?.interrupt()
        recorderThread = null
        lock.withLock { dataAvailable.signalAll() }
        try { writer?.close() } catch (_: Exception) {}
        writer = null
        DebugLogger.i("LiveBuffer: recorder stopped")
    }

    private fun recordLoop() {
        val buf = ByteArray(32 * 1024)
        var urlIndex = 0
        while (running) {
            if (streamUrls.isEmpty()) return
            val url = streamUrls[urlIndex % streamUrls.size]
            urlIndex++
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    // A healthy 320 kbps stream delivers a 32 KB chunk roughly every 0.8s, so 5s of
                    // silence is already conclusively dead. The old 12s meant every stalled socket
                    // cost 12s of ring starvation before the reconnect even started.
                    readTimeout = 5000
                }
                activeConnection = conn
                conn.connect()
                if (conn.responseCode !in 200..299) {
                    DebugLogger.w("LiveBuffer: connect ${conn.responseCode} for $url")
                    throw java.io.IOException("HTTP ${conn.responseCode}")
                }
                DebugLogger.i("LiveBuffer: recording from $url")
                addMark()  // mark the (byte,wall) anchor at (re)connect so gaps don't desync time
                conn.inputStream.use { input ->
                    while (running) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n > 0) writeRing(buf, n)
                    }
                }
            } catch (ie: InterruptedException) {
                // stop() interrupted us
            } catch (ex: Exception) {
                DebugLogger.w("LiveBuffer: recorder error: ${ex.javaClass.simpleName}: ${ex.message}")
            } finally {
                activeConnection = null
                try { conn?.disconnect() } catch (_: Exception) {}
            }
            if (running) {
                try { Thread.sleep(1000) } catch (_: InterruptedException) { /* stopping */ }
            }
        }
    }

    private fun writeRing(data: ByteArray, len: Int) {
        val w = writer ?: return
        // Write file bytes outside any region the reader is currently allowed to read (reader stays
        // behind writePos), then publish the new writePos under the lock and wake any blocked reader.
        var off = 0
        var pos = writePos
        while (off < len) {
            val phys = (pos % RING_BYTES).toInt()
            val chunk = min(len - off, (RING_BYTES - phys).toInt())
            w.seek(phys.toLong())
            w.write(data, off, chunk)
            off += chunk
            pos += chunk
        }
        lock.withLock {
            writePos = pos
            if (writePos - lastMarkByte >= MARK_INTERVAL_BYTES) addMarkLocked()
            dataAvailable.signalAll()
        }
    }

    private fun addMark() = lock.withLock { addMarkLocked() }

    private fun addMarkLocked() {
        marks.addLast(Mark(writePos, System.currentTimeMillis()))
        lastMarkByte = writePos
        val floor = floorByteLocked()
        while (marks.size > 1 && marks.first().byte < floor) marks.removeFirst()
    }

    private fun floorMarkByByte(pos: Long): Mark? = lock.withLock { floorMarkByByteLocked(pos) }

    private fun floorMarkByByteLocked(pos: Long): Mark? {
        var result: Mark? = null
        for (m in marks) { if (m.byte <= pos) result = m else break }
        return result ?: marks.firstOrNull()
    }

    private fun floorMarkByTime(t: Long): Mark? {
        var result: Mark? = null
        for (m in marks) { if (m.wallMs <= t) result = m else break }
        return result ?: marks.firstOrNull()
    }

    // --- DataSource -------------------------------------------------------------------------

    fun createDataSource(): DataSource = LiveBufferDataSource()

    private inner class LiveBufferDataSource : BaseDataSource(false) {
        private var uri: Uri? = null
        private var readPos = 0L
        private var reader: RandomAccessFile? = null
        @Volatile private var closed = false

        override fun open(dataSpec: DataSpec): Long {
            transferInitializing(dataSpec)
            uri = dataSpec.uri
            val base = dataSpec.uri.host?.toLongOrNull()
                ?: dataSpec.uri.schemeSpecificPart.trimStart('/').toLongOrNull()
                ?: 0L
            readPos = base + dataSpec.position
            closed = false
            reader = RandomAccessFile(ringFile, "r")
            transferStarted(dataSpec)
            return C.LENGTH_UNSET.toLong()
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val avail: Int
            lock.withLock {
                // Normally deliver the moment any byte is ahead of us. After an escalation the
                // latch holds playback back until the ring has rebuilt the new lead — that pause is
                // what creates the cushion, since recorder and player both run at exactly 1x and a
                // lead can only ever be bought with a wait.
                while (writePos - readPos < max(1L, refillTargetBytes)) {
                    if (closed || !running) throw InterruptedIOException("livebuffer closed")
                    try {
                        dataAvailable.await(500, TimeUnit.MILLISECONDS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw InterruptedIOException("interrupted")
                    }
                }
                refillTargetBytes = 0L
                // Don't let the read head fall behind the overwrite frontier.
                val floor = floorByteLocked()
                if (readPos < floor) readPos = floor
                avail = min(length.toLong(), writePos - readPos).toInt()
            }
            val phys = (readPos % RING_BYTES).toInt()
            val toRead = min(avail, (RING_BYTES - phys).toInt())
            val r = reader ?: throw InterruptedIOException("not open")
            r.seek(phys.toLong())
            r.readFully(target, offset, toRead)
            readPos += toRead
            bytesTransferred(toRead)
            return toRead
        }

        override fun getUri(): Uri? = uri

        override fun close() {
            closed = true
            lock.withLock { dataAvailable.signalAll() }
            try { reader?.close() } catch (_: Exception) {}
            reader = null
            transferEnded()
        }
    }
}

/**
 * Routes `livebuffer://` media items to the local DVR ring and everything else (the archive CDN
 * over https) to the supplied HTTP factory. Picks the delegate at open() time by URI scheme.
 */
@UnstableApi
class DvrDataSourceFactory(
    private val liveBuffer: LiveBuffer,
    private val httpFactory: DataSource.Factory
) : DataSource.Factory {
    override fun createDataSource(): DataSource = DispatchingDataSource(liveBuffer, httpFactory.createDataSource())

    private class DispatchingDataSource(
        private val liveBuffer: LiveBuffer,
        private val http: DataSource
    ) : DataSource {
        private var active: DataSource? = null
        private val listeners = mutableListOf<androidx.media3.datasource.TransferListener>()

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            http.addTransferListener(transferListener)
            listeners.add(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val isRing = dataSpec.uri.scheme == LiveBuffer.SCHEME
            active = if (isRing) {
                liveBuffer.createDataSource().also { ds -> listeners.forEach { ds.addTransferListener(it) } }
            } else {
                http
            }
            val result = active!!.open(dataSpec)
            if (!isRing) {
                // Confirms the icy-metaint header survives this wrapper, which is what lets
                // ExoPlayer install IcyDataSource and strip the interleaved metadata blocks.
                val metaint = active!!.responseHeaders["icy-metaint"]?.firstOrNull()
                DebugLogger.d("DispatchingDataSource: http open, icy-metaint=${metaint ?: "none"}")
            }
            return result
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            active!!.read(buffer, offset, length)

        override fun getUri(): Uri? = active?.uri

        /**
         * Must delegate. ExoPlayer's ProgressiveMediaPeriod always requests `Icy-MetaData: 1`, and
         * the Bartók Icecast servers answer by interleaving a metadata block into the audio every
         * `icy-metaint` bytes (measured: 8192, i.e. every 0.2s). ExoPlayer strips those with
         * IcyDataSource — but only if it can *see* the `icy-metaint` response header through this
         * wrapper. Falling back to DataSource's empty default meant the 33 metadata bytes were
         * decoded as MP3, corrupting five frames a second. The ring path never hit this because its
         * recorder uses a plain HttpURLConnection that doesn't ask for metadata.
         */
        override fun getResponseHeaders(): Map<String, List<String>> =
            active?.responseHeaders ?: emptyMap()

        override fun close() {
            active?.close()
            active = null
        }
    }
}

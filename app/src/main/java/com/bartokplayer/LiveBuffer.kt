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
 *
 * A connection that goes quiet is kept, not dropped: the servers queue everything a stalled client
 * missed (measured 2026-11-16: a full 90s stall, delivered at ~15x once reading resumed), so waiting
 * keeps the ring gapless. Reconnecting starts over at the live point and loses the stall's audio for
 * good. In case the connection never recovers, [watchdogLoop] parks a standby connection beside it.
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
        // How far behind the write head "live" opens. It starts at ~0 so pressing play is instant,
        // and each audible break raises it for the next time live is opened on a ring that already
        // holds that much (back from the past or the archive) — see [escalateLead]. A stall the
        // server replays doesn't eat into it; only a connection that has to be replaced does.
        private val LEAD_SECONDS = longArrayOf(4L, 20L, 45L)
        // A gap between two connections at least this long is a break that live won't open across.
        // An ordinary standby takeover leaves ~4s (its connect burst then covers ~1.5s of that).
        private const val BREAK_MS = 5_000L

        private const val CONNECT_TIMEOUT_MS = 8_000
        // Last resort only: a silent connection is normally alive (the server replays what it
        // missed), and a dead one is replaced by the standby long before this. The old 5s dropped
        // every such connection and threw its queued audio away — each drop skipped ~6s of the
        // programme and cut that much off the live lead, permanently (field logs, Nov 2026).
        private const val READ_TIMEOUT_MS = 60_000
        // The recorder's connection silent this long → open a standby beside it. A healthy 320 kbps
        // stream delivers data many times a second.
        private const val STANDBY_AFTER_MS = 4_000L
        // A standby is parked unread, so the server queues its audio for us too. It takes over when
        // the player runs dry, when the current connection fails, or after this long — kept well
        // inside the 90s the servers were measured to hold.
        private const val STANDBY_MAX_PARK_MS = 60_000L
        // With the player dry, a just-connected standby still waits this long for the current
        // connection. The standby connecting shows the network is back (e.g. after a WiFi access-
        // point switch), which is just when a surviving connection resumes and replays everything —
        // nothing skipped, and a lead the length of the gap. Waiting is free: after a break the player
        // needs 5s of audio, a fresh standby holds only its ~1.5s connect burst, and its audio keeps
        // queuing while it waits, so either way playback resumes ~3.5s after the standby connected.
        private const val STARVED_GRACE_MS = 3_000L
        private const val WATCHDOG_TICK_MS = 500L
        private const val STANDBY_POLL_MS = 250L
    }

    private data class Mark(val byte: Long, val wallMs: Long)

    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()

    @Volatile private var writePos = 0L            // total logical bytes ever written (monotonic)
    @Volatile private var running = false
    // The thread that owns the ring. A restart or a standby takeover replaces it while the old one
    // may still be blocked in a socket read; it must notice it was superseded rather than carry on
    // writing into the ring.
    @Volatile private var recorderThread: Thread? = null
    // Watches the recorder's connection for silence and runs the standby connection.
    @Volatile private var watchdogThread: Thread? = null
    private val writeLock = Any()                   // ring writes vs. recorder start/stop/takeover
    @Volatile private var lastDataMs = 0L           // wall clock of the last bytes written
    // When the recorder began reading its current connection; 0 while it is (re)connecting.
    @Volatile private var readingSinceMs = 0L
    @Volatile private var currentUrlIndex = 0
    @Volatile private var playerStarved = false
    private var writer: RandomAccessFile? = null
    private val marks = ArrayDeque<Mark>()
    @Volatile private var leadIndex = 0
    @Volatile private var activeConnection: HttpURLConnection? = null
    @Volatile private var standbyConnection: HttpURLConnection? = null
    // Why connecting failed most recently, and when; cleared as soon as audio arrives again.
    @Volatile private var lastError: Pair<Long, Throwable>? = null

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

    /** Current live lead in seconds — how far behind the write head "live" opens. */
    fun leadSeconds(): Long = LEAD_SECONDS[leadIndex]

    /** Total bytes recorded so far. Lets the player tell "recorder dead" from "ring still filling". */
    fun writtenBytes(): Long = writePos

    /** The last connection failure within [withinMs], if no audio has arrived since. */
    fun recentError(withinMs: Long): Throwable? =
        lastError?.takeIf { System.currentTimeMillis() - it.first <= withinMs }?.second

    /** The recorder has a connection open (it may still be silent). */
    fun hasOpenConnection(): Boolean = running && readingSinceMs != 0L

    /**
     * Raise the live lead after an audible break. It takes effect the next time live is opened on a
     * ring that already holds that much — never by holding the current break silent for longer (that
     * cost 17–42s of extra silence per break). Returns false once the ladder is exhausted.
     */
    fun escalateLead(): Boolean {
        if (leadIndex >= LEAD_SECONDS.size - 1) return false
        leadIndex++
        DebugLogger.i("LiveBuffer: live lead raised to ${leadSeconds()}s for the next live open")
        return true
    }

    /**
     * Whether the player has run dry waiting on the ring. While it has, waiting any longer on a silent
     * connection is audible, so a parked standby takes over at once.
     */
    fun setPlayerStarved(starved: Boolean) {
        playerStarved = starved
    }

    /**
     * Open spec for "live": [leadSeconds] behind the write head (clamped to what the ring holds), but
     * never back across a break in the recording. Audio from before a reconnect that skipped is older
     * than the lead promises — after a pause, it's whatever was on air as the phone fell asleep, so
     * live would start with that and then jump to the present (field log, Dec 1 21:58: 18s of it).
     * Opening after the break costs only that much of the lead.
     */
    fun openEdge(): Open {
        val byte = edgeByte()
        return lock.withLock { Open(uriFor(byte), timeAtLogicalLocked(byte)) }
    }

    /** The ring position "live" opens at — see [openEdge]. */
    internal fun edgeByte(): Long {
        var skippedBreakMs = 0L
        val edge = lock.withLock {
            var byte = max(floorByteLocked(), writePos - leadSeconds() * BYTES_PER_SEC).coerceAtLeast(0L)
            // Newest break first: only the last one inside the window matters.
            for (i in marks.indices.reversed()) {
                if (i == 0 || marks[i].byte <= byte) break
                val prev = marks[i - 1]
                val segmentEndMs = prev.wallMs + (marks[i].byte - prev.byte) * 1000L / BYTES_PER_SEC
                val breakMs = marks[i].wallMs - segmentEndMs
                if (breakMs >= BREAK_MS) {
                    byte = marks[i].byte
                    skippedBreakMs = breakMs
                    break
                }
            }
            byte
        }
        if (skippedBreakMs > 0L) {
            DebugLogger.i("LiveBuffer: live opens after a ${skippedBreakMs / 1000}s break in the " +
                    "recording, not before it")
        }
        return edge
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
        }
        // Assigned before start(), so the new threads already see themselves as current.
        val recorder = Thread({ recordLoop() }, "LiveBufferRecorder").apply { isDaemon = true }
        val watchdog = Thread({ watchdogLoop() }, "LiveBufferWatchdog").apply { isDaemon = true }
        synchronized(writeLock) {
            writer = RandomAccessFile(ringFile, "rw")   // creates the file
            lastDataMs = System.currentTimeMillis()
            readingSinceMs = 0L
            currentUrlIndex = 0
            running = true
            recorderThread = recorder
            watchdogThread = watchdog
        }
        recorder.start()
        watchdog.start()
        DebugLogger.i("LiveBuffer: recorder started (ring ${RING_BYTES / 1_000_000}MB) at ${ringFile.absolutePath}")
    }

    fun stop() {
        if (!running) return
        val conns: List<HttpURLConnection>
        synchronized(writeLock) {
            conns = listOfNotNull(activeConnection, standbyConnection)
            running = false
            recorderThread?.interrupt()
            recorderThread = null
            watchdogThread?.interrupt()
            watchdogThread = null
            try { writer?.close() } catch (_: Exception) {}
            writer = null
        }
        lock.withLock { dataAvailable.signalAll() }
        // A blocking socket read ignores interrupt(); drop the connections so the old threads let go
        // of them now instead of after their read timeout.
        disconnectAsync(conns)
        DebugLogger.i("LiveBuffer: recorder stopped")
    }

    /** Off the caller's thread: closing a socket that is mid-handshake may not return promptly. */
    private fun disconnectAsync(conns: List<HttpURLConnection>) {
        if (conns.isEmpty()) return
        Thread({
            conns.forEach { try { it.disconnect() } catch (_: Exception) {} }
        }, "LiveBufferKick").start()
    }

    /** Still the ring's recorder — false once [stop] ran or a standby took over. */
    private fun isCurrentRecorder(): Boolean = running && recorderThread === Thread.currentThread()

    private fun isCurrentWatchdog(): Boolean = running && watchdogThread === Thread.currentThread()

    /** Only the current recorder may say what the recorder is doing. */
    private fun setReadingSince(ms: Long) {
        synchronized(writeLock) {
            if (isCurrentRecorder()) readingSinceMs = ms
        }
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }

    /**
     * Append the live stream to the ring, reconnecting when the connection fails. Runs on the thread
     * [start] created, or on a former watchdog thread whose standby connection took over — then
     * [adopted] is that connection, already open.
     */
    private fun recordLoop(adopted: HttpURLConnection? = null) {
        val buf = ByteArray(32 * 1024)
        var handed = adopted
        var urlIndex = currentUrlIndex + (if (adopted != null) 1 else 0)
        while (isCurrentRecorder()) {
            if (streamUrls.isEmpty()) return
            var conn: HttpURLConnection? = handed
            handed = null
            try {
                if (conn == null) {
                    val index = urlIndex % streamUrls.size
                    urlIndex++
                    val url = streamUrls[index]
                    conn = openConnection(url)
                    activeConnection = conn
                    conn.connect()
                    if (conn.responseCode !in 200..299) {
                        DebugLogger.w("LiveBuffer: connect ${conn.responseCode} for $url")
                        throw HttpStatusException(conn.responseCode)
                    }
                    // Mark the (byte,wall) anchor at (re)connect so gaps don't desync time.
                    val current = synchronized(writeLock) {
                        isCurrentRecorder().also {
                            if (it) {
                                addMark(System.currentTimeMillis())
                                currentUrlIndex = index
                            }
                        }
                    }
                    if (!current) break
                    DebugLogger.i("LiveBuffer: recording from $url")
                }
                setReadingSince(System.currentTimeMillis())
                conn.inputStream.use { input ->
                    while (isCurrentRecorder()) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n > 0 && !writeRing(buf, n)) break
                    }
                }
            } catch (ie: InterruptedException) {
                // stop() interrupted us
            } catch (ex: Exception) {
                // A superseded recorder's errors are just its connection being dropped.
                if (isCurrentRecorder()) {
                    lastError = System.currentTimeMillis() to ex
                    DebugLogger.w("LiveBuffer: recorder error: ${ex.javaClass.simpleName}: ${ex.message}")
                }
            } finally {
                setReadingSince(0L)
                if (activeConnection === conn) activeConnection = null
                try { conn?.disconnect() } catch (_: Exception) {}
            }
            if (isCurrentRecorder()) {
                // Also the window in which a parked standby takes over instead (it polls 4x faster).
                try { Thread.sleep(1000) } catch (_: InterruptedException) { /* stopping */ }
            }
        }
    }

    /**
     * Watches the recorder's connection. Silence isn't failure — the server replays whatever a stalled
     * connection missed — so the connection is kept and a standby is opened beside it in case it never
     * recovers ([runStandby]). If the standby takes over, this thread becomes the recorder and hands
     * the watching to a fresh watchdog.
     */
    private fun watchdogLoop() {
        while (isCurrentWatchdog()) {
            try { Thread.sleep(WATCHDOG_TICK_MS) } catch (_: InterruptedException) { return }
            val since = readingSinceMs
            if (since == 0L || !isCurrentWatchdog()) continue   // the recorder is connecting itself
            val silentMs = System.currentTimeMillis() - max(lastDataMs, since)
            if (silentMs < STANDBY_AFTER_MS) continue
            val adopted = runStandby(silentMs) ?: continue
            recordLoop(adopted)
            return
        }
    }

    /**
     * Open a standby connection while the recorder's is silent, and leave it unread so the server
     * queues its audio. Returns it once it has taken over as the recorder's connection, or null when
     * it was dropped — the current connection delivered again (nothing lost), or the recorder stopped.
     *
     * It takes over when the current connection fails, when the player has run dry (after
     * [STARVED_GRACE_MS]), or after [STANDBY_MAX_PARK_MS]. However long it waited, only the audio
     * between the stall and the standby's connect is skipped, and with a lead left in the ring
     * nothing is heard at all.
     */
    private fun runStandby(silentMs: Long): HttpURLConnection? {
        val stalledAt = writePos
        val stalledSinceMs = System.currentTimeMillis() - silentMs
        DebugLogger.w("LiveBuffer: no data for ${silentMs / 1000}s — opening a standby connection, " +
                "keeping the current one")
        var attempt = 0
        while (isCurrentWatchdog() && writePos == stalledAt) {
            // Prefer the other server: it may be the one that isn't stalling.
            val index = (currentUrlIndex + 1 + attempt) % streamUrls.size
            val url = streamUrls[index]
            attempt++
            var conn: HttpURLConnection? = null
            var tookOver = false
            try {
                conn = openConnection(url)
                standbyConnection = conn
                conn.connect()
                if (conn.responseCode !in 200..299) throw HttpStatusException(conn.responseCode)
                val connectedAt = System.currentTimeMillis()
                DebugLogger.i("LiveBuffer: standby connected to $url, waiting")
                while (isCurrentWatchdog() && writePos == stalledAt) {
                    val parkedMs = System.currentTimeMillis() - connectedAt
                    val reason = when {
                        readingSinceMs == 0L -> "current connection failed"
                        playerStarved && parkedMs >= STARVED_GRACE_MS -> "player ran dry"
                        parkedMs >= STANDBY_MAX_PARK_MS -> "current connection still silent"
                        else -> null
                    }
                    if (reason != null) {
                        tookOver = takeOver(conn, index, connectedAt, stalledAt, reason)
                        return if (tookOver) conn else null
                    }
                    Thread.sleep(STANDBY_POLL_MS)
                }
            } catch (_: InterruptedException) {
                return null
            } catch (ex: Exception) {
                if (isCurrentWatchdog()) {
                    lastError = System.currentTimeMillis() to ex
                    DebugLogger.w("LiveBuffer: standby error: ${ex.javaClass.simpleName}: ${ex.message}")
                }
            } finally {
                if (standbyConnection === conn) standbyConnection = null
                if (!tookOver) try { conn?.disconnect() } catch (_: Exception) {}
            }
            if (writePos != stalledAt) break
            // Nothing reachable (an outage): retry, backing off a little.
            try { Thread.sleep(min(1000L * attempt, 5000L)) } catch (_: InterruptedException) { return null }
        }
        if (isCurrentWatchdog() && writePos != stalledAt) {
            DebugLogger.i("LiveBuffer: recorder has data again after " +
                    "${(System.currentTimeMillis() - stalledSinceMs) / 1000}s silent — standby dropped")
        }
        return null
    }

    /**
     * Make [conn] the recorder's connection and this thread the recorder, provided nothing was
     * written since the stall (else the current connection recovered and the standby is redundant).
     */
    private fun takeOver(
        conn: HttpURLConnection, index: Int, connectedAt: Long, stalledAt: Long, reason: String
    ): Boolean {
        val replaced: HttpURLConnection?
        val watchdog = Thread({ watchdogLoop() }, "LiveBufferWatchdog").apply { isDaemon = true }
        synchronized(writeLock) {
            if (!isCurrentWatchdog() || writePos != stalledAt) return false
            replaced = activeConnection
            recorderThread = Thread.currentThread()
            watchdogThread = watchdog
            activeConnection = conn
            currentUrlIndex = index
            readingSinceMs = System.currentTimeMillis()
            // Its audio starts at its connect, not now: the server queued it while the standby waited.
            addMark(connectedAt)
        }
        Thread.currentThread().name = "LiveBufferRecorder"
        watchdog.start()
        replaced?.let { disconnectAsync(listOf(it)) }
        DebugLogger.w("LiveBuffer: standby took over ($reason) — skipped ~" +
                "${max(0L, connectedAt - lastDataMs) / 1000}s of audio")
        return true
    }

    /** Append to the ring. False if this thread is no longer the recorder (stopped or replaced). */
    private fun writeRing(data: ByteArray, len: Int): Boolean {
        synchronized(writeLock) {
            if (!isCurrentRecorder()) return false
            val w = writer ?: return false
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
            lastDataMs = System.currentTimeMillis()
            if (lastError != null) lastError = null
            lock.withLock {
                writePos = pos
                dataAvailable.signalAll()
            }
            return true
        }
    }

    /**
     * Anchor [writePos] to [wallMs]. Only at a connection's start: within one connection the audio is
     * continuous at exactly [BYTES_PER_SEC] — a stall's backlog included — so time is extrapolated.
     * (Stamping marks with the clock as bytes arrived compressed a replayed backlog into the moment it
     * arrived.)
     */
    private fun addMark(wallMs: Long) = lock.withLock {
        marks.addLast(Mark(writePos, wallMs))
        // Drop marks no retained byte maps through any more (keep the one covering the floor).
        val floor = floorByteLocked()
        while (marks.size > 1 && marks[1].byte <= floor) marks.removeFirst()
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
                // Deliver the moment any byte is ahead of us; block at the write head.
                while (writePos <= readPos) {
                    if (closed || !running) throw InterruptedIOException("livebuffer closed")
                    try {
                        dataAvailable.await(500, TimeUnit.MILLISECONDS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw InterruptedIOException("interrupted")
                    }
                }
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

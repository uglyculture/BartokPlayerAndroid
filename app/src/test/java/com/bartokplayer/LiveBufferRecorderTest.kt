package com.bartokplayer

import androidx.media3.common.util.UnstableApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Drives the LiveBuffer recorder against a local stand-in for the Bartók stream servers, behaving
 * as they were measured to (2026-11-16): a new connection starts at the live point after a ~1.5s
 * burst, then runs at exactly 40 kB/s; a connection that stalls is owed everything it missed and
 * gets it all once it resumes.
 *
 * The "audio" is numbered 8-byte frames ("BART" + frame number, 5000 frames/s), so the ring shows
 * exactly what was recorded: consecutive numbers are gapless, a jump is skipped audio.
 */
@UnstableApi
class LiveBufferRecorderTest {

    private val station = FakeStation()
    private val ring = File.createTempFile("live_buffer", ".ring")
    private val liveBuffer = LiveBuffer(ring, listOf(station.url("mr3hq.mp3"), station.url("mr3.mp3")))

    @After
    fun tearDown() {
        liveBuffer.stop()
        // Nothing may be left open: stop() drops the recorder's and any standby's connection.
        waitUntil(3_000) { station.connections.all { it.ended } }
        assertTrue("connections left open after stop()", station.connections.all { it.ended })
        station.close()
        ring.delete()
    }

    @Test
    fun stallThatRecoversIsReplayedWithoutLoss() {
        startRecording()
        val first = station.connections[0]

        first.paused = true
        Thread.sleep(7_000)                      // well past the 4s it takes to open a standby
        assertEquals("standby connection opened", 2, station.connections.size)
        first.paused = false
        Thread.sleep(2_000)

        val frames = ringFrames()
        assertEquals("audio lost: ${gapsOf(frames)}", emptyList<Pair<Long, Long>>(), gapsOf(frames))
        assertCaughtUp(frames)
        waitUntil(2_000) { station.connections[1].ended }
        assertTrue("standby not dropped", station.connections[1].ended)
        assertFalse("recovered connection was dropped", first.ended)
    }

    @Test
    fun deadConnectionIsReplacedWhenThePlayerRunsDry() {
        startRecording()
        val first = station.connections[0]

        first.paused = true                      // and never resumes
        Thread.sleep(5_500)
        assertEquals("standby connection opened", 2, station.connections.size)
        assertEquals("standby took over before it was needed", emptyList<Pair<Long, Long>>(), gapsOf(ringFrames()))

        liveBuffer.setPlayerStarved(true)
        Thread.sleep(1_000)
        // Still within the grace the standby gives the current connection once the player is dry.
        assertEquals("standby took over during the grace", emptyList<Pair<Long, Long>>(), gapsOf(ringFrames()))
        Thread.sleep(3_000)
        liveBuffer.setPlayerStarved(false)
        Thread.sleep(1_000)

        val frames = ringFrames()
        val gaps = gapsOf(frames)
        assertEquals("expected one splice: $gaps", 1, gaps.size)
        // Skipped = from the stall to the standby's connect (~4s) minus its connect burst (~1.5s).
        val skippedSec = (gaps[0].second - gaps[0].first) / FRAMES_PER_SEC.toDouble()
        assertTrue("skipped ${skippedSec}s", skippedSec in 1.5..5.0)
        assertCaughtUp(frames)
        waitUntil(2_000) { first.ended }
        assertTrue("stalled connection not dropped after the switch", first.ended)
        assertEquals("no extra connections", 2, station.connections.size)
    }

    @Test
    fun connectionBackWithinTheGraceAfterThePlayerRanDryLosesNothing() {
        // A WiFi access-point switch: the connection stalls long enough for the player to run dry,
        // the standby connects once the network is back — and the original connection resumes too.
        startRecording()
        val first = station.connections[0]

        first.paused = true
        Thread.sleep(5_500)                      // standby connected and parked
        liveBuffer.setPlayerStarved(true)
        Thread.sleep(1_000)
        first.paused = false                     // back within the grace
        Thread.sleep(2_000)
        liveBuffer.setPlayerStarved(false)

        val frames = ringFrames()
        assertEquals("audio lost: ${gapsOf(frames)}", emptyList<Pair<Long, Long>>(), gapsOf(frames))
        assertCaughtUp(frames)
        waitUntil(2_000) { station.connections[1].ended }
        assertTrue("standby not dropped", station.connections[1].ended)
        assertFalse("recovered connection was dropped", first.ended)
    }

    @Test
    fun failedConnectionHandsOverToTheParkedStandby() {
        startRecording()
        val first = station.connections[0]

        first.paused = true
        Thread.sleep(5_500)                      // standby connected and parked
        first.closeFromServer()                  // now the stalled connection dies outright
        Thread.sleep(2_000)

        val frames = ringFrames()
        val gaps = gapsOf(frames)
        assertEquals("expected one splice: $gaps", 1, gaps.size)
        val skippedSec = (gaps[0].second - gaps[0].first) / FRAMES_PER_SEC.toDouble()
        assertTrue("skipped ${skippedSec}s", skippedSec in 1.5..5.0)
        assertCaughtUp(frames)
        // The parked standby took over; the recorder did not open yet another connection.
        assertEquals(2, station.connections.size)
    }

    @Test
    fun liveNeverOpensAcrossABreakInTheRecording() {
        // The recorder's connection goes quiet and no standby gets through for a while (the phone
        // asleep while paused, an outage), so the ring has a hole. Live opened after that must start
        // past the hole, not on the audio from before it and then jump (field log, Dec 1 21:58).
        startRecording()
        val first = station.connections[0]

        station.refusing = true
        first.paused = true
        Thread.sleep(9_000)                      // standby attempts at ~4s, 5s, 7s are all refused
        station.refusing = false
        waitUntil(8_000) { station.connections.size == 2 }
        assertEquals("standby connected", 2, station.connections.size)
        first.closeFromServer()                  // hands over to the standby
        Thread.sleep(1_000)

        val gaps = gapsOf(ringFrames())
        assertEquals("expected one break: $gaps", 1, gaps.size)
        val breakSec = (gaps[0].second - gaps[0].first) / FRAMES_PER_SEC.toDouble()
        assertTrue("break only ${breakSec}s", breakSec >= 6.0)

        liveBuffer.escalateLead()                // 20s: the lead now reaches back past the break
        val fromEdge = ringFrames(from = liveBuffer.edgeByte())
        assertTrue("nothing recorded after the edge", fromEdge.isNotEmpty())
        assertEquals("live opens across the break", emptyList<Pair<Long, Long>>(), gapsOf(fromEdge))
    }

    @Test
    fun liveOpensTheLeadBehindTheHeadWhenTheRecordingIsContinuous() {
        startRecording()
        Thread.sleep(3_000)                      // > the 4s lead recorded
        val before = liveBuffer.writtenBytes()
        val edge = liveBuffer.edgeByte()
        val after = liveBuffer.writtenBytes()
        val lead = 4 * FRAMES_PER_SEC * FRAME_BYTES
        assertTrue("edge $edge not 4s behind the head ($before..$after)", edge in (before - lead)..(after - lead))
    }

    @Test
    fun noStandbyWhileDataFlows() {
        startRecording()
        Thread.sleep(6_000)
        assertEquals(1, station.connections.size)
        val frames = ringFrames()
        assertEquals(emptyList<Pair<Long, Long>>(), gapsOf(frames))
        assertCaughtUp(frames)
    }

    // --- helpers ---------------------------------------------------------------------------

    private fun startRecording() {
        liveBuffer.start()
        waitUntil(5_000) { liveBuffer.writtenBytes() > 0 }
        assertTrue("recorder got no data", liveBuffer.writtenBytes() > 0)
        Thread.sleep(2_000)
    }

    /**
     * Recorded frame numbers in ring order, from logical byte [from] (the test ring never wraps). A
     * splice or [from] may cut a frame short; those are skipped.
     */
    private fun ringFrames(from: Long = 0L): List<Long> {
        val size = liveBuffer.writtenBytes().toInt()
        val data = ring.readBytes().copyOf(size)
        val frames = ArrayList<Long>()
        var i = from.toInt()
        while (i + FRAME_BYTES <= size) {
            val whole = isMagic(data, i) && (i + FRAME_BYTES == size || isMagic(data, i + FRAME_BYTES))
            if (whole) {
                frames += ByteBuffer.wrap(data, i + 4, 4).int.toLong()
                i += FRAME_BYTES
            } else {
                i++
            }
        }
        return frames
    }

    private fun isMagic(data: ByteArray, i: Int) =
        i + 4 <= data.size && (0 until 4).all { data[i + it] == MAGIC[it] }

    /** Each place the recorded audio jumps, as (last frame before, first frame after). */
    private fun gapsOf(frames: List<Long>) = frames.zipWithNext().filter { (a, b) -> b != a + 1 }

    private fun assertCaughtUp(frames: List<Long>) {
        val behindSec = (station.liveFrame() - frames.last()) / FRAMES_PER_SEC.toDouble()
        assertTrue("ring is ${behindSec}s behind live", behindSec < 1.0)
    }

    private fun waitUntil(timeoutMs: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(50)
    }

    companion object {
        private val MAGIC = "BART".toByteArray()
        private const val FRAME_BYTES = 8
        private const val FRAMES_PER_SEC = 5_000L   // × 8 bytes = 40 000 bytes/s, as the real stream
    }

    /** Local stand-in for the stream servers. */
    private class FakeStation : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val startNs = System.nanoTime()
        val connections = CopyOnWriteArrayList<Conn>()
        /** Out of reach: new connections are hung up on at once (not counted in [connections]). */
        @Volatile var refusing = false

        init {
            Thread({ acceptLoop() }, "FakeStation").apply { isDaemon = true }.start()
        }

        fun url(path: String) = "http://127.0.0.1:${server.localPort}/$path"

        /** The frame being broadcast right now. */
        fun liveFrame(): Long = (System.nanoTime() - startNs) * FRAMES_PER_SEC / 1_000_000_000L

        private fun acceptLoop() {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { return }
                if (refusing) {
                    try { socket.close() } catch (_: IOException) {}
                    continue
                }
                Conn(socket).also { connections += it }.start()
            }
        }

        override fun close() {
            server.close()
            connections.forEach { it.closeFromServer() }
        }

        inner class Conn(private val socket: Socket) : Thread() {
            /** Stalled: sends nothing, keeps the socket open, and owes everything it held back. */
            @Volatile var paused = false
            /** The connection is over — the client dropped it, or [closeFromServer]. */
            @Volatile var ended = false

            init { isDaemon = true }

            fun closeFromServer() {
                try { socket.close() } catch (_: IOException) {}
            }

            override fun run() {
                try {
                    val input = socket.getInputStream()
                    readRequestHeaders(input)
                    val out = socket.getOutputStream()
                    out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\n\r\n".toByteArray())
                    var next = maxOf(0L, liveFrame() - FRAMES_PER_SEC * 3 / 2)   // ~1.5s burst
                    socket.soTimeout = 50
                    while (true) {
                        if (!paused) {
                            val live = liveFrame()
                            if (live > next) {
                                val buf = ByteBuffer.allocate(((live - next) * FRAME_BYTES).toInt())
                                for (f in next until live) { buf.put(MAGIC); buf.putInt(f.toInt()) }
                                out.write(buf.array())   // blocks while the client isn't reading
                                out.flush()
                                next = live
                            }
                        }
                        // Paces the loop, and sees the client hang up even while paused.
                        try {
                            if (input.read() < 0) return
                        } catch (_: SocketTimeoutException) {}
                    }
                } catch (_: IOException) {
                    // client gone, or closeFromServer()
                } finally {
                    ended = true
                    try { socket.close() } catch (_: IOException) {}
                }
            }

            private fun readRequestHeaders(input: InputStream) {
                var last4 = 0
                while (last4 != 0x0D0A0D0A) {
                    val b = input.read()
                    if (b < 0) throw IOException("request cut short")
                    last4 = (last4 shl 8) or b
                }
            }
        }
    }
}

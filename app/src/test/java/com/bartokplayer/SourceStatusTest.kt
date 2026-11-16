package com.bartokplayer

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@UnstableApi
class SourceStatusTest {

    @Test
    fun httpStatusFromTheRecorder() {
        assertEquals("a szerver hibát jelez (HTTP 404)", SourceStatus.reason(HttpStatusException(404)))
    }

    @Test
    fun causesAreFoundThroughWrappers() {
        // ExoPlayer wraps socket errors (HttpDataSourceException, PlaybackException) around the cause.
        val wrapped = IOException("load failed", IOException("open failed", SocketTimeoutException("connect timed out")))
        assertEquals(SourceStatus.NOT_RESPONDING, SourceStatus.reason(wrapped))
    }

    @Test
    fun networkFailures() {
        assertEquals("a szerver címe nem oldható fel", SourceStatus.reason(UnknownHostException("hangtar-cdn.connectmedia.hu")))
        assertEquals("a szerver elutasítja a kapcsolatot", SourceStatus.reason(ConnectException("Connection refused")))
        assertEquals("kapcsolódási hiba", SourceStatus.reason(IOException("something else")))
    }

    @Test
    fun lines() {
        assertEquals(
            "Archívum: a szerver nem válaszol – újrapróbálkozás…",
            SourceStatus.stuck(SourceStatus.ARCHIVE, SourceStatus.NOT_RESPONDING)
        )
        assertEquals(
            "Élő adás: a szerver lassabban küldi, mint ahogy szól (~68%), ezért akadozik",
            SourceStatus.slow(SourceStatus.LIVE, 0.68)
        )
    }
}

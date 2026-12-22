package com.hugo.player

import com.hugo.player.player.ChannelOfflineHtmlException
import com.hugo.player.player.HtmlCheckDataSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HtmlCheckDataSourceTest {
    private fun h(v: String?) = if (v == null) emptyMap<String, List<String>>() else mapOf("content-type" to listOf(v))

    @Test fun htmlIsDetected() {
        assertTrue(HtmlCheckDataSource.isHtmlContentType(h("text/html")))
        assertTrue(HtmlCheckDataSource.isHtmlContentType(h("TEXT/HTML; charset=UTF-8")))
        assertTrue(HtmlCheckDataSource.isHtmlContentType(mapOf("Content-Type" to listOf("application/xhtml+xml"))))
    }

    @Test fun validStreamsPass() {
        for (v in listOf(null, "video/mp2t", "application/vnd.apple.mpegurl", "application/x-mpegURL", "application/octet-stream", "video/mp4", "video/x-flv", "text/plain", "audio/mpegurl")) {
            assertFalse("blocked $v", HtmlCheckDataSource.isHtmlContentType(h(v)))
        }
    }

    @Test fun findsInCauseChain() {
        val e = IOException("outer", RuntimeException(IOException(ChannelOfflineHtmlException())))
        assertTrue(HtmlCheckDataSource.isOfflineHtml(e))
        assertFalse(HtmlCheckDataSource.isOfflineHtml(IOException("x", IOException("y"))))
        assertFalse(HtmlCheckDataSource.isOfflineHtml(null))
    }
}

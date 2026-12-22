package com.hugo.player.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/** O provedor respondeu HTTP 200 com uma página HTML (ex.: canal fora do ar) em vez do vídeo. */
class ChannelOfflineHtmlException : IOException("channel offline: html response")

/**
 * Embrulha o DataSource HTTP do player: se a resposta vier com Content-Type claramente HTML
 * (text/html ou application/xhtml+xml), fecha a conexão e falha na hora com [ChannelOfflineHtmlException].
 * Qualquer outro tipo (video/mp2t, HLS, octet-stream, mp4, flv, ou sem Content-Type) passa igual a antes.
 */
@OptIn(UnstableApi::class)
class HtmlCheckDataSource(private val upstream: DataSource) : DataSource {
    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val length = upstream.open(dataSpec)
        if (isHtmlContentType(upstream.responseHeaders)) {
            runCatching { upstream.close() }
            throw ChannelOfflineHtmlException()
        }
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = upstream.read(buffer, offset, length)
    override fun getUri(): Uri? = upstream.uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders
    override fun close() = upstream.close()

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = HtmlCheckDataSource(upstream.createDataSource())
    }

    companion object {
        /** true só quando o Content-Type é claramente uma página HTML. */
        fun isHtmlContentType(headers: Map<String, List<String>>): Boolean {
            val values = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value ?: return false
            return values.any { v ->
                val mime = v.substringBefore(';').trim().lowercase()
                mime == "text/html" || mime == "application/xhtml+xml"
            }
        }

        /** Procura [ChannelOfflineHtmlException] na cadeia de causas do erro do player. */
        fun isOfflineHtml(error: Throwable?): Boolean {
            var t: Throwable? = error
            var depth = 0
            while (t != null && depth < 16) {
                if (t is ChannelOfflineHtmlException) return true
                t = t.cause
                depth++
            }
            return false
        }

        const val OFFLINE_MSG = "Este canal está fora do ar no provedor."
    }
}

package com.hugo.player.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory

/** Cria ExoPlayers configurados para IPTV (HLS, TS, MP4/MKV). */
object HugoPlayerFactory {
    internal data class BufferProfile(
        val minMs: Int,
        val maxMs: Int,
        val playbackMs: Int,
        val rebufferMs: Int,
        val targetBytes: Int,
        val prioritizeTimeOverSize: Boolean,
    )

    internal fun bufferProfile(lowLatencyPreview: Boolean, lowMemoryLive: Boolean, veryLowMemoryLive: Boolean = lowMemoryLive): BufferProfile = when {
        lowLatencyPreview -> BufferProfile(
            minMs = 3_000, maxMs = 8_000, playbackMs = 1_000, rebufferMs = 1_500,
            targetBytes = DefaultLoadControl.DEFAULT_TARGET_BUFFER_BYTES,
            prioritizeTimeOverSize = true,
        )
        // ~2 GB (TV box/projetor): folga intermediária para canais HD/Full HD de bitrate alto
        lowMemoryLive && !veryLowMemoryLive -> BufferProfile(
            minMs = 10_000, maxMs = 25_000, playbackMs = 2_000, rebufferMs = 3_500,
            targetBytes = 34 * 1024 * 1024,
            prioritizeTimeOverSize = false,
        )
        // muito pouca RAM (<= ~1,5 GiB): buffer mínimo, igual à 0.5.83, para evitar falta de memória
        lowMemoryLive -> BufferProfile(
            minMs = 6_000, maxMs = 15_000, playbackMs = 1_500, rebufferMs = 3_000,
            targetBytes = 20 * 1024 * 1024,
            prioritizeTimeOverSize = false,
        )
        else -> BufferProfile(
            minMs = 15_000, maxMs = 50_000, playbackMs = 2_000, rebufferMs = 4_000,
            targetBytes = DefaultLoadControl.DEFAULT_TARGET_BUFFER_BYTES,
            prioritizeTimeOverSize = true,
        )
    }

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        userAgent: String,
        lowLatencyPreview: Boolean = false,
        decoderFallback: Boolean = false,
        lowMemoryLive: Boolean = false,
    ): ExoPlayer {
        // OkHttp com DNS seguro: canais/filmes de provedores bloqueados pela operadora tocam sem VPN
        val client = com.hugo.player.net.SecureNet.client.newBuilder()
            // vídeo: tempo esgotado/erro de conexão com o servidor -> próximas tentativas desse host usam o DNS seguro
            .addInterceptor(com.hugo.player.net.VideoConnectionFailureTracker)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .followSslRedirects(true)
            .build()
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client)
            .setUserAgent(userAgent)
        // canal fora do ar que responde página HTML com HTTP 200 -> falha na hora (sem loop de reconexão)
        val dataSource = DefaultDataSource.Factory(context, HtmlCheckDataSource.Factory(http))
        val extractors = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)
        val veryLow = lowMemoryLive && com.hugo.player.data.DeviceMemory.isVeryLowRam(context)
        val bp = bufferProfile(lowLatencyPreview, lowMemoryLive, veryLow)
        val loadControlBuilder = DefaultLoadControl.Builder()
            .setBufferDurationsMs(bp.minMs, bp.maxMs, bp.playbackMs, bp.rebufferMs)
        if (bp.targetBytes > 0) {
            loadControlBuilder
                .setTargetBufferBytes(bp.targetBytes)
                .setPrioritizeTimeOverSizeThresholds(bp.prioritizeTimeOverSize)
        }
        val loadControl = loadControlBuilder.build()
        val builder = ExoPlayer.Builder(context)
        // ao vivo: se o decodificador de hardware falhar (Fire TV tem poucos), tenta outro em vez de dar erro
        if (decoderFallback) builder.setRenderersFactory(DefaultRenderersFactory(context).setEnableDecoderFallback(true))
        return builder
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource, extractors))
            .setLoadControl(loadControl)
            .build()
    }

    fun mediaItem(url: String, forceHls: Boolean = false): MediaItem {
        val builder = MediaItem.Builder().setUri(Uri.parse(url))
        when {
            forceHls || StreamTypes.detect(url) == StreamTypes.Kind.HLS -> builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            StreamTypes.detect(url) == StreamTypes.Kind.TS -> builder.setMimeType(MimeTypes.VIDEO_MP2T)
        }
        return builder.build()
    }
}

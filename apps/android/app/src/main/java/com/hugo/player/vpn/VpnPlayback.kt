package com.hugo.player.vpn

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource

/**
 * VPN no próprio vídeo: quando o stream (filme, série ou canal) responde 403/451 — bloqueio por
 * país/IP — liga a VPN WireGuard (config do servidor ou importada) e o player tenta 1x de novo.
 * Mesma regra do download do catálogo: só com o automático ligado e a VPN ainda desligada.
 */
object VpnPlayback {
    private const val TAG = "HugoVpn"
    /** falhou (sem config, permissão negada, túnel não subiu): não tenta de novo por 2 min (evita pedir permissão a cada canal) */
    private const val FAIL_BACKOFF_MS = 2 * 60_000L
    @Volatile private var lastFailAt = 0L
    /** tentativas do player logo depois de a VPN ligar por causa de um 403/451 (1ª + no máximo 1 extra) */
    const val MAX_POST_VPN_TRIES = 2
    private const val POST_VPN_RETRY_DELAY_MS = 1_200L

    /** Código HTTP de bloqueio (403/451) em qualquer nível da cadeia de causas, ou null. */
    @OptIn(UnstableApi::class)
    fun geoBlockStatus(t: Throwable?): Int? =
        geoBlockStatus(t) { (it as? HttpDataSource.InvalidResponseCodeException)?.responseCode }

    internal fun geoBlockStatus(t: Throwable?, codeOf: (Throwable) -> Int?): Int? {
        var e = t; var depth = 0
        while (e != null && depth < 8) {
            codeOf(e)?.let { return if (VpnManager.isGeoBlock(it)) it else null }
            e = e.cause; depth++
        }
        return null
    }

    /** Vale tentar a VPN agora? (não abre diálogo nem rede) */
    fun canTry(now: Long = System.currentTimeMillis()): Boolean =
        VpnManager.isEnabled && VpnManager.autoEnabled &&
            (VpnManager.isUp || now - lastFailAt !in 0 until FAIL_BACKOFF_MS)

    /**
     * Baixa/confere a config, pede a permissão (só na 1ª vez) e liga o túnel.
     * true = ligou: a fonte fica marcada como "precisa do país" e o player deve tentar de novo.
     * Nunca lança exceção.
     */
    suspend fun connectFor(sourceId: String?, code: Int): Boolean {
        if (!canTry()) return false
        // VPN já ligada e mesmo assim 403/451: confere se o servidor publicou config nova (ex.: outro provedor de VPN).
        // Só reconecta se mudou; se não mudou, devolve false e o erro normal segue (sem loop).
        if (VpnManager.isUp) {
            val changed = runCatching { VpnManager.refreshRemoteIfChanged() }.getOrDefault(false)
            if (changed) {
                runCatching { com.hugo.player.net.SecureNet.client.connectionPool.evictAll() }
                runCatching { com.hugo.player.net.SecureDns.clearCache() }
                Log.d(TAG, "config da VPN atualizada pelo servidor: tentando o vídeo de novo")
            }
            return changed
        }
        Log.d(TAG, "vídeo respondeu $code: tentando com VPN")
        // bloqueio detectado e a permissão de VPN já foi dada antes: marca a fonte já, para a próxima
        // abertura/troca de canal desta lista ligar a VPN ANTES de pedir o vídeo (mesmo se sair da tela no meio).
        // Se a permissão ainda vai ser pedida, só marca depois de ligar (quem negar não fica preso tentando VPN).
        if (sourceId != null && !VpnManager.needsConsent()) {
            VpnManager.rememberRequired(sourceId, VpnManager.activeCountry.value ?: VpnManager.DEFAULT_COUNTRY)
        }
        val ok = runCatching { VpnManager.prepareConfigForBlock() && VpnManager.ensureConnected() }.getOrDefault(false)
        if (!ok) {
            lastFailAt = System.currentTimeMillis()
            Log.d(TAG, "VPN não ligou para o vídeo: segue o erro normal")
            return false
        }
        // conexões abertas antes do túnel continuam fora dele: descarta para o player abrir novas pela VPN
        runCatching { com.hugo.player.net.SecureNet.client.connectionPool.evictAll() }
        runCatching { com.hugo.player.net.SecureDns.clearCache() }
        sourceId?.let { VpnManager.rememberRequired(it, VpnManager.activeCountry.value) }
        Log.d(TAG, "VPN ${VpnManager.activeCountry.value} ligada para o vídeo: tentando de novo")
        return true
    }

    /**
     * A tentativa logo depois de ligar a VPN falhou (rede, tempo esgotado ou 403/451 de novo, ex.: rota do
     * Android ainda mudando). Prepara mais UMA tentativa: espera o handshake firmar, limpa conexões/DNS
     * antigos e aguarda um pouco. true = pode tentar de novo; false = VPN caiu, segue o erro normal.
     */
    suspend fun prepareExtraRetry(): Boolean {
        if (!VpnManager.isUp) return false
        val hs = runCatching { VpnManager.waitHandshake() }.getOrDefault(false)
        VpnManager.resetConnections()
        kotlinx.coroutines.delay(POST_VPN_RETRY_DELAY_MS)
        Log.d(TAG, "tentativa logo após a VPN falhou: " + (if (hs) "handshake ok" else "sem handshake ainda") + ", tentando mais 1x")
        return VpnManager.isUp
    }
}

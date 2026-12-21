package com.hugo.player.net

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Interceptor só do cliente de vídeo: quando a conexão com o servidor do canal/filme falha por tempo
 * esgotado ou erro de conexão (ex.: IPv6 da operadora que não responde), marca o host para que o
 * [SecureDns] use o DNS seguro (DoH) nas próximas tentativas/reconexões (10 min).
 * No caminho feliz não faz nada além de repassar a chamada.
 */
object VideoConnectionFailureTracker : Interceptor {
    /** Erros de conexão/tempo esgotado (falha de DNS já é tratada pelo próprio SecureDns). */
    internal fun isConnectionFailure(e: IOException): Boolean {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 6) {
            if (t is UnknownHostException) return false
            if (t is SocketTimeoutException || t is ConnectException || t is NoRouteToHostException ||
                t is SocketException || t is InterruptedIOException
            ) return true
            t = t.cause
            depth++
        }
        return false
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        try {
            return chain.proceed(request)
        } catch (e: IOException) {
            // cancelamento normal (troca de canal/saída do player) não é falha de conexão
            if (!chain.call().isCanceled() && SecureDns.mode != "off" && isConnectionFailure(e)) {
                SecureDns.noteConnectionFailure(request.url.host)
            }
            throw e
        }
    }
}

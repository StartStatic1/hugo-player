package com.hugo.player

import com.hugo.player.data.ListExpiry
import com.hugo.player.data.SyncDiagnostic
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class SyncDiagnosticTest {
    @Test
    fun networkCausesAreClear() {
        assertTrue(SyncDiagnostic.causeOf(UnknownHostException("host")).contains("sem conexão/DNS"))
        assertTrue(SyncDiagnostic.causeOf(SocketTimeoutException()).contains("tempo esgotado"))
    }

    @Test
    fun expiredKnownListIsNamed() {
        val expiry = ListExpiry.Info(1L, ListExpiry.Level.EXPIRED, "Lista vencida em 01/01/2026", "vencida 01/01")
        val cause = SyncDiagnostic.causeOf(Exception("provedor bloqueou o acesso (403)"), expiry)
        assertTrue(cause.contains("lista vencida em 01/01/2026"))
        assertTrue(cause.contains("renovar"))
    }

    @Test
    fun sanitizeHidesUrlAndCredentials() {
        val clean = SyncDiagnostic.sanitize(
            "falhou http://servidor.test/get.php?username=abc&password=segredo&type=m3u_plus"
        )
        assertFalse(clean.contains("servidor.test"))
        assertFalse(clean.contains("abc"))
        assertFalse(clean.contains("segredo"))
        assertTrue(clean.contains("[link oculto]"))
    }

    @Test
    fun formatShowsAttemptsWithoutSecrets() {
        val text = SyncDiagnostic.format(
            now = 0L,
            playlistId = "p1",
            host = "servidor.test:8080",
            cause = "provedor bloqueou o acesso (403)",
            expiryLabel = "não informado/não verificado",
            userAgentKind = "padrão do Hugo",
            attempts = listOf(
                SyncDiagnostic.Attempt("Xtream direto (player_api)", "provedor bloqueou o acesso (403)"),
                SyncDiagnostic.Attempt("Servidor Hugo", "HTTP 502 · upstream_403"),
                SyncDiagnostic.Attempt("M3U direto no aparelho", "provedor bloqueou o acesso (403)"),
            ),
        )
        assertTrue(text.contains("Causa provável: provedor bloqueou"))
        assertTrue(text.contains("Xtream direto"))
        assertTrue(text.contains("User-Agent: padrão do Hugo"))
        assertFalse(text.contains("password"))
    }
}

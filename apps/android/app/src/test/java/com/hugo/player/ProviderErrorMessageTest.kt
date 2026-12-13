package com.hugo.player

import com.hugo.player.data.providerHttpMessage
import org.junit.Assert.assertTrue
import org.junit.Test

/** Card da playlist: o código do provedor vira explicação, sem afirmar vencimento sem prova. */
class ProviderErrorMessageTest {
    @Test
    fun loginRefusedMentionsExpiredOrCredentials() {
        val msg = providerHttpMessage(401)
        assertTrue(msg.contains("401"))
        assertTrue(msg.contains("vencida"))
        assertTrue(msg.contains("usuário/senha"))
    }

    @Test
    fun forbiddenKeepsOtherPossibilities() {
        val msg = providerHttpMessage(403)
        assertTrue(msg.contains("403"))
        assertTrue(msg.contains("pode ser lista vencida"))
        assertTrue(msg.contains("limite de conexões"))
        assertTrue(msg.contains("bloqueio desta internet"))
    }

    @Test
    fun notFoundPointsToEditLink() {
        val msg = providerHttpMessage(404)
        assertTrue(msg.contains("404"))
        assertTrue(msg.contains("Editar"))
    }

    @Test
    fun providerFailureAndUnknownKeepCode() {
        assertTrue(providerHttpMessage(503).contains("503"))
        assertTrue(providerHttpMessage(418).contains("418"))
    }
}

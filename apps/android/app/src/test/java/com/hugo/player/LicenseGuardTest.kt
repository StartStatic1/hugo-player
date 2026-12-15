package com.hugo.player

import com.hugo.player.data.LicenseGuard
import com.hugo.player.data.LicenseGuard.Check
import com.hugo.player.data.LicenseGuard.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseGuardTest {
    private fun snap(active: Boolean) = Snapshot(active, if (active) "premium" else "expired", "annual", null, false, null, 1L)

    @Test fun servidorDizAtivo_entra() = assertNull(LicenseGuard.decide(Check.Ok(snap(true)), snap(false)))
    @Test fun servidorDizVencida_bloqueia() = assertEquals(false, LicenseGuard.decide(Check.Ok(snap(false)), snap(true))?.active)
    @Test fun semInternet_semHistorico_entra() = assertNull(LicenseGuard.decide(Check.Unknown, null))
    @Test fun semInternet_ultimaAtiva_entra() = assertNull(LicenseGuard.decide(Check.Unknown, snap(true)))
    @Test fun semInternet_ultimaVencida_continuaBloqueado() = assertEquals(false, LicenseGuard.decide(Check.Unknown, snap(false))?.active)

    // Caso do print (15/12): servidor diz teste ativo, mas a marca antiga de
    // "já usou" escondia o botão — aviso mandava tocar num botão que não existia.
    @Test fun testeAtivoNoServidor_mostraBotaoMesmoComMarcaAntiga() {
        val ativo = Snapshot(true, "trial", "trial", null, false, null, 1L)
        assertTrue(LicenseGuard.trialButtonVisible(ativo, localTrialDenied = true, blocked = false))
        assertFalse(LicenseGuard.trialDeniedNoticeVisible(ativo, localTrialDenied = true))
        assertEquals("Teste grátis ativo: toque em Entrar com teste grátis.", LicenseGuard.manualCheckNotice(ativo))
    }

    @Test fun testeJaUsado_avisoClaroSemBotao() {
        val recusado = Snapshot(false, "expired", "trial", null, true, null, 1L)
        assertFalse(LicenseGuard.trialButtonVisible(recusado, localTrialDenied = false, blocked = false))
        assertTrue(LicenseGuard.trialDeniedNoticeVisible(recusado, localTrialDenied = false))
        assertEquals(
            "Teste grátis já usado neste aparelho. Para continuar, ative um plano.",
            LicenseGuard.manualCheckNotice(recusado),
        )
    }

    @Test fun semRespostaDoServidor_valeMarcaLocalETelaBloqueada() {
        assertFalse(LicenseGuard.trialButtonVisible(null, localTrialDenied = true, blocked = false))
        assertTrue(LicenseGuard.trialDeniedNoticeVisible(null, localTrialDenied = true))
        assertTrue(LicenseGuard.trialButtonVisible(null, localTrialDenied = false, blocked = false))
        assertFalse(LicenseGuard.trialButtonVisible(null, localTrialDenied = false, blocked = true))
    }

    @Test fun lerStatusDoServidor() {
        val s = Snapshot.fromStatus("""{"license":{"type":"expired","plan":"trial","active":false,"expiresAt":"2026-01-01T00:00:00.000Z","trialPending":"ip_limit"}}""", 5L)
        assertEquals(false, s.active); assertEquals("ip_limit", s.pending); assertEquals(5L, s.checkedAt)
        assertEquals(s, Snapshot.fromJson(s.toJson()))
        val life = Snapshot.fromStatus("""{"license":{"type":"premium","plan":"lifetime","active":true,"expiresAt":null}}""", 1L)
        assertEquals(true, life.active); assertNull(life.expiresAt)
    }
}

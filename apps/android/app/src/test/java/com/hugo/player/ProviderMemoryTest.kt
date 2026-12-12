package com.hugo.player

import com.hugo.player.data.AppSettings
import com.hugo.player.data.ProviderMemory
import com.hugo.player.player.StreamTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderMemoryTest {
    private val now = 1_800_000_000_000L

    @Test fun blockCodesAre403And451() {
        assertTrue(ProviderMemory.isBlockCode(403))
        assertTrue(ProviderMemory.isBlockCode(451))
        assertFalse(ProviderMemory.isBlockCode(404))
        assertFalse(ProviderMemory.isBlockCode(429))
        assertFalse(ProviderMemory.isBlockCode(500))
    }

    @Test fun blockLastsSixHoursThenExpires() {
        val until = ProviderMemory.untilFrom(now)
        assertEquals(6 * 3_600_000L, ProviderMemory.BLOCK_TTL_MS)
        assertTrue(ProviderMemory.isActive(until, now))
        assertTrue(ProviderMemory.isActive(until, now + 5 * 3_600_000L))
        assertFalse(ProviderMemory.isActive(until, until))
        assertFalse(ProviderMemory.isActive(until, until + 1))
        // relógio mexido: prazo absurdamente no futuro não bloqueia para sempre
        assertFalse(ProviderMemory.isActive(now + 30L * 24 * 3_600_000L, now))
        assertFalse(ProviderMemory.isActive(0L, now))
    }

    @Test fun hostOfKeepsHostAndPortOnly() {
        assertEquals("provedor.example:8080", ProviderMemory.hostOf("http://Provedor.example:8080/get.php?username=x&password=y"))
        assertEquals("provedor.example", ProviderMemory.hostOf("https://provedor.example/lista.m3u"))
        assertNull(ProviderMemory.hostOf(null))
        assertNull(ProviderMemory.hostOf(""))
        assertNull(ProviderMemory.hostOf("não é url"))
    }

    @Test fun conditionalHeadersFromValidators() {
        assertTrue(ProviderMemory.conditionalHeaders(null).isEmpty())
        assertTrue(ProviderMemory.conditionalHeaders(ProviderMemory.Validators(null, null)).isEmpty())
        assertEquals(
            mapOf("If-None-Match" to "\"abc\""),
            ProviderMemory.conditionalHeaders(ProviderMemory.Validators("\"abc\"", null)),
        )
        assertEquals(
            mapOf("If-None-Match" to "\"abc\"", "If-Modified-Since" to "Wed, 01 Jan 2025 00:00:00 GMT"),
            ProviderMemory.conditionalHeaders(ProviderMemory.Validators("\"abc\"", "Wed, 01 Jan 2025 00:00:00 GMT")),
        )
        assertTrue(ProviderMemory.Validators(" ", "").isEmpty)
    }

    @Test fun singleUserAgentDefaultsToPlayerOne() {
        // sem Configurações carregadas (teste): o UA único é o padrão do player (TiviMate)
        assertEquals(StreamTypes.DEFAULT_USER_AGENT, AppSettings.userAgent)
        assertTrue(AppSettings.userAgent.startsWith("TiviMate/"))
    }
}

package com.hugo.player

import com.hugo.player.data.ListExpiry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

class ListExpiryTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    @Test fun levels() {
        assertEquals(ListExpiry.Level.OK, ListExpiry.describe(now + 30 * day, now)!!.level)
        assertEquals(ListExpiry.Level.SOON, ListExpiry.describe(now + 7 * day, now)!!.level)
        assertEquals(ListExpiry.Level.SOON, ListExpiry.describe(now + 1, now)!!.level)
        assertEquals(ListExpiry.Level.EXPIRED, ListExpiry.describe(now - 1, now)!!.level)
        assertEquals(ListExpiry.Level.UNLIMITED, ListExpiry.describe(-1L, now)!!.level)
        assertNull(ListExpiry.describe(0L, now))
    }

    @Test fun parseIso() {
        assertEquals(1_795_392_000_000L, ListExpiry.parseIso("2026-11-23T00:00:00.000Z"))
        assertEquals(1_795_392_000_000L, ListExpiry.parseIso("2026-11-23T00:00:00Z"))
        assertNull(ListExpiry.parseIso(null))
        assertNull(ListExpiry.parseIso("null"))
    }

    @Test fun parseExpDate() {
        assertEquals(1_795_392_000_000L, ListExpiry.parseExpDate("1795392000"))
        assertEquals(1_795_392_000_000L, ListExpiry.parseExpDate(1795392000))
        assertEquals(1_795_392_000_000L, ListExpiry.parseExpDate(1.795392E9))
        for (v in listOf(null, "", "0", "null", "Ilimitado", 0)) assertNull(ListExpiry.parseExpDate(v))
    }

    // --- borda de fuso horário: a data vem do provedor em UTC, o rótulo tem que ser a data UTC ---
    private val savedTz = TimeZone.getDefault()

    @Before fun useSaoPaulo() { TimeZone.setDefault(TimeZone.getTimeZone("America/Sao_Paulo")) }
    @After fun restoreTz() { TimeZone.setDefault(savedTz) }

    /** 2026-11-23T00:00:00Z = 22/11 21:00 em São Paulo: a data exibida é 23/11, não 22/11. */
    private val utcMidnight = 1_795_392_000_000L

    @Test fun expiryDateShownInUtcNotLocal() {
        val info = ListExpiry.describe(utcMidnight, utcMidnight - 1)!!
        assertEquals(ListExpiry.Level.SOON, info.level)
        assertTrue(info.label, info.label.contains("23/11/2026"))
        assertEquals("vence 23/11", info.shortLabel)
    }

    @Test fun expiredOnExpiryDayShowsUtcDate() {
        val info = ListExpiry.describe(utcMidnight, utcMidnight)!!
        assertEquals(ListExpiry.Level.EXPIRED, info.level)
        assertEquals("Lista vencida em 23/11/2026", info.label)
        assertEquals("vencida 23/11", info.shortLabel)
    }

    @Test fun dayBeforeExpiryIsOneDayLeft() {
        val info = ListExpiry.describe(utcMidnight, utcMidnight - day)!!
        assertEquals(ListExpiry.Level.SOON, info.level)
        assertTrue(info.label, info.label.contains("23/11/2026") && info.label.contains("falta 1 dia"))
    }

    @Test fun sevenDayBoundaryStillSoonInLocalTz() {
        assertEquals(ListExpiry.Level.SOON, ListExpiry.describe(utcMidnight, utcMidnight - 7 * day)!!.level)
        assertEquals(ListExpiry.Level.OK, ListExpiry.describe(utcMidnight, utcMidnight - 7 * day - 1)!!.level)
    }
}

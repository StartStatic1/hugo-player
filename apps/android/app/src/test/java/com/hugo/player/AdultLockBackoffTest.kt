package com.hugo.player

import com.hugo.player.data.AdultLock
import org.junit.Assert.assertEquals
import org.junit.Test

class AdultLockBackoffTest {
    @Test fun quintoErroTrava60s() {
        var fails = 0; var until = 0L
        repeat(4) { val r = AdultLock.step(fails, 1000L, false); fails = r.first; until = r.second }
        assertEquals(4, fails); assertEquals(0L, until)
        val r = AdultLock.step(fails, 1000L, false)
        assertEquals(0, r.first); assertEquals(61_000L, r.second)
    }
    @Test fun acertoZera() = assertEquals(0 to 0L, AdultLock.step(3, 5L, true))
}

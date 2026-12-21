package com.hugo.player

import com.hugo.player.data.CrashLog
import com.hugo.player.data.DeviceMemory
import com.hugo.player.data.epg.LiveEpg
import com.hugo.player.player.HugoPlayerFactory
import com.hugo.player.ui.LIVE_WINDOW_LOW_RAM
import com.hugo.player.ui.LIVE_WINDOW_NORMAL
import com.hugo.player.ui.liveWindowSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryOptimizationTest {
    @Test fun lowRamDetectionCoversBudgetTvsAndPreservesNormalDevices() {
        // TV Philco/Changhong 1.5–2 GB (Android 14): isLowRamDevice=false, totalMem~1.8 GB, memoryClass=192
        assertTrue(DeviceMemory.isLowRam(false, 1_800_000_000L, 192))
        assertTrue(DeviceMemory.isLowRam(false, 2_100_000_000L, 256))
        assertTrue(DeviceMemory.isLowRam(true, 4_000_000_000L, 256))
        assertTrue(DeviceMemory.isLowRam(false, 3_000_000_000L, 192))

        // Celulares e TVs com 3–8 GB de RAM: continuam no modo normal
        assertFalse(DeviceMemory.isLowRam(false, 3_200_000_000L, 256))
        assertFalse(DeviceMemory.isLowRam(false, 6_000_000_000L, 512))
    }

    @Test fun liveWindowAdaptsToRam() {
        assertEquals(LIVE_WINDOW_NORMAL, liveWindowSize(false))
        assertEquals(LIVE_WINDOW_LOW_RAM, liveWindowSize(true))
        assertEquals(5000, liveWindowSize(false))
        assertEquals(300, liveWindowSize(true))
    }

    @Test fun playerBufferAdaptsToLowRamLive() {
        val normal = HugoPlayerFactory.bufferProfile(lowLatencyPreview = false, lowMemoryLive = false)
        assertEquals(15_000, normal.minMs)
        assertEquals(50_000, normal.maxMs)
        assertTrue(normal.targetBytes < 0)

        // ~2 GB: perfil intermediário (mais folga para HD/Full HD)
        val mid = HugoPlayerFactory.bufferProfile(lowLatencyPreview = false, lowMemoryLive = true, veryLowMemoryLive = false)
        assertEquals(10_000, mid.minMs)
        assertEquals(25_000, mid.maxMs)
        assertEquals(34 * 1024 * 1024, mid.targetBytes)
        assertFalse(mid.prioritizeTimeOverSize)

        // muito pouca RAM: continua o buffer mínimo da 0.5.83
        val lowRam = HugoPlayerFactory.bufferProfile(lowLatencyPreview = false, lowMemoryLive = true, veryLowMemoryLive = true)
        assertEquals(6_000, lowRam.minMs)
        assertEquals(15_000, lowRam.maxMs)
        assertEquals(1_500, lowRam.playbackMs)
        assertEquals(3_000, lowRam.rebufferMs)
        assertEquals(20 * 1024 * 1024, lowRam.targetBytes)
        assertFalse(lowRam.prioritizeTimeOverSize)

        val preview = HugoPlayerFactory.bufferProfile(lowLatencyPreview = true, lowMemoryLive = true)
        assertEquals(3_000, preview.minMs)
        assertEquals(8_000, preview.maxMs)
    }

    @Test fun veryLowRamTierOnlyForWeakestDevices() {
        // 1 GB / heap pequeno / marcado como low-RAM pelo Android
        assertTrue(DeviceMemory.isVeryLowRam(false, 1_100_000_000L, 96))
        assertTrue(DeviceMemory.isVeryLowRam(false, 1_500_000_000L, 256))
        assertTrue(DeviceMemory.isVeryLowRam(true, 2_000_000_000L, 256))
        assertTrue(DeviceMemory.isVeryLowRam(false, 2_000_000_000L, 128))
        // ~2 GB (ex.: Philco/Changhong, totalMem ~1.8 GB, memoryClass 192): pouca RAM, mas não "muito pouca"
        assertFalse(DeviceMemory.isVeryLowRam(false, 1_800_000_000L, 192))
        assertTrue(DeviceMemory.isLowRam(false, 1_800_000_000L, 192))
        assertFalse(DeviceMemory.isVeryLowRam(false, 2_100_000_000L, 256))
        assertFalse(DeviceMemory.isVeryLowRam(false, 4_000_000_000L, 256))
    }

    @Test fun epgLimitsAdaptToLowRam() {
        assertEquals(150_000, LiveEpg.maxProgrammes(false))
        assertEquals(20_000, LiveEpg.maxProgrammes(true))
        assertEquals(24, LiveEpg.windowHours(false))
        assertEquals(12, LiveEpg.windowHours(true))
    }

    @Test fun crashExitDetailFormatsAndTruncatesSafely() {
        val basic = CrashLog.formatExitDetail(3, 9, 512 * 1024L, 256 * 1024L, null)
        assertEquals("exitReason=3 status=9 rss=512MB pss=256MB", basic)

        val longDesc = "line1\nline2 " + "x".repeat(300)
        val formatted = CrashLog.formatExitDetail(5, 11, 200 * 1024L, 120 * 1024L, longDesc)
        assertFalse(formatted.contains("\n"))
        assertTrue(formatted.contains("descricao=line1 line2 "))
        assertTrue(formatted.endsWith("…"))
        assertTrue(formatted.length < 300)
    }
}

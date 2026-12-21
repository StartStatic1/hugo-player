package com.hugo.player.data

import android.app.ActivityManager
import android.content.Context

/**
 * Classificação de aparelhos com pouca RAM (ex.: TVs Android de entrada com 1–2 GB).
 * Celulares e TVs com RAM folgada continuam com os limites padrão sem nenhuma alteração.
 */
object DeviceMemory {
    internal const val LOW_RAM_TOTAL_BYTES = 2_300_000_000L // ~2,14 GiB (cobre TVs de 1,5–2 GB)
    internal const val LOW_RAM_MEMORY_CLASS_MB = 192

    /** Aparelhos realmente muito fracos (até ~1,5 GiB ou heap pequeno): mantêm o buffer mínimo. */
    internal const val VERY_LOW_RAM_TOTAL_BYTES = 1_610_612_736L // 1,5 GiB
    internal const val VERY_LOW_RAM_MEMORY_CLASS_MB = 128

    @Volatile private var cachedVeryLow: Boolean? = null

    internal fun isVeryLowRam(isLowRamDevice: Boolean, totalMemBytes: Long, memoryClassMb: Int): Boolean =
        isLowRamDevice ||
            (totalMemBytes in 1..VERY_LOW_RAM_TOTAL_BYTES) ||
            (memoryClassMb in 1..VERY_LOW_RAM_MEMORY_CLASS_MB)

    /** Só faz sentido dentro dos aparelhos de pouca RAM ([isLowRam]). */
    fun isVeryLowRam(context: Context): Boolean {
        cachedVeryLow?.let { return it }
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return isVeryLowRam(am.isLowRamDevice, mi.totalMem, am.memoryClass).also { cachedVeryLow = it }
    }

    @Volatile private var cached: Boolean? = null

    internal fun isLowRam(isLowRamDevice: Boolean, totalMemBytes: Long, memoryClassMb: Int): Boolean =
        isLowRamDevice ||
            (totalMemBytes in 1..LOW_RAM_TOTAL_BYTES) ||
            (memoryClassMb in 1..LOW_RAM_MEMORY_CLASS_MB)

    fun isLowRam(context: Context): Boolean {
        cached?.let { return it }
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return isLowRam(am.isLowRamDevice, mi.totalMem, am.memoryClass).also { cached = it }
    }
}

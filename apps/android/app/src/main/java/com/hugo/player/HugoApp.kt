package com.hugo.player

import android.app.Application
import android.content.ComponentCallbacks2
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import com.hugo.player.data.DeviceMemory
import com.hugo.player.data.epg.LiveEpg

/**
 * Application do Hugo: configura cache de imagens do Coil adaptado à RAM do aparelho
 * e libera caches em memória quando o Android sinaliza pressão de RAM.
 */
class HugoApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader {
        val lowRam = DeviceMemory.isLowRam(this)
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(if (lowRam) 0.10 else 0.25)
                    .build()
            }
            .build()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            runCatching { Coil.imageLoader(this).memoryCache?.clear() }
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            LiveEpg.trimMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }
}

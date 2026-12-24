package com.truegrid.pinwei.tvnative

import android.app.Application
import android.content.Context
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

/**
 * 应用级图片缓存配置（设计书 A6 / 方案 §三 低内存规范）：
 * - 内存缓存按堆上限 15%（1G 盒约 12–20MB、2G 盒约 24–36MB）
 * - 磁盘缓存 200MB 独立 LRU
 * 图片分档（T0/T1/T2）由 PosterCard 按 w342/w500/w780 换档实现，配合此处缓存上限。
 */
class PinweiTvApp : Application(), ImageLoaderFactory {
    companion object {
        /** 1G/低内存盒（memoryClass <= 128MB）：T2 压至 T1 档，避免解码大图 OOM（§9.2） */
        fun isLowMemoryDevice(context: Context): Boolean {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            return (am?.memoryClass ?: 32) <= 128
        }
    }

    override fun newImageLoader(): ImageLoader {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val memoryClassMb = am?.memoryClass ?: 32
        val cacheBytes = (memoryClassMb * 1024 * 1024 * 15 / 100).coerceIn(
            12 * 1024 * 1024,
            36 * 1024 * 1024,
        )
        Log.i("PinweiTvApp", "image mem cache=${cacheBytes / 1024 / 1024}MB (memClass=$memoryClassMb MB)")
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this).maxSizeBytes(cacheBytes).build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("poster_cache"))
                    .maxSizeBytes(200L * 1024 * 1024)
                    .build()
            }
            .build()
    }
}

package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

class GyanPetikaApplication : Application(), ImageLoaderFactory {

  override fun newImageLoader(): ImageLoader =
    ImageLoader.Builder(this)
      .memoryCache {
        MemoryCache.Builder(this)
          .maxSizePercent(0.25)
          .build()
      }
      .diskCache {
        DiskCache.Builder()
          .directory(cacheDir.resolve("coil_image_cache"))
          .maxSizeBytes(48L * 1024L * 1024L)
          .build()
      }
      .respectCacheHeaders(false)
      .allowHardware(true)
      .crossfade(false)
      .build()
}

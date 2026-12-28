package com.startips.xmusic

import android.app.Application
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.network.XmusicHttpClients
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowHardware
import coil3.request.allowRgb565
import java.io.File

class MainApplication : Application(), SingletonImageLoader.Factory {

  override fun onCreate() {
    super.onCreate()
    AppGraph.init(this)
  }

  override fun newImageLoader(context: PlatformContext): ImageLoader {
    return ImageLoader.Builder(context)
      .memoryCache {
        MemoryCache.Builder()
          .maxSizePercent(context, 0.18)
          .build()
      }
      .diskCache {
        DiskCache.Builder()
          .directory(File(context.cacheDir, "image_cache"))
          .maxSizeBytes(64L * 1024L * 1024L)
          .build()
      }
      .allowRgb565(true)
      .allowHardware(true)
      .components {
        add(
          OkHttpNetworkFetcherFactory(
            callFactory = { XmusicHttpClients.artworkClient },
          ),
        )
      }
      .build()
  }
}

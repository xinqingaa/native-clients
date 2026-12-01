package dev.nativeclients.harbor.feature.community

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

@androidx.annotation.OptIn(UnstableApi::class)
internal object RoadshowCache {
    private var cache: SimpleCache? = null

    @Synchronized
    fun get(context: Context): SimpleCache {
        val appContext = context.applicationContext
        return cache ?: SimpleCache(
            File(appContext.cacheDir, "roadshow_media"),
            LeastRecentlyUsedCacheEvictor(50L * 1024 * 1024),
            StandaloneDatabaseProvider(appContext),
        ).also { cache = it }
    }
}

internal const val PREFETCH_BYTES = 512 * 1024L

@androidx.annotation.OptIn(UnstableApi::class)
internal class RoadshowCacheDataSources(context: Context, client: OkHttpClient) {
    private val cache = RoadshowCache.get(context)
    private val prefetchCall = ThreadLocal<PrefetchCall>()
    private val callFactory = Call.Factory { request ->
        client.newCall(request).also { prefetchCall.get()?.attach(it) }
    }
    val factory: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(callFactory))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    suspend fun prefetchPrefix(url: String): Long = withContext(Dispatchers.IO) {
        val spec = DataSpec.Builder().setUri(url).setLength(PREFETCH_BYTES).build()
        val key = factory.cacheKeyFactory.buildCacheKey(spec)
        val cached = cache.getCachedBytes(key, 0, PREFETCH_BYTES)
        if (cached >= PREFETCH_BYTES) return@withContext cached

        suspendCancellableCoroutine { continuation ->
            val writer = CacheWriter(factory.createDataSource(), spec, null, null)
            val request = PrefetchCall()
            continuation.invokeOnCancellation {
                writer.cancel()
                request.cancel()
            }
            if (!continuation.isActive) return@suspendCancellableCoroutine

            // OkHttpDataSource creates its Call on the CacheWriter thread. Cancel that Call
            // as well as the writer so a blocked HTTP read can finish when the window moves.
            prefetchCall.set(request)
            val bytes = try {
                writer.cache()
                cache.getCachedBytes(key, 0, PREFETCH_BYTES)
            } catch (_: IOException) {
                0L
            } finally {
                prefetchCall.remove()
            }
            continuation.resume(bytes)
        }
    }

    private class PrefetchCall {
        private var call: Call? = null
        private var cancelled = false

        @Synchronized
        fun attach(call: Call) {
            if (cancelled) call.cancel() else this.call = call
        }

        @Synchronized
        fun cancel() {
            cancelled = true
            call?.cancel()
        }
    }
}

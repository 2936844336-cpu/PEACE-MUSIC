package com.peace.nativeapp.player

import android.content.Context
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.peace.nativeapp.data.AppSettings
import androidx.media3.database.StandaloneDatabaseProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 音频磁盘缓存 + 相邻曲预热。
 *
 * 目标（v402）：
 * 1) 当前曲真正落盘到 cacheDir/audio_cache —— 用户能在缓存目录看到歌曲缓存文件；
 * 2) 播放当前曲时后台提前下载后 1~2 首的音频数据到同一缓存，切歌命中缓存秒开；
 * 3) 全部失败都要静默降级：缓存是锦上添花，绝不能拖垮播放服务。
 *
 * 缓存 key 直接用完整播放 URL（默认 CacheKeyFactory）。App 侧 urlCache 在一次会话内
 * 对同一首歌保持同一 URL，预热与播放用同一 URL 字符串即可命中；即使签名 URL 变化，
 * 最多是缓存不命中重新下载，不会出错。
 */
object AudioCache {
    private var cache: SimpleCache? = null
    private var cacheFactory: CacheDataSource.Factory? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 正在预热的 URL，避免重复下载 */
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    /** 预热单曲最多下载的字节数（约 6MB，足够秒开一段），0=整首 */
    private const val PRELOAD_BYTES = 6L * 1024 * 1024

    /** 缓存目录（供设置页/诊断显示） */
    @Volatile var cacheDirPath: String = ""

    /**
     * 在 Service 进程初始化缓存。必须在使用播放器的 MediaSourceFactory 之前调用。
     * @return 可直接交给 DefaultMediaSourceFactory 的 DataSource.Factory；失败返回 null（用默认网络源）
     */
    fun init(ctx: Context): CacheDataSource.Factory? {
        if (cacheFactory != null) return cacheFactory
        return try {
            // 播放服务可能先于 MainActivity 创建（通知栏/媒体按钮拉起），此时 AppSettings 未初始化，
            // 会读不到用户设定的缓存上限（默认 1GB）。这里确保设置已加载，同进程重复 init 幂等。
            AppSettings.init(ctx.applicationContext)
            val capMb = AppSettings.audioCacheCapMb
            val dir = File(ctx.cacheDir, "audio_cache")
            if (!dir.exists()) dir.mkdirs()
            cacheDirPath = dir.absolutePath
            val db = StandaloneDatabaseProvider(ctx)
            // 缓存上限实时生效：LRU Evictor 在每次写入 span 时检查占用，
            // 超过上限就把最久未用的旧缓存淘汰掉；0=无限制则用 NoOp 不淘汰。
            val evictor = if (capMb <= 0) NoOpCacheEvictor()
                          else LeastRecentlyUsedCacheEvictor(capMb.toLong() * 1024L * 1024L)
            val c = SimpleCache(dir, evictor, db)
            val upstream = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(20_000)
                .setUserAgent("PEACE-MUSIC/4.0.4")
            val f = CacheDataSource.Factory()
                .setCache(c)
                .setUpstreamDataSourceFactory(upstream)
                // 缓存写失败/网络错误时忽略缓存继续播放，避免卡死
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            cache = c
            cacheFactory = f
            PlaybackDiag.log("CACHE", "init ok dir=${dir.absolutePath} capMb=$capMb evictor=${if (capMb <= 0) "no-op" else "LRU"}")
            f
        } catch (t: Throwable) {
            PlaybackDiag.log("CACHE", "init failed: ${t.message}")
            null
        }
    }

    /**
     * 后台预热一个播放 URL（把前 PRELOAD_BYTES 写进缓存）。
     * 用 CacheDataSource.open + read 触发写入，格式与播放器读取完全一致。
     */
    fun preload(url: String) {
        if (url.isBlank()) return
        val f = cacheFactory ?: return           // 缓存未启用，跳过
        if (!inFlight.add(url)) return           // 正在预热，跳过
        scope.launch {
            var ds: CacheDataSource? = null
            try {
                // 不设 setKey：用默认 CacheKeyFactory（cache key = uri 字符串），
                // 与 ExoPlayer 播放时的 key 完全一致，确保预热数据能被命中。
                val spec = DataSpec.Builder()
                    .setUri(url)
                    .setPosition(0L)
                    .setLength(PRELOAD_BYTES)
                    .build()
                val dataSource = f.createDataSource()
                ds = dataSource
                dataSource.open(spec)
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (total < PRELOAD_BYTES) {
                    val n = dataSource.read(buf, 0, buf.size)
                    if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) break
                    if (n <= 0) break
                    total += n
                }
                PlaybackDiag.log("CACHE", "preload ok bytes=$total url=${url.take(60)}")
            } catch (t: Throwable) {
                PlaybackDiag.log("CACHE", "preload fail: ${t.message}")
            } finally {
                try { ds?.close() } catch (_: Throwable) {}
                inFlight.remove(url)
            }
        }
    }

    /** 当前缓存占用字节数（诊断用） */
    fun cacheSizeBytes(): Long = try { cache?.cacheSpace ?: 0L } catch (_: Throwable) { 0L }
}

package com.peace.nativeapp.data

import android.content.Context
import java.io.File
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 应用存储用量统计与缓存清理中枢（设置 > 数据与储存）——对齐 Sonify 的 AppStorage。
 *
 * 全部数据来自本 App 真实落盘的目录，进入页面/下拉刷新时实时重新扫描，不缓存旧值、不编造：
 * - 缓存 = cacheDir（Android 系统"存储"里计入的缓存主体）+ filesDir 下自有缓存目录
 *          （local_cover 封面、lx-selftest 音源临时）+ 歌词 SharedPreferences；
 * - 用户数据 = dataDir 去掉缓存后的部分（账号、设置、歌单 MMKV、音源插件等真正数据）；
 * - 应用大小 = APK 自身（sourceDir）。
 *
 * 缓存四类（歌词/音频/图片/其它）之和严格等于缓存总量：
 * - 图片 = coil 磁盘缓存 + filesDir/local_cover 封面；
 * - 歌词 = lyric_cache_v3.xml；
 * - 其它 = cacheDir/apk + lx-selftest + crash.log 等非媒体残余；
 * - 音频 = 缓存总量 - 图片 - 歌词 - 其它（真实剩余，主要是听歌流缓存），不为 0 写死。
 */
object AppStorage {

    data class Usage(val appBytes: Long, val dataBytes: Long, val cacheBytes: Long) {
        val totalBytes: Long get() = appBytes + dataBytes + cacheBytes
    }

    /** 缓存分类（设置 > 数据与储存的"缓存"分区）。 */
    enum class Category { AUDIO, LYRIC, IMAGE, OTHER }

    private const val LYRIC_SP = "lyric_cache_v3"

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        return runCatching { dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
            .getOrDefault(0L)
    }

    private fun spBytes(ctx: Context, name: String): Long =
        runCatching { File(ctx.dataDir, "shared_prefs/$name.xml").length() }.getOrDefault(0L)

    /** 图片缓存 = coil 磁盘缓存 + 本地封面目录。 */
    private fun imageBytes(ctx: Context): Long {
        val coil = runCatching { coil.ImageLoader(ctx).diskCache?.size ?: 0L }.getOrDefault(0L)
        return coil + dirSize(File(ctx.filesDir, "local_cover"))
    }

    /** 其它缓存 = APK 下载 + 音源自测 + 崩溃日志等非媒体残余。 */
    private fun otherBytes(ctx: Context): Long {
        val apk = dirSize(File(ctx.cacheDir, "apk"))
        val selftest = dirSize(File(ctx.filesDir, "lx-selftest"))
        val crash = runCatching { File(ctx.cacheDir, "crash.log").length() }.getOrDefault(0L)
        return apk + selftest + crash
    }

    /** 缓存总字节 = cacheDir + 自有缓存目录 + 歌词 SP（实时扫描）。 */
    fun cacheBytes(context: Context): Long {
        var sum = dirSize(context.cacheDir)
        sum += dirSize(File(context.filesDir, "local_cover"))
        sum += dirSize(File(context.filesDir, "lx-selftest"))
        sum += spBytes(context, LYRIC_SP)
        return sum
    }

    fun usage(context: Context): Usage {
        val cache = cacheBytes(context)
        val data = (dirSize(context.dataDir) - cache).coerceAtLeast(0L)
        val app = runCatching { File(context.applicationInfo.sourceDir).length() }.getOrDefault(0L)
        return Usage(app, data, cache)
    }

    /** 某一类缓存的真实字节数（实时）。音频 = 总量 - 其它三类，承接真实听歌缓存。 */
    fun categoryBytes(context: Context, category: Category): Long = when (category) {
        Category.LYRIC -> spBytes(context, LYRIC_SP)
        Category.IMAGE -> imageBytes(context)
        Category.OTHER -> otherBytes(context)
        Category.AUDIO -> {
            val remain = cacheBytes(context) -
                spBytes(context, LYRIC_SP) - imageBytes(context) - otherBytes(context)
            remain.coerceAtLeast(0L)
        }
    }

    /**
     * 按二进制 1024 进制格式化（与缓存上限 MB/GB 换算同口径，1 GB = 1024 MB），
     * 避免 Android Formatter 的十进制 1000 进制导致数字对不上。1:1 Sonify。
     */
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1024L) return "$safe B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = safe / 1024.0
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        val roundedTenths = (value * 10.0).roundToLong()
        if (roundedTenths >= 10240L && unitIndex < units.lastIndex) {
            value = roundedTenths / 10240.0
            unitIndex++
        }
        val unit = units[unitIndex]
        val tenths = (value * 10.0).roundToLong()
        val showInteger = tenths % 10L == 0L || (unitIndex <= 1 && tenths >= 1000L)
        return if (showInteger) {
            "${(tenths + 5L) / 10L} $unit"
        } else {
            String.format(Locale.US, "%.1f %s", tenths / 10.0, unit)
        }
    }

    fun format(context: Context, bytes: Long): String = formatBytes(bytes)

    /** 清空某一类缓存。 */
    fun clearCategory(context: Context, category: Category) {
        when (category) {
            Category.AUDIO -> runCatching {
                // 清 cacheDir 下的听歌缓存主干，保留 apk（交给 OTHER）
                context.cacheDir?.listFiles()?.forEach { file ->
                    if (file.name != "apk" && file.name != "crash.log") file.deleteRecursively()
                }
            }
            Category.LYRIC -> runCatching {
                context.getSharedPreferences(LYRIC_SP, Context.MODE_PRIVATE).edit().clear().apply()
            }
            Category.IMAGE -> runCatching {
                File(context.filesDir, "local_cover").listFiles()?.forEach { it.deleteRecursively() }
                coil.ImageLoader(context).let { il ->
                    il.memoryCache?.clear()
                    il.diskCache?.clear()
                }
            }
            Category.OTHER -> runCatching {
                File(context.cacheDir, "apk").deleteRecursively()
                File(context.filesDir, "lx-selftest").deleteRecursively()
                File(context.cacheDir, "crash.log").delete()
            }
        }
    }

    /** 清空全部缓存。不触碰设置、账号、歌单、音源插件等真正数据。 */
    fun clearCaches(context: Context) {
        Category.values().forEach { clearCategory(context, it) }
    }

    // ===== 缓存上限（与 SP 页面同口径，MB；末尾 0=无限制）=====

    const val CACHE_CAP_UNLIMITED_MB = 0

    fun isUnlimitedCapMb(rawMb: Int): Boolean = rawMb <= CACHE_CAP_UNLIMITED_MB

    /**
     * 启动时执行缓存上限（对齐 SP「下次启动 App 生效」）：
     * 按文件最后修改时间 LRU 淘汰旧缓存，把缓存压到用户设定上限内。
     * 上限 <= 0（无限制）则对应分类不动。全部在 IO 线程调用。
     */
    fun enforceCaps(context: Context) {
        val audioCapMb = AppSettings.audioCacheCapMb
        val imageCapMb = AppSettings.imageCacheCapMb

        // 图片缓存 = coil 磁盘缓存 + 本地封面：合并按 LRU 淘汰
        if (!isUnlimitedCapMb(imageCapMb)) {
            val dirs = listOf(
                File(context.cacheDir, "image_cache"),
                File(context.filesDir, "local_cover"),
            )
            trimDirsToCap(dirs, imageCapMb.toLong() * 1024L * 1024L)
        }

        // 音频缓存 = cacheDir 里的听歌缓存主干（排除 apk/apk 安装包）
        if (!isUnlimitedCapMb(audioCapMb)) {
            val other = listOf(
                File(context.cacheDir, "apk"),
                File(context.cacheDir, "image_cache"),
                File(context.filesDir, "local_cover"),
            ).map { it.absolutePath }.toSet()
            val audioDirs = (context.cacheDir?.listFiles() ?: emptyArray())
                .filter { it.isDirectory && it.absolutePath !in other }
            trimDirsToCap(audioDirs, audioCapMb.toLong() * 1024L * 1024L)
        }
    }

    /** 把 [dirs] 下所有文件按最后修改时间升序（旧的在前）淘汰，直到总量 <= capBytes。 */
    private fun trimDirsToCap(dirs: List<File>, capBytes: Long) {
        if (capBytes <= 0L) return
        val files = dirs.asSequence()
            .filter { it.exists() }
            .flatMap { it.walkTopDown() }
            .filter { it.isFile }
            .sortedBy { it.lastModified() }
            .toList()
        var total = files.sumOf { it.length() }
        if (total <= capBytes) return
        for (file in files) {
            if (total <= capBytes) break
            val size = file.length()
            if (file.delete()) total -= size
        }
    }
}

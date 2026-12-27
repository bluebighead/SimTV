package com.simtv.app.data

import android.content.Context
import android.net.Uri
import com.simtv.app.Const
import com.simtv.app.model.Channel
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

class ChannelRepository(context: Context) {

    // 只持有 Application Context，避免后台线程（刷新/竞速）意外泄漏 Activity
    private val context: Context = context.applicationContext

    data class Source(
        val id: String,
        val name: String,
        val url: String,
        val builtIn: Boolean
    )

    private val prefs = context.getSharedPreferences("simtv", Context.MODE_PRIVATE)

    fun builtInSources(): List<Source> = BUILT_IN

    fun customSources(): List<Source> {
        val raw = prefs.getString(KEY_CUSTOM_SOURCES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Source(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    url = o.getString("url"),
                    builtIn = false
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun allSources(): List<Source> = builtInSources() + customSources()

    fun addCustomSource(name: String, url: String): Source {
        val list = customSources().toMutableList()
        val existing = list.firstOrNull { it.url == url }
        if (existing != null) return existing
        val source = Source(
            id = "custom_" + System.currentTimeMillis().toString(36),
            name = name,
            url = url,
            builtIn = false
        )
        list.add(source)
        saveCustomSources(list)
        return source
    }

    fun removeCustomSource(id: String) {
        val list = customSources().filter { it.id != id }
        saveCustomSources(list)
    }

    private fun saveCustomSources(list: List<Source>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("url", s.url)
            })
        }
        prefs.edit().putString(KEY_CUSTOM_SOURCES, arr.toString()).apply()
    }

    var currentSourceId: String
        get() = prefs.getString(KEY_CURRENT_SOURCE, null) ?: BUILT_IN[0].id
        set(value) {
            prefs.edit().putString(KEY_CURRENT_SOURCE, value).apply()
        }

    fun currentSource(): Source = allSources().firstOrNull { it.id == currentSourceId } ?: BUILT_IN[0]

    var lastChannelKey: String?
        get() = prefs.getString(KEY_LAST_CHANNEL, null)
        set(value) {
            prefs.edit().putString(KEY_LAST_CHANNEL, value).apply()
        }

    /** 用户选择的清晰度档位（720 / 1080 / 2160），非法值回退到 1080p。 */
    var quality: Int
        get() = prefs.getInt(KEY_QUALITY, Quality.Q1080)
            .let { if (it in Quality.SELECTABLE) it else Quality.Q1080 }
        set(value) {
            prefs.edit().putInt(KEY_QUALITY, if (value in Quality.SELECTABLE) value else Quality.Q1080).apply()
        }

    // ---------- 频道缓存 ----------

    private fun cacheFile(sourceId: String): File {
        val safe = sourceId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(context.filesDir, "channels_$safe.json")
    }

    fun loadCache(sourceId: String): List<Channel>? {
        val file = cacheFile(sourceId)
        if (!file.exists()) return null
        return try {
            parseChannelsText(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    /** 内置的频道快照：首次启动（还没有缓存）时先用它立即出画面，再后台刷新。 */
    fun loadSeedCache(): List<Channel>? {
        return try {
            val text = readAssetText(ASSET_SEED_CHANNELS) ?: return null
            parseChannelsText(text)
        } catch (e: Exception) {
            null
        }
    }

    private fun parseChannelsText(text: String): List<Channel>? {
        return try {
            val root = JSONObject(text)
            val arr = root.getJSONArray("channels")
            val list = ArrayList<Channel>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val ua = o.getJSONArray("urls")
                val urls = (0 until ua.length()).map { ua.getString(it) }
                if (urls.isEmpty()) continue
                val qa = o.optJSONArray("qualities")
                val qualities = urls.indices.map { i ->
                    val saved = qa?.optInt(i, Quality.UNKNOWN) ?: Quality.UNKNOWN
                    if (saved != Quality.UNKNOWN) saved else Quality.fromUrl(urls[i])
                }
                list.add(
                    Channel(
                        number = o.getInt("number"),
                        name = o.getString("name"),
                        group = o.getString("group"),
                        urls = urls,
                        logo = o.optString("logo").takeIf { it.isNotEmpty() },
                        qualities = qualities
                    )
                )
            }
            val kept = list.mapNotNull { c ->
                M3uParser.resolveGroup(c.name, c.group)?.let { g -> c.copy(group = g) }
            }
            kept.sortedWith(compareBy({ M3uParser.GROUP_ORDER.indexOf(it.group) }, { it.number }))
                .mapIndexed { i, c -> c.copy(number = i + 1) }
        } catch (e: Exception) {
            null
        }
    }

    fun saveCache(sourceId: String, channels: List<Channel>) {
        try {
            val arr = JSONArray()
            for (c in channels) {
                arr.put(JSONObject().apply {
                    put("number", c.number)
                    put("name", c.name)
                    put("group", c.group)
                    put("urls", JSONArray(c.urls))
                    put("qualities", JSONArray(c.urls.indices.map { c.qualityAt(it) }))
                    c.logo?.let { put("logo", it) }
                })
            }
            val root = JSONObject()
                .put("savedAt", System.currentTimeMillis())
                .put("channels", arr)
            writeAtomically(cacheFile(sourceId), root.toString())
        } catch (_: Exception) {
        }
    }

    /** 先写临时文件再重命名，避免进程被杀或并发刷写时留下半截缓存。 */
    private fun writeAtomically(file: File, text: String) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    // ---------- 网络 / 本地文件读取 ----------

    /**
     * 读取直播源文本。精选源只保留央视与卫视，由"内置验证线路 + 每日自动更新的央视/卫视列表"组成，
     * 不再依赖第三方综合源里大面积失效的旧线路。
     * 内置资产立即可用；每日列表多镜像并发竞速并缓存 12 小时，失败时回退旧缓存。
     */
    fun fetchSourceText(source: Source): String {
        if (source.id != "gitee_gx") return fetchText(source.url)
        val cctvFuture = ioPool.submit(Callable {
            try {
                loadDailyList(DAILY_CCTV_CACHE, DAILY_CCTV_URLS)
            } catch (_: Exception) {
                null
            }
        })
        val satFuture = ioPool.submit(Callable {
            try {
                loadDailyList(DAILY_SAT_CACHE, DAILY_SAT_URLS)
            } catch (_: Exception) {
                null
            }
        })
        val parts = ArrayList<String>()
        readAssetText(ASSET_CCTV_PRIORITY)?.takeIf { it.contains("#EXTINF", ignoreCase = true) }
            ?.let { parts.add(rewriteCctvNames(it)) }
        readAssetText(ASSET_SATELLITE_PRIORITY)?.takeIf { it.contains("#EXTINF", ignoreCase = true) }
            ?.let { parts.add(it) }
        val deadline = System.currentTimeMillis() + DAILY_WAIT_MS
        waitDaily(cctvFuture, deadline)?.let { parts.add(rewriteCctvNames(it)) }
        waitDaily(satFuture, deadline)?.let { parts.add(it) }
        return parts.joinToString("\n")
    }

    private fun waitDaily(future: Future<String?>, deadline: Long): String? {
        val left = deadline - System.currentTimeMillis()
        if (left <= 0) {
            future.cancel(true)
            return null
        }
        return try {
            future.get(left, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            future.cancel(true)
            null
        }
    }

    private fun readValidList(file: File): String? = try {
        file.takeIf { it.isFile }?.readText(Charsets.UTF_8)
            ?.takeIf { it.contains("#EXTINF", ignoreCase = true) }
    } catch (_: Exception) {
        null
    }

    private fun loadDailyList(cacheName: String, urls: List<String>): String? {
        val file = File(context.filesDir, cacheName)
        if (file.isFile && System.currentTimeMillis() - file.lastModified() in 0 until DAILY_CACHE_TTL_MS) {
            readValidList(file)?.let { return it }
        }
        val fresh = raceMirrors(urls)
        if (fresh != null) {
            writeAtomically(file, fresh)
            return fresh
        }
        // 所有镜像都失败时退回旧缓存，保证刷新不卡住
        return readValidList(file)
    }

    /** 多个镜像同时请求，谁先返回有效列表用谁，避免被慢镜像拖住。 */
    private fun raceMirrors(urls: List<String>): String? {
        val pool = Executors.newFixedThreadPool(urls.size) { r ->
            Thread(r, "simtv-mirror").apply { isDaemon = true }
        }
        return try {
            val ec = ExecutorCompletionService<String?>(pool)
            for (url in urls) {
                ec.submit(Callable {
                    try {
                        fetchText(url, MIRROR_CONNECT_TIMEOUT_MS, MIRROR_READ_TIMEOUT_MS)
                            .takeIf { it.contains("#EXTINF", ignoreCase = true) }
                    } catch (_: Exception) {
                        null
                    }
                })
            }
            val deadline = System.currentTimeMillis() + MIRROR_RACE_DEADLINE_MS
            var pending = urls.size
            while (pending > 0) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) break
                val f = ec.poll(left, TimeUnit.MILLISECONDS) ?: break
                pending--
                val text = try {
                    f.get()
                } catch (_: Exception) {
                    null
                }
                if (text != null) return text
            }
            null
        } finally {
            pool.shutdownNow()
        }
    }

    private fun readAssetText(name: String): String? = try {
        context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (_: Exception) {
        null
    }

    private val cctvGenericName = Regex("""^CCTV[\s\-_]?(\d+)(\+|K)?$""", RegexOption.IGNORE_CASE)

    private fun rewriteCctvNames(text: String): String =
        text.lineSequence().joinToString("\n") { line ->
            if (!line.startsWith("#EXTINF", ignoreCase = true)) return@joinToString line
            val sep = line.lastIndexOf(',')
            if (sep <= 0) return@joinToString line
            val rawName = line.substring(sep + 1)
            val canonical = canonicalCctvName(rawName) ?: return@joinToString line
            line.substring(0, sep + 1) + canonical + preservedQualitySuffix(rawName)
        }

    /** 规范化频道名时保留原有的清晰度后缀，如 "(1080p)" / " HD"，供清晰度匹配使用。 */
    private fun preservedQualitySuffix(rawName: String): String {
        val trimmed = rawName.trim()
        val cleaned = M3uParser.cleanName(trimmed)
        return if (cleaned.isNotEmpty() && trimmed.startsWith(cleaned)) {
            trimmed.removePrefix(cleaned)
        } else {
            ""
        }
    }

    private fun canonicalCctvName(rawName: String): String? {
        val m = cctvGenericName.matchEntire(M3uParser.cleanName(rawName)) ?: return null
        val num = m.groupValues[1].toIntOrNull() ?: return null
        val suffix = m.groupValues[2].uppercase()
        if (suffix == "K") return "CCTV-${num}K"
        val label = when {
            suffix == "+" && num == 5 -> CCTV_PLUS_LABEL
            suffix.isEmpty() -> CCTV_LABELS[num]
            else -> null
        }
        return if (label != null) "CCTV-$num$suffix $label" else null
    }

    private class SourceTooLargeException : IOException("文件过大，不像是有效的直播源列表")

    private fun readLimited(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw SourceTooLargeException()
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun fetchText(
        url: String,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS
    ): String {
        if (url.startsWith("content://")) {
            val bytes = try {
                context.contentResolver.openInputStream(Uri.parse(url))?.use {
                    readLimited(it, MAX_SOURCE_BYTES)
                }
            } catch (e: SourceTooLargeException) {
                throw IOException(e.message ?: "文件过大")
            } catch (e: Exception) {
                null
            }
            if (bytes == null) throw IOException("无法读取本地文件")
            return decodeText(bytes)
        }

        var current = url
        var redirects = 0
        while (redirects <= 5) {
            val conn: HttpURLConnection = try {
                (URL(current).openConnection() as? HttpURLConnection) ?: throw IOException("不支持的直播源地址")
            } catch (e: MalformedURLException) {
                throw IOException("直播源地址格式不正确")
            }
            var location: String? = null
            try {
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", Const.USER_AGENT)
                conn.setRequestProperty("Accept", "*/*")
                conn.setRequestProperty("Accept-Encoding", "gzip")
                val code = requestCode(conn)
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    location = conn.getHeaderField("Location") ?: throw IOException("服务器返回 HTTP $code")
                } else if (code !in 200..299) {
                    throw IOException("服务器返回 HTTP $code")
                } else {
                    val gzip = conn.contentEncoding?.contains("gzip", ignoreCase = true) == true
                    val raw = readBody(conn, gzip)
                    return decodeText(raw)
                }
            } finally {
                conn.disconnect()
            }
            current = try {
                URL(URL(current), location ?: "").toString()
            } catch (e: MalformedURLException) {
                throw IOException("重定向地址无效")
            }
            redirects++
        }
        throw IOException("重定向次数过多")
    }

    private fun requestCode(conn: HttpURLConnection): Int {
        return try {
            conn.responseCode
        } catch (e: SocketTimeoutException) {
            throw IOException("连接超时")
        } catch (e: UnknownHostException) {
            throw IOException("无法解析域名")
        } catch (e: IOException) {
            throw IOException("网络连接失败")
        }
    }

    private fun readBody(conn: HttpURLConnection, gzip: Boolean): ByteArray {
        return try {
            conn.inputStream.use { input ->
                if (gzip) GZIPInputStream(input).use { readLimited(it, MAX_SOURCE_BYTES) }
                else readLimited(input, MAX_SOURCE_BYTES)
            }
        } catch (e: SourceTooLargeException) {
            throw IOException(e.message ?: "直播源过大")
        } catch (e: SocketTimeoutException) {
            throw IOException("读取超时")
        } catch (e: IOException) {
            throw IOException("读取直播源失败")
        }
    }

    private fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, Charset.forName("GB18030"))
        }
    }

    companion object {
        private const val KEY_CUSTOM_SOURCES = "custom_sources"
        private const val KEY_CURRENT_SOURCE = "current_source"
        private const val KEY_LAST_CHANNEL = "last_channel"
        private const val KEY_QUALITY = "quality"

        private const val ASSET_CCTV_PRIORITY = "cctv_priority.m3u"
        private const val ASSET_SATELLITE_PRIORITY = "satellite_priority.m3u"
        private const val ASSET_SEED_CHANNELS = "channels_seed.json"

        private const val DAILY_CCTV_CACHE = "cctv_daily.m3u8"
        private const val DAILY_SAT_CACHE = "province_daily.m3u8"

        // 直播源列表上限 5MB：防止用户误填视频流/超大文件地址时无限读取导致 OOM
        private const val MAX_SOURCE_BYTES = 5 * 1024 * 1024

        private const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000
        private const val DEFAULT_READ_TIMEOUT_MS = 20_000
        private const val MIRROR_CONNECT_TIMEOUT_MS = 4_000
        private const val MIRROR_READ_TIMEOUT_MS = 8_000
        private const val MIRROR_RACE_DEADLINE_MS = 6_000L
        private const val DAILY_WAIT_MS = 6_500L
        private const val DAILY_CACHE_TTL_MS = 12 * 60 * 60 * 1000L

        private val ioPool: ExecutorService = Executors.newCachedThreadPool { r ->
            Thread(r, "simtv-io").apply { isDaemon = true }
        }

        private val DAILY_CCTV_URLS = listOf(
            "https://cdn.jsdelivr.net/gh/best-fan/iptv-sources@main/cn_cctv.m3u8",
            "https://gh-proxy.org/raw.githubusercontent.com/best-fan/iptv-sources/main/cn_cctv.m3u8",
            "https://ghproxy.net/https://raw.githubusercontent.com/best-fan/iptv-sources/main/cn_cctv.m3u8"
        )
        private val DAILY_SAT_URLS = listOf(
            "https://cdn.jsdelivr.net/gh/best-fan/iptv-sources@main/cn_province.m3u8",
            "https://gh-proxy.org/raw.githubusercontent.com/best-fan/iptv-sources/main/cn_province.m3u8",
            "https://ghproxy.net/https://raw.githubusercontent.com/best-fan/iptv-sources/main/cn_province.m3u8"
        )

        private val CCTV_LABELS = mapOf(
            1 to "综合", 2 to "财经", 3 to "综艺", 4 to "中文国际", 5 to "体育",
            6 to "电影", 7 to "国防军事", 8 to "电视剧", 9 to "纪录", 10 to "科教",
            11 to "戏曲", 12 to "社会与法", 13 to "新闻", 14 to "少儿", 15 to "音乐",
            16 to "奥林匹克", 17 to "农业农村"
        )
        private const val CCTV_PLUS_LABEL = "体育赛事"

        val BUILT_IN = listOf(
            Source(
                id = "gitee_gx",
                name = "精选源（央视 · 卫视）",
                url = "https://gitee.com/boydqz/iptv-source/raw/master/iptv.m3u8",
                builtIn = true
            ),
            Source(
                id = "iptv_org_cn",
                name = "IPTV-org 中国频道",
                url = "https://iptv-org.github.io/iptv/countries/cn.m3u",
                builtIn = true
            ),
            Source(
                id = "gitee_cn",
                name = "Gitee 综合源（含国际频道）",
                url = "https://gitee.com/boydqz/iptv-source/raw/master/cn.m3u",
                builtIn = true
            )
        )
    }
}

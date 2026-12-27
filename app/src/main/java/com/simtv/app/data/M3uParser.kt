package com.simtv.app.data

import com.simtv.app.model.Channel

/**
 * 解析 M3U / M3U8 直播源（纯 Kotlin，可在 JVM 单测中运行）。
 * 规则：
 *  - 仅保留 央视 / 卫视 两类频道，其他（广西、地方台等）直接忽略；
 *  - 同名频道（忽略清晰度后缀）自动合并，多个地址作为备用线路；
 *  - 每条线路附带清晰度线索（来自名称标签、分辨率属性或地址路径），供清晰度选项匹配；
 *  - 央视按 CCTV 序号排序，卫视保持播放列表顺序；
 *  - 自动分配 1..N 的频道号。
 */
object M3uParser {
    const val GROUP_CCTV = "央视"
    const val GROUP_SAT = "卫视"
    val GROUP_ORDER = listOf(GROUP_CCTV, GROUP_SAT)

    private const val MAX_CHANNELS = 1500
    private const val MAX_URLS_PER_CHANNEL = 8

    private val ATTR_REGEX = Regex("""([A-Za-z0-9_-]+)="([^"]*)"""")
    private val TRAILING_TAG_REGEX = Regex("""\s*[(\[][^)\]]*[)\]]\s*$""")
    private val TRAILING_QUALITY_REGEX =
        Regex("""[\s\-_]+(HD|FHD|UHD|SD|高清|超清|标清|蓝光|流畅)$""", RegexOption.IGNORE_CASE)
    private val KEY_QUALITY_REGEX =
        Regex("""(HD|FHD|UHD|SD|高清|超清|标清|蓝光|流畅)""", RegexOption.IGNORE_CASE)
    private val KEY_SEPARATOR_REGEX = Regex("""[\s\-_·]+""")
    private val CCTV_REGEX = Regex("""CCTV[\s\-_]?(\d+)(\+|K)?""", RegexOption.IGNORE_CASE)

    private class UrlItem(val url: String, val quality: Int)

    private class Entry(
        val name: String,
        val rawGroup: String,
        val logo: String?,
        val urls: MutableList<UrlItem>,
        val order: Int
    )

    fun parse(text: String): List<Channel> {
        val entries = LinkedHashMap<String, Entry>()
        var pendingName: String? = null
        var pendingGroup = ""
        var pendingLogo: String? = null
        var pendingQuality = Quality.UNKNOWN
        var order = 0

        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("\uFEFF").trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                val sep = findAttrSeparator(line)
                if (sep < 0) {
                    pendingName = null
                    pendingQuality = Quality.UNKNOWN
                    continue
                }
                val attrPart = line.substring(0, sep)
                val rawName = line.substring(sep + 1).trim()
                if (rawName.isEmpty() || rawName.contains("geo-blocked", ignoreCase = true)) {
                    pendingName = null
                    pendingQuality = Quality.UNKNOWN
                    continue
                }
                val attrs = HashMap<String, String>()
                for (m in ATTR_REGEX.findAll(attrPart)) {
                    attrs[m.groupValues[1].lowercase()] = m.groupValues[2]
                }
                val cleaned = cleanName(rawName)
                if (cleaned.isEmpty()) {
                    pendingName = null
                    pendingQuality = Quality.UNKNOWN
                    continue
                }
                pendingName = cleaned
                pendingGroup = attrs["group-title"] ?: ""
                pendingLogo = attrs["tvg-logo"]?.takeIf { it.isNotBlank() }
                val resAttr = attrs["resolution"] ?: attrs["tvg-resolution"]
                pendingQuality = Quality.fromText(resAttr).takeIf { it != Quality.UNKNOWN }
                    ?: Quality.fromText(rawName)
            } else if (line.startsWith("#")) {
                // #EXTM3U / #EXTVLCOPT / #KODIPROP / #EXTGRP 等指令行，跳过
                continue
            } else {
                val name = pendingName ?: continue
                pendingName = null
                val lineQuality = pendingQuality
                pendingQuality = Quality.UNKNOWN
                val urls = splitUrls(line)
                if (urls.isEmpty()) continue
                val items = urls.map { u ->
                    UrlItem(u, lineQuality.takeIf { it != Quality.UNKNOWN } ?: Quality.fromUrl(u))
                }
                val key = normalizeKey(name)
                val existing = entries[key]
                if (existing != null) {
                    for (item in items) {
                        val same = existing.urls.indexOfFirst { it.url == item.url }
                        if (same >= 0) {
                            // 同一地址重复出现时，用更明确的清晰度线索补全先前缺失的标签
                            if (existing.urls[same].quality == Quality.UNKNOWN &&
                                item.quality != Quality.UNKNOWN
                            ) {
                                existing.urls[same] = item
                            }
                        } else if (existing.urls.size < MAX_URLS_PER_CHANNEL) {
                            existing.urls.add(item)
                        }
                    }
                } else {
                    entries[key] = Entry(
                        name,
                        pendingGroup,
                        pendingLogo,
                        items.take(MAX_URLS_PER_CHANNEL).toMutableList(),
                        order++
                    )
                }
            }
        }
        if (entries.isEmpty()) return emptyList()

        val byGroup = HashMap<String, MutableList<Entry>>()
        for (e in entries.values) {
            val group = resolveGroup(e.name, e.rawGroup) ?: continue
            byGroup.getOrPut(group) { mutableListOf() }.add(e)
        }
        byGroup[GROUP_CCTV]?.sortWith(compareBy({ cctvSortKey(it.name, it.order) }, { it.order }))

        val result = ArrayList<Channel>()
        for (g in GROUP_ORDER) {
            val list = byGroup[g] ?: continue
            for (e in list) {
                if (result.size >= MAX_CHANNELS) break
                result.add(
                    Channel(
                        number = result.size + 1,
                        name = e.name,
                        group = g,
                        urls = e.urls.map { it.url },
                        logo = e.logo,
                        qualities = e.urls.map { it.quality }
                    )
                )
            }
        }
        return result
    }

    fun cleanName(raw: String): String {
        var s = raw.trim()
        while (true) {
            val n = s.replace(TRAILING_TAG_REGEX, "").replace(TRAILING_QUALITY_REGEX, "").trim()
            if (n == s) break
            s = n
        }
        return s
    }

    fun normalizeKey(name: String): String {
        val cleaned = cleanName(name)
        cctvCanonicalKey(cleaned)?.let { return it }
        return cleaned.lowercase()
            .replace(KEY_QUALITY_REGEX, "")
            .replace(KEY_SEPARATOR_REGEX, "")
    }

    // CCTV1 / CCTV-1 (720p) / CCTV-1 综合 视为同一频道
    private fun cctvCanonicalKey(name: String): String? {
        if (!name.contains("cctv", ignoreCase = true)) return null
        val m = CCTV_REGEX.find(name) ?: return null
        val num = m.groupValues[1].toIntOrNull() ?: return null
        val suffix = m.groupValues[2].uppercase()
        return "cctv$num$suffix"
    }

    /** 返回频道所属分组，非央视/卫视返回 null（会被丢弃）。 */
    fun resolveGroup(name: String, rawGroup: String): String? {
        val n = name.replace(" ", "").lowercase()
        val g = rawGroup.replace(" ", "")
        if (n.contains("cctv") || g.contains("央视")) return GROUP_CCTV
        if (n.contains("卫视") || g.contains("卫视")) return GROUP_SAT
        return null
    }

    private fun cctvSortKey(name: String, fallbackIndex: Int): Double {
        val m = CCTV_REGEX.find(name) ?: return 1000.0 + fallbackIndex
        val num = m.groupValues[1].toIntOrNull() ?: return 1000.0 + fallbackIndex
        return when (m.groupValues[2]) {
            "+" -> num + 0.5
            "K" -> 100.0 + num
            else -> num.toDouble()
        }
    }

    private fun findAttrSeparator(line: String): Int {
        var inQuotes = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '"') {
                inQuotes = !inQuotes
            } else if (c == ',' && !inQuotes) {
                return i
            }
        }
        return -1
    }

    private fun splitUrls(line: String): List<String> {
        return line.split('#')
            .map { it.trim() }
            .filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            .distinct()
    }
}

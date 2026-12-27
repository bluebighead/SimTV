package com.simtv.app.data

import com.simtv.app.model.Channel
import kotlin.math.abs

/**
 * 清晰度档位与线路匹配规则（纯 Kotlin，可在 JVM 单测中运行）。
 * 直播源的名称、分辨率标签或地址路径若带有清晰度线索，就为该线路打上档位标签；
 * 播放时优先尝试与所选档位一致的线路，其次最接近的档位，没有线索的线路放最后兜底。
 */
object Quality {
    const val UNKNOWN = 0
    const val Q720 = 720
    const val Q1080 = 1080
    const val Q2160 = 2160

    val SELECTABLE = listOf(Q720, Q1080, Q2160)

    fun label(height: Int): String = when (height) {
        Q2160 -> "4K"
        Q1080 -> "1080p"
        Q720 -> "720p"
        else -> "自动"
    }

    private val RESOLUTION_REGEX = Regex("""(\d{3,4})\s*[x×*]\s*(\d{3,4})""", RegexOption.IGNORE_CASE)
    private val P_REGEX = Regex("""(?<![0-9a-z])(\d{3,4})[pi](?![0-9a-z])""", RegexOption.IGNORE_CASE)
    private val UHD_REGEX = Regex("""(?<![0-9a-z])(4k|uhd)(?![0-9a-z])""", RegexOption.IGNORE_CASE)
    private val FHD_REGEX = Regex("""(?<![0-9a-z])fhd(?![0-9a-z])""", RegexOption.IGNORE_CASE)
    private val HD_REGEX = Regex("""(?<![0-9a-z])hd(?![0-9a-z])""", RegexOption.IGNORE_CASE)

    /** 从频道名、分辨率标签或分辨率描述中识别清晰度档位，识别不出返回 [UNKNOWN]。 */
    fun fromText(raw: String?): Int {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return UNKNOWN
        RESOLUTION_REGEX.find(text)?.let { m ->
            val w = m.groupValues[1].toIntOrNull() ?: 0
            val h = m.groupValues[2].toIntOrNull() ?: 0
            if (w > 0 && h > 0) return tierForHeight(minOf(w, h))
        }
        P_REGEX.find(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            if (h > 0) return tierForHeight(h)
        }
        if (UHD_REGEX.containsMatchIn(text) || text.contains("超高清")) return Q2160
        if (FHD_REGEX.containsMatchIn(text) || text.contains("超清") || text.contains("蓝光")) return Q1080
        if (HD_REGEX.containsMatchIn(text) || text.contains("高清")) return Q720
        return UNKNOWN
    }

    /** 从流地址路径中识别清晰度线索（只看路径部分，避免域名、IP、端口中的数字误判）。 */
    fun fromUrl(url: String?): Int {
        if (url.isNullOrBlank()) return UNKNOWN
        val schemeEnd = url.indexOf("://").let { if (it >= 0) it + 3 else 0 }
        val queryStart = url.indexOf('?', schemeEnd).let { if (it < 0) url.length else it }
        val pathStart = url.indexOf('/', schemeEnd)
        if (pathStart < 0 || pathStart >= queryStart) return UNKNOWN
        return fromText(url.substring(pathStart, queryStart))
    }

    private fun tierForHeight(height: Int): Int = when {
        height >= 2000 -> Q2160
        height >= 900 -> Q1080
        height >= 600 -> Q720
        else -> UNKNOWN
    }

    /**
     * 计算线路尝试顺序：所选清晰度精确命中优先，其次清晰度最接近的，没有清晰度线索的放最后；
     * 同优先级保持原始顺序，内置验证线路的既有顺序因此得以保留。
     */
    fun orderIndices(channel: Channel, desired: Int): List<Int> {
        val n = channel.urls.size
        if (n <= 1) return List(n) { it }
        return (0 until n).sortedWith(
            compareBy(
                { i -> if (channel.qualityAt(i) == UNKNOWN) 1 else 0 },
                { i -> channel.qualityAt(i).let { q -> if (q == UNKNOWN) 0 else abs(q - desired) } },
                { i -> i }
            )
        )
    }
}

package com.simtv.app

import com.simtv.app.data.Quality
import com.simtv.app.model.Channel
import org.junit.Assert.assertEquals
import org.junit.Test

class QualityTest {

    @Test
    fun detectsQualityFromNamesAndResolutionText() {
        assertEquals(Quality.Q2160, Quality.fromText("CCTV-16 4K"))
        assertEquals(Quality.Q2160, Quality.fromText("CCTV-4K"))
        assertEquals(Quality.Q2160, Quality.fromText("湖南卫视 UHD"))
        assertEquals(Quality.Q2160, Quality.fromText("CCTV-1 (2160p)"))
        assertEquals(Quality.Q2160, Quality.fromText("3840x2160"))
        assertEquals(Quality.Q1080, Quality.fromText("CCTV-1 综合 (1080p)"))
        assertEquals(Quality.Q1080, Quality.fromText("1920x1080"))
        assertEquals(Quality.Q1080, Quality.fromText("湖南卫视 超清"))
        assertEquals(Quality.Q1080, Quality.fromText("FHD"))
        assertEquals(Quality.Q720, Quality.fromText("CCTV-6 (720p)"))
        assertEquals(Quality.Q720, Quality.fromText("1280x720"))
        assertEquals(Quality.Q720, Quality.fromText("湖南卫视 HD"))
        assertEquals(Quality.Q720, Quality.fromText("广西卫视高清"))
        assertEquals(Quality.UNKNOWN, Quality.fromText("CCTV-1 综合"))
        assertEquals(Quality.UNKNOWN, Quality.fromText("CCTV-5+ 体育赛事"))
        assertEquals(Quality.UNKNOWN, Quality.fromText("标清"))
        assertEquals(Quality.UNKNOWN, Quality.fromText(null))
    }

    @Test
    fun detectsQualityFromUrlPathOnly() {
        assertEquals(Quality.Q1080, Quality.fromUrl("http://a/live/1080p/stream.m3u8"))
        assertEquals(Quality.Q2160, Quality.fromUrl("http://a/live/4k.m3u8"))
        assertEquals(Quality.Q720, Quality.fromUrl("http://a/720p.m3u8?token=1"))
        assertEquals(
            Quality.UNKNOWN,
            Quality.fromUrl("https://shangyan-livod-cdn.cmsrict.com/gitv_live/G_CCTV-1-HQ/G_CCTV-1-HQ.m3u8")
        )
        assertEquals(
            Quality.UNKNOWN,
            Quality.fromUrl("http://218.104.239.114:9901/tsfile/live/0001_1.m3u8?key=txiptv&playlive=1")
        )
        assertEquals(Quality.UNKNOWN, Quality.fromUrl("http://1080p.example.com/live/stream.m3u8"))
        assertEquals(Quality.UNKNOWN, Quality.fromUrl(null))
    }

    private fun channel(vararg qualities: Int) = Channel(
        number = 1,
        name = "CCTV-1 综合",
        group = "央视",
        urls = List(qualities.size) { "http://a/$it.m3u8" },
        qualities = qualities.toList()
    )

    @Test
    fun ordersUrlsByDesiredQualityThenNearestThenUnknown() {
        val ch = channel(Quality.UNKNOWN, Quality.Q1080, Quality.Q720, Quality.Q2160)
        assertEquals(listOf(1, 2, 3, 0), Quality.orderIndices(ch, Quality.Q1080))
        assertEquals(listOf(2, 1, 3, 0), Quality.orderIndices(ch, Quality.Q720))
        assertEquals(listOf(3, 1, 2, 0), Quality.orderIndices(ch, Quality.Q2160))
    }

    @Test
    fun keepsOriginalOrderWhenNoQualityHints() {
        val ch = channel(Quality.UNKNOWN, Quality.UNKNOWN, Quality.UNKNOWN)
        assertEquals(listOf(0, 1, 2), Quality.orderIndices(ch, Quality.Q1080))
        assertEquals(emptyList<Int>(), Quality.orderIndices(Channel(1, "x", "央视", emptyList()), Quality.Q1080))
        assertEquals(listOf(0), Quality.orderIndices(Channel(1, "x", "央视", listOf("http://a/0.m3u8")), Quality.Q2160))
    }
}

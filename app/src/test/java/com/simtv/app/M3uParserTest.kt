package com.simtv.app

import com.simtv.app.data.M3uParser
import com.simtv.app.data.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uParserTest {

    private val sample = """
        #EXTM3U
        #EXTINF:-1 group-title="央视台" tvg-id="CCTV-2" tvg-logo="http://x/2.png",CCTV-2 财经
        http://a/cctv2.m3u8
        #EXTINF:-1 group-title="央视台" tvg-id="CCTV-1",CCTV-1 综合
        http://a/cctv1.m3u8
        #EXTINF:-1 group-title="央视台",CCTV-5+ 体育赛事
        http://a/cctv5p.m3u8
        #EXTINF:-1 group-title="央视台",CCTV-13 新闻 (1080p)
        http://a/cctv13.m3u8
        #EXTINF:-1 group-title="卫视台",广西卫视
        http://a/gxws1.m3u8#http://a/gxws2.m3u8
        #EXTINF:-1 group-title="卫视台",湖南卫视 HD
        http://a/hnws.m3u8
        #EXTINF:-1 group-title="广西台",南宁新闻综合频道
        http://a/nn1.m3u8
        #EXTINF:-1 group-title="广西台",广西卫视高清
        http://a/gxws3.m3u8
        #EXTINF:-1 group-title="广西台",北海新闻综合频道
        https://a/bh.m3u8
        #EXTINF:-1 group-title="河南台",河南卫视
        http://a/hnws2.m3u8
        #EXTINF:-1 group-title="湖南台",湘潭新闻综合频道
        http://a/xt.m3u8
        #EXTINF:-1 group-title="Movies",CCTV-6 (720p) [Geo-blocked]
        http://a/geo.m3u8
        #EXTINF:-1 group-title="Other",湖南卫视[Not 24/7]
        http://a/hnws-backup.m3u8
        #EXTINF:-1,No URL Channel
        #EXTINF:-1,Not Http
        rtsp://a/foo
        #EXTINF:-1,广西综艺旅游
        http://a/gxzypd.m3u8
    """.trimIndent()

    @Test
    fun keepsOnlyCctvAndSatelliteAndNumbersSequentially() {
        val list = M3uParser.parse(sample)
        val groups = list.map { it.group }.distinct()
        assertEquals(listOf("央视", "卫视"), groups)
        assertEquals(7, list.size)
        assertEquals((1..list.size).toList(), list.map { it.number })
    }

    @Test
    fun cctvSortedNumericallyAndGeoBlockedDropped() {
        val cctv = M3uParser.parse(sample).filter { it.group == "央视" }
        assertEquals(listOf("CCTV-1 综合", "CCTV-2 财经", "CCTV-5+ 体育赛事", "CCTV-13 新闻"), cctv.map { it.name })
    }

    @Test
    fun guangxiSatelliteGoesToSatelliteGroupAndMergesUrls() {
        val sat = M3uParser.parse(sample).filter { it.group == "卫视" }
        // 广西卫视归入卫视组，且合并了 3 条线路
        assertEquals("广西卫视", sat.first().name)
        assertEquals(3, sat.first().urls.size)
        assertEquals(
            listOf("http://a/gxws1.m3u8", "http://a/gxws2.m3u8", "http://a/gxws3.m3u8"),
            sat.first().urls
        )
    }

    @Test
    fun satelliteChannelsMergedAcrossGroups() {
        val sat = M3uParser.parse(sample).filter { it.group == "卫视" }
        assertEquals(listOf("广西卫视", "湖南卫视", "河南卫视"), sat.map { it.name })
        val hn = sat.first { it.name == "湖南卫视" }
        assertEquals(listOf("http://a/hnws.m3u8", "http://a/hnws-backup.m3u8"), hn.urls)
        assertEquals(listOf("http://a/hnws2.m3u8"), sat.first { it.name == "河南卫视" }.urls)
    }

    @Test
    fun dropsNonCctvNonSatelliteChannels() {
        val names = M3uParser.parse(sample).map { it.name }
        for (n in listOf("南宁新闻综合频道", "北海新闻综合频道", "湘潭新闻综合频道", "广西综艺旅游")) {
            assertTrue(names.none { it == n })
        }
    }

    @Test
    fun cleanNameStripsTags() {
        assertEquals("CCTV-1", M3uParser.cleanName("CCTV-1 (720p)"))
        assertEquals("湖南卫视", M3uParser.cleanName("湖南卫视 HD"))
        assertEquals("湖南卫视", M3uParser.cleanName("湖南卫视[Not 24/7]"))
        assertEquals("CCTV-5+ 体育赛事", M3uParser.cleanName("CCTV-5+ 体育赛事"))
        assertEquals("CCTV-4K", M3uParser.cleanName("CCTV-4K"))
    }

    @Test
    fun ignoresEntriesWithoutPlayableUrl() {
        val list = M3uParser.parse(sample)
        assertTrue(list.none { it.name == "No URL Channel" || it.name == "Not Http" })
    }

    @Test
    fun emptyOrGarbageInputReturnsEmpty() {
        assertTrue(M3uParser.parse("").isEmpty())
        assertTrue(M3uParser.parse("not an m3u file at all").isEmpty())
        assertTrue(M3uParser.parse("#EXTM3U\n#EXTINF:-1,Only Title\n#EXTVLCOPT:http-user-agent=foo").isEmpty())
    }

    @Test
    fun mergesCctvAliasesAcrossNamingStyles() {
        val text = """
            #EXTM3U
            #EXTINF:-1 group-title="央视频道",CCTV1
            http://a/1.m3u8
            #EXTINF:-1 group-title="央视频道",CCTV-16 4K
            http://a/16-4k.m3u8
            #EXTINF:-1 group-title="央视频道",CCTV-1 (720p)
            http://a/1b.m3u8
            #EXTINF:-1 group-title="央视台",CCTV-1 综合
            http://a/1c.m3u8
            #EXTINF:-1 group-title="央视频道",CCTV-4K
            http://a/4k.m3u8
            #EXTINF:-1 group-title="央视台",CCTV-4 中文国际
            http://a/4.m3u8
            #EXTINF:-1 group-title="央视频道",CCTV-16 奥林匹克
            http://a/16.m3u8
        """.trimIndent()
        val cctv = M3uParser.parse(text).filter { it.group == "央视" }
        assertEquals(listOf("CCTV1", "CCTV-4 中文国际", "CCTV-16 4K", "CCTV-4K"), cctv.map { it.name })
        assertEquals(listOf("http://a/1.m3u8", "http://a/1b.m3u8", "http://a/1c.m3u8"), cctv[0].urls)
        assertEquals(listOf("http://a/16-4k.m3u8", "http://a/16.m3u8"), cctv[2].urls)
    }

    @Test
    fun attachesQualityHintsToMergedUrls() {
        val text = """
            #EXTM3U
            #EXTINF:-1 group-title="央视台",CCTV-1 综合
            http://a/1-unk.m3u8
            #EXTINF:-1 group-title="央视台",CCTV-1 综合 (1080p)
            http://a/1-1080.m3u8
            #EXTINF:-1 group-title="央视台",CCTV-1 综合 (720p)
            http://a/1-720.m3u8
            #EXTINF:-1 group-title="央视台" resolution="3840x2160",CCTV-1 综合
            http://a/1-4k.m3u8
            #EXTINF:-1 group-title="央视台",CCTV-1 综合 (720p)
            http://a/1-unk.m3u8
            #EXTINF:-1 group-title="卫视台",湖南卫视 HD
            http://a/hnws.m3u8
        """.trimIndent()
        val list = M3uParser.parse(text)
        val cctv = list.first { it.group == "央视" }
        assertEquals(
            listOf("http://a/1-unk.m3u8", "http://a/1-1080.m3u8", "http://a/1-720.m3u8", "http://a/1-4k.m3u8"),
            cctv.urls
        )
        // 首次出现时无清晰度线索的地址，后续重复出现带标签时补全为 720p
        assertEquals(
            listOf(Quality.Q720, Quality.Q1080, Quality.Q720, Quality.Q2160),
            cctv.qualities
        )
        assertEquals(listOf(Quality.Q720), list.first { it.group == "卫视" }.qualities)
    }
}

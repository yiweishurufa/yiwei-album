package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.7.78/79（用户 2026-12-08 截图「音乐刮削有问题」）：文件名 / 标题解析、「群星」占位、无意义名字、格式标、联网匹配置信度。
 * 用例来自截图里的歌曲列表。
 */
class MusicScrapeTest {
    private fun p(raw: String, artists: List<String> = emptyList(), file: Boolean = true) = MusicName.clean(raw, artists, 0, file)

    // ------------------------------------------------------------ 截图里的例子

    @Test fun `书名号歌名 加 vs 多歌手 标签歌手是闽南群星`() {
        for (file in listOf(true, false)) {
            val r = p("《爱情一阵风》 卓依婷vs林正桦", listOf("闽南群星"), file)
            assertEquals("爱情一阵风", r.title)
            assertEquals("卓依婷vs林正桦", r.artist)
        }
        val t = Track("1", "/m/a.wav", "《爱情一阵风》 卓依婷vs林正桦.wav", 1, 1, "《爱情一阵风》 卓依婷vs林正桦", "闽南群星", "", tagged = true, scanned = true)
        assertEquals("爱情一阵风", t.cleanTitle)
        assertEquals(listOf("卓依婷", "林正桦"), t.nameFix.artists)
        assertEquals("联网搜的是真歌手，不是群星", listOf("卓依婷", "林正桦"), t.queryArtists)
    }

    @Test fun `开头乱码和括号里的歌手`() {
        val r = p("%-XMASwu(吴骜)")
        assertEquals("XMASwu", r.title); assertEquals("吴骜", r.artist)
        // 标签里已经是吴骜：括号去掉
        assertEquals("XMASwu", p("%-XMASwu(吴骜)", listOf("吴骜"), file = false).title)
        val t = Track("2", "/m/x.flac", "%-XMASwu(吴骜).flac", 1, 1, "", "", "", scanned = true)
        assertEquals("XMASwu", t.cleanTitle)
        assertEquals(listOf("吴骜"), t.nameFix.artists)
    }

    @Test fun `开头表情去掉 不乱拆`() {
        val r = p("\uD83C\uDF70-ZzHhOoUuZzHhAaNnGgYu")
        assertEquals("ZzHhOoUuZzHhAaNnGgYu", r.title); assertEquals("", r.artist)
        assertEquals("ZzHhOoUuZzHhAaNnGgYu", MusicName.stripLeadingJunk("\uD83C\uDFDD\uFE0F-ZzHhOoUuZzHhAaNnGgYu"))
        // 只有符号时原样
        assertEquals("%%%", MusicName.stripLeadingJunk("%%%"))
    }

    @Test fun `哈希和UUID文件名判为无意义 原样保留`() {
        val a = "035d_5509_015f_4781f81227bce30e1a7c9d"
        assertTrue(MusicName.meaningless(a))
        assertEquals("035d 5509 015f 4781f81227bce30e1a7c9d", p(a).title)
        assertEquals("", p(a).artist)
        assertTrue(MusicName.meaningless("0f52 555d 540b 88ae2aea6eb78d446b"))
        assertTrue(MusicName.meaningless("0f52555d-540b-88ae-2aea-6eb78d446b01.mp3"))
        assertTrue(MusicName.meaningless("1609459200123"))
        assertTrue(MusicName.meaningless("AUD-20201203-WA0003"))
        for (ok in listOf("0321", "100种表情", "101", "1999-2009", "2002年的第一场雪", "ZzHhOoUuZzHhAaNnGgYu", "Deadbeef", "Cafe Babe", "17岁"))
            assertFalse(ok, MusicName.meaningless(ok))
    }

    @Test fun `以括号开头的真歌名不剥括号`() {
        assertEquals("(Nice Dream)", p("(Nice Dream)", listOf("Radiohead"), file = false).title)
        assertEquals("(Swamp Song Excerpt #1)", p("(Swamp Song Excerpt #1)", listOf("Oasis"), file = false).title)
        assertEquals("(Swamp Song Excerpt #2)", p("(Swamp Song Excerpt #2)").title)
        assertEquals("", p("(Nice Dream)").artist)
        val t = Track("3", "/m/n.flac", "02 (Nice Dream).flac", 1, 1, "(Nice Dream)", "Radiohead", "The Bends", tagged = true, scanned = true)
        assertEquals("(Nice Dream)", t.cleanTitle)
        assertEquals(listOf("Radiohead"), t.nameFix.artists)
    }

    @Test fun `截图里正常的歌不受影响`() {
        assertEquals("100种表情", p("100种表情", listOf("方大同"), file = false).title)
        assertEquals("101", p("101", listOf("梁静茹"), file = false).title)
        assertEquals("0321", p("0321", listOf("space x"), file = false).title)
    }

    // ------------------------------------------------------------ 各种文件名形状

    @Test fun `歌手 - 歌名 和 歌名 - 多位歌手`() {
        p("许飞 - 寂寞的门").let { assertEquals("寂寞的门", it.title); assertEquals("许飞", it.artist) }
        p("爱情一阵风 - 卓依婷&林正桦").let { assertEquals("爱情一阵风", it.title); assertEquals("卓依婷&林正桦", it.artist) }
        p("爱情一阵风 - 卓依婷、林正桦").let { assertEquals("爱情一阵风", it.title); assertEquals("卓依婷、林正桦", it.artist) }
        // 标签标题两边都不认识时仍不乱拆
        assertEquals("Love - Story", p("Love - Story", listOf("Taylor Swift"), file = false).title)
    }

    @Test fun `书名号的几种形状`() {
        assertEquals("爱情一阵风", p("《爱情一阵风》").title)
        p("卓依婷《爱情一阵风》").let { assertEquals("爱情一阵风", it.title); assertEquals("卓依婷", it.artist) }
        // 版本说明不是歌手
        assertEquals("《西游记》主题曲", p("《西游记》主题曲").title)
        assertEquals("电视剧《西游记》主题曲", p("电视剧《西游记》主题曲").title)
        assertEquals("寂寞的门 (电视剧《两个永恒》主题曲)", p("寂寞的门 (电视剧《两个永恒》主题曲)", file = false).title)
    }

    @Test fun `括号里不是人名的不当歌手`() {
        assertEquals("夜曲 (钢琴)", p("夜曲 (钢琴)").title)
        assertEquals("", p("梦(二)").artist)
        assertEquals("", p("爱你(女版)").artist)
        assertEquals("", p("爱你(完整)").artist)
        assertEquals("寂寞的门 (Live)", p("寂寞的门 (Live)").title)
        p("春天里(汪峰)").let { assertEquals("春天里", it.title); assertEquals("汪峰", it.artist) }
        // 标签歌手是周杰伦，括号里是别人（合唱）：不动
        assertEquals("千里之外(费玉清)", p("千里之外(费玉清)", listOf("周杰伦"), file = false).title)
    }

    @Test fun `vs 拆多歌手 不误伤英文名`() {
        assertEquals(listOf("卓依婷", "林正桦"), MusicArtist.split("卓依婷vs林正桦"))
        assertEquals(listOf("卓依婷", "林正桦"), MusicArtist.split("卓依婷 VS 林正桦"))
        assertEquals(listOf("Jay", "Jolin"), MusicArtist.split("Jay vs. Jolin"))
        assertEquals(listOf("Devs"), MusicArtist.split("Devs"))
        assertEquals(listOf("Elvis Costello"), MusicArtist.split("Elvis Costello"))
        assertEquals(listOf("卓依婷", "林正桦"), MusicName.splitArtists("卓依婷vs林正桦"))
    }

    @Test fun `群星类占位`() {
        for (v in listOf("闽南群星", "群星", "华语群星", "Various Artists", "V.A.", "VA")) assertTrue(v, MusicArtist.isVarious(v))
        for (v in listOf("周杰伦", "卓依婷", "Radiohead", "")) assertFalse(v, MusicArtist.isVarious(v))
        // 标签只有群星、歌名里也拆不出人：仍显示群星（总比未知好）
        assertEquals(listOf("闽南群星"), MusicArtist.resolve(MusicArtist.In("x", "闽南群星", title = "爱情一阵风", tagged = true)).artists)
        // 联网高分匹配给了真歌手：用真歌手
        assertEquals(listOf("卓依婷"), MusicArtist.resolve(MusicArtist.In("x", "闽南群星", title = "爱情一阵风", tagged = true, onlineArtist = "卓依婷")).artists)
        // 标签是未知艺术家、文件名里拆出了歌手：用拆出的
        assertEquals(listOf("吴骜"), MusicArtist.resolve(MusicArtist.In("x", "未知艺术家", parsedArtist = "吴骜", title = "XMASwu", tagged = true)).artists)
    }

    @Test fun `文件名歌名 - 歌手 被拆反时按曲库已知歌手对调`() {
        val l = listOf(
            MusicArtist.In("a", "卓依婷", title = "童年", tagged = true),
            MusicArtist.In("b", "", parsedArtist = "爱情一阵风", title = "卓依婷"),
            MusicArtist.In("c", "", parsedArtist = "许飞", title = "寂寞的门"),
        )
        val idx = MusicArtist.index(l)
        assertEquals(listOf("卓依婷"), idx.fixes.getValue("b").artists)
        assertEquals("爱情一阵风", idx.fixes.getValue("b").title)
        // 「许飞 - 寂寞的门」两边都不认识：保持「歌手 - 歌名」
        assertEquals(listOf("许飞"), idx.fixes.getValue("c").artists)
        assertNull(idx.fixes.getValue("c").title)
    }

    @Test fun `文件夹名 歌手 - 专辑`() {
        assertEquals("周杰伦" to "叶惠美", MusicName.folderHint("周杰伦 - 叶惠美"))
        assertEquals("" to "2003 - 叶惠美", MusicName.folderHint("2003 - 叶惠美"))
        assertEquals("" to "叶惠美", MusicName.folderHint("叶惠美"))
        assertEquals("" to "群星 - 闽南金曲", MusicName.folderHint("群星 - 闽南金曲"))
    }

    // ------------------------------------------------------------ 格式标

    @Test fun `每首都有格式标 文件头编码优先`() {
        assertEquals("MP3", Music.formatBadge("mp3", "mp3"))
        assertEquals("FLAC", Music.formatBadge("mp3", "flac"))   // 扩展名写错
        assertEquals("ALAC", Music.formatBadge("m4a", "alac"))
        assertEquals("AAC", Music.formatBadge("m4a", "aac"))
        assertEquals("M4A", Music.formatBadge("m4a", ""))
        assertEquals("WAV", Music.formatBadge("wav", "wav"))
        assertEquals("OGG", Music.formatBadge("ogg", "vorbis"))
        assertEquals("OPUS", Music.formatBadge("opus", "opus"))
        assertEquals("DSD", Music.formatBadge("dsf", "dsd"))
        assertEquals("AIFF", Music.formatBadge("aif", ""))
        assertEquals("FLAC", Music.formatBadge("flac", ""))
        assertNull(Music.formatBadge("", ""))
    }

    @Test fun `按文件头认格式`() {
        fun b(s: String) = s.toByteArray(Charsets.ISO_8859_1) + ByteArray(16)
        assertEquals("flac", MusicTags.sniff(b("fLaC")))
        assertEquals("wav", MusicTags.sniff(b("RIFF\u0000\u0000\u0000\u0000WAVE")))
        assertEquals("ogg", MusicTags.sniff(b("OggS")))
        assertEquals("m4a", MusicTags.sniff(b("\u0000\u0000\u0000\u0020ftypM4A ")))
        assertEquals("ape", MusicTags.sniff(b("MAC ")))
        assertNull(MusicTags.sniff(b("ID3\u0004")))
        assertNull(MusicTags.sniff(ByteArray(2)))
    }

    // ------------------------------------------------------------ 联网匹配置信度

    private fun c(title: String, artists: List<String>, dur: Long, album: String = "") = MusicMatch.Cand("netease", title + artists, title, artists, album, dur, "https://x/y.jpg")

    @Test fun `歌名 歌手 时长都对上才补信息`() {
        val q = MusicMatch.Query("爱情一阵风", listOf("卓依婷", "林正桦"), "", 240_000)
        assertNotNull(MusicMatch.bestForMeta(q, listOf(c("爱情一阵风", listOf("卓依婷"), 241_000))))
        // 时长差 40 秒：多半是别的版本，不要
        assertNull(MusicMatch.bestForMeta(q, listOf(c("爱情一阵风", listOf("卓依婷"), 280_000))))
        // 别的歌手唱的同名歌：不要
        assertNull(MusicMatch.bestForMeta(q, listOf(c("爱情一阵风", listOf("邓丽君"), 240_000))))
        // 歌名只是像：不要
        assertNull(MusicMatch.bestForMeta(q, listOf(c("爱情一阵雨", listOf("卓依婷"), 240_000))))
    }

    @Test fun `群星不当已知歌手 只按歌名加精确时长`() {
        val q = MusicMatch.Query("爱情一阵风", listOf("闽南群星"), "", 240_000)
        val hit = MusicMatch.bestForMeta(q, listOf(c("爱情一阵风", listOf("卓依婷"), 241_000)))
        assertNotNull("以前「群星」对不上歌手被扣分，永远配不上", hit)
        assertNull(MusicMatch.bestForMeta(q, listOf(c("爱情一阵风", listOf("卓依婷"), 246_000))))
    }

    @Test fun `无意义的名字不匹配`() {
        val q = MusicMatch.Query("035d 5509 015f 4781f81227bce30e1a7c9d", emptyList(), "", 200_000)
        assertNull(MusicMatch.score(q, c("035d 5509 015f 4781f81227bce30e1a7c9d", listOf("某人"), 200_000)))
        assertNull(MusicMatch.bestForMeta(q, listOf(c("035d 5509 015f 4781f81227bce30e1a7c9d", listOf("某人"), 200_000))))
    }

    // ------------------------------------------------------------ 用户手动选的结果优先

    @Test fun `手动选过的歌 自动补全不碰 重新刮削保留`() {
        val picked = Track("p", "/m/a.mp3", "a.mp3", 100, 1, "晴天", "周杰伦", "叶惠美", year = 2003, artPath = "/art/pick.img",
            scanned = true, online = true, onVer = 0, picked = "qq:abc")
        assertFalse(Music.needsOnline(picked))
        assertFalse(Music.needsOnline(picked.copy(artPath = null), manual = true))
        val fresh = Track("p", "/m/a.mp3", "a.mp3", 100, 2, "晴天", "", "m", codec = "mp3")
        val kept = Music.keepPick(picked, fresh)
        assertEquals("qq:abc", kept.picked); assertEquals("/art/pick.img", kept.artPath); assertEquals(2003, kept.year); assertEquals("叶惠美", kept.album)
        // 文件换了：不保留
        assertEquals(fresh, Music.keepPick(picked, fresh.copy(size = 200)).copy(size = 100))
        // 存取向后兼容：没选过的不写 pk；选过的读回来一样
        assertFalse(fresh.json().has("pk"))
        assertEquals("qq:abc", Track.of(picked.json()).picked)
        assertEquals("", Track.of(org.json.JSONObject(fresh.json().toString())).picked)
    }
}

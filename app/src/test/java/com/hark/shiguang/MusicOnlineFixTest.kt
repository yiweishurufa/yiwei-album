package com.hark.shiguang

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * 1.7.43 用户 2026-11-30「并且音乐也不刮削」。
 * 覆盖：手动刷新时查过但仍没有封面的歌会再查、规则版本升到 4（升级后自动再查一次）、接口错误码当成联网失败（不再记成「查过没有」）、
 * 搜索词、结果提示、扫描中下拉不再无效、逐首 [MUSIC] 诊断日志（源码检查）。
 */
class MusicOnlineFixTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private fun src(rel: String): String = File(root, rel).readText()

    private fun t(art: String? = null, online: Boolean = true, onVer: Int = Music.ONLINE_VER, tagged: Boolean = true, album: String = "专辑") =
        Track("1", "/m/a.mp3", "a.mp3", 1, 1, "素颜", "许嵩", album, artPath = art, tagged = tagged, scanned = true, online = online, onVer = onVer)

    // ------------------------------------------------------------ 要不要联网

    @Test fun manualRefreshRequeriesTracksStillWithoutCover() {
        val checked = t(art = null)
        assertFalse("自动扫描：同一规则查过的不再重复", Music.needsOnline(checked))
        assertTrue("手动刷新：还缺封面的再查一次", Music.needsOnline(checked, manual = true))
        assertFalse("有封面的手动也不查", Music.needsOnline(t(art = "/x.jpg"), manual = true))
    }

    @Test fun upgradeRequeriesOnceWithoutCover() {
        assertEquals(5, Music.ONLINE_VER)
        assertTrue("1.7.42 及以前查过、没封面的歌升级后再查一次", Music.needsOnline(t(art = null, onVer = 3)))
        assertFalse(Music.needsOnline(t(art = "/x.jpg", onVer = 3)))
        assertTrue("没查过、缺封面的照查", Music.needsOnline(t(art = null, online = false, onVer = 0)))
    }

    // ------------------------------------------------------------ 接口错误码

    @Test fun apiErrorCodeIsAFailureNotAnEmptyResult() {
        try { MusicOnline.apiCheck(JSONObject("""{"code":-460,"message":"网络太拥挤，请稍候再试！"}"""), "网易云", "code", 200); fail() }
        catch (e: IOException) { assertTrue(e.message!!.contains("-460")); assertTrue(e.message!!.contains("网络太拥挤")) }
        try { MusicOnline.apiCheck(JSONObject("""{"code":405,"msg":"操作频繁"}"""), "网易云", "code", 200); fail() } catch (e: IOException) { assertTrue(e.message!!.contains("操作频繁")) }
        try { MusicOnline.apiCheck(JSONObject("""{"code":1,"data":{}}"""), "QQ 音乐", "code", 0); fail() } catch (_: IOException) {}
        // 正常
        MusicOnline.apiCheck(JSONObject("""{"code":200,"result":{"songs":[]}}"""), "网易云", "code", 200)
        MusicOnline.apiCheck(JSONObject("""{"code":0,"data":{"song":{"list":[]}}}"""), "QQ 音乐", "code", 0)
        MusicOnline.apiCheck(JSONObject("""{"result":{}}"""), "网易云", "code", 200)   // 没有 code 字段不判
    }

    @Test fun searchTermUsesCleanTitleAndFirstArtist() {
        assertEquals("素颜 许嵩", MusicOnline.searchTerm("素颜", "许嵩"))
        assertEquals("素颜", MusicOnline.searchTerm("素颜", ""))
    }

    @Test fun nonJsonBodyIsAFailure() {
        try { MusicOnline.json("<html>验证</html>", "网易云"); fail() } catch (e: IOException) { assertTrue(e.message!!.contains("不是数据")) }
        try { MusicOnline.json("", "QQ 音乐"); fail() } catch (_: IOException) {}
        assertEquals(200, MusicOnline.json("""{"code":200}""", "网易云").optInt("code"))
    }

    @Test fun unknownArtistGetsTrackCoverOnlyWhenExact() {
        val c = MusicMatch.Cand("netease", "1", "素颜", listOf("许嵩"), "素颜", 238_000, "https://x/c.jpg")
        val q = MusicMatch.Query("素颜", emptyList(), "", 237_000)
        assertEquals(MusicMatch.CoverUse.TRACK, MusicMatch.coverUse(q, MusicMatch.score(q, c)!!))
        val far = MusicMatch.Query("素颜", emptyList(), "", 200_000)
        assertEquals("时长对不上不用", MusicMatch.CoverUse.NONE, MusicMatch.coverUse(far, MusicMatch.score(far, c)!!))
        val realAlbum = MusicMatch.Query("素颜", emptyList(), "我的私人专辑", 237_000)
        assertEquals("本地是另一张有名字的专辑时不用", MusicMatch.CoverUse.NONE, MusicMatch.coverUse(realAlbum, MusicMatch.score(realAlbum, c)!!))
        // 知道歌手但没对上：仍然不用（翻唱不配原唱封面）
        val cover = MusicMatch.Query("素颜", listOf("某翻唱"), "", 238_000)
        assertEquals(MusicMatch.CoverUse.NONE, MusicMatch.coverUse(cover, MusicMatch.score(cover, c)!!))
    }

    // ------------------------------------------------------------ 结果

    @Test fun gotSomething() {
        val a = t(art = null, album = "")
        assertTrue(Music.gotSomething(a, a.copy(artPath = "/x.jpg")))
        assertTrue(Music.gotSomething(a, a.copy(album = "素颜")))
        assertFalse(Music.gotSomething(a, a.copy(online = true)))
    }

    @Test fun summary() {
        assertEquals("封面和信息都已齐全，没有需要联网补全的歌", Music.onlineSummary(0, 0, 0, 0, ""))
        assertEquals("联网补全 10 首：配上 7 首，3 首没找到可信的结果", Music.onlineSummary(10, 7, 3, 0, ""))
        assertTrue(Music.onlineSummary(5, 0, 0, 5, "联网失败：连不上服务器").contains("都没成功（联网失败：连不上服务器）"))
        assertTrue(Music.onlineSummary(5, 3, 0, 2, "").contains("2 首没成功"))
    }

    // ------------------------------------------------------------ 源码检查

    @Test fun sourcesCheckApiCodes() {
        val s = src("MusicOnline.kt")
        assertEquals("网易云歌曲 / 歌手搜索都要判错误码", 2, Regex("apiCheck\\(it, \"网易云\"").findAll(s).count())
        assertFalse("不能再把非 JSON 当成空结果", s.contains("runCatching { JSONObject(body) }"))
        assertTrue(s.contains("apiCheck(it, \"QQ 音乐\""))
        assertTrue("每首记搜索词和每个来源的条数 / 失败", s.contains("trace?.append(\" \$src「\$term」"))
        assertTrue(s.contains("→ 未命中") && s.contains("→ 命中"))
    }

    @Test fun pullRefreshNeverSilentlyDoesNothing() {
        val tab = src("ui${File.separator}MusicTab.kt")
        assertFalse("扫描中下拉刷新不能被禁用", tab.contains("PullRefreshBox(enabled = lib.ready && lib.dirs.isNotEmpty() && !lib.scanning"))
        assertTrue(tab.contains("if (!lib.scan(quiet = true, manual = true, reason = \"下拉刷新\")) toast("))
        assertTrue("结果要提示", tab.contains("lib.onlineNote?.let { toast(ctx, it)"))
        val m = src("Music.kt")
        assertTrue(m.contains("pendingManual = true"))
        assertTrue("等上一轮结束后接着跑", m.contains("if (pendingManual && job?.isActive != true)"))
        assertTrue("手动时查过的缺封面歌也要查", m.contains("Music.needsOnline(it, manual)"))
        assertTrue("逐首诊断日志", m.contains("Diag.log(\"MUSIC\", \"online「"))
        assertTrue("联网关闭时手动刷新要说明", m.contains("「音乐联网补全」已关闭"))
    }
}

package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 1.7.48 用户 2026-11-30「每次打开时，音乐都会重新扫描」。
 *  - 有缓存的自动刷新在后台安静做：先列文件夹比对，有新增 / 删除 / 修改才显示进度，没变化界面不出现「正在扫描」；
 *  - 自动刷新的联网补封面 / 歌手照片不算扫描状态；
 *  - library.json 先写临时文件再改名（扫描中被杀掉不会留下半个文件 → 下次整库重扫）；
 *  - [MUSIC] 日志写明触发原因和比对结果。
 */
class MusicRescanTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private fun code(rel: String): String = File(root, rel).readLines()
        .filterNot { val t = it.trimStart(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/**") }.joinToString("\n")

    private fun t(path: String, size: Long = 100, mtime: Long = 1, scanned: Boolean = true) =
        Track(path.hashCode().toString(), path, path.substringAfterLast('/'), size, mtime, "歌", "歌手", "专辑", scanned = scanned, tagged = scanned, tagVer = Music.TAG_VER)

    @Test fun diffCountsAddedRemovedModified() {
        val old = listOf(t("/m/a.mp3"), t("/m/b.mp3"), t("/m/c.mp3"), t("/m/d.mp3"))
        val fresh = listOf(t("/m/a.mp3"), t("/m/b.mp3", size = 200, scanned = false), t("/m/c.mp3", mtime = 9, scanned = false), t("/m/e.mp3", scanned = false))
        val d = Music.diffOf(old, fresh)
        assertEquals(1, d.added); assertEquals(1, d.removed); assertEquals(2, d.modified); assertEquals(4, d.total)
    }

    @Test fun diffNoChangeIsZero() {
        val l = listOf(t("/m/a.mp3"), t("/m/b.mp3", mtime = 0))
        assertEquals(0, Music.diffOf(l, l.map { it.copy() }).total)
        // 服务器不报修改时间（飞牛文件管理）：mtime 0 不算修改
        assertEquals(0, Music.diffOf(listOf(t("/m/a.mp3", mtime = 5)), listOf(t("/m/a.mp3", mtime = 0))).total)
    }

    @Test fun silentOnlyForAutomaticRefreshWithCache() {
        assertTrue(Music.silentRefresh(quiet = true, manual = false, rescrape = false, hasCache = true))
        assertFalse("首次（没缓存）要显示进度", Music.silentRefresh(true, false, false, hasCache = false))
        assertFalse("下拉刷新要显示进度", Music.silentRefresh(true, manual = true, rescrape = false, hasCache = true))
        assertFalse("重新刮削要显示进度", Music.silentRefresh(true, true, rescrape = true, hasCache = true))
        assertFalse("页面上的「重新扫描」（非 quiet）要显示进度", Music.silentRefresh(false, true, false, true))
    }

    @Test fun triggerNames() {
        assertTrue(Music.triggerOf(hasCache = false, manual = false, rescrape = false, upgrade = false).startsWith("首次"))
        assertTrue(Music.triggerOf(true, false, false, upgrade = true).startsWith("规则升级"))
        assertTrue(Music.triggerOf(true, manual = true, rescrape = false, upgrade = false).startsWith("手动"))
        assertTrue(Music.triggerOf(true, false, false, false).startsWith("自动增量"))
        assertTrue(Music.triggerOf(true, true, rescrape = true, upgrade = false).startsWith("重新刮削"))
    }

    @Test fun scanDoesNotShowProgressBeforeItKnowsSomethingChanged() {
        val m = code("Music.kt")
        val start = m.indexOf("fun scan(rescrape: Boolean")
        val body = m.substring(start, m.indexOf("private inner class Batch", start))
        // 唯一一处在列文件夹之前把 scanning 置真的地方必须挂在 !silent 上
        val firstOn = body.indexOf("scanning = true", body.indexOf("awaitReady()"))
        val walk = body.indexOf("walk(d.path")
        assertTrue(firstOn in 0 until walk)
        assertTrue("开头亮进度要看 silent", body.substring(body.lastIndexOf('\n', firstOn), firstOn).contains("if (!silent)"))
        assertTrue("自动刷新发现要读标签才亮进度", body.contains("if (silent && todo.isNotEmpty())"))
        assertTrue("自动刷新的联网补全不算扫描", body.contains("if (!manual) withContext(Dispatchers.Main) { scanning = false"))
        assertTrue("后台刷新失败不挂错误条", body.contains("if (!silent) withContext(Dispatchers.Main) { error ="))
        assertTrue(body.contains("scan trigger: ") && body.contains("incremental: no change") && body.contains("incremental: \${diff.total} changes"))
        assertTrue("没变化不重写曲库", body.contains("if (listChanged)"))
    }

    @Test fun libraryWrittenAtomically() {
        val m = code("Music.kt")
        val save = m.substring(m.indexOf("private fun saveLib()"), m.indexOf("fun track(id: String)"))
        assertTrue(save.contains("library.json.tmp") && save.contains("renameTo(f)"))
        assertTrue("写盘失败要进诊断日志", save.contains("library save failed"))
    }

    @Test fun retagScanMarkedAsUpgradeAndNoNotificationForSilentRefresh() {
        val tab = code("ui/MusicTab.kt")
        assertTrue(tab.contains("upgrade = true"))
        // 进页面的两处后台刷新不再先拉起「正在整理」前台通知（每次打开闪一下，看起来就像在重新扫描）
        tab.lines().filter { it.contains("进入音乐页（距上次超过 6 小时）") || it.contains("旧版标签重读") }.forEach {
            assertFalse("后台刷新不要先拉起通知：$it", it.contains("ScanService.ensure"))
        }
        assertTrue(code("Music.kt").contains("found = fresh.size; ScanService.ensure(App.ctx)"))
    }
}

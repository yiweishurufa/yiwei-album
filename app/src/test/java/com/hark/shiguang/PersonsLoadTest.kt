package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 1.7.42 用户 2026-11-30「不行啊」：全部人物页一直停在 3×3 骨架。
 * 覆盖：显示状态表（骨架一定有出口：网格 / 错误 / 超时 / 识别中 / 空）、飞牛人物加载自带超时且可被重试取代、
 * 状态被清空后页面会补拉（源码检查）、WebDAV 后台识别期间不显示骨架（源码检查）。
 */
class PersonsLoadTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private fun src(rel: String): String = File(root, rel).readLines()
        .filterNot { val t = it.trimStart(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/**") }.joinToString("\n")
    private fun ui(f: String) = src("ui${File.separator}$f")
    private val T = PersonsLoad.TIMEOUT_MS

    // ------------------------------------------------------------ 状态表

    @Test fun personsShowGridEvenWhileRefreshing() {
        assertEquals(PersonsView.GRID, PersonsLoad.view(3, loading = true, error = null, waitedMs = 0))
        assertEquals(PersonsView.GRID, PersonsLoad.view(3, loading = false, error = "网络错误", waitedMs = T * 5))
    }

    @Test fun skeletonOnlyUntilTimeout() {
        assertEquals(PersonsView.SKELETON, PersonsLoad.view(null, loading = true, error = null, waitedMs = 0))
        assertEquals(PersonsView.SKELETON, PersonsLoad.view(null, loading = false, error = null, waitedMs = T - 1))
        assertEquals(PersonsView.TIMEOUT, PersonsLoad.view(null, loading = true, error = null, waitedMs = T))
        assertEquals(PersonsView.TIMEOUT, PersonsLoad.view(0, loading = true, error = null, waitedMs = T + 1))
    }

    @Test fun errorBeatsSkeleton() {
        assertEquals(PersonsView.ERROR, PersonsLoad.view(null, loading = false, error = "人物加载失败", waitedMs = 0))
        assertEquals(PersonsView.ERROR, PersonsLoad.view(0, loading = true, error = "x", waitedMs = 0))
        // 空字符串不算错误
        assertEquals(PersonsView.EMPTY, PersonsLoad.view(0, loading = false, error = "", waitedMs = 0))
    }

    @Test fun davRecognitionShowsProgressNotSkeleton() {
        assertEquals(PersonsView.WORKING, PersonsLoad.view(0, loading = false, error = null, waitedMs = 0, working = true))
        assertEquals(PersonsView.EMPTY, PersonsLoad.view(0, loading = false, error = null, waitedMs = 0, working = false))
    }

    @Test fun everyStateHasAnExit() {
        // 无论输入怎样组合，「骨架」只会出现在等待少于超时的时候
        for (count in listOf(null, 0, 1)) for (loading in listOf(true, false)) for (err in listOf(null, "", "e"))
            for (w in listOf(0L, T - 1, T, T * 10)) for (working in listOf(true, false)) {
                val v = PersonsLoad.view(count, loading, err, w, working)
                if (v == PersonsView.SKELETON) assertTrue("$count $loading $err $w $working", w < T)
            }
    }

    // ------------------------------------------------------------ 源码检查

    @Test fun skeletonsAreGated() {
        listOf("Persons.kt", "HomeDiscover.kt", "Collections.kt").forEach { f ->
            val s = ui(f)
            if (s.contains("PersonAvatarSkeleton()")) {
                assertTrue("$f 的人物骨架应经 PersonsLoad.view 决定", s.contains("PersonsLoad.view("))
                assertTrue("$f 的人物骨架应有超时计时", s.contains("skeletonWaited("))
                assertTrue("$f 应有超时后的重试", s.contains("PersonsView.TIMEOUT"))
            }
        }
        val p = ui("Persons.kt")
        assertFalse("全部人物页不能再用「列表为空就骨架」的老条件", p.contains("items == null || (items.isEmpty() && loading)"))
        assertTrue("人物详情照片骨架也要有超时", p.contains("photosWaited >= PersonsLoad.TIMEOUT_MS"))
    }

    @Test fun pagesEnsureFnPersons() {
        mapOf("Persons.kt" to 2, "HomeDiscover.kt" to 1, "Collections.kt" to 1).forEach { (f, n) ->
            val s = ui(f)
            assertEquals("$f 进页面应经 EnsureFnPersons 加载", n, Regex("EnsureFnPersons\\(\"").findAll(s).count())
            assertFalse("$f 不能只在进页面请求一次", s.contains("LaunchedEffect(Unit) { FnPersons.request("))
        }
        val fp = ui("FnPersons.kt")
        assertTrue("状态被清空后要补拉", fp.contains("LaunchedEffect(idle) { if (idle) FnPersons.request("))
    }

    @Test fun fnLoadHasTimeoutAndCanBeSuperseded() {
        val fp = ui("FnPersons.kt")
        assertTrue("飞牛人物请求要有超时", fp.contains("fetch(reason, \"首屏\", FnPersonsNet.FIRST_PAGE, LOAD_TIMEOUT_MS)") && fp.contains("kotlinx.coroutines.withTimeout(timeoutMs)"))
        // 1.7.47：超时要能真正取消请求——走 FnPersonsNet（enqueue + 挂起，取消时 call.cancel()），不再 execute() 占着 IO 线程
        assertTrue(fp.contains("FnPersonsNet.get(FnPersonsNet.PATH"))
        assertFalse(fp.contains("Repo.personsParsed()"))
        val t = fp.indexOf("catch (e: kotlinx.coroutines.TimeoutCancellationException)")
        val c = fp.indexOf("catch (e: kotlinx.coroutines.CancellationException)")
        assertTrue("超时必须在取消之前单独接住，否则会被当成取消直接抛出、不记错误", t in 0 until c)
        assertTrue("卡住的加载要能被强制请求取代", fp.contains("previous load stuck"))
        assertTrue("被取代的旧结果不能写进状态", fp.contains("g != gen"))
        val sc = ui("Screens.kt")
        assertTrue("HomeState.clear 要作废进行中的加载", sc.contains("fun clear() { FnPersons.reset();"))
    }

    @Test fun davAllPersonsDoesNotSkeletonDuringRecognition() {
        val p = ui("Persons.kt")
        val i = p.indexOf("private fun DavAllPersons(")
        val body = p.substring(i, p.indexOf("private fun LogPersonsView(", i))
        assertTrue(body.contains("val loading = fl.persons.isEmpty() && fl.clustering"))
        assertFalse("后台识别（fl.running）不能让骨架一直挂着", body.contains("(fl.running || fl.clustering)"))
        assertTrue("识别中显示进度", body.contains("working = fl.running"))
        assertTrue("索引读进来后再归类", body.contains("snapshotFlow { lib.photos.size }") && body.contains("lib.ensure()"))
    }

    @Test fun pageStateIsLogged() {
        val p = ui("Persons.kt")
        assertTrue(p.contains("LogPersonsView(\"fn\"")); assertTrue(p.contains("LogPersonsView(\"dav\""))
        assertTrue(ui("FnPersons.kt").contains("timed out after"))
    }
}

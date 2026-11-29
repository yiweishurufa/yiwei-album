package com.hark.shiguang

import com.hark.shiguang.data.ApiException
import com.hark.shiguang.data.DayCount
import com.hark.shiguang.data.FnBadResponse
import com.hark.shiguang.data.FnPersonsNet
import com.hark.shiguang.data.Repo
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * 1.7.47 用户 2026-11-30 03:36「好像还是」：全部人物页「人物加载超时（20 秒没有结果）」。
 * 覆盖：失败分类（超时 / 连不上 / 登录过期 / 回应不对 各一句、能被 ErrorKind 归到对的按钮）、回应检查、日志里的回应开头打码、
 * 人物照片按天分段、WebDAV 不出现网络超时文案、诊断日志路径全仓统一、人物请求走独立可取消客户端（源码检查）。
 */
class PersonsNetTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private fun src(rel: String): String = File(root, rel).readText()

    private fun timeoutEx(): TimeoutCancellationException = runBlocking {
        try { withTimeout(1) { delay(1_000) }; error("no timeout") } catch (e: TimeoutCancellationException) { e }
    }

    // ------------------------------------------------------------ 分类

    @Test fun timeoutIsItsOwnKind() {
        assertEquals(PersonsFailKind.TIMEOUT, PersonsLoad.classify(timeoutEx()).kind)
        assertEquals(PersonsFailKind.TIMEOUT, PersonsLoad.classify(java.net.SocketTimeoutException("timeout")).kind)
        assertEquals(PersonsFailKind.TIMEOUT, PersonsLoad.classify(java.net.SocketTimeoutException("Read timed out")).kind)
        // 连接超时是连不上，不是飞牛慢
        assertEquals(PersonsFailKind.NETWORK, PersonsLoad.classify(java.net.SocketTimeoutException("failed to connect to /192.168.1.5 (port 5666) after 15000ms: connect timed out")).kind)
    }

    @Test fun networkFailuresSayCannotConnect() {
        for (e in listOf(java.net.UnknownHostException("nas.local"), java.net.ConnectException("ECONNREFUSED"), java.io.IOException("unexpected end of stream"),
            ApiException(-1, "无法连接 NAS：网络错误"))) {
            val f = PersonsLoad.classify(e)
            assertEquals("$e", PersonsFailKind.NETWORK, f.kind)
            assertEquals("$e → ${f.text}", ErrorKind.NETWORK, ErrorKind.of(f.text))   // 「重试」按钮
        }
    }

    @Test fun expiredLoginAsksToSignInAgain() {
        for (e in listOf(ApiException(401, "x"), ApiException(5001, "x"), ApiException(4224, "x"), ApiException(4352, "用户名或密码错误"))) {
            val f = PersonsLoad.classify(e)
            assertEquals("$e", PersonsFailKind.LOGIN, f.kind)
            assertEquals(ErrorKind.AUTH, ErrorKind.of(f.text))   // 「修改账号」按钮
        }
    }

    @Test fun unexpectedResponsePointsToDiagLog() {
        val f = PersonsLoad.classify(FnBadResponse(200, "返回的是网页，可能被访问码或反向代理拦住"))
        assertEquals(PersonsFailKind.BAD_RESPONSE, f.kind)
        assertTrue(f.text.contains(PersonsLoad.DIAG_PATH))
        assertEquals("回应不对不能被当成「找不到位置」或网络问题", ErrorKind.OTHER, ErrorKind.of(f.text))
        assertTrue(PersonsLoad.classify(FnBadResponse(200, "飞牛开启了访问码", challenge = true)).text.contains("访问码"))
    }

    @Test fun timeoutTextIsNotTheOld20s() {
        assertFalse(PersonsLoad.TIMEOUT_TEXT.contains("20 秒"))
        assertTrue(PersonsLoad.TIMEOUT_TEXT.contains("${PersonsLoad.TIMEOUT_MS / 1000} 秒"))
        assertTrue(PersonsLoad.PHOTOS_TIMEOUT_TEXT.contains("${PersonsLoad.TIMEOUT_MS / 1000} 秒"))
        assertTrue(PersonsLoad.SLOW_MS < PersonsLoad.TIMEOUT_MS)
    }

    // ------------------------------------------------------------ 回应检查

    private fun expectThrows(block: () -> Unit): Throwable { try { block() } catch (t: Throwable) { return t }; fail("应该抛出"); error("") }

    @Test fun checkResponses() {
        FnPersonsNet.check(200, "{\"code\":0,\"data\":{\"list\":[]}}", JSONObject("{\"code\":0,\"data\":{\"list\":[]}}"), false)
        val html = "<!DOCTYPE html><html>login</html>"
        assertTrue(expectThrows { FnPersonsNet.check(200, html, FnPersonsNet.parseJson(html), false) } is FnBadResponse)
        assertTrue(expectThrows { FnPersonsNet.check(401, "", null, false) } is ApiException)
        val j5001 = JSONObject("{\"code\":5001,\"msg\":\"token expired\"}")
        assertEquals(401, (expectThrows { FnPersonsNet.check(200, j5001.toString(), j5001, false) } as ApiException).code)
        val j5000 = JSONObject("{\"code\":5000,\"msg\":\"sign error\"}")
        val bad = expectThrows { FnPersonsNet.check(200, j5000.toString(), j5000, false) } as FnBadResponse
        assertTrue(bad.what.contains("sign error"))
        assertTrue(expectThrows { FnPersonsNet.check(502, "Bad Gateway", null, false) } is FnBadResponse)
        assertTrue((expectThrows { FnPersonsNet.check(200, html, null, true) } as FnBadResponse).challenge)
        assertEquals(null, FnPersonsNet.parseJson("not json"))
    }

    @Test fun previewMasksNamesAndIsShort() {
        val body = "{\"code\":0,\"data\":{\"list\":[{\"id\":1,\"name\":\"妈妈\",\"faceId\":11,\"itemCount\":30},\n{\"id\":2,\"personName\":\"张三\"}" + "x".repeat(500)
        val p = FnPersonsNet.preview(body)
        assertFalse(p.contains("妈妈")); assertFalse(p.contains("张三"))
        assertTrue(p.contains("\"name\":\"*\"")); assertTrue(p.contains("faceId"))
        assertTrue(p.length <= 200); assertFalse(p.contains("\n"))
    }

    @Test fun listParamsMatchPublicNotes() {
        assertEquals("getAll=true&limit=-1&orderBy=0", FnPersonsNet.query(FnPersonsNet.listParams(-1)))
        assertEquals("/api/v1/ai-person/list", FnPersonsNet.PATH)
    }

    // ------------------------------------------------------------ 人物照片按天分段

    private fun d(day: Int, n: Int) = DayCount(2026, 11, day, n)

    @Test fun daySlicesCoverTheWindow() {
        val days = listOf(d(30, 3), d(29, 5), d(28, 2))
        assertEquals(listOf(Triple(30, 0, 3), Triple(29, 0, 2)), Repo.daySlices(days, 0, 5).map { Triple(it.day.day, it.offset, it.limit) })
        assertEquals(listOf(Triple(29, 2, 3), Triple(28, 0, 2)), Repo.daySlices(days, 5, 5).map { Triple(it.day.day, it.offset, it.limit) })
        assertEquals(listOf(Triple(29, 1, 1)), Repo.daySlices(days, 4, 1).map { Triple(it.day.day, it.offset, it.limit) })
        assertTrue(Repo.daySlices(days, 10, 5).isEmpty())
        assertTrue(Repo.daySlices(listOf(d(1, 0), d(2, 0)), 0, 5).isEmpty())
        // 每段之和 = 窗口内的张数
        for (o in 0..10) for (l in 1..6) assertEquals("$o/$l", minOf(l, maxOf(0, 10 - o)), Repo.daySlices(days, o, l).sumOf { it.limit })
    }

    // ------------------------------------------------------------ 源码检查

    @Test fun personsRequestUsesOwnCancellableClient() {
        val net = src("data${File.separator}FnPersonsNet.kt")
        assertTrue("独立 Dispatcher", net.contains(".dispatcher(Dispatcher()"))
        assertTrue("独立连接池", net.contains(".connectionPool(ConnectionPool("))
        assertTrue("取消时真正取消请求", net.contains("cont.invokeOnCancellation { call.cancel() }") && net.contains("call.enqueue("))
        assertFalse("不能再用阻塞的 execute()", net.contains(".execute()"))
        val fp = src("ui${File.separator}FnPersons.kt")
        assertTrue("失败按类别给文案", fp.contains("PersonsLoad.classify(e)"))
        assertTrue("日志写卡在哪一步", fp.contains("tr.waiting()") && fp.contains("tr.steps()"))
        assertTrue("先出第一屏", fp.contains("FnPersonsNet.FIRST_PAGE"))
        assertFalse("人物列表不再走共用客户端", src("data${File.separator}FnClient.kt").contains("ai-person/list\""))
        // 人物照片：先按公开协议的写法（album_id + personId + 一天的 start/end，驼峰与下划线各一份）
        val fc = src("data${File.separator}FnClient.kt")
        assertTrue(fc.contains("\"album_id\" to personId, \"personId\" to personId"))
        assertTrue(fc.contains("photoLibrary/timeLine"))
    }

    @Test fun davNeverShowsNetworkTimeout() {
        assertEquals(PersonsView.WORKING, PersonsLoad.view(0, loading = true, error = null, waitedMs = PersonsLoad.TIMEOUT_MS * 2, local = true))
        assertEquals(PersonsView.TIMEOUT, PersonsLoad.view(0, loading = true, error = null, waitedMs = PersonsLoad.TIMEOUT_MS * 2, local = false))
        val p = src("ui${File.separator}Persons.kt")
        val i = p.indexOf("private fun DavAllPersons(")
        val body = p.substring(i, p.indexOf("private fun LogPersonsView(", i))
        assertTrue(body.contains("local = true"))
        assertFalse(body.contains("TIMEOUT_TEXT"))
    }

    @Test fun diagLogPathIsTheSameEverywhere() {
        val bad = ArrayList<String>()
        root.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            f.readLines().forEachIndexed { n, line ->
                val code = line.trimStart()
                if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/**")) return@forEachIndexed
                if (line.contains("关于 → 反馈与帮助")) bad += "${f.name}:${n + 1}"
            }
        }
        assertEquals("诊断日志在「${PersonsLoad.DIAG_PATH}」：$bad", 0, bad.size)
        assertTrue(ErrorKind.OTHER.hint.contains(PersonsLoad.DIAG_PATH))
    }
}

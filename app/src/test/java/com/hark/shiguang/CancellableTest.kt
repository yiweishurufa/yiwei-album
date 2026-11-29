package com.hark.shiguang

import com.hark.shiguang.ui.SourceScan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.45（审计 P1-3）：协程被取消不再被当成「失败」。 */
class CancellableTest {
    @Test fun failureIsResultWhileActive() = runBlocking {
        val r = suspendRunCatching { error("boom") }
        assertTrue(r.isFailure)
        assertEquals("boom", r.exceptionOrNull()?.message)
        assertEquals(3, suspendRunCatching { 3 }.getOrNull())
    }

    /** 里面的 withTimeout 超时仍算失败（调用方原来的超时处理不变）。 */
    @Test fun innerTimeoutIsStillAFailure() = runBlocking {
        val r = suspendRunCatching { withTimeout(10) { delay(1_000) } }
        assertTrue(r.exceptionOrNull() is CancellationException)
    }

    /** 本协程被取消：往外抛，后面的「记失败」代码不会执行。 */
    @Test fun ownCancellationPropagates() = runBlocking {
        var recordedFailure = false
        var reachedAfter = false
        val started = Job()
        val j = launch {
            suspendRunCatching { started.complete(); delay(10_000) }.onFailure { recordedFailure = true }
            reachedAfter = true
        }
        started.join(); yield(); j.cancel(); j.join()
        assertTrue(!recordedFailure && !reachedAfter)
    }

    /** 本协程已取消时里面抛出的普通异常（如 OkHttp 的「Canceled」IOException）也按取消处理。 */
    @Test fun errorAfterCancelIsTreatedAsCancel() = runBlocking {
        var recordedFailure = false
        val j = launch {
            try { delay(10_000) } catch (_: CancellationException) {}
            suspendRunCatching { throw java.io.IOException("Canceled") }.onFailure { recordedFailure = true }
        }
        yield(); j.cancel(); j.join()
        assertTrue(!recordedFailure)
    }

    /**
     * 源码检查：协程块（LaunchedEffect / launch / async / withContext / withTimeout / withLock / collect …）和 suspend 函数里
     * 不得再用 runCatching，改用 suspendRunCatching。确实只包同步代码、又在非内联 lambda 里（不能调挂起函数）的，
     * 在同一行写注释「同步」豁免。
     */
    @Test fun noRunCatchingInsideCoroutines() {
        val root = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
        val open = Regex("""\b(LaunchedEffect|launch|async|withContext|withTimeout|withTimeoutOrNull|coroutineScope|supervisorScope|runBlocking|produceState|withLock|withPermit|repeatOnLifecycle|collect|collectLatest)\b""")
        val bad = ArrayList<String>()
        var scanned = 0
        for (f in root.walkTopDown().filter { it.extension == "kt" }) {
            val raw = f.readText()
            val rawLines = raw.lines()
            val s = SourceScan.strip(raw)
            val blocks = ArrayList<IntRange>()
            open.findAll(s).forEach { m ->
                var k = m.range.last + 1
                while (k < s.length && (s[k] == ' ' || s[k] == '\t')) k++
                if (k < s.length && s[k] == '(') { k = SourceScan.match(s, k, '(', ')') + 1; if (k <= 0) return@forEach; while (k < s.length && (s[k] == ' ' || s[k] == '\t')) k++ }
                if (k < s.length && s[k] == '{') { val e = SourceScan.match(s, k, '{', '}'); if (e > k) blocks += k..e }
            }
            Regex("""\bsuspend\s+fun\b[^{=]*""").findAll(s).forEach { m ->
                val k = m.range.last + 1
                if (k < s.length && s[k] == '{') { val e = SourceScan.match(s, k, '{', '}'); if (e > k) blocks += k..e }
            }
            Regex("""(?<![\w.])runCatching\s*\{""").findAll(s).forEach { m ->
                scanned++
                if (blocks.none { m.range.first in it }) return@forEach
                val line = SourceScan.lineOf(s, m.range.first)
                if (rawLines.getOrNull(line - 1)?.contains("同步") == true) return@forEach
                bad += "${f.relativeTo(root)}:$line"
            }
        }
        assertTrue("扫描失效", scanned > 100)
        assertEquals("协程里的 runCatching 会把取消当失败，请改用 suspendRunCatching：$bad", 0, bad.size)
    }
}

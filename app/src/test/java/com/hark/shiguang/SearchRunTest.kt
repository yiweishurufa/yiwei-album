package com.hark.shiguang

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P1-1 / P1-2：照片搜索 loading 卡住、旧结果覆盖新结果（源码检查：搜索跑在 Compose 协程里，没法在 JVM 单测里直接跑）。 */
class SearchRunTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private fun runBody(): String { val s = File(root, "ui/Screens.kt").readText(); val i = s.indexOf("fun SearchScreen()"); return s.substring(i, s.indexOf("LaunchedEffect(Unit)", i)) }

    @Test fun loadingResetInFinally() {
        val b = runBody()
        assertTrue("loading 要在 finally 里复位", Regex("""finally \{[^}]*SearchState\.loading = false""").containsMatchIn(b))
    }

    @Test fun previousSearchCancelledAndStaleResultsDropped() {
        val b = runBody()
        assertTrue("新搜索先取消上一次", b.contains("SearchState.job?.cancel()"))
        assertTrue(b.contains("SearchState.job = scope.launch"))
        assertTrue("写结果前比对代次", b.contains("if (gen != SearchState.gen) return@let"))
        val before = b.substring(0, b.indexOf(".let { r ->"))
        assertTrue("计算过程中不直接写全局说明 / 图中文字（旧搜索会串）", !before.contains("SearchState.note =") && !before.contains("SearchState.ocrPaths = ocrSet"))
        val st = File(root, "ui/Screens.kt").readText().let { it.substring(it.indexOf("object SearchState"), it.indexOf("object SearchState") + 1200) }
        assertTrue("reset 取消进行中的搜索", st.contains("fun reset() { job?.cancel()"))
    }
}

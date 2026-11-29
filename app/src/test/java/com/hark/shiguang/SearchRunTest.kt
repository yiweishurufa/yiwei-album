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
}

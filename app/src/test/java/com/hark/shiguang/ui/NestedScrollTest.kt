package com.hark.shiguang.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 1.7.44：播放器「选集」「播放设置」一打开就闪退——SidePanel 的内容区已经 verticalScroll，里面又套了一层 verticalScroll。
 * 外层给子项的最大高度是无穷大，内层测量时 checkScrollableContainerConstraints 抛 IllegalStateException（测量阶段，
 * playerSafe 接不住，lint 和普通单测也发现不了）。这里用源码检查拦住两类写法：
 * 1. 会把 content 放进纵向滚动容器的包装（SidePanel、AppDropdownMenu——Material 的 DropdownMenu 内部就是 verticalScroll），
 *    调用处的 lambda 里不得再出现纵向滚动 / Lazy 列表；
 * 2. 同一段代码里 `Column(…verticalScroll…) { … }` 的块里直接再放纵向滚动 / Lazy 列表。
 * 内层本身限定了高度（height / heightIn(max)）的除外——那样是合法的。
 */
class NestedScrollTest {
    private val root = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private val banned = listOf(".verticalScroll(", "LazyColumn(", "LazyVerticalGrid(", "LazyVerticalStaggeredGrid(")
    private val wrappers = listOf("SidePanel", "AppDropdownMenu")

    @Test fun scrollWrappersHoldNoNestedVerticalScroll() {
        val bad = ArrayList<String>()
        var calls = 0
        for (f in root.walkTopDown().filter { it.extension == "kt" }) {
            val s = SourceScan.strip(f.readText())
            for (w in wrappers) {
                Regex("""\b$w\(""").findAll(s).forEach { m ->
                    if (s.substring(maxOf(0, m.range.first - 4), m.range.first).contains("fun ")) return@forEach
                    val body = SourceScan.trailingLambda(s, m.range.last) ?: return@forEach
                    calls++
                    bad += offenders(body).map { "${f.name}:${SourceScan.lineOf(s, m.range.first)} $w 里有 $it" }
                }
            }
        }
        assertTrue("没找到 SidePanel 调用，检查是否失效", calls >= 6)
        assertEquals("滚动容器里又套了纵向滚动（会在测量时闪退）：$bad", 0, bad.size)
    }

    @Test fun scrollColumnsHoldNoNestedVerticalScroll() {
        val bad = ArrayList<String>()
        for (f in root.walkTopDown().filter { it.extension == "kt" }) {
            val s = SourceScan.strip(f.readText())
            Regex("""\b(Column|Box)\(""").findAll(s).forEach { m ->
                val close = SourceScan.match(s, m.range.last, '(', ')')
                if (close < 0) return@forEach
                val args = s.substring(m.range.last, close)
                if (!args.contains("verticalScroll(") || bounded(args)) return@forEach
                val body = SourceScan.trailingLambda(s, m.range.last) ?: return@forEach
                bad += offenders(body).map { "${f.name}:${SourceScan.lineOf(s, m.range.first)} 里有 $it" }
            }
        }
        assertEquals("纵向滚动的 Column 里又套了纵向滚动（会在测量时闪退）：$bad", 0, bad.size)
    }

    /** 检查本身：1.7.43 的写法必须被认出来。 */
    @Test fun scannerCatchesTheOldPlayerPanels() {
        val old = """
            SidePanel("选集", { panel = null }) {
                val cur = 1 // {
                Column(Modifier.verticalScroll(rememberScrollState())) { Text("a}") }
            }
        """.trimIndent()
        val s = SourceScan.strip(old)
        val body = SourceScan.trailingLambda(s, s.indexOf('('))!!
        assertEquals(listOf(".verticalScroll("), offenders(body))
        val ok = SourceScan.strip("""SidePanel("x", {}) { Column(Modifier.heightIn(max = 200.dp).verticalScroll(st)) { } }""")
        assertEquals(emptyList<String>(), offenders(SourceScan.trailingLambda(ok, ok.indexOf('('))!!))
    }

    private fun bounded(text: String) = Regex("""\bheight\(|heightIn\([^)]*max|requiredHeight\(""").containsMatchIn(text)

    /** 块里出现的被禁写法（所在行自身限高的不算）。 */
    private fun offenders(body: String): List<String> = body.lines().flatMap { line ->
        if (bounded(line)) emptyList() else banned.filter { line.contains(it) }
    }
}

/** 极简 Kotlin 源码扫描：去掉注释和字符串内容（保留长度与换行），配对括号，取调用后的尾随 lambda。 */
internal object SourceScan {
    fun strip(src: String): String {
        val out = src.toCharArray()
        var i = 0
        val n = src.length
        fun blank(a: Int, b: Int) { for (k in a until minOf(b, n)) if (out[k] != '\n') out[k] = ' ' }
        while (i < n) {
            when {
                src.startsWith("//", i) -> { val j = src.indexOf('\n', i).let { if (it < 0) n else it }; blank(i, j); i = j }
                src.startsWith("/*", i) -> { val j = src.indexOf("*/", i).let { if (it < 0) n else it + 2 }; blank(i, j); i = j }
                src.startsWith("\"\"\"", i) -> { val j = src.indexOf("\"\"\"", i + 3).let { if (it < 0) n else it + 3 }; blank(i + 3, j - 3); i = j }
                src[i] == '"' -> {
                    var j = i + 1
                    while (j < n && src[j] != '"' && src[j] != '\n') { if (src[j] == '\\') j++; j++ }
                    blank(i + 1, j); i = j + 1
                }
                src[i] == '\'' && i + 2 < n && (src[i + 2] == '\'' || src[i + 1] == '\\') -> {
                    val j = src.indexOf('\'', i + 2); blank(i + 1, j); i = j + 1
                }
                else -> i++
            }
        }
        return String(out)
    }

    fun match(s: String, open: Int, o: Char, c: Char): Int {
        var d = 0
        for (j in open until s.length) {
            if (s[j] == o) d++ else if (s[j] == c) { d--; if (d == 0) return j }
        }
        return -1
    }

    /** `name(` 的左括号位置 → 配对右括号之后紧跟的 `{ … }` 内容；没有尾随 lambda 返回 null。 */
    fun trailingLambda(s: String, openParen: Int): String? {
        val close = match(s, openParen, '(', ')')
        if (close < 0) return null
        var k = close + 1
        while (k < s.length && (s[k] == ' ' || s[k] == '\t')) k++
        if (k >= s.length || s[k] != '{') return null
        val end = match(s, k, '{', '}')
        return if (end < 0) null else s.substring(k + 1, end)
    }

    fun lineOf(s: String, pos: Int) = s.substring(0, pos).count { it == '\n' } + 1
}

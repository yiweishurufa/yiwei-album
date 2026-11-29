package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P0-2 / P0-4：分页列表重复追加同一页 → Lazy key 重复闪退。 */
class PagingGuardsTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun onlyOnePageRequestAtATime() {
        val g = PageGate()
        val t = g.begin()!!
        assertNull("翻页中再翻页不发请求", g.begin()); assertNull(g.begin())
        g.end(t); assertFalse(g.busy)
        assertTrue(g.begin() != null)
    }

    @Test fun resetDiscardsOlderResults() {
        val g = PageGate()
        val old = g.begin()!!
        val fresh = g.begin(reset = true)!!
        assertFalse("刷新后旧请求的结果作废", g.isCurrent(old)); assertTrue(g.isCurrent(fresh))
        g.end(old); assertTrue("旧请求结束时新请求还在跑", g.busy)
        assertNull(g.begin())
        g.end(fresh); assertFalse(g.busy)
    }

    @Test fun appendDistinctDropsRepeats() {
        val l = mutableListOf("a", "b")
        assertEquals(2, PageGate.appendDistinct(l, listOf("b", "c", "c", "d")) { it })
        assertEquals(listOf("a", "b", "c", "d"), l)
        assertEquals("同一页再追加一次什么都不加", 0, PageGate.appendDistinct(l, listOf("c", "d")) { it })
    }

    @Test fun recycleBinUsesGate() {
        val s = File(root, "ui/Pages.kt").readText()
        val recycle = s.substring(s.indexOf("fun RecycleScreen"), s.indexOf("fun RecycleScreen") + 2500)
        assertTrue(recycle.contains("gate.begin(reset)")); assertTrue(recycle.contains("appendDistinct(photos"))
        assertFalse("不再直接 addAll 整页", recycle.contains("photos.addAll(it)"))
    }

    @Test fun duplicatesPageUsesGate() {
        val s = File(root, "ui/Pages.kt").readText()
        val dup = s.substring(s.indexOf("fun DuplicatesScreen"), s.indexOf("fun DuplicatesScreen") + 2500)
        assertTrue(dup.contains("gate.begin(reset)")); assertTrue(dup.contains("appendDistinct(groups"))
        assertFalse("不再直接 addAll 整页", dup.contains("groups.addAll(it.groups)"))
    }
}

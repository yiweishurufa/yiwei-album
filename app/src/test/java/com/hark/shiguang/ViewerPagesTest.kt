package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P0-3：大图翻页 key 重复闪退。 */
class ViewerPagesTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun noDuplicatesKeepsListAndIndex() {
        val l = listOf("a", "b", "c")
        val (out, s) = ViewerPages.distinct(l, 2) { it }
        assertSame(l, out); assertEquals(2, s)
        assertEquals(0, ViewerPages.distinct(emptyList<String>(), 5) { it }.second)
    }

    @Test fun duplicatesRemovedAndStartFollowsPhoto() {
        val l = listOf("a", "b", "b", "c", "d")
        val (out, s) = ViewerPages.distinct(l, 3) { it }
        assertEquals(listOf("a", "b", "c", "d"), out); assertEquals("c", out[s])
        val (_, s2) = ViewerPages.distinct(l, 2) { it }
        assertEquals("点到第二个重复项时落在第一次出现的位置", 1, s2)
    }

    @Test fun sourceUsesUniqueKeys() {
        val v = File(root, "ui/Viewer.kt").readText()
        assertFalse("Pager key 不能用 id", v.contains("key = { photos[it].id }"))
        assertTrue(v.contains("ViewerPages.distinct(photosIn"))
        val tl = File(root, "ui/Screens.kt").readText().let { it.substring(it.indexOf("class TimelineSource"), it.indexOf("object HomeState")) }
        assertFalse("TimelineSource 追加要去重", Regex("""photos\.addAll\((l|it)\)""").containsMatchIn(tl))
    }
}

package com.hark.shiguang

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P1-5：大图删除完成后删错了那一张（按当前页移除）。源码检查。 */
class ViewerDeleteTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun removesByKeyNotCurrentPage() {
        val v = File(root, "ui/Viewer.kt").readText()
        assertFalse("不能按当前页移除", v.contains("val i = pager.currentPage; photos.removeAt(i)"))
        assertFalse(v.contains("val i = pager.currentPage; if (i in photos.indices) photos.removeAt(i)"))
        assertTrue(v.contains("photos.indexOfFirst { it.key == key }"))
        assertTrue("删除中不能再点删除", v.contains("if (p.key !in deleting) confirmDelete = true"))
    }
}

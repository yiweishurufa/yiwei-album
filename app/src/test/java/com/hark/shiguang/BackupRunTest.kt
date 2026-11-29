package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P1-3 / P1-4：手机备份重复上传、主线程逐条查询。 */
class BackupRunTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun inFlightItemsSkipped() {
        val l = listOf("content://m/1", "content://m/2", "content://m/3")
        assertEquals(listOf("content://m/1", "content://m/3"), BackupRunner.skipInFlight(l, setOf("content://m/2")) { it })
        assertEquals(l, BackupRunner.skipInFlight(l, emptySet()) { it })
    }

    @Test fun sourceMarksAndReleasesInFlight() {
        val s = File(root, "Backup.kt").readText()
        assertTrue(s.contains("skipInFlight(all, inFlight)"))
        assertTrue("上传结束（成功 / 失败 / 取消）都要移出在途", s.contains("} finally { inFlight.remove(key) }"))
    }
}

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

    @Test fun ledgerGroupedByCollection() {
        val (b, single) = LocalMediaReader.ledgerBatches(listOf(
            "content://media/external/images/media/12", "content://media/external/video/media/7",
            "content://media/external/images/media/13", "content://com.other/doc/abc", "file:///x/1"))
        assertEquals(listOf(12L, 13L), b["content://media/external/images/media"])
        assertEquals(listOf(7L), b["content://media/external/video/media"])
        assertEquals(listOf("content://com.other/doc/abc", "file:///x/1"), single)
    }

    @Test fun runOffMainThread() {
        val s = File(root, "Backup.kt").readText()
        assertTrue("备份整段在 IO 线程", s.contains("withContext(Dispatchers.IO) { runLocked(c, viaQueue) }"))
        assertTrue("待传清单分批查询", File(root, "Transfers.kt").readText().contains("_ID} IN ("))
    }
}

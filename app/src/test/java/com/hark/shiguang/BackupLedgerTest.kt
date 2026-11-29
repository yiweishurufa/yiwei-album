package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 1.7.44（审计 P0-3）：手机相册备份失败的照片不再被游标越过、永久漏传。 */
class BackupLedgerTest {
    private fun e(n: Int) = BackupLedger.Entry("content://media/external/images/media/$n", 1000L + n)

    @Test fun encodeDecodeRoundTrip() {
        val l = listOf(e(1), e(2), BackupLedger.Entry("content://x/y?a=b c", 5))
        assertEquals(l, BackupLedger.decode(BackupLedger.encode(l)))
        assertEquals(emptyList<BackupLedger.Entry>(), BackupLedger.decode("bad\n\n12\t\nx\tcontent://a\n"))
    }

    @Test fun planRetriesPendingFirstAndCursorCoversOnlyLedgeredItems() {
        val (order, cursor) = BackupLedger.plan(1000L, listOf(e(3), e(1)), listOf(e(5), e(3), e(6)))
        assertEquals(listOf(e(1), e(3), e(5), e(6)), order)   // 清单里的先传，新照片去重
        assertEquals(1006L, cursor)
        val (none, same) = BackupLedger.plan(1500L, emptyList(), emptyList())
        assertTrue(none.isEmpty()); assertEquals(1500L, same)
    }

    /** 模拟：一轮 5 张，第 2、4 张失败（含乱序完成）——下一轮必须还能找到它们，成功的不再传。 */
    @Test fun failedUploadsComeBackNextRun() {
        val dir = Files.createTempDirectory("ledger").toFile()
        try {
            resetCache()
            var since = 1000L
            val phone = (1..5).map { e(it) }
            fun fresh() = phone.filter { it.taken > since }
            // 第一轮
            val (order, cursor) = BackupLedger.plan(since, BackupLedger.pending(dir), fresh())
            BackupLedger.addAll(dir, fresh()); since = cursor
            val ok = order.filter { it != e(2) && it != e(4) }.reversed()   // 乱序完成
            ok.forEach { BackupLedger.remove(dir, listOf(it.uri)) }
            BackupLedger.flush()
            assertEquals(1005L, since)
            // 重新从磁盘读（模拟 App 重启）
            resetCache()
            assertEquals(listOf(e(2), e(4)), BackupLedger.pending(dir))
            val (order2, _) = BackupLedger.plan(since, BackupLedger.pending(dir), fresh())
            assertEquals(listOf(e(2), e(4)), order2)
            order2.forEach { BackupLedger.remove(dir, listOf(it.uri)) }
            assertEquals(0, BackupLedger.count(dir))
            assertTrue(!File(dir, "backup-pending.txt").exists())
        } finally { resetCache(); dir.deleteRecursively() }
    }

    /** 源码检查：游标不能再按「已成功的最大时间」推进。 */
    @Test fun cursorIsNoLongerAdvancedPerSuccess() {
        val src = listOf(File("src/main/java/com/hark/shiguang/Backup.kt"), File("app/src/main/java/com/hark/shiguang/Backup.kt")).first { it.exists() }.readText()
        assertTrue(!src.contains("maxOf(Store.backupSince, m.taken)"))
        assertTrue(src.contains("BackupLedger.addAll(") && src.indexOf("BackupLedger.addAll(") < src.indexOf("Store.backupSince = cursor"))
    }

    private fun resetCache() {
        BackupLedger::class.java.getDeclaredField("cache").apply { isAccessible = true }.set(BackupLedger, null)
    }
}

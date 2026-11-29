package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 1.7.44（审计 P0-6）：闪退后重开两三次，崩溃那次的日志还在；崩溃记录单独保存、只留最近 5 份。 */
class DiagRotateTest {
    @Test fun crashRunSurvivesThreeMoreLaunches() {
        val dir = Files.createTempDirectory("diag").toFile()
        try {
            File(dir, "current.log").writeText("start\n[CRASH] boom\n")
            repeat(Diag.KEEP_RUNS) { i ->
                Diag.rotate(dir)                                    // 下一次启动
                File(dir, "current.log").writeText("run ${i + 2}\n")
                val all = (1..Diag.KEEP_RUNS).map { Diag.runLog(dir, it) }.filter { it.exists() }.joinToString("") { it.readText() }
                assertTrue("第 ${i + 2} 次启动后崩溃那次的日志丢了", all.contains("[CRASH] boom"))
            }
            assertEquals("previous.log", Diag.runLog(dir, 1).name)   // 最近一份沿用旧文件名
            Diag.rotate(dir)                                        // 再启动一次才轮出去
            val all = (1..Diag.KEEP_RUNS).map { Diag.runLog(dir, it) }.filter { it.exists() }.joinToString("") { it.readText() }
            assertTrue(!all.contains("[CRASH] boom"))
            assertTrue(!File(dir, "previous-4.log").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun rotateWithoutCurrentKeepsEverything() {
        val dir = Files.createTempDirectory("diag").toFile()
        try {
            Diag.runLog(dir, 1).writeText("a")
            Diag.rotate(dir)
            assertEquals("a", Diag.runLog(dir, 1).readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun crashFilesKeepNewestFive() {
        val dir = Files.createTempDirectory("crash").toFile()
        try {
            val t0 = 1_764_000_000_000L
            repeat(8) { Diag.writeCrash(dir, t0 + it * 1000L, "crash $it") }
            val left = Diag.crashFiles(dir)
            assertEquals(Diag.KEEP_CRASHES, left.size)
            assertEquals("crash 7", left.first().readText())
            assertEquals("crash 3", left.last().readText())
        } finally { dir.deleteRecursively() }
    }
}

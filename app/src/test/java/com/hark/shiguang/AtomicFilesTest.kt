package com.hark.shiguang

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 1.7.49 审计 P0-6：用户整理的数据非原子写，被杀在写的瞬间就整份丢。 */
class AtomicFilesTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private fun tmpDir(): File = Files.createTempDirectory("atomic").toFile()
    private val parse: (String) -> String = { JSONObject(it).getString("v") }

    @Test fun writeThenReadAndKeepsBackup() {
        val d = tmpDir(); val f = File(d, "x.json")
        assertNull("第一次用：没有文件返回 null", AtomicFiles.read(f, "T", parse))
        AtomicFiles.write(f, """{"v":"1"}"""); AtomicFiles.write(f, """{"v":"2"}""")
        assertEquals("2", AtomicFiles.read(f, "T", parse))
        assertEquals("""{"v":"1"}""", AtomicFiles.bak(f).readText())
        assertFalse(File(d, "x.json.tmp").exists())
    }

    @Test fun halfWrittenMainFallsBackToBackupAndIsKept() {
        val d = tmpDir(); val f = File(d, "x.json")
        AtomicFiles.write(f, """{"v":"old"}"""); AtomicFiles.write(f, """{"v":"new"}""")
        f.writeText("""{"v":"ne""")   // 旧代码被杀在写的一半
        assertEquals("读坏了用备份", "old", AtomicFiles.read(f, "T", parse))
        assertTrue("坏文件留作 .broken", AtomicFiles.broken(f).readText().startsWith("""{"v":"ne"""))
        // 之后再写不覆盖 .broken，备份仍在
        AtomicFiles.write(f, """{"v":"3"}""")
        assertEquals("3", AtomicFiles.read(f, "T", parse)); assertTrue(AtomicFiles.broken(f).exists())
    }

    @Test fun killedBeforeRenameUsesTmp() {
        val d = tmpDir(); val f = File(d, "x.json")
        File(d, "x.json.tmp").writeText("""{"v":"tmp"}""")   // tmp 写完、改名前被杀，主文件已改名为 .bak
        AtomicFiles.bak(f).writeText("""{"v":"bak"}""")
        assertEquals("tmp", AtomicFiles.read(f, "T", parse))
        File(d, "x.json.tmp").writeText("""{"v":""")       // tmp 也只写了一半
        assertEquals("bak", AtomicFiles.read(f, "T", parse))
    }

    @Test fun deleteRemovesBackups() {
        val d = tmpDir(); val f = File(d, "x.json")
        AtomicFiles.write(f, """{"v":"1"}"""); AtomicFiles.write(f, """{"v":"2"}""")
        AtomicFiles.delete(f)
        assertNull("清空后不从备份复活", AtomicFiles.read(f, "T", parse))
    }

    @Test fun userDataFilesUseAtomicWrites() {
        // 每个文件里不许再有直接 writeText 覆盖这些名字
        mapOf("Hidden.kt" to "\$src.json", "FaceEdits.kt" to "edits.json", "Dav.kt" to "meta.json",
            "Movies.kt" to "progress.json", "Music.kt" to "File(dir, name)").forEach { (file, name) ->
            val s = File(root, file).readText()
            assertTrue("$file 应使用 AtomicFiles.write", s.contains("AtomicFiles.write("))
            s.lines().filter { it.contains(name) && it.contains(".writeText(") }.forEach { throw AssertionError("$file 仍直接覆盖写：$it") }
        }
        listOf("library.json", "shows.json", "fixes.json", "config.json").forEach { n ->
            File(root, "Movies.kt").readLines().filter { it.contains("\"$n\"") && it.contains(".writeText(") }.forEach { throw AssertionError("Movies.kt 仍直接覆盖写：$it") }
        }
        val r = File(root, "DavRecycle.kt").readText()
        assertTrue(r.contains("AtomicFiles.write(file(acc)")); assertFalse(r.contains("file(acc).writeText("))
    }
}

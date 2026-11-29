package com.hark.shiguang

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P2-10：复制 GIF / 动图时报「图片还没加载出来」。源码检查。 */
class CopyImageTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun nonBitmapDrawablesAreDrawn() {
        val s = File(root, "ui/Ops.kt").readText()
        val c = s.substring(s.indexOf("fun copyImage("), s.indexOf("fun copyImage(") + 2000)
        assertTrue(c.contains("?.toBitmap(config ="))
    }
}

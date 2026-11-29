package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P1-9：分享同名覆盖、上一次分享的文件被删、默默只分享 30 张。 */
class ShareFilesTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun sameNamesGetNumbered() {
        assertEquals(listOf("IMG_0001.JPG", "IMG_0001 (1).JPG", "b.jpg", "img_0001 (2).jpg", "7"),
            ShareFiles.names(listOf("IMG_0001.JPG", "IMG_0001.JPG", "b.jpg", "img_0001.jpg", "")) { "7" })
        assertEquals(listOf("a_b.jpg"), ShareFiles.names(listOf("a/b.jpg")) { "x" })
    }

    @Test fun limitIsExplained() {
        assertNull(ShareFiles.limitNote(30))
        assertTrue(ShareFiles.limitNote(50)!!.contains("30"))
    }

    @Test fun eachShareHasItsOwnFolder() {
        val ops = File(root, "ui/Ops.kt").readText()
        val share = ops.substring(ops.indexOf("fun share(ctx"), ops.indexOf("fun copyImage("))
        assertFalse("不能再清空整个 share 目录", share.contains("deleteRecursively()"))
        assertTrue(share.contains("ShareFiles.names(") && share.contains("ShareFiles.limitNote("))
    }
}

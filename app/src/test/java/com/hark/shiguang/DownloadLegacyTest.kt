package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P1-8：Android 8 / 9 下载没申请存储权限、同名覆盖。 */
class DownloadLegacyTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun sameNameGetsSuffix() {
        assertEquals("IMG_0001.JPG", Transfers.uniqueName("IMG_0001.JPG") { false })
        val have = setOf("IMG_0001.JPG", "IMG_0001 (1).JPG")
        assertEquals("IMG_0001 (2).JPG", Transfers.uniqueName("IMG_0001.JPG") { it in have })
        assertEquals("noext (1)", Transfers.uniqueName("noext") { it == "noext" })
        assertEquals(".hidden (1)", Transfers.uniqueName(".hidden") { it == ".hidden" })
    }

    @Test fun legacyPermissionRequested() {
        val ops = File(root, "ui/Ops.kt").readText()
        assertTrue(ops.contains("ActivityCompat.requestPermissions(act, arrayOf(perm)"))
        val dl = ops.substring(ops.indexOf("fun download(ctx: Context"), ops.indexOf("fun download(ctx: Context") + 200)
        assertTrue("下载前检查权限", dl.contains("ensureGalleryWrite(ctx)"))
        val live = ops.substring(ops.indexOf("fun downloadLiveVideo"), ops.indexOf("fun downloadLiveVideo") + 200)
        assertTrue("存实况视频前检查权限", live.contains("ensureGalleryWrite(ctx)"))
    }
}

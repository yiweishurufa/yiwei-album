package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P1-11：Android 14「只允许部分照片」后自动备份静默不工作。 */
class MediaAccessTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun levels() {
        assertEquals(MediaAccess.Level.FULL, MediaAccess.level(full = true, partial = true))
        assertEquals(MediaAccess.Level.PARTIAL, MediaAccess.level(full = false, partial = true))
        assertEquals(MediaAccess.Level.NONE, MediaAccess.level(full = false, partial = false))
        assertNull(MediaAccess.backupProblem(MediaAccess.Level.FULL))
        assertTrue(MediaAccess.backupProblem(MediaAccess.Level.PARTIAL)!!.contains("全部允许"))
        assertNotNull(MediaAccess.backupProblem(MediaAccess.Level.NONE))
    }

    @Test fun android14AsksForUserSelected() {
        assertTrue(MediaAccess.requestPerms(34).contains("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))
        assertEquals(2, MediaAccess.requestPerms(33).size)
        val manifest = File(root.parentFile.parentFile.parentFile.parentFile, "AndroidManifest.xml").readText()
        assertTrue("清单要声明部分照片权限", manifest.contains("READ_MEDIA_VISUAL_USER_SELECTED"))
    }

    @Test fun backupReportsInsteadOfSilence() {
        assertTrue(File(root, "Backup.kt").readText().contains("MediaAccess.backupProblem(MediaAccess.level(c))"))
        val pages = File(root, "ui/Pages.kt").readText()
        assertTrue("备份页提示并引导去设置", pages.contains("MediaAccess.openAppSettings(ctx)") && pages.contains("accessProblem != null"))
    }
}

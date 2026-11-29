package com.hark.shiguang

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P2-15：android.media.ExifInterface 在 Android 9 及以下读不了 HEIC、方向 / GPS 读错。 */
class ExifLibTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun onlyAndroidxExif() {
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            assertFalse("${f.name} 仍用系统 ExifInterface", f.readText().contains("android.media.ExifInterface"))
        }
        assertTrue(File(root, "DavThumb.kt").readText().contains("androidx.exifinterface.media.ExifInterface"))
    }
}

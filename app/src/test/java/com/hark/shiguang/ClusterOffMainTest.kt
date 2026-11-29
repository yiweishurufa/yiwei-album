package com.hark.shiguang

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P0-5：整库人脸聚类不许在主线程同步调用（人多时 ANR）。 */
class ClusterOffMainTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun onlyBackgroundEntryPointsCluster() {
        // FaceLib.cluster 只允许在 Faces.clusterNow（Default 线程）和 Dav.kt 的 withContext(Default) 里调用
        val allowed = setOf("Faces.kt", "Dav.kt")
        root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name !in allowed }.forEach { f ->
            f.readLines().forEachIndexed { i, l ->
                val t = l.trimStart(); if (t.startsWith("//") || t.startsWith("*")) return@forEachIndexed
                assertFalse("${f.name}:${i + 1} 不要同步调 FaceLib.cluster：$l", Regex("""(Faces\.lib\([^)]*\)|\bfl)\.cluster\(""").containsMatchIn(l))
            }
        }
    }

    @Test fun hideReclustersInBackground() {
        val h = File(root, "Hidden.kt").readText()
        assertTrue(h.contains("Faces.reclusterLater("))
        val f = File(root, "Faces.kt").readText()
        val body = f.substring(f.indexOf("fun reclusterLater"), f.indexOf("fun reclusterLater") + 400)
        assertTrue("取库和聚类都在后台", body.contains("scope.launch") && body.contains("clusterNow("))
    }
}

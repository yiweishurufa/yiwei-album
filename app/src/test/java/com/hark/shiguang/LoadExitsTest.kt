package com.hark.shiguang

import com.hark.shiguang.data.Repo
import com.hark.shiguang.ui.FnPersons
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 1.7.45「每个加载都有出口」（审计 P1-1 / P1-2 / P1-6 / P1-10 / P1-14 / P1-16）：失败不再被当成「空」，骨架 / 转圈都有失败与超时出口。
 * 多为源码检查——这类问题出在界面状态拼装上，纯函数单测覆盖不到。
 */
class LoadExitsTest {
    private val ui = listOf(File("src/main/java/com/hark/shiguang/ui"), File("app/src/main/java/com/hark/shiguang/ui")).first { it.isDirectory }
    private fun src(name: String) = File(ui, name).readText()

    @Test fun placesFailureIsNotEmpty() {
        for (f in listOf("HomeDiscover.kt", "Collections.kt")) {
            val s = src(f)
            assertFalse("$f 不该再把地点失败记成空列表", s.contains("HomeState.places = emptyList()"))
            assertFalse(s.contains("loadPlacesWithRetry("))
            assertTrue("$f 应经 FnPlaces 加载地点", s.contains("FnPlaces.Ensure("))
            assertTrue("$f 地点失败要有重试", s.contains("FnPlaces.error"))
        }
    }

    @Test fun categoryFailureIsNotEmpty() {
        val s = src("Collections.kt")
        assertFalse("分类失败不能 getOrDefault(emptyList())", Regex("""smartCategories\([^)]*\) }\.getOrDefault""").containsMatchIn(s))
        assertFalse(s.contains("mediaCategories() }.getOrDefault"))
        assertTrue(s.contains("sceneErr") && s.contains("infoErr") && s.contains("mediaErr"))
    }

    @Test fun albumsGoThroughSharedLoad() {
        assertFalse(src("Collections.kt").contains("runCatching { Repo.albums() }"))
        assertFalse(src("Ops.kt").contains("runCatching { Repo.albums() }"))
        assertTrue(src("Ops.kt").contains("FnAlbums.error"))
        assertTrue(src("Screens.kt").contains("FnAlbums.reset()") && src("Screens.kt").contains("FnPlaces.reset()"))
    }

    /** 第一页加载中被取消后，再进页面还会加载（started 只在第一页完成后才为真）。 */
    @Test fun photoSourceStartsAgainAfterCancel() {
        val s = src("Screens.kt")
        assertFalse(s.contains("src.started = true"))
        assertTrue(s.contains("suspend fun start() { if (!started) next() }"))
        for (f in listOf("Screens.kt", "Persons.kt", "Extra.kt")) assertFalse("$f", src(f).contains("if (!src.started) { src.started = true"))
    }

    /** 服务端没给人脸 ID：不再拼 /face/0（全部 404 灰圈）。 */
    @Test fun missingFaceIdHasNoFaceUrl() {
        val r = Repo.parsePersons(JSONObject("""{"data":{"list":[{"id":7,"name":"A","photoCount":3},{"id":8,"name":"B","cover_face_id":42,"photoCount":2}]}}"""))
        assertEquals(listOf(0, 42), r.list.map { it.faceId })
        assertTrue(src("FnPersons.kt").contains("if (p.faceId != 0) return FnClient.abs(\"/p/api/v1/stream/face/"))
        assertTrue(FnPersons.logLine("t", 2, 0, 2, 5, "", noFace = 1).contains("1 without faceId"))
    }
}

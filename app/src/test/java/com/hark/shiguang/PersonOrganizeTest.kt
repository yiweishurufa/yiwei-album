package com.hark.shiguang

import com.hark.shiguang.data.Person
import com.hark.shiguang.data.Photo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 1.7.41 人物整理（用户 2026-11-29「参考飞牛相册的人物功能」）：排序 / 搜索 / 置顶、飞牛本机合并 / 移出 / 封面、
 * WebDAV 手动封面（edits.json 可选键 "c"，旧文件照常读）。
 */
class PersonOrganizeTest {
    private data class P(val id: String, val name: String, val n: Int)
    private fun sort(l: List<P>, pins: List<String> = emptyList()) = PersonOrder.sort(l, { it.id }, { it.name }, { it.n }, pins).map { it.id }

    // ------------------------------------------------------------ 排序 / 搜索 / 置顶

    @Test fun namedFirstByCountThenUnnamed() {
        val l = listOf(P("a", "", 50), P("b", "妈妈", 3), P("c", "爸爸", 30), P("d", "", 9), P("e", "  ", 99))
        // 已命名按张数（爸爸 30 > 妈妈 3），未命名（含只有空格的名字）按张数
        assertEquals(listOf("c", "b", "e", "a", "d"), sort(l))
    }

    @Test fun pinnedFirstNewestPinFirst() {
        val l = listOf(P("a", "", 50), P("b", "妈妈", 3), P("c", "爸爸", 30))
        assertEquals(listOf("a", "b", "c"), sort(l, listOf("a", "b")))
        assertEquals(listOf("b", "c", "a"), sort(l, listOf("b", "zz")))   // 不存在的置顶 id 不影响
    }

    @Test fun pinListToggle() {
        assertEquals(listOf("x"), PinList.toggle(emptyList(), "x"))
        assertEquals(listOf("y", "x"), PinList.toggle(listOf("x"), "y"))   // 最近置顶的在前
        assertEquals(listOf("y"), PinList.toggle(listOf("y", "x"), "x"))
        assertEquals(listOf("a", "b"), PinList.parse(" a, b,,a "))
        assertEquals("a,b", PinList.encode(listOf("a", "b")))
    }

    @Test fun searchAndSections() {
        assertTrue(PersonOrder.matches("Alice 王", " alice "))
        assertTrue(PersonOrder.matches("", ""))
        assertFalse(PersonOrder.matches("", "王"))
        val l = listOf(P("a", "王小明", 5), P("b", "", 9), P("c", "小红", 2))
        val (named, unnamed) = PersonOrder.sections(l, { it.name }, "")
        assertEquals(listOf("a", "c"), named.map { it.id }); assertEquals(listOf("b"), unnamed.map { it.id })
        val (n2, u2) = PersonOrder.sections(l, { it.name }, "小")
        assertEquals(listOf("a", "c"), n2.map { it.id }); assertTrue("搜索时未命名人物不出现", u2.isEmpty())
    }

    @Test fun mergePhotosDedupRemovedNewestFirst() {
        data class Ph(val id: Int, val t: String)
        val a = listOf(Ph(1, "2024:01:02 10:00:00"), Ph(2, "2023:05:01 08:00:00"))
        val b = listOf(Ph(2, "2023:05:01 08:00:00"), Ph(3, "2025:07:01 09:00:00"), Ph(4, "2022:01:01 00:00:00"))
        val r = PersonOrder.mergePhotos(listOf(a, b), { it.id }, { it.t }, removed = setOf(4))
        assertEquals(listOf(3, 1, 2), r.map { it.id })
    }

    // ------------------------------------------------------------ 飞牛本机合并 / 移出 / 封面

    private fun person(id: Int, name: String, n: Int) = Person(id, name, id * 10, n)

    @Test fun fnMergeChainsAndApply() {
        var d = FnPersonEditsData()
        d = d.merge(2, 1)!!                    // 2 → 1
        d = d.merge(3, 2)!!                    // 3 → 2 的根 = 1
        assertEquals(1, d.root(3)); assertEquals(1, d.root(2)); assertEquals(1, d.root(1))
        assertNull("同一组不能再合并", d.merge(3, 1))
        assertNull("自己合并自己", d.merge(5, 5))
        assertEquals(listOf(1, 2, 3), d.members(1, listOf(1, 2, 3, 4)))
        val out = d.apply(listOf(person(1, "", 10), person(2, "妈妈", 5), person(3, "", 2), person(4, "爸爸", 7)))
        assertEquals(listOf(1, 4), out.map { it.id })
        assertEquals("妈妈", out[0].name)       // 根没名字时用组里第一个有名字的
        assertEquals(17, out[0].count)
    }

    @Test fun fnMergeRepointsGroupAndMovesEdits() {
        var d = FnPersonEditsData().merge(2, 1)!!.remove(1, listOf(100)).withCover(1, "100/u")
        d = d.merge(1, 9)!!                    // 整组 1（含 2）并到 9
        assertEquals(9, d.root(2)); assertEquals(9, d.root(1))
        assertEquals(setOf(100), d.removedOf(9)); assertTrue(d.removedOf(1).isEmpty())
        assertEquals("100/u", d.cover[9])
    }

    @Test fun fnRemoveRestoreUnmergeAndCount() {
        var d = FnPersonEditsData().merge(2, 1)!!.remove(1, listOf(7, 8)).remove(1, emptyList())
        assertEquals(setOf(7, 8), d.removedOf(1))
        assertEquals(13, d.apply(listOf(person(1, "A", 10), person(2, "", 5)))[0].count)
        assertEquals(0, d.apply(listOf(person(1, "A", 1)))[0].count)   // 不会减成负数
        d = d.restore(1); assertTrue(d.removedOf(1).isEmpty())
        d = d.unmergeAll(1); assertEquals(2, d.root(2))
        assertTrue(d.isEmpty)
    }

    @Test fun fnRootMissingUsesLargestMember() {
        val d = FnPersonEditsData().merge(2, 1)!!.merge(3, 1)!!
        val out = d.apply(listOf(person(2, "", 4), person(3, "", 9)))   // 1 在飞牛上已不存在
        assertEquals(1, out.size); assertEquals(3, out[0].id); assertEquals(13, out[0].count)
    }

    @Test fun fnEncodeDecodeAndBadData() {
        val d = FnPersonEditsData().merge(2, 1)!!.remove(1, listOf(5, 6)).withCover(1, "5/abc")
        assertEquals(d, FnPersonEditsData.decode(d.encode()))
        assertEquals(FnPersonEditsData(), FnPersonEditsData.decode(""))
        assertEquals(FnPersonEditsData(), FnPersonEditsData.decode("{坏的"))
        // 环（坏数据）不会死循环
        val loop = FnPersonEditsData(into = mapOf(1 to 2, 2 to 1))
        assertEquals(1, loop.root(1))
    }

    @Test fun fnNoUnverifiedWriteEndpoints() {
        // 飞牛合并 / 移出 / 封面没有公开接口：不能在代码里编一个去试用户的 NAS
        val root = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
        val code = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.joinToString("\n") { it.readText() }
        listOf("ai-person/merge", "ai-person/remove", "ai-person/cover", "ai-person/hide").forEach {
            assertFalse("不应调用未验证的飞牛接口 $it", code.contains(it))
        }
        assertTrue("飞牛本机合并要写明「仅本机」", File(root, "ui/FnPersons.kt").readText().contains("（仅本机）"))
    }

    // ------------------------------------------------------------ WebDAV 手动封面

    private fun photo(path: String) = Photo(
        id = path.hashCode(), uuid = path, isVideo = false, isLive = false, fileName = path, time = "2024:01:01 00:00:00", width = 1, height = 1,
        duration = 0, collected = false, thumbS = "", thumbM = "", original = "", video = null, make = "", model = "", fNumber = "", exposure = "",
        iso = "", focal = "", size = 1, geo = "", path = path, source = "dav1", cloudPath = path,
    )

    @Test fun davCoverPersistsAndFallsBack() {
        val dir = Files.createTempDirectory("edits").toFile()
        val f1 = FaceRec("f1", "/a.jpg", 0.99f, FloatArray(2)); val f2 = FaceRec("f2", "/b.jpg", 0.80f, FloatArray(2))
        val byPath = mapOf("/a.jpg" to photo("/a.jpg"), "/b.jpg" to photo("/b.jpg"))
        val e = FaceEdits(dir)
        val p0 = FacePerson("f1", "", "f1", listOf(f1, f2), byPath.values.toList())
        assertTrue(e.setCover(p0, "/b.jpg"))
        assertFalse("照片里没有这个人的脸", e.setCover(p0, "/c.jpg"))
        val g = e.group["f1"]!!
        // 重新读文件：封面还在
        val e2 = FaceEdits(dir)
        val (vis, _) = e2.build(listOf(listOf(f1, f2)), byPath, emptyMap()) { false }
        assertEquals("f2", vis.single().cover); assertEquals(g, vis.single().group)
        // 封面那张脸被移出 → 回到置信度最高的脸
        e2.removePhotos(vis.single(), setOf("/b.jpg"))
        val (vis2, _) = e2.build(listOf(listOf(f1, f2)), byPath, emptyMap()) { false }
        assertEquals("f1", vis2.single().cover)
        assertTrue(File(dir, "edits.json").readText().contains("\"c\""))
        dir.deleteRecursively()
    }

    @Test fun davOldEditsFileWithoutCoverStillReads() {
        val dir = Files.createTempDirectory("edits").toFile()
        File(dir, "edits.json").writeText("""{"g":{"f1":"gA","f2":"gA"},"x":[],"xf":{},"h":[]}""")
        val f1 = FaceRec("f1", "/a.jpg", 0.70f, FloatArray(2)); val f2 = FaceRec("f2", "/b.jpg", 0.95f, FloatArray(2))
        val byPath = mapOf("/a.jpg" to photo("/a.jpg"), "/b.jpg" to photo("/b.jpg"))
        val (vis, _) = FaceEdits(dir).build(listOf(listOf(f1, f2)), byPath, emptyMap()) { false }
        assertEquals("f2", vis.single().cover); assertEquals("gA", vis.single().group)
        dir.deleteRecursively()
    }
}

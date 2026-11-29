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
 * 1.7.48 用户 2026-11-30「人物添加姓名闪退」。
 *  - WebDAV：改名不再在主线程拿人脸库的锁、写整份 faces.json（后台识别持锁时主线程卡死 → 系统结束 App）；
 *    人物整理后的重新归类也不在主线程算（源码检查）。
 *  - WebDAV：脸 id 撞号（路径 32 位哈希）时人物 key 仍唯一（列表 key 重复会闪退）。
 *  - 飞牛：命名只存本机（可选键 "n"），不再猜飞牛写接口。
 */
class PersonRenameTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private fun code(rel: String): String = File(root, rel).readLines()
        .filterNot { val t = it.trimStart(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/**") }.joinToString("\n")
    private fun uiFiles(): List<File> = File(root, "ui").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    // ------------------------------------------------------------ 飞牛本机命名

    private fun person(id: Int, name: String, n: Int) = Person(id, name, id * 10, n)

    @Test fun fnLocalNameOverridesServerAndClears() {
        val d = FnPersonEditsData().withName(1, "  妈妈 ")!!
        assertEquals("妈妈", d.names[1])
        val out = d.apply(listOf(person(1, "", 5), person(2, "飞牛名", 3)))
        assertEquals(listOf("妈妈", "飞牛名"), out.map { it.name })
        assertEquals(listOf(5, 3), out.map { it.count })
        assertNull("名字没变返回 null（不写盘、不弹撤销）", d.withName(1, "妈妈"))
        val cleared = d.withName(1, " ")!!
        assertTrue(cleared.names.isEmpty()); assertTrue(cleared.isEmpty)
        assertEquals("清掉本机名字后回到飞牛给的名字", "飞牛名", FnPersonEditsData().withName(2, "x")!!.withName(2, "")!!.apply(listOf(person(2, "飞牛名", 3)))[0].name)
    }

    @Test fun fnLocalNameFollowsMergeAndPersists() {
        val d = FnPersonEditsData().withName(2, "小明")!!.merge(2, 1)!!
        assertEquals("被合并人物的名字挪到合并后的那位", "小明", d.names[1]); assertFalse(2 in d.names)
        assertEquals("小明", d.apply(listOf(person(1, "", 4), person(2, "", 6))).single().name)
        val kept = FnPersonEditsData().withName(1, "甲")!!.withName(2, "乙")!!.merge(2, 1)!!
        assertEquals("合并到的那位已有名字时不覆盖", "甲", kept.names[1])
        assertEquals(d, FnPersonEditsData.decode(d.encode()))
        assertTrue(d.encode().contains("\"n\""))
        // 1.7.47 及以前写的数据没有 "n"：照常读
        val old = FnPersonEditsData.decode("""{"m":{"2":1},"x":{},"c":{}}""")
        assertTrue(old.names.isEmpty()); assertEquals(1, old.root(2))
        assertFalse("没有本机名字时不写 n（旧版本读得懂）", FnPersonEditsData().merge(2, 1)!!.encode().contains("\"n\""))
    }

    @Test fun fnNoGuessedRenameEndpoints() {
        val all = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.joinToString("\n") { it.readText() }
        listOf("ai-person/update", "ai-person/rename", "ai-person/name", "renamePerson(").forEach {
            assertFalse("不应再猜飞牛改名接口：$it", all.contains(it))
        }
        val fn = code("ui/FnPersons.kt")
        assertTrue(fn.contains("withName(") && fn.contains("toastUndo(") && fn.contains("（仅本机）"))
    }

    // ------------------------------------------------------------ WebDAV：主线程不碰人脸库锁

    @Test fun davRenameAndReclusterNotOnMainThread() {
        val faces = code("Faces.kt")
        assertFalse("FaceLib 不应再有界面可直接调的同步 rename", Regex("""fun rename\(p: FacePerson""").containsMatchIn(faces))
        assertTrue(faces.contains("@Synchronized fun renameBlocking("))
        assertTrue(faces.contains("fun rename(fl: FaceLib, p: FacePerson, name: String)") && faces.contains("fun edited(fl: FaceLib, lib: DavLib"))
        for (f in uiFiles()) {
            val lines = code(f.relativeTo(root).path).lines()
            lines.forEachIndexed { i, l ->
                assertFalse("${f.name}:${i + 1} 界面里不要直接调 FaceLib.cluster（主线程会卡在库锁上）：$l", Regex("""\bfl\.cluster\(""").containsMatchIn(l))
                assertFalse("${f.name}:${i + 1} 人物改名走 Faces.rename：$l", Regex("""\b(fl|lib\([^)]*\))\.rename\(""").containsMatchIn(l))
                if (l.contains("renameBlocking(")) assertTrue("${f.name}:${i + 1} renameBlocking 只能放在 Faces.edited 的后台块里：$l", l.contains("Faces.edited("))
            }
        }
    }

    @Test fun collectionsNamingDialogNotInsideLazyRow() {
        val c = code("ui/Collections.kt")
        assertFalse("合集页人物栏在懒加载列表里，命名框要放首页层", c.contains("InputDialog(\"给人物命名\""))
        assertTrue(c.contains("HomeState.renamePerson = p"))
    }

    // ------------------------------------------------------------ WebDAV：人物 key 唯一

    private fun photo(path: String) = Photo(
        id = path.hashCode(), uuid = path, isVideo = false, isLive = false, fileName = path, time = "2024:01:01 00:00:00", width = 1, height = 1,
        duration = 0, collected = false, thumbS = "", thumbM = "", original = "", video = null, make = "", model = "", fNumber = "", exposure = "",
        iso = "", focal = "", size = 1, geo = "", path = path, source = "dav1", cloudPath = path,
    )

    @Test fun davPersonKeysStayUniqueWhenFaceIdsCollide() {
        val dir = Files.createTempDirectory("edits").toFile()
        // 两张不同照片的路径哈希相同 → 两张脸都叫 "h_0"，分属两个人
        val a1 = FaceRec("h_0", "/a1.jpg", 0.70f, FloatArray(2)); val a2 = FaceRec("a2_0", "/a2.jpg", 0.95f, FloatArray(2))
        val b1 = FaceRec("h_0", "/b1.jpg", 0.60f, FloatArray(2)); val b2 = FaceRec("b2_0", "/b2.jpg", 0.90f, FloatArray(2))
        val byPath = listOf("/a1.jpg", "/a2.jpg", "/b1.jpg", "/b2.jpg").associateWith { photo(it) }
        // 两位都已有手动分组（置顶 / 合并过），走分组路径（不看「至少几张照片」的设置）
        File(dir, "edits.json").writeText("""{"g":{"a2_0":"gA","b2_0":"gB"},"x":[],"xf":{},"h":[]}""")
        // 第一位改名时锚点是 h_0（名字记在 h_0 上）→ 以前两位人物都选 h_0 当 key
        val (vis, _) = FaceEdits(dir).build(listOf(listOf(a1, a2), listOf(b1, b2)), byPath, mapOf("h_0" to "张三")) { false }
        assertEquals(2, vis.size)
        assertEquals("人物 key 必须唯一（列表 key）", 2, vis.map { it.key }.toSet().size)
        assertEquals(1, vis.count { it.name == "张三" })
        dir.deleteRecursively()
    }
}

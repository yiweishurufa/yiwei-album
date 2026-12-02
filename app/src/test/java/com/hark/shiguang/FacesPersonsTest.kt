package com.hark.shiguang

import com.hark.shiguang.data.Repo
import com.hark.shiguang.ui.FnPersons
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 1.7.39 用户 2026-11-29：「现在人脸识别识别出来的人物呢？」——飞牛和 WebDAV 都看不到人物。
 * 覆盖：飞牛人物解析兜底、失败不再记成空列表 / 整栏不再静默消失（源码检查）、WebDAV 人脸记录读不出时的兜底文件、
 * 发现页不等联网刷新就聚类（源码检查）、[FACES] 诊断日志行。
 */
class FacesPersonsTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }
    private fun src(rel: String): String = File(root, rel).readLines()
        .filterNot { val t = it.trimStart(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/**") }.joinToString("\n")
    private fun allCode(): Map<String, String> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.associate { it.relativeTo(root).path to src(it.relativeTo(root).path) }

    // ------------------------------------------------------------ 飞牛人物解析

    @Test fun parsesClassicShape() {
        val j = JSONObject("""{"code":0,"data":{"list":[{"id":1,"name":"妈妈","faceId":11,"itemCount":30},{"id":2,"name":null,"faceId":12,"itemCount":0},{"id":3,"name":"","faceId":13,"itemCount":5}]}}""")
        val r = Repo.parsePersons(j)
        assertEquals(listOf(1, 3), r.list.map { it.id })
        assertEquals("妈妈", r.list[0].name)
        assertEquals(30, r.list[0].count)
        assertEquals(3, r.raw); assertEquals(1, r.zero)
    }

    @Test fun countFieldRenamedOrMissingKeepsPersons() {
        // 以前只认 itemCount：字段改名 / 不给张数时，全部被当成 0 张过滤掉 → 人物一栏消失
        val renamed = Repo.parsePersons(JSONObject("""{"data":{"list":[{"id":1,"name":"A","faceId":1,"photoCount":8}]}}"""))
        assertEquals(1, renamed.list.size); assertEquals(8, renamed.list[0].count)
        val missing = Repo.parsePersons(JSONObject("""{"data":{"list":[{"id":1,"name":"A","faceId":1},{"id":2,"name":"null","faceId":2}]}}"""))
        assertEquals(2, missing.list.size); assertEquals("", missing.list[1].name)
    }

    @Test fun otherListShapesAndAllZero() {
        assertEquals(1, Repo.parsePersons(JSONObject("""{"data":[{"id":7,"faceId":70,"itemCount":2}]}""")).list.size)
        assertEquals(1, Repo.parsePersons(JSONObject("""{"data":{"persons":[{"id":7,"faceId":70,"itemCount":2}]}}""")).list.size)
        // 全部 0 张 = 张数字段含义变了，宁可显示
        val allZero = Repo.parsePersons(JSONObject("""{"data":{"list":[{"id":1,"faceId":1,"itemCount":0},{"id":2,"faceId":2,"itemCount":0}]}}"""))
        assertEquals(2, allZero.list.size); assertEquals(0, allZero.zero)
        val noId = Repo.parsePersons(JSONObject("""{"data":[{"name":"A","itemCount":2},{"name":"B","itemCount":3}]}"""))
        assertEquals(0, noId.list.size)
        val dup = Repo.parsePersons(JSONObject("""{"data":[{"id":5,"itemCount":2},{"id":5,"itemCount":3},{"personId":6,"itemCount":1}]}"""))
        assertEquals(listOf(5, 6), dup.list.map { it.id })
        val empty = Repo.parsePersons(JSONObject("""{"code":0,"data":{"list":[]}}"""))
        assertTrue(empty.list.isEmpty()); assertEquals(0, empty.raw)
        assertTrue(Repo.parsePersons(JSONObject("""{"code":0}""")).list.isEmpty())
    }

    @Test fun fnLogLine() {
        assertEquals("fn persons (发现页): server 3, dropped 1 with 0 photos → 2 persons in 120ms", FnPersons.logLine("发现页", 3, 1, 2, 120, "faceId,id"))
        assertTrue(FnPersons.logLine("x", 0, 0, 0, 5, "").endsWith("(server list empty)"))
        assertTrue(FnPersons.logLine("x", 2, 2, 0, 5, "faceId,id,num").contains("(fields: faceId,id,num)"))
    }

    // ------------------------------------------------------------ 飞牛：失败不再静默（源码检查）

    @Test fun fnFailureIsNotCachedAsEmpty() {
        val bad = allCode().flatMap { (name, text) ->
            listOf("HomeState.persons = emptyList()", "runCatching { Repo.persons").filter { text.contains(it) }.map { "$name: $it" }
        }
        assertTrue("飞牛人物失败又被记成空列表：$bad", bad.isEmpty())
        val ui = File(root, "ui")
        listOf("HomeDiscover.kt", "Collections.kt").forEach { f ->
            assertTrue("$f 应通过 FnPersons.request 加载人物", src("ui${File.separator}$f").contains("FnPersons.request("))
        }
        assertTrue(ui.isDirectory)
        // 取消（切走 Tab）不能被当成失败：先接住 CancellationException 再抛出
        val loader = src("ui${File.separator}FnPersons.kt")
        val c = loader.indexOf("catch (e: kotlinx.coroutines.CancellationException)"); val t = loader.indexOf("catch (e: Throwable)")
        assertTrue("FnPersons 应先单独处理取消", c in 0 until t)
        // App 级协程，切 Tab 不取消（1.7.48 前这里靠改名用的 Ops.launch 碰巧通过；加载本身一直走 FnPersons 自己的 MainScope）
        assertTrue(loader.contains("MainScope()") && loader.contains("ui.launch { load("))
    }

    @Test fun fnPeopleRowAlwaysShown() {
        val d = src("ui${File.separator}HomeDiscover.kt")
        assertFalse("飞牛发现页人物一栏不能只在有人物时显示", d.contains("if (ps.isNotEmpty() || hiddenIds.isNotEmpty())"))
        assertTrue(d.contains("PersonAvatarSkeleton()")); assertTrue(d.contains("FN_NO_PERSONS")); assertTrue(d.contains("\"重试\""))
    }

    // ------------------------------------------------------------ WebDAV：发现页不等联网就聚类、有日志

    @Test fun davDiscoverClustersFromLocalIndexFirst() {
        val d = src("ui${File.separator}HomeDiscover.kt")
        val flow = d.indexOf("snapshotFlow { lib.photos.size }"); val ensure = d.indexOf("lib.ensure()", flow)
        assertTrue("WebDAV 发现页应先按本机索引聚类，再等 ensure()", flow >= 0 && ensure > flow)
        assertTrue(d.contains("Faces.refresh(ctx, lib, \"下拉刷新\")"))
        assertTrue(d.contains("Faces.refresh(dctx, it, \"识别设置\")"))
        val f = src("Faces.kt")
        assertTrue(f.contains("FaceFiles.readFirst(")); assertTrue(f.contains("FaceFiles.commit("))
        assertFalse("faces.json 不能再整段静默读", f.contains("File(dir, \"faces.json\").readText()"))
    }

    @Test fun clusterLogLine() {
        assertEquals("cluster (发现页): 120 faces, 3000 items in index → 4 persons (+1 hidden) in 30ms", Faces.clusterLine("发现页", 120, 3000, 4, 1, 30))
        assertTrue(Faces.clusterLine("x", 0, 10, 0, 0, 1).endsWith("no faces recorded yet"))
        assertTrue(Faces.clusterLine("x", 10, 0, 0, 0, 1).endsWith("photo index not loaded yet"))
    }

    // ------------------------------------------------------------ WebDAV：人脸记录文件兜底

    private fun tmpDir(): File = Files.createTempDirectory("faces").toFile()

    @Test fun commitKeepsPreviousAsBak() {
        val dir = tmpDir()
        FaceFiles.commit(dir, "{\"v\":1}", false)
        FaceFiles.commit(dir, "{\"v\":2}", false)
        assertEquals("{\"v\":2}", File(dir, FaceFiles.MAIN).readText())
        assertEquals("{\"v\":1}", File(dir, FaceFiles.BAK).readText())
        assertFalse(File(dir, "faces.json.tmp").exists())
    }

    @Test fun brokenMainFallsBackToBakAndIsKept() {
        val dir = tmpDir()
        File(dir, FaceFiles.BAK).writeText("{\"v\":2,\"n\":5}")
        File(dir, FaceFiles.MAIN).writeText("{\"v\":2,\"faces\":[{")   // 被杀掉留下的半个文件
        val errs = ArrayList<String>()
        val got = FaceFiles.readFirst(dir, { JSONObject(it).getInt("n") }) { name, _ -> errs.add(name) }
        assertNotNull(got)
        assertEquals(FaceFiles.BAK, got!!.first); assertEquals(5, got.second)
        assertEquals(listOf(FaceFiles.MAIN), errs)
        // 下次保存：坏的那份改名为 .broken 留着，好的 .bak 不被覆盖
        FaceFiles.commit(dir, "{\"v\":2,\"n\":6}", mainBroken = true)
        assertEquals("{\"v\":2,\"faces\":[{", File(dir, FaceFiles.BROKEN).readText())
        assertEquals("{\"v\":2,\"n\":5}", File(dir, FaceFiles.BAK).readText())
        assertEquals(6, JSONObject(File(dir, FaceFiles.MAIN).readText()).getInt("n"))
    }

    @Test fun nothingReadable() {
        val dir = tmpDir()
        assertNull(FaceFiles.readFirst(dir, { it }) { _, _ -> })
        File(dir, FaceFiles.MAIN).writeText("")
        var n = 0
        assertNull(FaceFiles.readFirst(dir, { JSONObject(it) }) { _, _ -> n++ })
        assertEquals(1, n)
    }
}

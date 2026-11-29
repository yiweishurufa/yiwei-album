package com.hark.shiguang

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P1-7：编辑器保存中返回，保存完成后多弹一页。源码检查。 */
class EditorSaveTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun popsOnlyWhenEditorIsStillOnTop() {
        val s = File(root, "ui/Editor.kt").readText()
        assertTrue(s.contains("val myKey = remember { Nav.topKey() }"))
        assertTrue(s.contains("if (Nav.topKey() == myKey) Nav.pop()"))
        assertFalse("保存完成不能无条件出栈", s.contains("toast(ctx, \"已另存为 \$it\"); Nav.pop()"))
    }
}

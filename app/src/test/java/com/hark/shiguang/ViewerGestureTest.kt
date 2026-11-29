package com.hark.shiguang

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P1-6：大图手势协程捕获了旧回调（除第一张外缩放不收起控件）。源码检查。 */
class ViewerGestureTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun gesturesUseLatestCallbacks() {
        val v = File(root, "ui/Viewer.kt").readText()
        val i = v.indexOf("private fun ZoomImage(")
        val body = v.substring(i, v.indexOf("\n@Composable", i))
        listOf("onTap", "onZoom", "onDismissDrag").forEach { assertTrue("$it 要包 rememberUpdatedState", body.contains("val ${it}Now by rememberUpdatedState($it)")) }
        val gestures = body.substring(body.indexOf(".pointerInput("))
        assertFalse("手势里不能直接调参数里的 onZoom", Regex("""\bonZoom\(""").containsMatchIn(gestures))
        assertFalse(Regex("""\bonDismissDrag\(""").containsMatchIn(gestures))
        assertFalse(gestures.contains("onTap = { onTap() }"))
    }
}

package com.hark.shiguang.ui

import com.hark.shiguang.PlayerHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.46 体验一致性（审计 P1-7 / P1-8 / P1-9 / P2-1 ~ P2-9）的源码检查，防止以后改回去。 */
class UiConsistencyTest {
    private val root = listOf(File("src/main/java/com/hark/shiguang/ui"), File("app/src/main/java/com/hark/shiguang/ui")).first { it.isDirectory }
    private fun src(name: String) = File(root, name).readText()
    private fun all() = root.listFiles { f -> f.extension == "kt" }!!.associate { it.name to it.readText() }

    /** 转圈一律走 AppSpinner（移除动画时不转）。 */
    @Test fun spinnersRespectReducedMotion() {
        val bad = all().filter { (n, s) -> n != "Components.kt" && Regex("""(?<![\w.])CircularProgressIndicator\(""").containsMatchIn(s) }.keys
        assertEquals("这些文件直接用了 CircularProgressIndicator：$bad", emptySet<String>(), bad)
        assertTrue(src("Components.kt").contains("if (Motion.reduced) androidx.compose.material3.CircularProgressIndicator(progress = { 0.75f }"))
    }

    /** 错误页的失败原因不用装饰色 Faint；标题行文字按钮、「添加名字」触控区 ≥ 48dp。 */
    @Test fun readableErrorsAndTouchTargets() {
        val c = src("Components.kt")
        val i = c.indexOf("fun ErrorState(")
        assertFalse(c.substring(i, c.indexOf("GradientButton(", i)).contains("Text(message, color = C.Faint"))
        val cv = src("Covers.kt")
        assertTrue(cv.contains("Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.s)).clickable(role = Role.Button, onClick = onClick)"))
        assertTrue(cv.contains("else if (onName != null) Box(Modifier.heightIn(min = 48.dp)"))
    }

    /** 照片上的半透明黑走 OnPhoto token。 */
    @Test fun noRawBlackScrimsInPages() {
        for (f in listOf("MoviesTab.kt", "MovieDetail.kt", "Pages.kt", "Home.kt", "Timeline.kt", "Storage.kt"))
            assertFalse("$f 里还有裸色值", Regex("""Color\(0x[0-9A-Fa-f]{8}\)""").containsMatchIn(src(f)))
    }

    /** 竖屏播放底栏：窄屏时收进「更多」；面板里有倍速。 */
    @Test fun narrowPlayerBarHasMore() {
        val s = src("MoviePlayer.kt")
        assertTrue(s.contains("val narrow = maxWidth < PlayerHints.NARROW_BAR_DP.dp"))
        assertTrue(s.contains("PlayerPanel.MORE -> SidePanel(\"更多\"") && s.contains("PlayerPanel.SPEED -> SidePanel(\"倍速\""))
        assertTrue(PlayerHints.NARROW_BAR_DP in 400..600)
        assertTrue(PlayerHints.speeds.contains(1f))
    }

    /** 组合里不写状态（对话框模糊）、lint SuspiciousIndentation 已清。 */
    @Test fun noStateWriteInComposition() {
        val d = src("Dialogs.kt")
        assertFalse(d.contains("blur = WindowBlurBehind()") || d.contains("blur = rememberWindowBlurBehind()"))
        assertFalse(src("NowPlaying.kt").contains("== true)\n                    // 1.7.32"))
    }
}

package com.hark.shiguang.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

/**
 * 1.7.81 一轮界面与稳定性修复（截图测试 + 代码审读发现）：
 * - 开关关着时轨道和卡片几乎同色 → 加描边，对比度 ≥ 3:1（WCAG 1.4.11）；
 * - 设置行标题大字号下被省略 → 最多两行；「照片每行」−/+ 有读屏名称、到头禁用；证书对话框整行是开关；
 * - 首页每分钟测 NAS 延迟只在 App 可见时跑；
 * - WebDAV 重复 / 相似照片页分组失败不再一直转圈；网盘文件夹重试时先回到加载态。
 * 界面拼装部分用源码检查（同 LoadExitsTest 的做法）。
 */
class UiFixes181Test {
    private val ui = listOf(File("src/main/java/com/hark/shiguang/ui"), File("app/src/main/java/com/hark/shiguang/ui")).first { it.isDirectory }
    private fun src(name: String) = File(ui, name).readText()

    private fun lum(c: Color): Double {
        fun ch(v: Float) = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }
    private fun contrast(a: Color, b: Color): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun toggleOutlineMeetsNonTextContrast() {
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) for (a in Accents.indices) {
            val p = ThemePrefs.palette(mode, a, systemDark = false)
            val o = Skeuo.toggleOutline(p)
            // 开关画在卡片（surface）上，轨道本身是 surface2：描边对两者都要 ≥ 3:1
            assertTrue("$mode/$a 描边对卡片 ${contrast(o, p.surface)}", contrast(o, p.surface) >= 3.0)
            assertTrue("$mode/$a 描边对轨道 ${contrast(o, p.surface2)}", contrast(o, p.surface2) >= 3.0)
            // 没有描边时轨道和卡片分不开（这就是要修的问题）
            assertTrue(contrast(p.surface2, p.surface) < 3.0)
        }
        val s = src("Skeuo.kt")
        assertTrue("SkeuoToggle 关着时要画描边", s.contains("val outline = Skeuo.toggleOutline(C.P)") && s.contains("outline.alpha * (1f - t)"))
    }

    @Test fun settingTitlesWrapInsteadOfEllipsis() {
        assertEquals(2, SettingRows.TITLE_LINES)
        val s = src("Settings.kt")
        assertEquals("NavRow 和 ToggleRow 的标题都用 TITLE_LINES", 2, Regex("""Text\(title, [^\n]*maxLines = SettingRows.TITLE_LINES""").findAll(s).count())
        assertFalse(Regex("""Text\(title, [^\n]*maxLines = 1,""").containsMatchIn(s))
    }

    @Test fun columnStepperHasNamesAndLimits() {
        val s = src("Settings.kt")
        assertTrue(s.contains("contentDescription = \"每行少一张\"") && s.contains("contentDescription = \"每行多一张\""))
        assertTrue(s.contains("enabled = cols > SettingRows.COLS_MIN") && s.contains("enabled = cols < SettingRows.COLS_MAX"))
        assertEquals(3, SettingRows.COLS_MIN); assertEquals(6, SettingRows.COLS_MAX)
    }

    @Test fun certDialogRowIsTheSwitch() {
        val s = src("Settings.kt")
        assertTrue(s.contains(".toggleable(h in allowed, role = androidx.compose.ui.semantics.Role.Switch) { setHost(it) }"))
        assertTrue(s.contains("Box(Modifier.clearAndSetSemantics {}) { SkeuoSwitch(h in allowed) { setHost(it) } }"))
    }

    @Test fun nasPingOnlyWhileVisible() {
        assertTrue(NetCheck.shouldRepick(0L, 5_000L))
        assertFalse(NetCheck.shouldRepick(100_000L, 100_000L + NetCheck.REPICK_MS - 1))
        assertTrue(NetCheck.shouldRepick(100_000L, 100_000L + NetCheck.REPICK_MS))
        val s = src("Home.kt")
        assertTrue("测延迟的循环要包在 repeatOnLifecycle(STARTED) 里", s.contains("lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {"))
        assertFalse("不能再有不看生命周期的每分钟 ping", s.contains("while (true) { delay(60_000); suspendRunCatching { Endpoint.ping() } }"))
    }

    @Test fun davGroupsFailureHasExit() {
        val s = src("DavGroups.kt")
        assertFalse("分组失败不能直接 return 留在转圈", s.contains("suspendRunCatching { compute() }.getOrNull() } ?: return@LaunchedEffect"))
        assertTrue(s.contains("if (f != null) ErrorState(f, onRetry = { failed = null; retry++ }) else AppSpinner("))
        assertTrue(src("Pages.kt").contains("ErrorState(err, onRetry = { dirs = null; scope.launch { load() } })"))
    }
}

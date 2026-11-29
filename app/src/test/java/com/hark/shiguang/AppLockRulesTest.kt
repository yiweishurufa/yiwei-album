package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P0-1：没有锁屏 / 没录指纹时开了应用锁，App 永久锁死。 */
class AppLockRulesTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun errorsThatCanNeverSucceedRelease() {
        listOf(AppLockRules.ERROR_NO_DEVICE_CREDENTIAL, AppLockRules.ERROR_NO_BIOMETRICS, AppLockRules.ERROR_HW_UNAVAILABLE,
            AppLockRules.ERROR_HW_NOT_PRESENT, AppLockRules.ERROR_SECURITY_UPDATE_REQUIRED).forEach {
            assertTrue("错误码 $it 应放行", AppLockRules.releaseOnError(it, true))
            assertTrue("错误码 $it 应放行（Android 9）", AppLockRules.releaseOnError(it, false))
        }
    }

    @Test fun cancelAndTemporaryLockoutStayLocked() {
        listOf(AppLockRules.ERROR_USER_CANCELED, AppLockRules.ERROR_CANCELED, AppLockRules.ERROR_LOCKOUT).forEach {
            assertFalse("错误码 $it 保持锁定", AppLockRules.releaseOnError(it, true))
            assertFalse(AppLockRules.releaseOnError(it, false))
        }
        assertFalse("能退回锁屏密码时永久锁定不放行", AppLockRules.releaseOnError(AppLockRules.ERROR_LOCKOUT_PERMANENT, true))
        assertTrue("Android 9 只有指纹，永久锁定放行", AppLockRules.releaseOnError(AppLockRules.ERROR_LOCKOUT_PERMANENT, false))
    }

    @Test fun enableNeedsSecureDevice() {
        assertNotNull(AppLockRules.whyNot(27, true, true))
        assertNotNull("没设锁屏不让开", AppLockRules.whyNot(33, false, true))
        assertNotNull(AppLockRules.whyNot(28, false, true))
        assertNotNull("Android 9 没指纹硬件不让开", AppLockRules.whyNot(28, true, false))
        assertNull(AppLockRules.whyNot(28, true, true))
        assertNull(AppLockRules.whyNot(30, true, false))
    }

    @Test fun constantsMatchFramework() {
        // 与 android.hardware.biometrics.BiometricPrompt 的数值一致（文档值）
        assertEquals(14, AppLockRules.ERROR_NO_DEVICE_CREDENTIAL); assertEquals(11, AppLockRules.ERROR_NO_BIOMETRICS)
        assertEquals(10, AppLockRules.ERROR_USER_CANCELED); assertEquals(7, AppLockRules.ERROR_LOCKOUT)
    }

    @Test fun sourceWiresTheRules() {
        val main = File(root, "MainActivity.kt").readText()
        assertTrue("验证出错时要按规则放行", main.contains("AppLockRules.releaseOnError("))
        assertTrue("上锁前检查设备", main.contains("lockIfPossible()"))
        assertFalse("不应再直接上锁", Regex("""lockOn && [^\n]*AppLock\.locked = true""").containsMatchIn(main))
        assertTrue("设置里打开前检查", File(root, "ui/Settings.kt").readText().contains("AppLockRules.whyNot(ctx)"))
    }

    @Test fun backKeyBlockedWhileLocked() {
        val h = File(root, "ui/Home.kt").readText()
        val o = h.substring(h.indexOf("fun LockOverlay("), h.indexOf("fun LockOverlay(") + 400)
        assertTrue("锁着时返回键不能把页面出栈", o.contains("BackHandler(enabled = true) { act?.moveTaskToBack(true) }"))
    }
}

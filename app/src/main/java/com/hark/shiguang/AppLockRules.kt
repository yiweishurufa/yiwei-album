package com.hark.shiguang

import android.content.Context

/**
 * 1.7.49（审计 P0-1）：应用锁什么时候能开、验证出错时要不要放行。
 *
 * 以前只判断 Android 9+：手机没设锁屏密码（或 Android 9 上没录指纹）时也能打开应用锁，之后每次验证都立刻回调
 * `onAuthenticationError`，代码只复位了 prompting，App 一直停在「已锁定」，只能清除应用数据才能进去。
 * 现在：开启前先检查这台手机能不能验证；验证时遇到「这台手机根本没法验证」一类的错误直接解锁（并关掉应用锁）；
 * 用户取消、暂时锁定（试错太多次）这类错误仍保持锁定，可以再点「解锁」。
 */
object AppLockRules {
    // android.hardware.biometrics.BiometricPrompt / BiometricManager 的错误码（常量在 API 28/29/30 才有，这里写数值方便单测）
    const val ERROR_HW_UNAVAILABLE = 1
    const val ERROR_CANCELED = 5
    const val ERROR_LOCKOUT = 7
    const val ERROR_LOCKOUT_PERMANENT = 9
    const val ERROR_USER_CANCELED = 10
    const val ERROR_NO_BIOMETRICS = 11
    const val ERROR_HW_NOT_PRESENT = 12
    const val ERROR_NO_DEVICE_CREDENTIAL = 14
    const val ERROR_SECURITY_UPDATE_REQUIRED = 15

    /**
     * 验证回调 [code] 出错时是否直接放行：这些错误说明这台手机现在没法完成验证，再点多少次「解锁」都一样。
     * [credentialFallback] = 系统弹窗能退回锁屏密码（Android 10+）；没有退回时（Android 9 只能指纹）永久锁定也放行。
     */
    fun releaseOnError(code: Int, credentialFallback: Boolean): Boolean = when (code) {
        ERROR_HW_UNAVAILABLE, ERROR_NO_BIOMETRICS, ERROR_HW_NOT_PRESENT, ERROR_NO_DEVICE_CREDENTIAL, ERROR_SECURITY_UPDATE_REQUIRED -> true
        ERROR_LOCKOUT_PERMANENT -> !credentialFallback
        else -> false
    }

    /**
     * 能否开启应用锁。[sdk] < 28 不支持；[deviceSecure] = 设了锁屏密码 / 图案；Android 9 只能用指纹（[fingerprintReady]）。
     * 返回 null 表示可以，否则是给用户看的原因。
     */
    fun whyNot(sdk: Int, deviceSecure: Boolean, fingerprintReady: Boolean): String? = when {
        sdk < 28 -> "需要 Android 9 或更高版本"
        !deviceSecure -> "请先在系统设置里设置锁屏密码，再打开应用锁"
        sdk == 28 && !fingerprintReady -> "这台手机没有指纹，Android 9 上应用锁需要指纹解锁"
        else -> null
    }

    /** 读当前手机状态后的 [whyNot]。 */
    fun whyNot(c: Context): String? {
        val sdk = android.os.Build.VERSION.SDK_INT
        val km = c.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        val secure = km?.isDeviceSecure == true
        // Android 9 没有不带权限的「录没录指纹」查询：只看有没有指纹硬件；没录指纹时验证回调 NO_BIOMETRICS，由 [releaseOnError] 放行。
        val fp = sdk != 28 || c.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_FINGERPRINT)
        return whyNot(sdk, secure, fp)
    }
}

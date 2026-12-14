package com.hark.shiguang

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * 1.7.49（审计 P1-11）：手机相册的读取权限是「全部」「只允许部分照片（Android 14+）」还是「没有」。
 *
 * 以前没声明 READ_MEDIA_VISUAL_USER_SELECTED，用户在 Android 14 的系统弹窗里选「选择照片和视频」时系统只给临时授权，
 * App 进后台就没了：开关显示「已开启」，后台备份查 MediaStore 抛 SecurityException 被吞掉 → 一直「没有新照片」。
 * 现在声明它、按这里的判断提示用户去设置里改成「全部允许」，后台备份没有完整权限时记下原因而不是静默。
 */
object MediaAccess {
    enum class Level { FULL, PARTIAL, NONE }

    /** [full] = 读图片 / 视频（或旧版存储读权限）已授予；[partial] = Android 14 的「部分照片」已授予（单测）。 */
    fun level(full: Boolean, partial: Boolean): Level = when { full -> Level.FULL; partial -> Level.PARTIAL; else -> Level.NONE }

    /** 要向系统申请的权限（Android 14+ 带上「部分照片」，这样系统才会如实告诉我们用户选了哪种）。 */
    fun requestPerms(sdk: Int = android.os.Build.VERSION.SDK_INT): Array<String> = when {
        sdk >= 34 -> arrayOf(IMAGES, VIDEO, USER_SELECTED)
        sdk >= 33 -> arrayOf(IMAGES, VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    // 用字符串而不是 Manifest.permission 常量：minSdk 26，常量在 33/34 才有（调用处已按 sdk 分支）
    private const val USER_SELECTED = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
    private const val IMAGES = "android.permission.READ_MEDIA_IMAGES"
    private const val VIDEO = "android.permission.READ_MEDIA_VIDEO"

    fun level(c: Context): Level {
        fun ok(p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
        val sdk = android.os.Build.VERSION.SDK_INT
        val full = if (sdk >= 33) ok(IMAGES) || ok(VIDEO) else ok(Manifest.permission.READ_EXTERNAL_STORAGE)
        val partial = sdk >= 34 && ok(USER_SELECTED)
        return level(full, partial)
    }

    /** 自动备份在这个权限下能不能工作；不能时给用户看的原因。 */
    fun backupProblem(l: Level): String? = when (l) {
        Level.FULL -> null
        Level.PARTIAL -> "只允许了访问部分照片，自动备份看不到新拍的照片。请在系统设置里把「照片和视频」改成「全部允许」。"
        Level.NONE -> "没有相册权限，自动备份无法读取照片。请在系统设置里允许访问「照片和视频」。"
    }

    /** 打开本 App 的系统设置页（改权限）。 */
    fun openAppSettings(c: Context) {
        runCatching {
            c.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + c.packageName))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { com.hark.shiguang.ui.toast(c, "打不开系统设置，请手动到 设置 → 应用 → 一维相册 → 权限 里修改") }
    }
}

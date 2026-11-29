package com.hark.shiguang

/**
 * 1.7.42 用户 2026-11-30「不行啊」+ 截图：全部人物页一直是 3×3 圆形骨架，人物永远不出来。
 *
 * 以前每一页自己拼「骨架 / 网格 / 错误 / 空」的判断，骨架的条件是「列表还没拿到或正在加载」——只要列表一直拿不到
 * （加载卡住、加载被丢弃、切账号后状态被清空又没人再请求、WebDAV 后台识别一跑几个小时），骨架就没有出口。
 * 现在人物相关的页面（全部人物页、发现页 / 合集页人物栏）都经 [view] 决定显示什么：
 *  - 有人物 → 网格；有错误 → 原因 + 重试；
 *  - 还没拿到 / 正在加载 → 骨架，但骨架最多 [TIMEOUT_MS]，到点变成「加载超时 · 重试」；
 *  - WebDAV 正在识别人脸（要很久）而人物还是空的 → 显示识别进度，不显示骨架；
 *  - 其余 → 空状态说明。
 */
enum class PersonsView { GRID, SKELETON, ERROR, TIMEOUT, WORKING, EMPTY }

object PersonsLoad {
    /**
     * 骨架最多显示这么久（毫秒）。飞牛人物第一屏请求自己的超时也是这个值。
     * 1.7.47：20 秒 → 45 秒（用户 2026-11-30 截图：20 秒内拿不到；推测人物多 / 飞牛正在识别时生成全部人物列表本身就慢），12 秒起显示「还在加载」。
     */
    const val TIMEOUT_MS = 45_000L

    /**
     * @param count 已拿到的（显示用）人物数；null = 还没拿到
     * @param loading 正在请求 / 正在归类
     * @param error 失败原因（非空 = 失败）
     * @param waitedMs 当前这次骨架已显示多久
     * @param working WebDAV 后台正在识别人脸（耗时长，期间不显示骨架）
     */
    fun view(count: Int?, loading: Boolean, error: String?, waitedMs: Long, working: Boolean = false, local: Boolean = false): PersonsView = when {
        count != null && count > 0 -> PersonsView.GRID
        !error.isNullOrEmpty() -> PersonsView.ERROR
        // 1.7.47：WebDAV（[local]）的人物在本机归类，不走网络：等久了显示「正在整理人物」，不显示「请检查网络」的超时
        count == null || loading -> if (waitedMs < TIMEOUT_MS) PersonsView.SKELETON else if (local) PersonsView.WORKING else PersonsView.TIMEOUT
        working -> PersonsView.WORKING
        else -> PersonsView.EMPTY
    }

    /** 1.7.47：骨架显示这么久后在下面加一句「人物多时会慢一些」，让人知道还在加载而不是卡死。 */
    const val SLOW_MS = 12_000L
    /** 第一屏之后再拉全部人物最多等这么久（第一屏已经显示着，超时只提示「只显示了前 N 位」）。 */
    const val FULL_TIMEOUT_MS = 90_000L

    const val SLOW_TEXT = "人物多或飞牛正在识别时会慢一些，还在加载…"
    const val TIMEOUT_TEXT = "人物加载超时：飞牛 45 秒没有给出人物列表。人物很多或飞牛正在识别人脸时会这样，稍后重试；反复出现请导出诊断日志。"
    const val PHOTOS_TIMEOUT_TEXT = "照片加载超时：飞牛 45 秒没有回应，稍后重试；反复出现请导出诊断日志。"
    /** 诊断日志导出入口的说法（全仓统一，1.7.47 用户截图里写成了「设置 → 关于 → 反馈与帮助」）。 */
    const val DIAG_PATH = "设置 → 反馈与帮助 → 导出诊断日志"

    /**
     * 1.7.47：飞牛人物加载失败分类（纯函数，单测）。超时 / 连不上 / 登录过期 / 回应不对 各给一句；
     * 文案里的关键词让 [ErrorKind.of] 归到对应类别（网络 → 重试，登录 → 修改账号）。
     */
    fun classify(e: Throwable): PersonsFail = when {
        e is kotlinx.coroutines.TimeoutCancellationException -> PersonsFail(PersonsFailKind.TIMEOUT, TIMEOUT_TEXT)
        e is java.net.SocketTimeoutException && !(e.message.orEmpty().contains("connect", ignoreCase = true)) ->
            PersonsFail(PersonsFailKind.TIMEOUT, TIMEOUT_TEXT)
        e is com.hark.shiguang.data.FnBadResponse && e.challenge ->
            PersonsFail(PersonsFailKind.BAD_RESPONSE, "飞牛开启了「访问码」，一维相册暂不支持。可以在飞牛的安全设置里关闭访问码后重试。")
        e is com.hark.shiguang.data.FnBadResponse ->
            PersonsFail(PersonsFailKind.BAD_RESPONSE, "飞牛没有按预期返回人物列表（${e.what}）。详情已写进诊断日志，请在「$DIAG_PATH」发给开发者。")
        e is com.hark.shiguang.data.ApiException && (e.code == 401 || e.code == 4224 || e.code == 5001) ->
            PersonsFail(PersonsFailKind.LOGIN, "飞牛登录已过期，请重新登录。")
        e is com.hark.shiguang.data.ApiException && ErrorKind.of(e.message) == ErrorKind.AUTH -> PersonsFail(PersonsFailKind.LOGIN, e.message.orEmpty())
        e is java.net.UnknownHostException -> PersonsFail(PersonsFailKind.NETWORK, "人物加载失败：无法连接服务器（找不到飞牛的地址）。")
        e is java.io.IOException || (e is com.hark.shiguang.data.ApiException && e.code == -1) ->
            PersonsFail(PersonsFailKind.NETWORK, "人物加载失败：无法连接服务器（网络中断或飞牛没有回应）。")
        else -> PersonsFail(PersonsFailKind.OTHER, FriendlyError.message(e.message, "人物加载失败"))
    }
}

enum class PersonsFailKind { TIMEOUT, NETWORK, LOGIN, BAD_RESPONSE, OTHER }
data class PersonsFail(val kind: PersonsFailKind, val text: String)

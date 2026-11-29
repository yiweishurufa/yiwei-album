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
    /** 骨架最多显示这么久（毫秒）。飞牛人物请求自己的超时也是这个值。 */
    const val TIMEOUT_MS = 20_000L

    /**
     * @param count 已拿到的（显示用）人物数；null = 还没拿到
     * @param loading 正在请求 / 正在归类
     * @param error 失败原因（非空 = 失败）
     * @param waitedMs 当前这次骨架已显示多久
     * @param working WebDAV 后台正在识别人脸（耗时长，期间不显示骨架）
     */
    fun view(count: Int?, loading: Boolean, error: String?, waitedMs: Long, working: Boolean = false): PersonsView = when {
        count != null && count > 0 -> PersonsView.GRID
        !error.isNullOrEmpty() -> PersonsView.ERROR
        count == null || loading -> if (waitedMs >= TIMEOUT_MS) PersonsView.TIMEOUT else PersonsView.SKELETON
        working -> PersonsView.WORKING
        else -> PersonsView.EMPTY
    }

    const val TIMEOUT_TEXT = "人物加载超时（20 秒没有结果）。请检查网络后重试。"
}

package com.hark.shiguang

import kotlin.coroutines.cancellation.CancellationException

/**
 * 1.7.44（审计 P1-3）：和 runCatching 一样把异常变成 Result，但**协程取消照常往外抛**。
 *
 * runCatching 会把 CancellationException 也接住：离开页面 / 切 Tab / 换 key 时协程被取消，却被当成「失败」——
 * 写进错误文案（「StandaloneCoroutine was cancelled」）、把列表记成空、给退避计数加一，协程也没有真正停下。
 * 包住挂起调用（网络、数据库、Repo.*）时一律用它；同步、不会被取消的代码继续用 runCatching 也可以。
 */
inline fun <T> suspendRunCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}

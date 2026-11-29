package com.hark.shiguang

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlin.coroutines.cancellation.CancellationException

/**
 * 1.7.44 / 1.7.45（审计 P1-3）：和 runCatching 一样把异常变成 Result，但**本协程被取消时照常往外抛**。
 *
 * runCatching 会把 CancellationException 也接住：离开页面 / 切 Tab / 换 key 时协程被取消，却被当成「失败」——
 * 写进错误文案（「StandaloneCoroutine was cancelled」）、把列表记成空、给退避计数加一，协程也没有真正停下。
 *
 * 判断依据是「本协程是否还活着」，而不是异常类型：
 *  - 本协程已取消：不管抛的是 CancellationException 还是取消引起的 IO 错误（OkHttp「Canceled」），一律作为取消往外抛；
 *  - 本协程还活着：里面的 withTimeout 超时（TimeoutCancellationException）、等一个被别人取消的 Deferred 等，
 *    照旧算失败返回（与原来 runCatching 的行为一致，调用方的超时处理不受影响）。
 *
 * 协程里包住挂起调用一律用它；NestedScrollTest 同目录的 CancellableTest 源码检查会拦住协程块里的 runCatching。
 */
suspend inline fun <T> suspendRunCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: Throwable) {
    if (!currentCoroutineContext().isActive) throw (e as? CancellationException ?: CancellationException("cancelled").apply { initCause(e) })
    Result.failure(e)
}

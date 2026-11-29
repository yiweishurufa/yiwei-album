package com.hark.shiguang.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hark.shiguang.Diag
import com.hark.shiguang.FriendlyError
import com.hark.shiguang.NasAccounts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 1.7.44（审计 P0-5，同 1.7.42 人物的做法）：首页共享的飞牛列表（相册…）的加载器。
 *
 * 以前合集页 / 「加入相册」面板 `runCatching { Repo.albums() }.onSuccess { … }`：失败什么也不做，null 同时表示「加载中」和「失败」
 * → 一直转圈 / 骨架；改相册后 HomeState.albums 被置 null，合集页的 LaunchedEffect(Unit) 也不会再拉 → 同样一直骨架。
 * 现在：请求在 App 级协程里（切页不取消），最多等 [TIMEOUT_MS]；失败 / 超时记 [error]（界面显示原因 + 重试）；
 * 取消不改状态；加载中切了账号就丢掉结果、立刻按新账号重拉。界面用 [Ensure]：值被清空、又没人在加载时自动补拉。
 */
internal class SharedLoad<T>(
    private val tag: String,
    private val failText: String,
    private val get: () -> T?,
    private val set: (T) -> Unit,
    private val fetch: suspend () -> T,
) {
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    /** 每开始一次加载 +1（骨架计时跟着重来）。 */
    var attempt by mutableIntStateOf(0)
        private set

    private val ui = MainScope()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null
    @Volatile private var startedAt = 0L
    @Volatile private var gen = 0

    /** [force]：重试、下拉刷新、打开「加入相册」面板（要最新列表）。 */
    fun request(reason: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && error == null && get() != null) return
        val running = job?.isActive == true
        if (running && (!force || now - startedAt < TIMEOUT_MS + 5_000L)) return
        if (running) job?.cancel()
        val g = ++gen
        startedAt = now; attempt++; loading = true
        if (force) error = null
        job = ui.launch { load(reason, g) }
    }

    /** 切账号 / 退出（HomeState.clear）时：正在进行的加载作废，错误清掉，界面按空状态重新请求。 */
    fun reset() { gen++; job?.cancel(); job = null; loading = false; error = null }

    private suspend fun load(reason: String, g: Int) {
        val acc = NasAccounts.currentId
        val t0 = System.currentTimeMillis()
        var again = false
        try {
            // OkHttp execute() 不响应取消：放到独立 IO 作用域里，这里只 await，超时才真的有出口
            val d = io.async { fetch() }
            val r = try { withTimeout(TIMEOUT_MS) { d.await() } } finally { if (!d.isCompleted) d.cancel() }
            if (g != gen) return
            if (acc != NasAccounts.currentId) { again = true; return }
            set(r); error = null
        } catch (e: TimeoutCancellationException) {
            if (g == gen) error = TIMEOUT_TEXT
            Diag.log(tag, "load ($reason) timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (g == gen) error = FriendlyError.message(e.message, failText)
            Diag.log(tag, "load ($reason) failed after ${System.currentTimeMillis() - t0}ms: ${e.javaClass.simpleName}: ${Diag.mask(e.message.orEmpty())}")
        } finally {
            if (g == gen) loading = false
        }
        if (again && g == gen) { job = null; request("切换账号后", force = true) }
    }

    /** 页面进入时调用：请求一次；之后只要「没值、没在加载、也没错误」（被清空 / 作废）就再请求。 */
    @Composable
    fun Ensure(reason: String) {
        LaunchedEffect(Unit) { request(reason) }
        val idle = get() == null && !loading && error == null
        LaunchedEffect(idle) { if (idle) request("$reason·补拉") }
    }

    companion object {
        const val TIMEOUT_MS = 20_000L
        const val TIMEOUT_TEXT = "加载超时（20 秒没有结果），请检查网络后重试。"
    }
}

/** 飞牛地点（发现页、合集页共用 [HomeState.places]）。1.7.45（审计 P1-1）。 */
internal val FnPlaces = SharedLoad("PLACE", "地点加载失败", { HomeState.places }, { HomeState.places = it }) { com.hark.shiguang.data.Repo.places() }

/** 飞牛相册列表（合集页相册栏、「加入相册」面板、相册页共用 [HomeState.albums]）。 */
internal val FnAlbums = SharedLoad("ALBUM", "相册列表加载失败", { HomeState.albums }, { HomeState.albums = it }) { com.hark.shiguang.data.Repo.albums() }

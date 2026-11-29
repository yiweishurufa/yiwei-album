package com.hark.shiguang.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hark.shiguang.Diag
import com.hark.shiguang.FriendlyError
import com.hark.shiguang.NasAccounts
import com.hark.shiguang.data.Repo

/**
 * 1.7.39 飞牛人物列表的唯一加载入口（用户 2026-11-29「人脸识别识别出来的人物呢？」）。
 *
 * 以前发现页 / 合集页各自 `runCatching { Repo.persons() }.onFailure { HomeState.persons = emptyList() }`：
 *  - 一次失败（刚打开 App 还没连上飞牛、1.7.24 起断网也能先进首页、外网切换中）就记成「没有人物」，本次运行不再重试；
 *  - runCatching 还会接住协程取消——加载中切走底栏 Tab，同样被记成空列表；
 *  - 发现页人物一栏只在有人物时显示，于是整栏静默消失，用户看不到原因也没有重试。
 * 现在：请求放在 App 级协程里（切 Tab 不会取消），失败只记 [HomeState.personsError]（界面显示原因 + 重试），
 * 取消不改状态；结果为空时进页面会再问（至少隔 1 分钟），下拉刷新 / 重试强制重拉。每次结果写一行 [FACES] 诊断日志。
 */
internal object FnPersons {
    @Volatile private var busy = false
    @Volatile private var lastEmptyAt = 0L

    /** 进入发现 / 合集页时调用；[force] = 下拉刷新、重试、改名后。 */
    fun request(reason: String, force: Boolean = false) {
        val cur = HomeState.persons
        val now = System.currentTimeMillis()
        if (!force && HomeState.personsError == null && cur != null && (cur.isNotEmpty() || now - lastEmptyAt < 60_000L)) return
        if (busy) return
        busy = true
        HomeState.personsLoading = true
        Ops.launch { load(reason) }
    }

    private suspend fun load(reason: String) {
        val acc = NasAccounts.currentId
        val t0 = System.currentTimeMillis()
        try {
            val r = Repo.personsParsed()
            val ms = System.currentTimeMillis() - t0
            if (acc != NasAccounts.currentId) { Diag.log("FACES", "fn persons ($reason): account switched during load → dropped"); return }
            HomeState.persons = r.list
            HomeState.personsError = null
            if (r.list.isEmpty()) lastEmptyAt = System.currentTimeMillis()
            Diag.log("FACES", logLine(reason, r.raw, r.zero, r.list.size, ms, r.keys))
        } catch (e: kotlinx.coroutines.CancellationException) {
            Diag.log("FACES", "fn persons ($reason) cancelled")
            throw e
        } catch (e: Throwable) {
            HomeState.personsError = FriendlyError.message(e.message, "人物加载失败")
            Diag.log("FACES", "fn persons ($reason) failed after ${System.currentTimeMillis() - t0}ms: ${e.javaClass.simpleName}: ${Diag.mask(e.message.orEmpty())}")
        } finally {
            busy = false
            HomeState.personsLoading = false
        }
    }

    /** [FACES] 日志行（单测）：服务端条数、因 0 张丢掉的条数、最后显示的人数；服务端返回空时附上字段名方便判断接口是否变了。 */
    internal fun logLine(reason: String, raw: Int, zero: Int, shown: Int, ms: Long, keys: String): String =
        "fn persons ($reason): server $raw, dropped $zero with 0 photos → $shown persons in ${ms}ms" +
            if (shown == 0 && keys.isNotEmpty()) " (fields: $keys)" else if (raw == 0) " (server list empty)" else ""
}

/** 1.7.39：人物一栏里的一行说明（加载失败 / 没有人物），可带一个操作（重试 / 刷新）。 */
@Composable
internal fun PeopleNote(text: String, action: String? = null, danger: Boolean = false, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (danger) C.Danger else C.Sub, modifier = Modifier.weight(1f))
        if (action != null) Text(action, color = C.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 8.dp).minimumInteractiveComponentSize().clip(RoundedCornerShape(8.dp))
                .background(C.Surface2).clickable(role = Role.Button) { onAction() }.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

/** 1.7.39：飞牛没有人物时的说明（发现页 / 合集页共用）。 */
internal const val FN_NO_PERSONS = "飞牛相册还没有识别出人物。如果在飞牛网页的相册里也看不到人物，请在飞牛相册的设置里确认已开启人脸识别，等它识别完再下拉刷新。"

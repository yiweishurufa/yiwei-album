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
import com.hark.shiguang.FnPersonEdits
import com.hark.shiguang.FnPersonHide
import com.hark.shiguang.NasAccounts
import com.hark.shiguang.PersonOrder
import com.hark.shiguang.PersonPins
import com.hark.shiguang.data.FnClient
import com.hark.shiguang.data.Person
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

    // ------------------------------------------------------------ 1.7.41 人物整理（合并 / 移出 / 封面 / 置顶都在本机）

    /** 套用本机合并、去掉本机隐藏、按置顶 → 已命名张数 → 未命名张数排好。[all] 为 null（还没加载）时返回 null。读 version 让界面跟着变。 */
    fun shown(all: List<Person>?): List<Person>? {
        FnPersonEdits.version; FnPersonHide.version; PersonPins.version
        val l = all ?: return null
        val merged = FnPersonEdits.data().apply(l)
        val hidden = FnPersonHide.ids()
        return sorted(merged.filter { it.id !in hidden })
    }

    /** 本机隐藏的人物（合并后的代表）。 */
    fun hidden(all: List<Person>?): List<Person> {
        FnPersonEdits.version; FnPersonHide.version
        val hid = FnPersonHide.ids()
        return FnPersonEdits.data().apply(all.orEmpty()).filter { it.id in hid }
    }

    fun sorted(l: List<Person>): List<Person> =
        PersonOrder.sort(l, { it.id.toString() }, { it.name }, { it.count }, PersonPins.list(PersonPins.fnScope()))

    fun pinned(p: Person): Boolean { PersonPins.version; return PersonPins.has(PersonPins.fnScope(), FnPersonEdits.data().root(p.id).toString()) }

    fun togglePin(ctx: android.content.Context, p: Person) {
        val on = PersonPins.toggle(PersonPins.fnScope(), FnPersonEdits.data().root(p.id).toString())
        toast(ctx, if (on) "已置顶" else "已取消置顶")
    }

    /** 头像：本机设过封面就用那张照片的缩略图，否则用飞牛的人脸小图。 */
    fun image(p: Person): String? {
        FnPersonEdits.version
        val ref = FnPersonEdits.data().cover[FnPersonEdits.data().root(p.id)]
        if (!ref.isNullOrEmpty()) {
            val (id, uuid) = ref.split('/', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            if (id.isNotEmpty() && uuid.isNotEmpty()) return FnClient.absOf("/p/api/v1/stream/p/t/$id/m/$uuid")
        }
        return FnClient.abs("/p/api/v1/stream/face/${p.faceId}")
    }

    /** 改名走飞牛（接口未公开，Repo.renamePerson 依次试几种写法，失败如实提示）。成功后重拉列表。 */
    fun rename(ctx: android.content.Context, p: Person, name: String) {
        Ops.launch {
            runCatching { Repo.renamePerson(p.id, name.trim()) }
                .onSuccess { toast(ctx, if (name.isBlank()) "已清除名字" else "已命名"); request("改名后", force = true) }
                .onFailure { failToast(ctx, it, "改名失败") }
        }
    }

    /** 本机合并 [from] → [into]，给「撤销」。 */
    fun merge(ctx: android.content.Context, from: Person, into: Person) {
        val old = FnPersonEdits.update { it.merge(from.id, into.id) }
        if (old == null) { toast(ctx, "已经是同一个人物"); return }
        Diag.log("FACES", "fn merge ${from.id} -> ${into.id} (local)")
        toastUndo(ctx, "已合并到「${into.name.ifEmpty { from.name.ifEmpty { "未命名" } }}」（仅本机）") { FnPersonEdits.set(old) }
    }

    /** 本机把照片移出 [p]（这一组），给「撤销」。 */
    fun removePhotos(ctx: android.content.Context, p: Person, photoIds: List<Int>) {
        val root = FnPersonEdits.data().root(p.id)
        val old = FnPersonEdits.update { it.remove(root, photoIds) } ?: return
        toastUndo(ctx, "已从「${p.name.ifEmpty { "该人物" }}」移出 ${photoIds.size} 张（仅本机）") { FnPersonEdits.set(old) }
    }

    fun setCover(ctx: android.content.Context, p: Person, photo: com.hark.shiguang.data.Photo) {
        val root = FnPersonEdits.data().root(p.id)
        val old = FnPersonEdits.update { it.withCover(root, "${photo.id}/${photo.uuid}") } ?: return
        toastUndo(ctx, "已设为封面（仅本机）") { FnPersonEdits.set(old) }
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

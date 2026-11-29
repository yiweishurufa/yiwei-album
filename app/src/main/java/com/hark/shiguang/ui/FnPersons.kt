package com.hark.shiguang.ui

import com.hark.shiguang.suspendRunCatching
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import com.hark.shiguang.PersonsLoad
import kotlinx.coroutines.launch
import com.hark.shiguang.data.FnClient
import com.hark.shiguang.data.FnPersonsNet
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
    /** 1.7.42：第一屏最多等这么久（[PersonsLoad.TIMEOUT_MS]，1.7.47 起 45 秒），到点记「加载超时」并可重试。 */
    private const val LOAD_TIMEOUT_MS = PersonsLoad.TIMEOUT_MS
    /** 上一次加载超过这么久还没结束就当它卡死了：强制请求（重试 / 下拉刷新）会取消它重新来。 */
    private const val STALE_MS = LOAD_TIMEOUT_MS + PersonsLoad.FULL_TIMEOUT_MS + 10_000L
    private val ui = kotlinx.coroutines.MainScope()
    private val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    @Volatile private var job: kotlinx.coroutines.Job? = null
    @Volatile private var startedAt = 0L
    /** 每次开始加载 +1；只有最新一次加载的结果会写进 HomeState（被 [reset] / 新一次加载取代的旧结果丢掉）。 */
    @Volatile private var gen = 0
    @Volatile private var lastEmptyAt = 0L
    /** 界面用：每次开始一次新的加载就变，骨架的超时计时跟着重新开始。 */
    var attempt by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    /** 1.7.47：第一屏已显示、正在拉其余人物。 */
    var loadingMore by androidx.compose.runtime.mutableStateOf(false)
        private set
    /** 1.7.47：其余人物没拉下来时的说明（第一屏照常显示）；null = 没有问题。 */
    var partialNote by androidx.compose.runtime.mutableStateOf<String?>(null)
        private set

    /** 进入发现 / 合集 / 全部人物 / 人物详情页时调用；[force] = 下拉刷新、重试、改名后。 */
    fun request(reason: String, force: Boolean = false) {
        val cur = HomeState.persons
        val now = System.currentTimeMillis()
        if (!force && HomeState.personsError == null && cur != null && (cur.isNotEmpty() || now - lastEmptyAt < 60_000L)) return
        val running = job?.isActive == true
        if (running && (!force || now - startedAt < STALE_MS)) {
            if (force) Diag.log("FACES", "fn persons ($reason): already loading for ${now - startedAt}ms → keep waiting")
            return
        }
        if (running) { Diag.log("FACES", "fn persons ($reason): previous load stuck ${now - startedAt}ms → restart"); job?.cancel() }
        val g = ++gen
        startedAt = now
        attempt++
        HomeState.personsLoading = true
        if (force) HomeState.personsError = null
        Diag.log("FACES", "fn persons ($reason) start (have ${cur?.size ?: "none"}, force=$force, account=${if (NasAccounts.currentId.isEmpty()) "none" else "set"}, base=${if (FnClient.baseUrl.isEmpty()) "EMPTY" else "set"}, token=${if (FnClient.token.isEmpty()) "EMPTY" else "set"})")
        job = ui.launch { load(reason, g) }
    }

    /** 1.7.42：[HomeState.clear]（切账号 / 换连接方式 / 退出）时调用：正在进行的加载作废，界面会按空状态重新请求。 */
    fun reset() {
        gen++
        faceless.clear(); facelessAsked.clear()
        job?.cancel(); job = null
        HomeState.personsLoading = false
        loadingMore = false; partialNote = null
    }

    /**
     * 1.7.47：分两步——先要前 [FnPersonsNet.FIRST_PAGE] 位（人多时先出第一屏），刚好拿满时再要全部；
     * 服务端不认 limit 直接给了全部（多于一页）就不再要第二次。请求走 [FnPersonsNet]（独立客户端、可取消、逐步记日志）。
     */
    private suspend fun load(reason: String, g: Int) {
        val acc = NasAccounts.currentId
        val t0 = System.currentTimeMillis()
        var again = false
        partialNote = null
        try {
            val first = fetch(reason, "首屏", FnPersonsNet.FIRST_PAGE, LOAD_TIMEOUT_MS)
            if (g != gen) { Diag.log("FACES", "fn persons ($reason): superseded after ${System.currentTimeMillis() - t0}ms → dropped"); return }
            if (acc != NasAccounts.currentId) { Diag.log("FACES", "fn persons ($reason): account switched during load → reload"); again = true; return }
            publish(first)
            Diag.log("FACES", logLine(reason, first.raw, first.zero, first.list.size, System.currentTimeMillis() - t0, first.keys, first.list.count { it.faceId == 0 }))
            if (first.raw != FnPersonsNet.FIRST_PAGE) return   // 少于一页 = 就这些；多于一页 = 服务端不认 limit，已经是全部
            loadingMore = true
            try {
                val full = fetch(reason, "全部", -1, PersonsLoad.FULL_TIMEOUT_MS)
                if (g != gen || acc != NasAccounts.currentId) return
                publish(full)
                Diag.log("FACES", logLine("$reason·全部", full.raw, full.zero, full.list.size, System.currentTimeMillis() - t0, full.keys, full.list.count { it.faceId == 0 }))
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                if (g == gen) partialNote = "只显示了前 ${first.list.size} 位：其余人物飞牛 ${PersonsLoad.FULL_TIMEOUT_MS / 1000} 秒没给完，下拉刷新可以再试。"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (g == gen) partialNote = "只显示了前 ${first.list.size} 位：" + PersonsLoad.classify(e).text
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            // 必须在 CancellationException 之前接住：超时也是一种取消，漏接会被当成「被取消」直接抛出、不记错误
            if (g == gen) HomeState.personsError = PersonsLoad.classify(e).text
            Diag.log("FACES", "fn persons ($reason) timed out after ${System.currentTimeMillis() - t0}ms")
        } catch (e: kotlinx.coroutines.CancellationException) {
            Diag.log("FACES", "fn persons ($reason) cancelled")
            throw e
        } catch (e: Throwable) {
            val f = PersonsLoad.classify(e)
            if (g == gen) HomeState.personsError = f.text
            Diag.log("FACES", "fn persons ($reason) failed after ${System.currentTimeMillis() - t0}ms [${f.kind}]: ${e.javaClass.simpleName}: ${Diag.mask(e.message.orEmpty())}")
        } finally {
            if (g == gen) { HomeState.personsLoading = false; loadingMore = false }
        }
        if (again && g == gen) { job = null; request("切换账号后", force = true) }
    }

    private fun publish(r: com.hark.shiguang.data.PersonsParse) {
        HomeState.persons = r.list
        HomeState.personsError = null
        if (r.list.isEmpty()) lastEmptyAt = System.currentTimeMillis()
    }

    /** 一次人物列表请求：[FACES] 记路径（不含 token）、HTTP 状态、耗时、经过的步骤、回应开头；超时 / 失败时记卡在哪一步。 */
    private suspend fun fetch(reason: String, label: String, limit: Int, timeoutMs: Long): com.hark.shiguang.data.PersonsParse {
        val params = FnPersonsNet.listParams(limit)
        val tr = FnPersonsNet.Trace(label)
        val what = "GET ${FnPersonsNet.PATH}?${FnPersonsNet.query(params)}"
        try {
            val j = kotlinx.coroutines.withTimeout(timeoutMs) { FnPersonsNet.get(FnPersonsNet.PATH, params, tr) }
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Repo.parsePersons(j) }
            Diag.log("FACES", "fn persons ($reason) $label: $what → HTTP ${tr.http} in ${System.currentTimeMillis() - tr.t0}ms, ${tr.chars} chars, " +
                "data keys ${j.optJSONObject("data")?.keys()?.asSequence()?.toList()?.sorted()?.joinToString(",") ?: "-"}; steps: ${tr.steps()}; head: ${Diag.mask(tr.head)}")
            return r
        } catch (e: Throwable) {
            val ms = System.currentTimeMillis() - tr.t0
            val head = if (tr.head.isNotEmpty()) "; head: ${Diag.mask(tr.head)}" else ""
            when (e) {
                is kotlinx.coroutines.TimeoutCancellationException ->
                    Diag.log("FACES", "fn persons ($reason) $label: $what timed out after ${ms}ms, waiting at ${tr.waiting()}; steps: ${tr.steps()}")
                is kotlinx.coroutines.CancellationException -> Diag.log("FACES", "fn persons ($reason) $label: cancelled after ${ms}ms at ${tr.waiting()}")
                else -> Diag.log("FACES", "fn persons ($reason) $label: $what failed after ${ms}ms, HTTP ${tr.http}, ${e.javaClass.simpleName}: ${Diag.mask(e.message.orEmpty())}; steps: ${tr.steps()}$head")
            }
            throw e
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
        if (p.faceId != 0) return FnClient.abs("/p/api/v1/stream/face/${p.faceId}")
        // 1.7.45（审计 P1-10）：服务端没给人脸 ID（字段名变了等）时，以前拼出 /face/0 → 全部 404 灰圈。
        // 改用这个人第一张照片的缩略图（后台逐个取，最多同时 2 个），取到前先显示占位圈。
        faceless[p.id]?.let { return it.ifEmpty { null } }
        fillFaceless(p.id)
        return null
    }

    /** 人物 id → 第一张照片缩略图（"" = 取过但没有）。切账号时 [reset] 清空。 */
    private val faceless = androidx.compose.runtime.mutableStateMapOf<Int, String>()
    private val facelessAsked = java.util.Collections.synchronizedSet(HashSet<Int>())
    private val facelessGate = kotlinx.coroutines.sync.Semaphore(2)

    private fun fillFaceless(id: Int) {
        if (!facelessAsked.add(id)) return
        val acc = NasAccounts.currentId
        io.launch {
            facelessGate.acquire()
            try {
                val ph = suspendRunCatching { Repo.personPhotos(id, 0, 1).first.firstOrNull() }.getOrNull()
                val url = ph?.let { FnClient.absOf("/p/api/v1/stream/p/t/${it.id}/m/${it.uuid}") }.orEmpty()
                ui.launch { if (acc == NasAccounts.currentId) faceless[id] = url }
            } finally { facelessGate.release() }
        }
    }

    /**
     * 1.7.48 本机命名（和合并 / 封面一样存在 [FnPersonEdits]，给「撤销」）。以前猜 4 种飞牛写接口挨个试（从没在真机上确认过，
     * 失败就提示「改名失败」），成功后还要整份重拉人物列表；现在不再往 NAS 写，立刻生效、断网也能命名。
     */
    fun rename(ctx: android.content.Context, p: Person, name: String) {
        val root = FnPersonEdits.data().root(p.id)
        val n = name.trim()
        val old = FnPersonEdits.update { it.withName(root, n) }
        if (old == null) { toast(ctx, "名字没有变化"); return }
        Diag.log("FACES", "fn rename $root (local, ${n.length} chars)")
        toastUndo(ctx, if (n.isEmpty()) "已清除名字（仅本机）" else "已命名为「$n」（仅本机）") { FnPersonEdits.set(old) }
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
    internal fun logLine(reason: String, raw: Int, zero: Int, shown: Int, ms: Long, keys: String, noFace: Int = 0): String =
        "fn persons ($reason): server $raw, dropped $zero with 0 photos → $shown persons in ${ms}ms" + (if (noFace > 0) ", $noFace without faceId" else "") +
            if (shown == 0 && keys.isNotEmpty()) " (fields: $keys)" else if (raw == 0) " (server list empty)" else ""
}

/**
 * 1.7.42：飞牛人物页面进入时调用（发现页 / 合集页 / 全部人物页 / 人物详情）。进页面请求一次；之后只要「还没拿到、没在加载、
 * 也没有错误」（例如切账号把状态清空了、上一次加载被作废），就再请求一次——骨架不会因为没人去加载而一直挂着。
 */
@Composable
internal fun EnsureFnPersons(reason: String) {
    androidx.compose.runtime.LaunchedEffect(Unit) { FnPersons.request(reason) }
    val idle = HomeState.persons == null && !HomeState.personsLoading && HomeState.personsError == null
    androidx.compose.runtime.LaunchedEffect(idle) { if (idle) FnPersons.request("$reason·补拉") }
}

/**
 * 1.7.42：骨架已经显示了多久（毫秒）。[active] 为假时归零；[key] 变化（重试、新一次加载）重新计时。
 * 配合 [PersonsLoad.view]：到 [PersonsLoad.TIMEOUT_MS] 骨架换成「加载超时 · 重试」。
 */
@Composable
internal fun skeletonWaited(active: Boolean, key: Any?): Long {
    var waited by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(active, key) {
        waited = 0L
        if (!active) return@LaunchedEffect
        val t0 = System.currentTimeMillis()
        while (waited < PersonsLoad.TIMEOUT_MS) { kotlinx.coroutines.delay(1_000); waited = System.currentTimeMillis() - t0 }
    }
    return waited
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

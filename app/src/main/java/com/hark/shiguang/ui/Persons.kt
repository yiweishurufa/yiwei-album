package com.hark.shiguang.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hark.shiguang.*
import com.hark.shiguang.data.Person
import com.hark.shiguang.data.Photo
import com.hark.shiguang.data.Repo
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/*
 * 1.7.41 人物（用户 2026-11-29「继续优化一维相册，参考飞牛相册的人物功能」）。
 *  - 全部人物页 [AllPersonsScreen]：大圆头像网格，置顶 → 已命名（按张数）→ 未命名分组，可按名字搜索，底部「已隐藏的人物」。
 *  - 飞牛人物详情 [FnPersonScreen]：大头像 + 名字 + 张数，照片按日期分组；命名、置顶、合并、移出、换封面、隐藏。
 *    合并 / 移出 / 封面只在本机生效（飞牛这三个接口没有公开文档，见 [FnPersonEditsData]），界面上写明「仅本机」。
 *  - 人物操作菜单 [FnPersonMenu] / [DavPersonMenu]：发现页、合集页、全部人物页长按共用。
 * WebDAV 人物详情仍在 Ext.kt（PersonScreen），头部换成 [PersonHero]。
 */

private fun fmtN(n: Int) = java.text.NumberFormat.getIntegerInstance().format(n)

// ============================================================ 共用小件

/** 人物详情顶部：120dp 大圆头像（描边环）+ 名字（没名字时「添加名字」按钮）+ 张数 / 说明。 */
@Composable
fun PersonHero(image: String?, name: String, sub: String, pinned: Boolean, note: String = "", size: Dp = 120.dp, onName: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = Space.m, bottom = Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size)) {
            Box(Modifier.fillMaxSize().clip(CircleShape).background(C.Text.copy(alpha = 0.06f)).border(1.dp, C.Text.copy(alpha = 0.16f), CircleShape)
                .padding(CoverSize.personRing + 1.dp)) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background(C.Surface2)) { NetImage(image, Modifier.fillMaxSize()) }
            }
            if (pinned) Box(Modifier.align(Alignment.BottomEnd).size(30.dp).clip(CircleShape).background(C.Surface).border(1.dp, C.Text.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center) { Icon(KI.pin(), "已置顶", tint = C.Text, modifier = Modifier.size(16.dp)) }
        }
        if (name.isNotEmpty()) Text(name, style = MaterialTheme.typography.headlineSmall, color = C.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = Space.m, start = Space.l, end = Space.l).semantics { heading() })
        else Text("添加名字", style = MaterialTheme.typography.titleMedium, color = C.Accent,
            modifier = Modifier.padding(top = Space.s).heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.s))
                .clickable(role = Role.Button, onClickLabel = "给这个人物命名", onClick = onName).padding(horizontal = Space.m, vertical = Space.m))
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyMedium.merge(Type.num), color = C.Sub)
        if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = C.Sub, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Space.xs, start = Space.xl, end = Space.xl))
    }
}

/** 选人对话框里的一行：44dp 头像 + 名字 + 张数。 */
@Composable
private fun PickRow(image: String?, name: String, count: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(C.Surface2)) { NetImage(image, Modifier.fillMaxSize()) }
        Spacer(Modifier.width(12.dp))
        Text(name.ifEmpty { "未命名" }, color = if (name.isEmpty()) C.Sub else C.Text, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("$count 张", color = C.Sub, fontSize = 12.sp)
    }
}

/** 全部人物页的一项（两种来源共用一个网格）。 */
private class PItem(val key: String, val name: String, val count: Int, val image: String?, val pinned: Boolean,
                    val onClick: () -> Unit, val onLong: () -> Unit, val onName: () -> Unit)

// ============================================================ 全部人物

fun openAllPersons(accountId: String?) = Nav.push(Route.X(ExtScreen.AllPersons(accountId)))

@Composable
internal fun AllPersonsScreen(accountId: String?) {
    if (accountId == null) FnAllPersons() else DavAllPersons(accountId)
}

@Composable
private fun FnAllPersons() {
    // 1.7.42：进页面必定请求；状态被清空 / 加载被作废后自动补拉（以前只在 LaunchedEffect(Unit) 里请求一次，之后骨架可能永远挂着）
    EnsureFnPersons("全部人物")
    val all = HomeState.persons
    val shown = FnPersons.shown(all)
    val hidden = FnPersons.hidden(all)
    var menu by remember { mutableStateOf<Person?>(null) }
    var naming by remember { mutableStateOf<Person?>(null) }
    val items = shown?.map { p ->
        PItem("f" + p.id, p.name, p.count, FnPersons.image(p), FnPersons.pinned(p), onClick = { openPerson(p) }, onLong = { menu = p }, onName = { naming = p })
    }
    val loading = all == null || HomeState.personsLoading
    val err = if (all.isNullOrEmpty()) HomeState.personsError else null
    val waited = skeletonWaited(items.isNullOrEmpty() && loading && err == null, FnPersons.attempt)
    val view = PersonsLoad.view(items?.size, loading, err, waited)
    LogPersonsView("fn", view, items?.size, err)
    // 1.7.47：先出的第一屏之后还在拉其余人物 / 其余没拉下来，都在网格上方说一句
    val banner = when {
        FnPersons.loadingMore -> "已显示前 ${items?.size ?: 0} 位，正在加载其余人物…"
        else -> FnPersons.partialNote.orEmpty()
    }
    PersonsGridPage(items, view, err, onRetry = { FnPersons.request("全部人物·重试", force = true) },
        hiddenCount = hidden.size, onHidden = { Nav.push(Route.X(ExtScreen.FnHiddenPersons)) },
        emptyText = FN_NO_PERSONS, note = "命名、合并、移出照片、换封面都只在本机生效，不改飞牛上的数据。",
        banner = banner, slow = waited >= PersonsLoad.SLOW_MS)
    menu?.let { p -> FnPersonMenu(p, onDismiss = { menu = null }) }
    naming?.let { p ->
        val ctx = LocalContext.current
        InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = { naming = null }) { v -> naming = null; FnPersons.rename(ctx, p, v) }
    }
}

@Composable
private fun DavAllPersons(accountId: String) {
    val ctx = LocalContext.current
    val fl = remember(accountId) { Faces.lib(accountId) }
    val lib = remember(accountId) { Dav.lib(accountId) }
    var tick by remember { mutableIntStateOf(0) }
    // 1.7.42：以前只在人物为空时按「当时的」索引聚类一次（索引还没读进来就聚出 0 人，之后没人再算）。
    // 现在：先按已有索引归类（为空就强制），索引读进来 / 变化后再归类一次；后台识别期间不再一直显示骨架。
    LaunchedEffect(accountId, tick) {
        Diag.log("FACES", "all persons page (dav) open: ${fl.persons.size} persons, ${fl.faces.size} photos with faces, ${lib.photos.size} items, running=${fl.running}")
        launch {
            androidx.compose.runtime.snapshotFlow { lib.photos.size }.distinctUntilChanged().collect { n ->
                if (n > 0 && fl.faces.isNotEmpty()) Faces.clusterNow(fl, lib, "全部人物·索引 $n 项")
            }
        }
        Faces.clusterNow(fl, lib, "全部人物", force = fl.persons.isEmpty())
        try { lib.ensure() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
            Diag.log("FACES", "all persons page (dav): index refresh failed: ${e.javaClass.simpleName}: ${Diag.mask(e.message.orEmpty())}")
        }
        Faces.clusterNow(fl, lib, "全部人物·刷新后")
    }
    PersonPins.version
    val pins = PersonPins.list(PersonPins.davScope(accountId))
    val sorted = PersonOrder.sort(fl.persons, { it.group }, { it.name }, { it.photos.size }, pins)
    var menu by remember { mutableStateOf<FacePerson?>(null) }
    var naming by remember { mutableStateOf<FacePerson?>(null) }
    val items = sorted.map { p ->
        PItem("d" + p.key, p.name, p.photos.size, fl.cropFile(p.cover).absolutePath, p.group.isNotEmpty() && p.group in pins,
            onClick = { openDavPerson(accountId, p) }, onLong = { menu = p }, onName = { naming = p })
    }
    // 骨架只在「正在归类」时显示（几秒）；后台识别（可能几个小时）期间显示识别进度
    val loading = fl.persons.isEmpty() && fl.clustering
    val err = fl.error.ifEmpty { null }.takeIf { items.isEmpty() }
    val waited = skeletonWaited(items.isEmpty() && loading, tick)
    // 1.7.47：WebDAV 的人物是本机归类的（local），归类久了显示「正在整理人物」，不再出现「请检查网络」的超时
    val view = PersonsLoad.view(items.size, loading, err, waited, working = fl.running || fl.clustering, local = true)
    LogPersonsView("dav", view, items.size, err)
    val retry = { fl.error = ""; tick++; Faces.refresh(ctx, lib, "全部人物·重试") }
    PersonsGridPage(items, view, err, onRetry = retry,
        hiddenCount = fl.hiddenPersons.size, onHidden = { Nav.push(Route.X(ExtScreen.HiddenPersons(accountId))) },
        emptyText = "还没有识别出人物。人脸识别会在连着 Wi-Fi 时自动进行；也可以点下面立即识别。", note = "",
        working = if (!fl.running && fl.clustering) "正在按已识别的 ${fl.faces.size} 张照片整理人物，照片多时要一会儿。"
            else "人脸识别 " + (if (fl.total > 0) "${fl.done}/${fl.total} 张" else "进行中") + (if (fl.status.isNotEmpty()) " · ${fl.status}" else "") +
            "。识别出的人会自动出现在这里。",
        slow = waited >= PersonsLoad.SLOW_MS,
        emptyAction = "立即识别" to retry)
    menu?.let { p -> DavPersonMenu(fl, lib, p, onDismiss = { menu = null }) }
    naming?.let { p -> InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = { naming = null }) { v -> naming = null; Faces.rename(fl, p, v) } }
}

/** 1.7.42：[FACES] 诊断日志记录全部人物页显示状态的每次变化（开始 = 骨架、结果 = 网格 / 空、失败 / 超时带原因）。 */
@Composable
private fun LogPersonsView(src: String, view: PersonsView, count: Int?, err: String?) {
    LaunchedEffect(view) { Diag.log("FACES", "all persons page ($src): $view, ${count ?: "none"} persons" + if (err != null) ", error: ${Diag.mask(err)}" else "") }
}

@Composable
private fun PersonsGridPage(
    items: List<PItem>?, view: PersonsView, error: String?, onRetry: () -> Unit,
    hiddenCount: Int, onHidden: () -> Unit, emptyText: String, note: String,
    working: String = "", emptyAction: Pair<String, () -> Unit>? = null,
    banner: String = "", slow: Boolean = false,
) {
    var q by rememberSaveable { mutableStateOf("") }
    val (named, unnamed) = remember(items, q) { PersonOrder.sections(items.orEmpty(), { it.name }, q) }
    val total = items?.size ?: 0
    Column(Modifier.fillMaxSize().appBackground()) {
        ExtTop("人物", if (total > 0) "$total 位" else "")
        when (view) {
            PersonsView.ERROR -> ErrorState(error, onRetry = onRetry)
            PersonsView.TIMEOUT -> ErrorState(PersonsLoad.TIMEOUT_TEXT, onRetry = onRetry)
            PersonsView.SKELETON -> Column {
                // 1.7.47：等了一会儿还没出来，说一句「还在加载」，免得以为卡死
                if (slow) Text(PersonsLoad.SLOW_TEXT, color = C.Sub, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s))
                LazyVerticalGrid(GridCells.Adaptive(CoverSize.personBig + Space.l), userScrollEnabled = false,
                    contentPadding = PaddingValues(Space.m)) { items(9) { Box(Modifier.padding(vertical = Space.s), contentAlignment = Alignment.Center) { PersonAvatarSkeleton() } } }
            }
            PersonsView.WORKING -> StateMessage(KI.person(), "正在识别人物", working)
            PersonsView.EMPTY -> {
                if (hiddenCount > 0) StateMessage(KI.person(), "人物都已隐藏", "隐藏的人物可以在这里恢复。", action = "已隐藏的人物（$hiddenCount）", onAction = onHidden)
                else StateMessage(KI.person(), "还没有人物", emptyText, action = emptyAction?.first, onAction = emptyAction?.second)
            }
            PersonsView.GRID -> {
                Field(null, q, { q = it }, KI.search(), "搜索名字", ime = ImeAction.Search, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.xs))
                if (banner.isNotEmpty()) Text(banner, color = C.Sub, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.xs))
                LazyVerticalGrid(GridCells.Adaptive(CoverSize.personBig + Space.l), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Space.s, end = Space.s, bottom = navBottom(40.dp + Space.xl))) {
                    if (named.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "h-named") { GridLabel("已命名", "${named.size} 位") }
                        items(named, key = { it.key }) { PersonCell(it) }
                    }
                    if (unnamed.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "h-unnamed") { GridLabel("未命名", "${unnamed.size} 位 · 起个名字，以后搜名字就能找到") }
                        items(unnamed, key = { it.key }) { PersonCell(it) }
                    }
                    if (named.isEmpty() && unnamed.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "nomatch") {
                        Text("没有名字里含「${q.trim()}」的人物", color = C.Sub, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = Space.xxl))
                    }
                    if (hiddenCount > 0 && q.isBlank()) item(span = { GridItemSpan(maxLineSpan) }, key = "hidden") {
                        Box(Modifier.padding(top = Space.l)) { NavRow(KI.eye(), "已隐藏的人物", value = "$hiddenCount 位", onClick = onHidden) }
                    }
                    if (note.isNotEmpty() && q.isBlank()) item(span = { GridItemSpan(maxLineSpan) }, key = "note") {
                        Text(note, color = C.Sub, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.m))
                    }
                }
            }
        }
    }
}

@Composable
private fun GridLabel(title: String, sub: String) {
    Row(Modifier.fillMaxWidth().padding(start = Space.m, end = Space.m, top = Space.l, bottom = Space.s).semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.Bottom) {
        Text(title, color = C.Text, style = MaterialTheme.typography.titleMedium)
        Text(sub, color = C.Sub, style = MaterialTheme.typography.bodySmall.merge(Type.num), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = Space.s, bottom = 1.dp))
    }
}

@Composable
private fun PersonCell(it: PItem) {
    Box(Modifier.fillMaxWidth().padding(vertical = Space.s), contentAlignment = Alignment.TopCenter) {
        PersonAvatar(it.name, it.image, count = it.count, pinned = it.pinned, onName = it.onName, onLong = it.onLong, onClick = it.onClick)
    }
}

// ============================================================ 人物操作菜单

/** 飞牛人物长按菜单（发现页 / 合集页 / 全部人物页）。命名（1.7.48 起）、置顶、合并、隐藏都在本机。 */
@Composable
internal fun FnPersonMenu(p: Person, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableIntStateOf(0) }   // 0 菜单 1 命名 2 合并
    when (step) {
        0 -> ActionListDialog(p.name.ifEmpty { "未命名人物" }, if (p.count > 0) "${p.count} 张照片" else "", onDismiss = onDismiss, actions = listOf(
            (if (p.name.isEmpty()) "添加名字" else "改名") to { step = 1 },
            (if (FnPersons.pinned(p)) "取消置顶" else "置顶") to { onDismiss(); FnPersons.togglePin(ctx, p) },
            "合并到其他人物…" to { step = 2 },
            "隐藏（路人）" to { onDismiss(); FnPersonHide.set(p.id, true); toastUndo(ctx, "已在本机隐藏") { FnPersonHide.set(p.id, false) } },
            "创建相册" to { onDismiss(); makeNasAlbum(ctx, p.name.ifEmpty { "人物" }) { o, l -> Repo.personPhotos(p.id, o, l) } },
        ))
        1 -> InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = onDismiss) { v -> onDismiss(); FnPersons.rename(ctx, p, v) }
        else -> FnPersonPicker(p, onDismiss) { t -> onDismiss(); FnPersons.merge(ctx, from = p, into = t) }
    }
}

/** 选一位飞牛人物作为合并目标（不含自己这一组；已隐藏的排在后面）。 */
@Composable
private fun FnPersonPicker(p: Person, onDismiss: () -> Unit, onPick: (Person) -> Unit) {
    val all = HomeState.persons
    val edits = FnPersonEdits.data()
    val root = edits.root(p.id)
    val list = FnPersons.shown(all).orEmpty() + FnPersons.hidden(all)
    PickDialog("把「${p.name.ifEmpty { "该人物" }}」合并到…（仅本机）", list.filter { edits.root(it.id) != root }, key = { it.id }, emptyText = "没有其他人物。",
        onDismiss = onDismiss, onPick = onPick) { q -> PickRow(FnPersons.image(q), q.name, q.count) }
}

/** WebDAV 人物长按菜单（发现页 / 全部人物页）。全部在本机（edits.json）。 */
@Composable
internal fun DavPersonMenu(fl: FaceLib, lib: DavLib, p: FacePerson, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    val scope = PersonPins.davScope(lib.accountId)
    PersonPins.version
    val pinned = PersonPins.has(scope, p.group)
    when (step) {
        0 -> ActionListDialog(p.name.ifEmpty { "未命名人物" }, "${p.photos.size} 张照片", onDismiss = onDismiss, actions = listOf(
            (if (p.name.isEmpty()) "添加名字" else "改名") to { step = 1 },
            (if (pinned) "取消置顶" else "置顶") to { onDismiss(); FacePersonActions.togglePin(fl, lib, ctx, p) },
            "合并到其他人物…" to { step = 2 },
            "隐藏（路人）" to { onDismiss(); FacePersonActions.hide(fl, lib, ctx, p) },
            "创建相册" to { onDismiss(); makeDavAlbum(ctx, lib, p.name.ifEmpty { "人物" }, p.photos) },
        ))
        1 -> InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = onDismiss) { v -> onDismiss(); Faces.rename(fl, p, v) }
        else -> PersonPicker(fl, exclude = p.key, title = "把「${p.name.ifEmpty { "该人物" }}」合并到…", onDismiss = onDismiss) { t ->
            onDismiss()
            val s = FacePersonActions.merge(fl, lib, from = p, into = t)
            toast(ctx, "已合并到「${s.name.ifEmpty { p.name.ifEmpty { "未命名" } }}」")
        }
    }
}

// ============================================================ 飞牛人物详情

/**
 * 飞牛人物照片：一位人物照常翻页（自己记服务端游标，移出的照片不显示也不会让翻页提前停）；
 * 本机合并的几位一次拉全（每位最多 [CAP] 张）再按时间合并分页。[removed] 每次现读，移出后不用重新加载。
 */
internal class FnPersonLoader(private val members: List<Int>, private val removed: () -> Set<Int>) {
    private companion object { const val CAP = 5000; const val PAGE = 200 }
    private var cursor = 0
    private var all: List<Photo>? = null
    /** 1.7.47：按天取时某天实际张数可能少于日期表里的数，下一页会和上一页重叠一点：已给出的照片不再给。 */
    private val seen = HashSet<Int>()

    suspend fun load(offset: Int, limit: Int): Pair<List<Photo>, Boolean> {
        if (offset == 0) { cursor = 0; all = null; seen.clear() }
        if (members.size == 1) {
            val id = members[0]
            while (true) {
                val (l, more) = Repo.personPhotos(id, cursor, limit)
                cursor += l.size
                val rm = removed()
                val f = l.filter { it.id !in rm && seen.add(it.id) }
                if (f.isNotEmpty() || !more || l.isEmpty()) return f to (more && l.isNotEmpty())
            }
        }
        val a = all ?: loadAll().also { all = it }
        val end = minOf(a.size, offset + limit)
        return (if (offset < end) a.subList(offset, end).toList() else emptyList()) to (end < a.size)
    }

    private suspend fun loadAll(): List<Photo> {
        // 1.7.42：几位并行拉（以前一位一位串行，合并了几位大人物时要等很久才出第一屏）
        val lists = kotlinx.coroutines.coroutineScope {
            members.map { id ->
                async {
                    val out = ArrayList<Photo>(); var o = 0
                    val ids = HashSet<Int>()
                    while (out.size < CAP) {
                        val (l, more) = Repo.personPhotos(id, o, PAGE)
                        l.filterTo(out) { ids.add(it.id) }; o += l.size
                        if (!more || l.isEmpty()) break
                    }
                    out
                }
            }.awaitAll()
        }
        return PersonOrder.mergePhotos(lists, { it.id }, { it.time }, removed())
    }
}

@Composable
internal fun FnPersonScreen(id: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    EnsureFnPersons("人物详情")
    FnPersonEdits.version; FnPersonHide.version; PersonPins.version
    val all = HomeState.persons
    val edits = FnPersonEdits.data()
    val root = edits.root(id)
    val members = edits.members(root, all.orEmpty().map { it.id })
    val p: Person? = all?.let { l -> edits.apply(l).firstOrNull { edits.root(it.id) == root } } ?: all?.firstOrNull { it.id == id }
    val removed = edits.removedOf(root)
    val src = remember(members) { val ld = FnPersonLoader(members) { FnPersonEdits.data().removedOf(root) }; PhotoSource(pageSize = 100, grouped = true) { o, l -> ld.load(o, l) } }
    LaunchedEffect(src) { src.start() }
    val shown by remember(src, removed) { derivedStateOf { Hidden.visible(src.photos.filter { it.id !in removed }) } }
    val entries by remember(src, removed) { derivedStateOf { buildEntries(shown, true) } }
    val grid = rememberMemGrid("fnp$root")
    val cols = adaptiveCols(HomeState.columns.coerceIn(3, 4))
    var menu by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    val hidden = p != null && FnPersonHide.has(p.id)
    val pinned = p != null && FnPersons.pinned(p)
    val local = members.size > 1 || removed.isNotEmpty() || edits.cover.containsKey(root) || edits.names.containsKey(root)
    DisposableEffect(p?.id) {
        val cur = p
        SelExtra.actions = if (cur == null) emptyList() else listOf(
            SelExtraAction(KI.minusCircle(), "移出人物") { l -> FnPersons.removePhotos(ctx, cur, l.map { it.id }); Selection.clear() },
            SelExtraAction(KI.person(), "设为封面") { l ->
                if (l.size != 1) toast(ctx, "请只选一张照片") else { FnPersons.setCover(ctx, cur, l[0]); Selection.clear() }
            },
        )
        onDispose { SelExtra.actions = emptyList() }
    }
    PageFailSnack(src, scope)
    // 1.7.42：照片骨架也有出口——20 秒还没拿到第一屏就显示「加载超时 · 重试」
    var retryTick by remember { mutableIntStateOf(0) }
    val photosWaited = skeletonWaited(src.photos.isEmpty() && src.loading, src to retryTick)
    LaunchedEffect(src.photos.isEmpty(), src.loading, src.error) {
        if (src.started) Diag.log("FACES", "fn person $id page: ${src.photos.size} photos, loading=${src.loading}" + (src.error?.let { ", error: ${Diag.mask(it)}" } ?: "") + ", members=${members.size}")
    }
    val backdrop = remember { GlassBackdrop() }
    Box(Modifier.fillMaxSize().appBackground()) {
        val topPad = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
        Box(Modifier.fillMaxSize().glassSource(backdrop)) {
            val header: @Composable () -> Unit = {
                if (p != null) PersonHero(FnPersons.image(p), p.name, "${fmtN(p.count)} 张" + if (hidden) " · 已隐藏" else "", pinned,
                    note = if (local) "命名、合并、移出、封面只在本机生效" + (if (members.size > 1) " · 已合并 ${members.size} 位" else "") else "") { naming = true }
            }
            when {
                all == null && HomeState.personsError != null -> ErrorState(HomeState.personsError, onRetry = { FnPersons.request("重试", force = true) })
                p == null && all != null -> StateMessage(KI.person(), "人物已不存在", "可能已在飞牛上删除或重新识别，回到人物列表看看。")
                src.photos.isEmpty() && src.loading && photosWaited >= PersonsLoad.TIMEOUT_MS ->
                    ErrorState(PersonsLoad.PHOTOS_TIMEOUT_TEXT, onRetry = { retryTick++; scope.launch { src.refresh() } })
                src.photos.isEmpty() && src.loading -> SkeletonGrid(cols, topPad)
                src.photos.isEmpty() && src.error != null -> ErrorState(src.error, onRetry = { retryTick++; scope.launch { src.refresh() } })
                src.photos.isEmpty() && !src.started -> SkeletonGrid(cols, topPad)
                // 1.7.45（审计 P1-6）：以前没有这一支，加载完却没有照片时是一片空白
                src.photos.isEmpty() -> StateMessage(KI.person(), "没有可显示的照片", "这位人物的照片可能都已移出、隐藏或在飞牛上删除。")
                else -> PhotoGrid(entries, cols, src.loading, onEnd = { scope.launch { src.next() } }, onOpen = { Nav.push(Route.Viewer(shown, it)) },
                    state = grid, top = topPad, bottom = navBottom(), header = header)
            }
        }
        Box(Modifier.fillMaxWidth().background(C.TopScrim)) {
            Row(Modifier.statusBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(KI.back(), "返回", backdrop = backdrop) { Nav.pop() }
                Spacer(Modifier.weight(1f))
                if (p != null) Box {
                    GlassIconButton(KI.moreH(), "更多", backdrop = backdrop) { menu = true }
                    AppDropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(if (p.name.isEmpty()) "添加名字" else "改名", color = C.Text) }, { menu = false; naming = true })
                        DropdownMenuItem({ Text(if (pinned) "取消置顶" else "置顶", color = C.Text) }, { menu = false; FnPersons.togglePin(ctx, p) })
                        DropdownMenuItem({ Text("合并到其他人物…", color = C.Text) }, { menu = false; merging = true })
                        if (members.size > 1) DropdownMenuItem({ Text("取消合并（${members.size} 位）", color = C.Text) }, {
                            menu = false
                            val old = FnPersonEdits.update { it.unmergeAll(root) }
                            if (old != null) toastUndo(ctx, "已取消合并") { FnPersonEdits.set(old) }
                        })
                        if (removed.isNotEmpty()) DropdownMenuItem({ Text("撤销移出（${removed.size} 张）", color = C.Text) }, {
                            menu = false; FnPersonEdits.update { it.restore(root) }; scope.launch { src.refresh() }; toast(ctx, "已恢复 ${removed.size} 张")
                        })
                        if (edits.cover.containsKey(root)) DropdownMenuItem({ Text("恢复默认封面", color = C.Text) }, { menu = false; FnPersonEdits.update { it.withCover(root, null) } })
                        else DropdownMenuItem({ Text("换封面…", color = C.Text) }, { menu = false; toast(ctx, "长按选一张照片，再点底部的「设为封面」") })
                        DropdownMenuItem({ Text(if (hidden) "取消隐藏" else "隐藏（路人）", color = C.Text) }, {
                            menu = false; FnPersonHide.set(p.id, !hidden); toast(ctx, if (hidden) "已取消隐藏" else "已在本机隐藏，可在全部人物页底部恢复")
                        })
                        DropdownMenuItem({ Text("创建相册", color = C.Text) }, {
                            menu = false
                            val ld = FnPersonLoader(members) { FnPersonEdits.data().removedOf(root) }
                            makeNasAlbum(ctx, p.name.ifEmpty { "人物" }) { o, l -> ld.load(o, l) }
                        })
                    }
                }
            }
        }
        SelectionBar(Modifier.align(Alignment.BottomCenter), onChanged = { scope.launch { src.refresh() } })
    }
    if (naming && p != null) InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = { naming = false }) { v -> naming = false; FnPersons.rename(ctx, p, v) }
    if (merging && p != null) FnPersonPicker(p, onDismiss = { merging = false }) { t -> merging = false; FnPersons.merge(ctx, from = p, into = t) }
}

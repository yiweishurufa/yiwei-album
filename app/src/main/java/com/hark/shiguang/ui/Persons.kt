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
    LaunchedEffect(Unit) { FnPersons.request("全部人物") }
    val all = HomeState.persons
    val shown = FnPersons.shown(all)
    val hidden = FnPersons.hidden(all)
    var menu by remember { mutableStateOf<Person?>(null) }
    var naming by remember { mutableStateOf<Person?>(null) }
    val items = shown?.map { p ->
        PItem("f" + p.id, p.name, p.count, FnPersons.image(p), FnPersons.pinned(p), onClick = { openPerson(p) }, onLong = { menu = p }, onName = { naming = p })
    }
    PersonsGridPage(items, loading = all == null || HomeState.personsLoading, error = if (all.isNullOrEmpty()) HomeState.personsError else null,
        onRetry = { FnPersons.request("重试", force = true) }, hiddenCount = hidden.size, onHidden = { Nav.push(Route.X(ExtScreen.FnHiddenPersons)) },
        emptyText = FN_NO_PERSONS, note = "合并、移出照片、换封面只在本机生效；名字会同步到飞牛。")
    menu?.let { p -> FnPersonMenu(p, onDismiss = { menu = null }) }
    naming?.let { p ->
        val ctx = LocalContext.current
        InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = { naming = null }) { v -> naming = null; FnPersons.rename(ctx, p, v) }
    }
}

@Composable
private fun DavAllPersons(accountId: String) {
    val fl = remember(accountId) { Faces.lib(accountId) }
    val lib = remember(accountId) { Dav.lib(accountId) }
    LaunchedEffect(accountId) { if (fl.persons.isEmpty()) Faces.clusterNow(fl, lib, "全部人物") }
    PersonPins.version
    val pins = PersonPins.list(PersonPins.davScope(accountId))
    val sorted = PersonOrder.sort(fl.persons, { it.group }, { it.name }, { it.photos.size }, pins)
    var menu by remember { mutableStateOf<FacePerson?>(null) }
    var naming by remember { mutableStateOf<FacePerson?>(null) }
    val items = sorted.map { p ->
        PItem("d" + p.key, p.name, p.photos.size, fl.cropFile(p.cover).absolutePath, p.group.isNotEmpty() && p.group in pins,
            onClick = { openDavPerson(accountId, p) }, onLong = { menu = p }, onName = { naming = p })
    }
    PersonsGridPage(items, loading = fl.persons.isEmpty() && (fl.running || fl.clustering), error = null, onRetry = {},
        hiddenCount = fl.hiddenPersons.size, onHidden = { Nav.push(Route.X(ExtScreen.HiddenPersons(accountId))) },
        emptyText = "还没有识别出人物。回到发现页，人脸识别会在连着 Wi-Fi 时整理；也可以在发现页下拉立即识别。", note = "")
    menu?.let { p -> DavPersonMenu(fl, lib, p, onDismiss = { menu = null }) }
    naming?.let { p -> InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = { naming = null }) { v -> naming = null; fl.rename(p, v) } }
}

@Composable
private fun PersonsGridPage(
    items: List<PItem>?, loading: Boolean, error: String?, onRetry: () -> Unit,
    hiddenCount: Int, onHidden: () -> Unit, emptyText: String, note: String,
) {
    var q by rememberSaveable { mutableStateOf("") }
    val (named, unnamed) = remember(items, q) { PersonOrder.sections(items.orEmpty(), { it.name }, q) }
    val total = items?.size ?: 0
    Column(Modifier.fillMaxSize().appBackground()) {
        ExtTop("人物", if (total > 0) "$total 位" else "")
        when {
            items.isNullOrEmpty() && error != null -> ErrorState(error, onRetry = onRetry)
            items == null || (items.isEmpty() && loading) -> LazyVerticalGrid(GridCells.Adaptive(CoverSize.personBig + Space.l), userScrollEnabled = false,
                contentPadding = PaddingValues(Space.m)) { items(9) { Box(Modifier.padding(vertical = Space.s), contentAlignment = Alignment.Center) { PersonAvatarSkeleton() } } }
            items.isEmpty() -> {
                if (hiddenCount > 0) StateMessage(KI.person(), "人物都已隐藏", "隐藏的人物可以在这里恢复。", action = "已隐藏的人物（$hiddenCount）", onAction = onHidden)
                else StateMessage(KI.person(), "还没有人物", emptyText)
            }
            else -> {
                Field(null, q, { q = it }, KI.search(), "搜索名字", ime = ImeAction.Search, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.xs))
                LazyVerticalGrid(GridCells.Adaptive(CoverSize.personBig + Space.l), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Space.s, end = Space.s, bottom = 40.dp + Space.xl)) {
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

/** 飞牛人物长按菜单（发现页 / 合集页 / 全部人物页）。命名走飞牛；置顶、合并、隐藏在本机。 */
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
        1 -> InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = onDismiss) { v -> onDismiss(); fl.rename(p, v) }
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

    suspend fun load(offset: Int, limit: Int): Pair<List<Photo>, Boolean> {
        if (offset == 0) { cursor = 0; all = null }
        if (members.size == 1) {
            val id = members[0]
            while (true) {
                val (l, more) = Repo.personPhotos(id, cursor, limit)
                cursor += l.size
                val rm = removed()
                val f = l.filter { it.id !in rm }
                if (f.isNotEmpty() || !more || l.isEmpty()) return f to (more && l.isNotEmpty())
            }
        }
        val a = all ?: loadAll().also { all = it }
        val end = minOf(a.size, offset + limit)
        return (if (offset < end) a.subList(offset, end).toList() else emptyList()) to (end < a.size)
    }

    private suspend fun loadAll(): List<Photo> {
        val lists = members.map { id ->
            val out = ArrayList<Photo>(); var o = 0
            while (out.size < CAP) {
                val (l, more) = Repo.personPhotos(id, o, PAGE)
                out.addAll(l); o += l.size
                if (!more || l.isEmpty()) break
            }
            out
        }
        return PersonOrder.mergePhotos(lists, { it.id }, { it.time }, removed())
    }
}

@Composable
internal fun FnPersonScreen(id: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { FnPersons.request("人物详情") }
    FnPersonEdits.version; FnPersonHide.version; PersonPins.version
    val all = HomeState.persons
    val edits = FnPersonEdits.data()
    val root = edits.root(id)
    val members = edits.members(root, all.orEmpty().map { it.id })
    val p: Person? = all?.let { l -> edits.apply(l).firstOrNull { edits.root(it.id) == root } } ?: all?.firstOrNull { it.id == id }
    val removed = edits.removedOf(root)
    val src = remember(members) { val ld = FnPersonLoader(members) { FnPersonEdits.data().removedOf(root) }; PhotoSource(pageSize = 100, grouped = true) { o, l -> ld.load(o, l) } }
    LaunchedEffect(src) { if (!src.started) { src.started = true; src.next() } }
    val shown by remember(src, removed) { derivedStateOf { Hidden.visible(src.photos.filter { it.id !in removed }) } }
    val entries by remember(src, removed) { derivedStateOf { buildEntries(shown, true) } }
    val grid = rememberMemGrid("fnp$root")
    val cols = adaptiveCols(HomeState.columns.coerceIn(3, 4))
    var menu by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    val hidden = p != null && FnPersonHide.has(p.id)
    val pinned = p != null && FnPersons.pinned(p)
    val local = members.size > 1 || removed.isNotEmpty() || edits.cover.containsKey(root)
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
    val backdrop = remember { GlassBackdrop() }
    Box(Modifier.fillMaxSize().appBackground()) {
        val topPad = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
        Box(Modifier.fillMaxSize().glassSource(backdrop)) {
            val header: @Composable () -> Unit = {
                if (p != null) PersonHero(FnPersons.image(p), p.name, "${fmtN(p.count)} 张" + if (hidden) " · 已隐藏" else "", pinned,
                    note = if (local) "合并、移出、封面只在本机生效" + (if (members.size > 1) " · 已合并 ${members.size} 位" else "") else "") { naming = true }
            }
            when {
                all == null && HomeState.personsError != null -> ErrorState(HomeState.personsError, onRetry = { FnPersons.request("重试", force = true) })
                p == null && all != null -> StateMessage(KI.person(), "人物已不存在", "可能已在飞牛上删除或重新识别，回到人物列表看看。")
                src.photos.isEmpty() && src.loading -> SkeletonGrid(cols, topPad)
                src.photos.isEmpty() && src.error != null -> ErrorState(src.error, onRetry = { scope.launch { src.refresh() } })
                else -> PhotoGrid(entries, cols, src.loading, onEnd = { scope.launch { src.next() } }, onOpen = { Nav.push(Route.Viewer(shown, it)) },
                    state = grid, top = topPad, bottom = 40.dp, header = header)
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

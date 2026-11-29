package com.hark.shiguang.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hark.shiguang.*
import com.hark.shiguang.data.Photo

/** Screens added in 1.0.9 (one Route.X in MainActivity dispatches here). */
sealed class ExtScreen(val dark: Boolean = false) {
    data class Person(val accountId: String, val key: String, val group: String) : ExtScreen()
    data class HiddenPersons(val accountId: String) : ExtScreen()
    data object FnHiddenPersons : ExtScreen()
    /** 1.7.41 全部人物（ui/Persons.kt）；[accountId] 为 null = 飞牛。 */
    data class AllPersons(val accountId: String?) : ExtScreen()
    /** 1.7.41 飞牛人物详情（ui/Persons.kt）。 */
    data class FnPerson(val id: Int) : ExtScreen()
    data object HiddenAlbum : ExtScreen()
    data class Map(val dav: Boolean) : ExtScreen()
    data class Edit(val photo: Photo) : ExtScreen(dark = true)
    /** 1.0.1 */
    data object BgGuide : ExtScreen()
    /** 1.7.13 设置 → 存储空间（ui/Storage.kt）。 */
    data object Storage : ExtScreen()
    /** 1.7.17 设置 → 关于 → 更新内容（ui/ChangelogUi.kt）。 */
    data object Changelog : ExtScreen()
}

@Composable
fun ExtHost(s: ExtScreen) {
    when (s) {
        is ExtScreen.Person -> PersonScreen(s)
        is ExtScreen.HiddenPersons -> HiddenPersonsScreen(s.accountId)
        ExtScreen.FnHiddenPersons -> FnHiddenPersonsScreen()
        is ExtScreen.AllPersons -> AllPersonsScreen(s.accountId)
        is ExtScreen.FnPerson -> FnPersonScreen(s.id)
        ExtScreen.HiddenAlbum -> HiddenAlbumScreen()
        is ExtScreen.Map -> PhotoMapScreen(s.dav)
        is ExtScreen.Edit -> EditScreen(s.photo)
        ExtScreen.BgGuide -> BgGuideScreen()
        ExtScreen.Storage -> StorageScreen()
        ExtScreen.Changelog -> ChangelogScreen()
    }
}

/** Extra actions the current screen adds to the multi-select bar (e.g. 「移出此人物」). */
data class SelExtraAction(val icon: ImageVector, val label: String, val danger: Boolean = false, val run: (List<Photo>) -> Unit)
object SelExtra { var actions by mutableStateOf<List<SelExtraAction>>(emptyList()) }

@Composable
fun ExtTop(title: String, sub: String = "", actions: @Composable RowScope.() -> Unit = {}) {
    // 1.6.6：与 PageTop 同款（44dp Kubai 返回圆钮、标题读屏「标题」、副标题等宽数字），压在内容上用渐隐底
    Row(Modifier.fillMaxWidth().background(C.TopScrim).statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(KI.back(), size = 44.dp, desc = "返回") { Nav.pop() }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
            Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall.merge(Type.num), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

// ============================================================ 人物（WebDAV）

fun openDavPerson(accountId: String, p: FacePerson) = Nav.push(Route.X(ExtScreen.Person(accountId, p.key, p.group)))

private fun FaceLib.find(key: String, group: String): FacePerson? =
    (persons + hiddenPersons).let { all -> all.firstOrNull { group.isNotEmpty() && it.group == group } ?: all.firstOrNull { it.key == key } }

/**
 * The one place for WebDAV person hide / unhide / merge (AI tab long-press, person detail page,
 * hidden-persons page). The order is fixed here — rename an unnamed target, resolve the survivor by
 * group (not just key), merge via [FaceEdits], then re-cluster — so no entry point can drift.
 * 飞牛 persons stay separate ([FnPersonHide] / [FnPersonEdits] are local-only; the NAS merge API is undocumented).
 */
object FacePersonActions {
    fun hide(fl: FaceLib, lib: DavLib, ctx: android.content.Context, p: FacePerson) {
        fl.edits.hide(p, true); Faces.edited(fl, lib, "隐藏人物"); toast(ctx, "已隐藏，可在人物栏「已隐藏」里恢复")
    }
    fun unhide(fl: FaceLib, lib: DavLib, ctx: android.content.Context, p: FacePerson) {
        fl.edits.hide(p, false); Faces.edited(fl, lib, "取消隐藏"); toast(ctx, "已取消隐藏")
    }
    /** 1.7.41 置顶：先给人物一个手动分组（重新识别后不丢），按分组 id 记在本机。 */
    fun togglePin(fl: FaceLib, lib: DavLib, ctx: android.content.Context, p: FacePerson) {
        val g = fl.edits.ensureGroup(p); fl.edits.save()
        val on = PersonPins.toggle(PersonPins.davScope(lib.accountId), g)
        if (p.group != g) Faces.edited(fl, lib, "置顶")
        toast(ctx, if (on) "已置顶" else "已取消置顶")
    }
    /** 1.7.41 设为封面：用这个人在 [photo] 里的那张脸。 */
    fun setCover(fl: FaceLib, lib: DavLib, ctx: android.content.Context, p: FacePerson, photo: Photo) {
        if (fl.edits.setCover(p, photo.cloudPath)) { Faces.edited(fl, lib, "设为封面"); toast(ctx, "已设为封面") }
        else toast(ctx, "这张照片里没有找到这个人的脸")
    }
    /** Merges [from] into [into] and returns the surviving person. Callers keep their own toast / regroup. */
    fun merge(fl: FaceLib, lib: DavLib, from: FacePerson, into: FacePerson): FacePerson {
        // 1.7.48：补名字（写 faces.json）和重新归类都放到后台（以前在主线程，会卡在后台识别持有的库锁上）
        val name = from.name.takeIf { into.name.isEmpty() && it.isNotEmpty() }
        val t = fl.find(into.key, into.group) ?: into
        fl.edits.merge(t, from)
        Faces.edited(fl, lib, "合并人物") { if (name != null) fl.renameBlocking(t, name) }
        return if (name != null) t.copy(name = name) else t
    }
}

@Composable
private fun PersonScreen(s: ExtScreen.Person) {
    val ctx = LocalContext.current
    val lib = remember(s.accountId) { Dav.lib(s.accountId) }
    val fl = remember(s.accountId) { Faces.lib(s.accountId) }
    // after the first edit the person gets a group id; follow it so the screen survives re-clustering
    var group by remember { mutableStateOf(s.group) }
    var key by remember { mutableStateOf(s.key) }
    val p = fl.find(key, group)
    LaunchedEffect(p?.key, p?.group) { p?.let { key = it.key; if (it.group.isNotEmpty()) group = it.group } }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    val hidden = p != null && fl.hiddenPersons.any { it.key == p.key }
    PersonPins.version
    val pinned = p != null && PersonPins.has(PersonPins.davScope(s.accountId), p.group)
    fun regroup(done: String) { Faces.edited(fl, lib, "人物整理"); toast(ctx, done) }
    DisposableEffect(p?.key) {
        val cur = p
        SelExtra.actions = if (cur == null) emptyList() else listOf(
            SelExtraAction(KI.minusCircle(), "移出人物") { l ->
                group = fl.edits.ensureGroup(cur)
                val paths = l.map { it.cloudPath }.toSet()
                val ids = fl.edits.facesIn(cur, paths)
                fl.edits.removePhotos(cur, paths)
                Selection.clear(); Faces.edited(fl, lib, "移出照片")
                // 1.7.41：移出给「撤销」（以前只能去菜单里「撤销移出」）
                toastUndo(ctx, "已从「${cur.name.ifEmpty { "该人物" }}」移出 ${l.size} 张") { fl.edits.unexclude(ids); Faces.edited(fl, lib, "撤销移出") }
            },
            SelExtraAction(KI.person(), "设为封面") { l ->
                if (l.size != 1) toast(ctx, "请只选一张照片") else { FacePersonActions.setCover(fl, lib, ctx, cur, l[0]); Selection.clear() }
            },
            // 第 4 批：拆分人物——选中照片里的脸拆成一个新人物（「这是另一个人」，不是「这张不是 TA」）。
            // 全选时不拆（拆完原人物就空了）；拆完调 cluster() 重新归类。
            SelExtraAction(KI.plusCircle(), "拆分为新人物") { l ->
                val paths = l.map { it.cloudPath }.toSet()
                if (paths.size >= cur.photos.size) { toast(ctx, "全选时不能拆分，请至少留一张"); return@SelExtraAction }
                val n = fl.edits.splitFrom(cur, paths)
                Selection.clear()
                if (n > 0) regroup("已拆分为新人物（$n 张）") else toast(ctx, "拆分失败：选中的照片里没有这个人的脸")
            },
        )
        onDispose { SelExtra.actions = emptyList() }
    }
    Box(Modifier.fillMaxSize().appBackground()) {
        if (p == null) StateMessage(LI.person(), "人物已不存在", "可能已被合并或重新归类。")
        else {
            val photos = Hidden.visible(p.photos)
            val entries = remember(photos) { buildEntries(photos, true) }
            val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
            PhotoGrid(entries, HomeState.columns.coerceIn(3, 5), false, onEnd = {}, onOpen = { Nav.push(Route.Viewer(photos, it)) }, top = top, bottom = navBottom(),
                header = {
                    // 1.7.41：大头像 + 名字 + 张数（参考飞牛相册人物详情）；没名字时「添加名字」直接命名
                    PersonHero(fl.cropFile(p.cover).absolutePath, p.name, "${photos.size} 张" + if (hidden) " · 已隐藏" else "", pinned,
                        note = "长按照片可移出、设为封面或拆分为新人物") { renaming = true }
                })
        }
        ExtTop(p?.name?.ifEmpty { "未命名" } ?: "人物") {
            if (p != null) Box {
                RoundIcon(KI.moreH(), size = 40.dp, desc = "更多") { menu = true }
                AppDropdownMenu(menu, { menu = false }, Modifier.background(C.Surface2)) {
                    DropdownMenuItem({ Text(if (p.name.isEmpty()) "添加名字" else "改名", color = C.Text) }, { menu = false; renaming = true })
                    DropdownMenuItem({ Text(if (pinned) "取消置顶" else "置顶", color = C.Text) }, {
                        menu = false; group = fl.edits.ensureGroup(p); FacePersonActions.togglePin(fl, lib, ctx, p)
                    })
                    DropdownMenuItem({ Text("合并到其他人物…", color = C.Text) }, { menu = false; merging = true })
                    if (p.group.isNotEmpty() && fl.edits.cover.containsKey(p.group)) DropdownMenuItem({ Text("恢复默认封面", color = C.Text) }, {
                        menu = false; fl.edits.cover.remove(p.group); fl.edits.save(); Faces.edited(fl, lib, "恢复默认封面")
                    })
                    else DropdownMenuItem({ Text("换封面…", color = C.Text) }, { menu = false; toast(ctx, "长按选一张照片，再点底部的「设为封面」") })
                    // 第 4 批：撤销移出——移出时记下了原分组（FaceEdits.excludedFrom），这里按组恢复。以前移出是永久的，没有撤销入口。
                    val undoIds = if (p.group.isNotEmpty()) fl.edits.excludedForGroup(p.group) else emptyList()
                    if (undoIds.isNotEmpty()) DropdownMenuItem({ Text("撤销移出（${undoIds.size} 张）", color = C.Text) }, {
                        menu = false
                        val n = fl.edits.unexclude(undoIds)
                        regroup("已恢复 $n 张")
                    })
                    DropdownMenuItem({ Text(if (hidden) "取消隐藏" else "隐藏（路人）", color = C.Text) }, {
                        menu = false; group = fl.edits.ensureGroup(p)
                        if (hidden) FacePersonActions.unhide(fl, lib, ctx, p) else FacePersonActions.hide(fl, lib, ctx, p)
                    })
                }
            }
        }
        SelectionBar(Modifier.align(Alignment.BottomCenter))
    }
    if (renaming && p != null) InputDialog("给人物命名", p.name, "名字", "保存", onDismiss = { renaming = false }) { v -> renaming = false; Faces.rename(fl, p, v) }
    if (merging && p != null) PersonPicker(fl, exclude = p.key, title = "把「${p.name.ifEmpty { "该人物" }}」合并到…", onDismiss = { merging = false }) { target ->
        merging = false
        val t = FacePersonActions.merge(fl, lib, from = p, into = target)
        group = fl.edits.ensureGroup(t); key = t.key
        toast(ctx, "已合并到「${t.name.ifEmpty { p.name.ifEmpty { "未命名" } }}」")
    }
}

/** Picks another person (visible ones first, then hidden). */
@Composable
fun PersonPicker(fl: FaceLib, exclude: String, title: String, onDismiss: () -> Unit, onPick: (FacePerson) -> Unit) {
    val all = (fl.persons + fl.hiddenPersons).filter { it.key != exclude }
    PickDialog(title, all, key = { it.key }, emptyText = "没有其他人物。", onDismiss = onDismiss, onPick = onPick) { q ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(C.Surface2)) { NetImage(fl.cropFile(q.cover).absolutePath, Modifier.fillMaxSize()) }
            Spacer(Modifier.width(12.dp))
            Text(q.name.ifEmpty { "未命名" }, color = if (q.name.isEmpty()) C.Sub else C.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text("${q.photos.size} 张", color = C.Sub, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HiddenPersonsScreen(accountId: String) {
    val ctx = LocalContext.current
    val fl = remember(accountId) { Faces.lib(accountId) }
    val lib = remember(accountId) { Dav.lib(accountId) }
    Column(Modifier.fillMaxSize().appBackground()) {
        ExtTop("已隐藏的人物", "${fl.hiddenPersons.size} 位")
        if (fl.hiddenPersons.isEmpty()) StateMessage(LI.person(), "没有隐藏的人物", "在人物上长按选「隐藏（路人）」，就不会再出现在人物栏。")
        else LazyColumn(contentPadding = PaddingValues(bottom = navBottom())) {
            items(fl.hiddenPersons, key = { it.key }) { p ->
                PersonListRow(fl.cropFile(p.cover).absolutePath, p.name.ifEmpty { "未命名" }, "${p.photos.size} 张", onOpen = { openDavPerson(accountId, p) }) {
                    FacePersonActions.unhide(fl, lib, ctx, p)
                }
            }
        }
    }
}

@Composable
private fun FnHiddenPersonsScreen() {
    val hidden = FnPersons.hidden(HomeState.persons)
    Column(Modifier.fillMaxSize().appBackground()) {
        ExtTop("已隐藏的人物", "${hidden.size} 位 · 只在本机隐藏")
        if (hidden.isEmpty()) StateMessage(LI.person(), "没有隐藏的人物", "在人物上长按选「隐藏（路人）」。")
        else LazyColumn(contentPadding = PaddingValues(bottom = navBottom())) {
            items(hidden, key = { it.id }) { p ->
                PersonListRow(FnPersons.image(p), p.name.ifEmpty { "未命名" }, "${p.count} 张", onOpen = { openPerson(p) }) { FnPersonHide.set(p.id, false) }
            }
        }
    }
}

@Composable
private fun PersonListRow(img: String?, title: String, sub: String, onOpen: () -> Unit, onUnhide: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpen).padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(C.Surface2)) { NetImage(img, Modifier.fillMaxSize()) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, style = MaterialTheme.typography.bodySmall)
        }
        Text("取消隐藏", color = C.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(C.Accent.copy(alpha = 0.12f)).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onUnhide).padding(horizontal = 12.dp, vertical = 7.dp))
    }
}

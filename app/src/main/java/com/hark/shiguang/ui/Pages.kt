package com.hark.shiguang.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import com.hark.shiguang.*
import com.hark.shiguang.cloud.*
import com.hark.shiguang.data.*
import kotlinx.coroutines.launch

// ============================================================ shared chrome

@Composable
fun PageTop(title: String, sub: String = "", actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        // 1.6.0 二级页顶栏：44dp 返回圆钮（Kubai chevron-left）+ 标题 headlineSmall；标题是读屏「标题」
        RoundIcon(KI.back(), size = 44.dp, desc = "返回") { Selection.clear(); Nav.pop() }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
            Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall.merge(Type.num), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
internal fun Page(title: String, sub: String = "", actions: @Composable RowScope.() -> Unit = {}, content: @Composable BoxScope.() -> Unit) {
    Column(Modifier.fillMaxSize().appBackground()) {
        PageTop(title, sub, actions)
        Box(Modifier.weight(1f).fillMaxWidth(), content = content)
    }
}

@Composable
private fun Loading() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AppSpinner(color = C.Accent, modifier = Modifier.size(28.dp)) }

@Composable
private fun Pill(text: String, on: Boolean = false, onClick: () -> Unit) {
    ChoiceChip(text, on, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
}

@Composable
private fun ListRow(icon: ImageVector?, image: String?, title: String, sub: String, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(C.Surface2), contentAlignment = Alignment.Center) {
            if (image != null) NetImage(image, Modifier.fillMaxSize()) else if (icon != null) Icon(icon, null, tint = C.Sub, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = C.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, color = C.Sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

internal fun fmtBytes(b: Long): String = when {
    b <= 0 -> ""
    b < 1 shl 20 -> "%.0f KB".format(b / 1024f)
    b < 1 shl 30 -> "%.1f MB".format(b / 1048576f)
    else -> "%.2f GB".format(b / 1073741824f)
}

/** Simple photo grid with a local selection set (used by recycle bin). 第 4 批：本文件各 Fixed(4/3) 网格改 Adaptive（手机列数不变，平板自动变多列），通栏行用 maxLineSpan。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PickGrid(photos: List<Photo>, selected: Set<Int>, onTap: (Photo, Int) -> Unit, onLong: (Photo) -> Unit, onEnd: () -> Unit = {}) {
    LazyVerticalGrid(GridCells.Adaptive(92.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(2.dp, 2.dp, 2.dp, 120.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(photos.size, key = { photos[it].key }) { i ->
            val p = photos[i]
            if (i >= photos.size - 8) LaunchedEffect(photos.size) { onEnd() }
            val on = p.id in selected
            // 1.6.6：与照片网格一致——圆角 3、选中缩到 0.92、勾选圆颜色渐变
            val scale by androidx.compose.animation.core.animateFloatAsState(if (on) 0.92f else 1f, Motion.move(), label = "pickSel")
            Box(Modifier.aspectRatio(1f).graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(Radius.photo)).background(C.Surface)
                .combinedClickable(onClick = { onTap(p, i) }, onLongClick = { onLong(p) }, onLongClickLabel = "多选")
                .semantics { contentDescription = (if (p.isVideo) "视频" else "照片") + (if (selected.isNotEmpty()) if (on) "，已选中" else "，未选中" else "") }) {
                NetImage(p.thumbS, Modifier.fillMaxSize())
                if (selected.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(CircleShape)
                    .background(if (on) C.Accent else OnPhoto.soft).border(1.5.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                    if (on) Icon(KI.check(), null, tint = C.OnAccent, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

/** Thumbnail that joins the global multi-select on long press. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SelCell(p: Photo, onOpen: () -> Unit) {
    val on = Selection.active && Selection.has(p)
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(4.dp)).background(C.Surface)
        .combinedClickable(onClick = { if (Selection.active) Selection.toggle(p) else onOpen() }, onLongClick = { Selection.start(p) })) {
        NetImage(p.thumbS, Modifier.fillMaxSize())
        if (p.isVideo) Icon(KI.playSolid(), null, tint = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).size(16.dp))
        if (Selection.active) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(CircleShape)
            .background(if (on) C.Accent else OnPhoto.soft).border(1.5.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Icon(KI.check(), null, tint = C.OnAccent, modifier = Modifier.size(14.dp))
        }
    }
}

// ============================================================ recycle bin

@Composable
fun RecycleScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val photos = remember { mutableStateListOf<Photo>() }
    var loading by remember { mutableStateOf(true) }
    var more by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf<String?>(null) }
    var sel by remember { mutableStateOf(setOf<Int>()) }
    var confirm by remember { mutableStateOf<String?>(null) }
    // 1.7.49（审计 P0-2）：滑到底时最后 8 格各触发一次翻页，以前没有守卫 → 同一页追加多次 → key 重复闪退。
    // 现在同一时间只有一次翻页，刷新让旧结果作废，追加时按 key 去重。
    val gate = remember { com.hark.shiguang.PageGate() }
    suspend fun load(reset: Boolean) {
        if (!reset && !more) return
        val t = gate.begin(reset) ?: return
        if (reset) { photos.clear(); more = true }
        loading = true; err = null
        try {
            suspendRunCatching { NasX.recycleList(photos.size, 120) }.onSuccess {
                if (gate.isCurrent(t)) { com.hark.shiguang.PageGate.appendDistinct(photos, it) { p -> p.key }; more = it.size >= 120 }
            }.onFailure { if (gate.isCurrent(t)) err = it.message }
        } finally { gate.end(t); if (gate.isCurrent(t)) loading = false }
    }
    LaunchedEffect(Unit) { load(true) }
    // 1.7.101：往下翻页失败以前悄悄停住；已有照片时提示并给「重试」
    LaunchedEffect(err) { if (err != null && photos.isNotEmpty()) Snack.show("后面的照片没加载出来", "重试") { scope.launch { load(false) } } }
    // 1.6.6 阶段 3：副标题只放数量（选中时是已选数量），30 天规则收进 ⓘ；底部操作栏换主 / 次要按钮并从底部滑入
    Page("回收站", if (sel.isNotEmpty()) "已选 ${sel.size} 项" else if (photos.isNotEmpty()) "${photos.size}${if (more) "+" else ""} 项" else "", actions = {
        if (sel.isEmpty()) InfoDot("删除的照片会在回收站保留 30 天，到期由飞牛自动清除；期间可以恢复。", "回收站")
        if (photos.isNotEmpty() && sel.isEmpty()) HeaderTextButton("清空", C.Danger) { confirm = "clear" }
        if (sel.isNotEmpty()) HeaderTextButton("取消", C.Sub) { sel = emptySet() }
    }) {
        when {
            photos.isEmpty() && loading -> Loading()
            photos.isEmpty() && err != null -> ErrorState(err, onRetry = { scope.launch { load(true) } })
            photos.isEmpty() -> StateMessage(KI.trash(), "回收站是空的", "删除的照片会在这里保留 30 天。")
            else -> PickGrid(photos, sel, onTap = { p, i ->
                if (sel.isNotEmpty()) sel = if (p.id in sel) sel - p.id else sel + p.id
                else Nav.push(Route.Viewer(photos.toList(), i, readOnly = true))
            }, onLong = { p -> sel = sel + p.id }, onEnd = { scope.launch { load(false) } })
        }
        androidx.compose.animation.AnimatedVisibility(sel.isNotEmpty(), Modifier.align(Alignment.BottomCenter),
            enter = androidx.compose.animation.slideInVertically(Motion.sheet()) { it } + androidx.compose.animation.fadeIn(Motion.enter()),
            exit = androidx.compose.animation.slideOutVertically(Motion.exit()) { it } + androidx.compose.animation.fadeOut(Motion.exit())) {
            Row(Modifier.fillMaxWidth().skeuoBar().navigationBarsPadding().padding(horizontal = Space.page, vertical = Space.m),
                horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                GradientButton("恢复 ${sel.size} 项", Modifier.weight(1f)) {
                    val ids = sel.toList()
                    scope.launch {
                        suspendRunCatching { NasX.recycleRestore(ids) }.onSuccess { toast(ctx, "已恢复 ${ids.size} 项"); photos.removeAll { it.id in ids }; sel = emptySet(); HomeState.dirty = true }
                            .onFailure { failToast(ctx, it, "恢复失败") }
                    }
                }
                SecondaryButton("彻底删除", Modifier.weight(1f)) { confirm = "forever" }
            }
        }
    }
    when (confirm) {
        "clear" -> ConfirmDialog("清空回收站？", "所有照片会被永久删除，无法恢复。", "清空", onDismiss = { confirm = null }) {
            confirm = null
            scope.launch { suspendRunCatching { NasX.recycleClear() }.onSuccess { photos.clear(); more = false }.onFailure { failToast(ctx, it, "清空回收站失败") } }
        }
        "forever" -> ConfirmDialog("彻底删除 ${sel.size} 项？", "删除后无法恢复。", "彻底删除", onDismiss = { confirm = null }) {
            confirm = null
            val ids = sel.toList()
            scope.launch { suspendRunCatching { NasX.recycleDeleteForever(ids) }.onSuccess { photos.removeAll { it.id in ids }; sel = emptySet() }.onFailure { failToast(ctx, it, "彻底删除失败") } }
        }
    }
}

// ============================================================ smart categories

@Composable
fun SmartScreen() {
    var tab by remember { mutableIntStateOf(0) }
    var scene by remember { mutableStateOf<List<SmartCategory>?>(null) }
    var info by remember { mutableStateOf<List<SmartCategory>?>(null) }
    var media by remember { mutableStateOf<List<MediaCategory>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    // 1.7.17：加载失败时给「重试」（以前只有一句「加载失败」，只能退出再进）
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(tab, retry) {
        err = null
        suspendRunCatching {
            when (tab) {
                0 -> if (scene == null) scene = NasX.smartCategories("scene")
                1 -> if (info == null) info = NasX.smartCategories("information")
                else -> if (media == null) media = NasX.mediaCategories()
            }
        }.onFailure { err = it.message }
    }
    Page("智能分类") {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("场景与事物", tab == 0) { tab = 0 }; Pill("文档与信息", tab == 1) { tab = 1 }; Pill("媒体类型", tab == 2) { tab = 2 }
            }
            data class Card(val title: String, val count: Int, val cover: String?, val open: () -> Unit)
            val cards: List<Card>? = when (tab) {
                0 -> scene?.map { c -> Card(c.name, c.count, c.cover) { openCategory(c.name, c.count) } }
                1 -> info?.map { c -> Card(c.name, c.count, c.cover) { openCategory(c.name, c.count) } }
                else -> media?.map { m -> Card(mediaLabel(m.key), m.count, m.cover) {
                    Nav.push(Route.Collection(mediaLabel(m.key), "${m.count} 项", PhotoSource(grouped = true) { o, _ -> if (o > 0) emptyList<Photo>() to false else NasX.mediaCategoryPhotos(m.key) to false }))
                } }
            }
            Box(Modifier.weight(1f)) {
                when {
                    err != null && cards == null -> ErrorState(err, onRetry = { err = null; retry++ })
                    cards == null -> Loading()
                    cards.isEmpty() -> StateMessage(KI.discover(), "还没有分类", "在飞牛相册开启 AI 识别，识别完会出现在这里。")
                    else -> LazyVerticalGrid(GridCells.Adaptive(110.dp), contentPadding = PaddingValues(12.dp, 6.dp, 12.dp, 40.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(cards) { c ->
                            Column(Modifier.clickable(onClick = c.open)) {
                                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(C.Card)).background(C.Surface2)) { if (c.cover != null) NetImage(c.cover, Modifier.fillMaxSize()) }
                                Text(c.title, color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                                Text("${c.count}", color = C.Sub, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun openCategory(name: String, count: Int) {
    Nav.push(Route.Collection(name, "$count 项", PhotoSource(pageSize = 100) { o, l -> val r = NasX.categoryPhotos(name, o, l); r to (r.size >= l) }))
}

private fun mediaLabel(k: String) = when (k) {
    "photo" -> "照片"; "video" -> "视频"; "live_photo" -> "实况照片"; "gif" -> "动图"; "raw" -> "RAW"
    "360" -> "360° 全景"; "panorama" -> "全景"; "screenshot" -> "截图"; else -> k
}

// ============================================================ duplicates

/** 飞牛「重复照片」已加载的分组（进程内，按 NAS 账号，5 分钟内有效：覆盖「看大图再返回」，隔久了重新进来仍会刷新）。 */
private object FnRepeatCache {
    private const val TTL_MS = 5 * 60_000L
    private var key = ""; private var at = 0L; private var data: Pair<List<RepeatGroup>, Int>? = null
    fun get(acct: String) = data?.takeIf { key == acct && System.currentTimeMillis() - at < TTL_MS }
    fun put(acct: String, groups: List<RepeatGroup>, total: Int) { key = acct; at = System.currentTimeMillis(); data = if (groups.isEmpty()) null else groups to total }
}

@Composable
fun DuplicatesScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // 用户 2026-10-24 要求继续优化：从大图返回时用进程内缓存直接显示已加载的分组，列表滚动位置（LazyColumn 自带的
    // rememberSaveable 状态，由 MainActivity 的 SaveableStateHolder 保存）能落回原处，不再重新从第一页加载。
    val acct = NasAccounts.currentId
    val cached = remember(acct) { FnRepeatCache.get(acct) }
    val groups = remember { mutableStateListOf<RepeatGroup>().apply { cached?.let { addAll(it.first) } } }
    var total by remember { mutableIntStateOf(cached?.second ?: 0) }
    var loading by remember { mutableStateOf(cached == null) }
    var err by remember { mutableStateOf<String?>(null) }
    var confirmAll by remember { mutableStateOf(false) }
    // 1.7.49（审计 P0-4）：快速甩到底时最后 3 张卡同一帧各发一次翻页、或翻页中点刷新，以前同一页会被追加多次 → key 重复闪退。
    val gate = remember { com.hark.shiguang.PageGate() }
    suspend fun load(reset: Boolean) {
        val t = gate.begin(reset) ?: return
        if (reset) groups.clear()
        loading = true; err = null
        try {
            suspendRunCatching { NasX.repeatGroups(groups.size, 30) }.onSuccess {
                if (gate.isCurrent(t)) { com.hark.shiguang.PageGate.appendDistinct(groups, it.groups) { g -> g.id }; total = it.count }
            }.onFailure { if (gate.isCurrent(t)) err = it.message }
        } finally { gate.end(t); if (gate.isCurrent(t)) loading = false }
    }
    LaunchedEffect(Unit) { if (cached == null) load(true) }
    // 1.7.101：往下翻页失败以前悄悄停住；已有内容时提示并给「重试」
    LaunchedEffect(err) { if (err != null && groups.isNotEmpty()) Snack.show("后面的重复照片没加载出来", "重试") { scope.launch { load(false) } } }
    DisposableEffect(acct) { onDispose { FnRepeatCache.put(acct, groups.toList(), total) } }
    Page("重复照片", if (total > 0) "$total 组" else "", actions = {
        // 1.0.2: no scan button here; 飞牛's repeat check is started together with the AI tab's 整理 (see DiscoverTab)
        RoundIcon(KI.refresh(), desc = "刷新") { scope.launch { load(true) } }
        if (groups.isNotEmpty()) TextButton(onClick = { confirmAll = true }) { Text("全部清理", color = C.Accent) }
    }) {
        when {
            groups.isEmpty() && loading -> Loading()
            groups.isEmpty() && err != null -> ErrorState(err, onRetry = { scope.launch { load(true) } })
            groups.isEmpty() -> StateMessage(KI.copy(), "暂时没有重复照片", "检测在 NAS 上进行，有结果会显示在这里。", "去发现页") { HomeState.openAiTab() }
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = navBottom())) {
                items(groups.size, key = { groups[it].id }) { gi ->
                    val g = groups[gi]
                    if (gi >= groups.size - 3 && groups.size < total && !loading) LaunchedEffect(groups.size) { load(false) }
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).skeuoCard().padding(12.dp)) {
                        Text("${g.photos.size} 张 · ${g.photos.firstOrNull()?.day?.replace(':', '.') ?: ""}", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            g.photos.forEachIndexed { i, p ->
                                Box(Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)).clickable { Nav.push(Route.Viewer(g.photos, i)) }) {
                                    NetImage(p.thumbS, Modifier.fillMaxSize())
                                    if (i == g.recommendedIndex) Box(Modifier.align(Alignment.BottomStart).background(C.Accent).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                        Text("保留", color = C.OnAccent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                scope.launch { suspendRunCatching { NasX.repeatMerge(g.id) }.onSuccess { groups.remove(g); total--; HomeState.dirty = true; toast(ctx, "其余照片已移到回收站") }.onFailure { failToast(ctx, it, "合并失败") } }
                            }) { Text("保留推荐，清理其余", color = C.Accent) }
                            TextButton(onClick = {
                                scope.launch { suspendRunCatching { NasX.repeatExcludeGroup(g.id) }.onSuccess { groups.remove(g); total-- }.onFailure { failToast(ctx, it, "忽略失败") } }
                            }) { Text("都保留", color = C.Sub) }
                        }
                    }
                }
            }
        }
    }
    if (confirmAll) ConfirmDialog("清理全部 $total 组？", "每组保留推荐的一张，其余移到回收站。", "清理", onDismiss = { confirmAll = false }) {
        confirmAll = false
        scope.launch { suspendRunCatching { NasX.repeatMerge(null) }.onSuccess { groups.clear(); total = 0; HomeState.dirty = true }.onFailure { failToast(ctx, it, "合并失败") } }
    }
}

// ============================================================ folders

@Composable
fun FoldersScreen(r: Route.Folders) {
    val scope = rememberCoroutineScope()
    var folders by remember { mutableStateOf<List<Pair<String, String>>?>(null) } // path to name
    val photos = remember { mutableStateListOf<Photo>() }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var moreErr by remember { mutableStateOf(false) } // 1.7.104：翻页失败单独记，不再和「子文件夹没读出来」混在一起
    suspend fun more() {
        if (r.path.isEmpty() || loading || (total > 0 && photos.size >= total)) return
        loading = true
        suspendRunCatching { NasX.folderPhotos(r.path, photos.size, 100) }.onSuccess { (l, t) -> photos.addAll(l); total = t; moreErr = false }.onFailure { err = it.message; moreErr = true }
        loading = false
    }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(r.path, retry) {
        suspendRunCatching {
            folders = if (r.path.isEmpty()) NasX.libraryFolders().map { it.path to it.path.trimEnd('/').substringAfterLast('/').ifEmpty { it.path } }
            else NasX.subFolders(r.path).map { it.path to it.name }
        }.onFailure { err = it.message; folders = emptyList() }
        more()
    }
    Page(r.title, if (r.path.isNotEmpty()) r.path else "相册里的照片文件夹") {
        val f = folders
        when {
            f == null -> Loading()
            f.isEmpty() && photos.isEmpty() && err != null -> ErrorState(err, onRetry = { err = null; folders = null; retry++ })
            f.isEmpty() && photos.isEmpty() && !loading -> StateMessage(KI.folder(), "空文件夹", "")
            else -> LazyVerticalGrid(GridCells.Adaptive(92.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(2.dp, 0.dp, 2.dp, 60.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(f, span = { GridItemSpan(maxLineSpan) }, key = { "d" + it.first }) { (path, name) ->
                    ListRow(KI.folder(), null, name, "", trailing = { Icon(KI.chevron(), null, tint = C.Faint) }) {
                        Nav.push(Route.Folders(path, name))
                    }
                }
                items(photos.size, key = { "p" + photos[it].key }) { i ->
                    if (i >= photos.size - 12) LaunchedEffect(photos.size) { more() }
                    SelCell(photos[i]) { Nav.push(Route.Viewer(photos.toList(), i)) }
                }
                if (moreErr && photos.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "more-failed") {
                    TextButton(onClick = { err = null; moreErr = false; scope.launch { more() } }, modifier = Modifier.fillMaxWidth()) {
                        Text("加载更多失败，点此重试", color = C.Sub)
                    }
                }
            }
        }
        SelectionBar(Modifier.align(Alignment.BottomCenter))
    }
}

// ============================================================ transfers

@Composable
fun TransfersScreen() {
    Page("传输队列", if (Transfers.active > 0) "${Transfers.active} 个进行中" else "", actions = {
        if (Transfers.tasks.any { it.state == TState.DONE }) TextButton(onClick = { Transfers.clearFinished() }) { Text("清除已完成", color = C.Sub) }
    }) {
        if (Transfers.tasks.isEmpty()) StateMessage(KI.swap(), "没有传输任务", "下载的照片保存在手机的 Pictures/一维相册。")
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = navBottom())) {
            items(Transfers.tasks, key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (t.upload) KI.upload() else KI.download(), null, tint = C.Sub, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, color = C.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val st = when (t.state) {
                            TState.QUEUED -> "等待中"; TState.RUNNING -> "${(t.progress * 100).toInt()}%"
                            TState.DONE -> "完成 · ${t.target}"; TState.FAILED -> t.error ?: "失败"
                        }
                        Text(st, color = if (t.state == TState.FAILED) C.Danger else C.Sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (t.state == TState.RUNNING) LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).semantics { contentDescription = "传输进度 ${(t.progress * 100).toInt()}%" }, color = C.Accent, trackColor = C.Surface2)
                    }
                    if (t.state == TState.FAILED) IconButton(onClick = { Transfers.retry(t) }) { Icon(KI.refresh(), "重试", tint = C.Accent) }
                    if (t.state == TState.DONE) Icon(KI.checkCircle(), "已完成", tint = C.Accent, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

// ============================================================ upload (share-in / picked)

@Composable
fun UploadScreen(r: Route.Upload) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf<List<LocalMedia>?>(null) }
    var target by remember { mutableStateOf("nas") } // "nas" or cloud account id
    var albums by remember { mutableStateOf<List<Album>>(emptyList()) }
    var album by remember { mutableStateOf<Album?>(null) }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(r) {
        items = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { r.uris.mapNotNull { suspendRunCatching { LocalMediaReader.describe(ctx, it) }.getOrNull() } }
        suspendRunCatching { Repo.albums() }.onSuccess { albums = it }
    }
    val cloudAccounts = remember { CloudAccounts.all }
    Page("上传", items?.let { "${it.size} 个文件 · ${fmtBytes(it.sumOf { m -> m.size.coerceAtLeast(0) })}" } ?: "") {
        val l = items
        if (l == null) Loading() else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = navBottom())) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                l.take(30).forEach { m -> Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(C.Surface2)) { NetImage(m.uri.toString(), Modifier.fillMaxSize()) } }
            }
            Section("上传到")
            ListRow(KI.nas(), null, "飞牛 NAS 相册", "上传到相册的备份目录", trailing = { RadioButton(target == "nas", { target = "nas" }) }) { target = "nas" }
            cloudAccounts.forEach { a ->
                ListRow(KI.cloud(), null, a.title, kindName(a.kind) + " · 根目录 /一维相册", trailing = { RadioButton(target == a.id, { target = a.id }) }) { target = a.id }
            }
            if (target == "nas" && albums.isNotEmpty()) {
                Section("同时加入相册（可选）")
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("不加入", album == null) { album = null }
                    albums.forEach { a -> Pill(a.name, album?.id == a.id) { album = a } }
                }
            }
            Spacer(Modifier.height(24.dp))
            GradientButton("开始上传", Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                if (started) return@GradientButton
                started = true
                val c = ctx.applicationContext
                val tgt = target; val alb = album
                l.forEach { m ->
                    if (tgt == "nas") Transfers.enqueue(m.name, true, alb?.name ?: "NAS 相册") { progress ->
                        NasX.upload(m.name, m.size, m.mime, { c.contentResolver.openInputStream(m.uri) ?: throw Exception("无法读取文件") },
                            UploadTarget.Library(alb?.id), onProgress = { s, t -> if (t > 0) progress(s.toFloat() / t) })
                        HomeState.dirty = true
                    } else {
                        val acc = CloudAccounts.get(tgt)
                        Transfers.enqueue(m.name, true, acc?.title ?: "网盘") { _ ->
                            val src = CloudPhotos.source(tgt) ?: throw Exception("网盘账户已移除")
                            runCatching { src.mkdir("/", "一维相册") }
                            src.upload("/一维相册", m.name, m.size) { c.contentResolver.openInputStream(m.uri) ?: throw Exception("无法读取文件") }
                        }
                    }
                }
                Nav.pop(); Nav.push(Route.Transfers)
            }
        }
    }
}

// ============================================================ backup

@Composable
fun BackupScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(Store.backupOn) }
    var running by remember { mutableStateOf(false) }
    var pending by remember { mutableIntStateOf(-1) }
    fun refreshPending() { scope.launch { pending = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LocalMediaReader.newSince(ctx, Store.backupSince).size + BackupLedger.count(ctx.filesDir) } } }
    // 1.7.49（审计 P1-11）：Android 14「只允许部分照片」时自动备份看不到新照片 → 不开启，说明原因并引导去设置；
    // 从系统设置回来时重新检查（开着时权限被改成部分，也在页面上提示）。
    val perms = com.hark.shiguang.MediaAccess.requestPerms()
    var accessTick by remember { mutableIntStateOf(0) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) accessTick++ }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    val accessProblem = remember(accessTick, on) { com.hark.shiguang.MediaAccess.backupProblem(com.hark.shiguang.MediaAccess.level(ctx)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        accessTick++
        val level = com.hark.shiguang.MediaAccess.level(ctx)
        if (level == com.hark.shiguang.MediaAccess.Level.PARTIAL) {
            toast(ctx, "只允许了部分照片，自动备份需要「全部允许」")
            com.hark.shiguang.MediaAccess.openAppSettings(ctx)
        } else if (level == com.hark.shiguang.MediaAccess.Level.FULL) {
            on = true; Store.backupOn = true
            if (Store.backupSince == 0L) Store.backupSince = System.currentTimeMillis() / 1000
            BackupScheduler.schedule(ctx); refreshPending()
        } else toast(ctx, "需要相册权限才能自动备份")
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(pickLimit())) { uris ->
        if (uris.isNotEmpty()) Nav.push(Route.Upload(uris))
    }
    LaunchedEffect(Unit) { if (on) refreshPending() }
    var policyOpen by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    // 用户 2026-10-23：传输队列从设置首页移走，备份页右上角放一个入口；页面说明放进 ⓘ
    Page("手机相册备份", actions = {
        InfoDot("照片上传到飞牛相册设置的上传目录。自动备份每小时检查一次，只备份开启之后新拍的照片；备份只上传，不会删除手机上的照片。", "手机相册备份")
        RoundIcon(LI.swap(), desc = "传输") { Nav.push(Route.Transfers) }
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = navBottom())) {
            Section("手动")
            Card {
                NavRow(KI.upload(), "选择照片上传") {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }
            }
            Section("自动备份")
            Card {
            ToggleRow(KI.backup(), "自动备份新照片", on = on) { v ->
                if (v) permLauncher.launch(perms) else { on = false; Store.backupOn = false; BackupScheduler.cancel(ctx) }
            }
            Div()
            NavRow(KI.wifi(), "网络", value = if (ScanPolicy.allowCellular) "Wi-Fi + 移动网络" else "仅 Wi-Fi") { policyOpen = true }
            if (on && accessProblem != null) {
                Div()
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(accessProblem, color = C.Danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { com.hark.shiguang.MediaAccess.openAppSettings(ctx) }) { Text("去设置", color = C.Accent) }
                }
            }
            if (on) {
                Div()
                NavRow(KI.backup(), if (running) "正在加入队列…" else "立即备份",
                    value = when { pending > 0 -> "$pending 项待备份"; pending == 0 -> "已全部备份"; else -> null }) {
                    if (running) return@NavRow
                    running = true
                    scope.launch {
                        suspendRunCatching { BackupRunner.run(ctx.applicationContext, true) }.onSuccess { r -> toast(ctx, when {
                            r.enqueued == 0 && r.failures.isEmpty() -> "没有新照片"
                            r.failures.isNotEmpty() -> "已加入 ${r.enqueued} 项，${r.failures.size} 项入队失败"
                            else -> "已加入 ${r.enqueued} 项到传输队列"
                        }) }
                            .onFailure { failToast(ctx, it, "备份失败") }
                        running = false; refreshPending()
                    }
                }
                Div()
                NavRow(KI.history(), "把已有照片也备份") { confirmAll = true }
            }
            }
        }
    }
    if (policyOpen) BackgroundPolicyDialog { policyOpen = false }
    BgGuidePrompt.Host(need = on)   // 用户 2026-10-23：自动备份靠后台运行，权限缺失时提示一次
    if (confirmAll) AppAlertDialog(onDismissRequest = { confirmAll = false }, containerColor = C.Surface,
        title = { Text("把已有照片也备份？", color = C.Text) },
        text = { Text("下次备份会从手机里最早的照片开始补传，照片多时要传很久。", color = C.Sub) },
        confirmButton = { TextButton(onClick = { confirmAll = false; Store.backupSince = 0L; BackupLedger.clear(ctx.filesDir); refreshPending(); toast(ctx, "下次备份会从最早的照片开始") }) { Text("开始补传", color = C.Accent) } },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("取消", color = C.Sub) } })
}

// ============================================================ WebDAV accounts

fun kindName(k: CloudKind) = "WebDAV"

@Composable
fun DavAccountsScreen() {
    val ctx = LocalContext.current
    var accounts by remember { mutableStateOf(Dav.accounts) }
    var editing by remember { mutableStateOf<CloudAccount?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<CloudAccount?>(null) }
    Page("WebDAV", actions = { RoundIcon(LI.plus(), desc = "添加") { adding = true } }) {
        if (accounts.isEmpty()) StateMessage(LI.drive(), "还没有 WebDAV", "支持 123 云盘、坚果云、群晖、Nextcloud、Alist 等任何 WebDAV 服务。", "添加") { adding = true }
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = navBottom())) {
            items(accounts, key = { it.id }) { a ->
                val cur = a.id == Dav.current?.id
                ListRow(LI.drive(), null, a.title + if (cur) "  · 当前" else "", a.url + if (a.user.isNotEmpty()) " · ${a.user}" else "",
                    trailing = { Row {
                        IconButton(onClick = { editing = a }) { Icon(LI.settings(), "编辑账户", tint = C.Sub, modifier = Modifier.size(20.dp)) }
                        IconButton(onClick = { removing = a }) { Icon(LI.trash(), "移除账户", tint = C.Sub, modifier = Modifier.size(20.dp)) }
                    } }) {
                    Dav.select(a.id); HomeState.useSource("dav"); Nav.reset(Route.Home); toast(ctx, "已切换到 ${a.title}")
                }
            }
        }
    }
    if (adding || editing != null) DavDialog(editing, onDismiss = { adding = false; editing = null }) { saved ->
        adding = false; editing = null; accounts = Dav.accounts
        if (Dav.accounts.size == 1 || Dav.current == null) Dav.select(saved.id)
    }
    removing?.let { a ->
        RemoveSourceDialog("移除「${a.title}」？", "只从本机移除，不影响 WebDAV 里的文件。", "移除", java.io.File(App.ctx.filesDir, "dav/${a.id}"), onDismiss = { removing = null }) { clear ->
            // 全面审查 B5：默认同时删本机索引、海报和封面（Dav.forget 的 clearDisk 以前没人传）
            Movies.forget("dav:${a.id}"); Music.forget("dav:${a.id}")
            CloudAccounts.remove(a.id); Dav.forget(a.id); removing = null; accounts = Dav.accounts
            if (clear) Ops.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { suspendRunCatching { java.io.File(App.ctx.filesDir, "dav/${a.id}").deleteRecursively() } } }
        }
    }
}

@Composable
fun DavDialog(old: CloudAccount?, onDismiss: () -> Unit, onSaved: (CloudAccount) -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(old?.title ?: "我的 WebDAV") }
    var url by remember { mutableStateOf(old?.url ?: "https://") }
    var user by remember { mutableStateOf(old?.user ?: "") }
    var pass by remember { mutableStateOf(old?.pass ?: "") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var preset by remember { mutableStateOf<DavPreset?>(old?.url?.let { u -> DavPresets.all.firstOrNull { p -> u.trimEnd('/').equals(p.url.trimEnd('/'), true) } }) }
    fun draft(): CloudAccount {
        val u = url.trim().trimEnd('/').let { if (it.startsWith("http")) it else "https://$it" }
        return CloudAccount(old?.id ?: CloudAccounts.newId(), CloudKind.WEBDAV, title.ifBlank { "WebDAV" }, u, user.trim(), pass, old?.extra ?: emptyMap())
    }
    fun save() {
        busy = true; err = null
        scope.launch {
            val base = draft()
            suspendRunCatching { CloudSources.create(base).connect() }
                .onSuccess { CloudAccounts.save(it); if (old != null) Dav.forget(it.id); onSaved(it) }
                .onFailure { com.hark.shiguang.Diag.log("FAIL", "webdav connect: ${it.message}"); err = com.hark.shiguang.DavHint.append(com.hark.shiguang.FriendlyError.text(it.message, "连接失败"), it.message); busy = false }
        }
    }
    AppAlertDialog(onDismissRequest = { if (!busy) onDismiss() }, containerColor = C.Surface, title = { Text(if (old == null) "添加 WebDAV" else "编辑 WebDAV", color = C.Text) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // 1.0.1: presets (123 云盘 / 坚果云 / Alist·OpenList / 群晖 / 威联通 / Nextcloud) fill the address and show how to get the password
            Text("常用服务", color = C.Sub, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
            DavPresetRow(preset?.key) { p ->
                val oldTitle = preset?.title
                preset = p; url = p.url
                if (title.isBlank() || title == "我的 WebDAV" || title == oldTitle) title = p.title
            }
            preset?.let { p -> Text(p.help, color = C.Sub, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 10.dp)) }
            Field2("名称", title) { title = it }
            Field2("服务器地址（含路径）", url) { url = it }
            // H19: Basic auth over plain http to a public address sends the password in clear text
            if (plainHttpPublic(url)) Text("这是公网上的 http 地址（不加密），用户名和密码会以明文发出，路上的设备都能看到。建议改用 https 地址。",
                color = C.Danger, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 8.dp))
            Field2(preset?.userHint?.let { "用户名（$it）" } ?: "用户名", user) { user = it }
            Field2(if (preset?.key == "123" || preset?.key == "jgy") "应用密码" else "密码", pass, secret = true) { pass = it }
            if (preset == null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("地址怎么填", color = C.Sub, fontSize = 12.sp)
                InfoDot("例：https://webdav.123pan.cn/webdav、https://dav.jianguoyun.com/dav/、http://<IP>:5244/dav", "服务器地址")
            }
            TestButton("测试连接", Modifier.fillMaxWidth().padding(top = 10.dp), resetKey = url + "|" + user + "|" + pass, height = 44.dp) {
                val d = draft()
                // 1.0.2: with a VPN on, measure VPN vs direct first so the test itself already uses the faster route
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { NetEnv.measureNow(d.url) }
                val t0 = System.currentTimeMillis()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CloudSources.create(d).connect() }
                "连接成功 · ${System.currentTimeMillis() - t0} ms" + NetEnv.hint(d.url).let { if (it.isEmpty()) "" else "\n$it" }
            }
            err?.let { Text(it, color = C.Danger, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
        }
    }, confirmButton = {
        TextButton(enabled = !busy, onClick = { save() }) { if (busy) AppSpinner(Modifier.size(18.dp), color = C.Accent, strokeWidth = 2.dp) else Text("连接", color = C.Accent) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.Sub) } })
}

/** H19: true for an explicit http:// address whose host is not on the LAN (private IPv4, .local/.lan, Tailscale 100.64/10). */
fun plainHttpPublic(input: String): Boolean {
    val u = input.trim().lowercase()
    if (!u.startsWith("http://")) return false
    val host = u.removePrefix("http://").substringBefore('/').substringBefore('@').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
    if (host.isEmpty()) return false
    if (com.hark.shiguang.data.Endpoint.isPrivate("http://$host/") || host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") || host.startsWith("[")) return false
    val m = Regex("^100\\.(\\d+)\\.").find(host)
    if (m != null && (m.groupValues[1].toIntOrNull() ?: 0) in 64..127) return false
    return true
}

/** 对话框里的输入框：1.7.9 起是 v2 玻璃输入框的「浮层内」样式（[Field] onGlass），密码框带显示 / 隐藏。 */
@Composable
fun Field2(label: String, v: String, secret: Boolean = false, onChange: (String) -> Unit) {
    Field(label, v, onChange, null, "", type = if (secret) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Text,
        password = secret, onGlass = true, modifier = Modifier.padding(bottom = 12.dp))
}

@Composable
fun CloudBrowseScreen(r: Route.CloudBrowse) {
    val scope = rememberCoroutineScope()
    var dirs by remember { mutableStateOf<List<CloudEntry>?>(null) }
    var others by remember { mutableStateOf<List<CloudEntry>>(emptyList()) }
    var photos by remember { mutableStateOf<List<Photo>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        err = null
        suspendRunCatching {
            val src = CloudPhotos.source(r.accountId) ?: error("账户不存在")
            val l = src.list(r.path)
            dirs = l.filter { it.isDir }.sortedBy { it.name.lowercase() }
            others = l.filter { !it.isDir && !it.isImage && !it.isVideo }
            photos = CloudPhotos.toPhotos(r.accountId, l.filter { !it.isDir && (it.isImage || it.isVideo) }).sortedByDescending { it.time }
        }.onFailure { err = it.message ?: "加载失败"; if (dirs == null) dirs = emptyList() }
    }
    LaunchedEffect(r) { load() }
    Page(r.title, r.path, actions = {
        RoundIcon(KI.feed(), desc = "云端时间线") { Nav.push(Route.CloudTimeline(r.accountId)) }
    }) {
        val d = dirs
        when {
            d == null -> Loading()
            // 1.7.81：重试时先回到加载态（以前 err 一清空就闪成「空文件夹」，看不出在重试）
            err != null && d.isEmpty() && photos.isEmpty() -> ErrorState(err, onRetry = { dirs = null; scope.launch { load() } })
            d.isEmpty() && photos.isEmpty() && others.isEmpty() -> StateMessage(KI.folder(), "空文件夹", "")
            else -> LazyVerticalGrid(GridCells.Adaptive(92.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(2.dp, 0.dp, 2.dp, 120.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(d, span = { GridItemSpan(maxLineSpan) }, key = { "d" + it.path }) { e ->
                    ListRow(KI.folder(), null, e.name, "", trailing = { Icon(KI.chevron(), null, tint = C.Faint) }) {
                        Nav.push(Route.CloudBrowse(r.accountId, e.path, e.name))
                    }
                }
                items(photos.size, key = { "p" + photos[it].key }) { i ->
                    SelCell(photos[i]) { Nav.push(Route.Viewer(photos, i)) }
                }
                items(others, span = { GridItemSpan(maxLineSpan) }, key = { "o" + it.path }) { e ->
                    ListRow(KI.file(), null, e.name, fmtBytes(e.size)) {}
                }
            }
        }
        SelectionBar(Modifier.align(Alignment.BottomCenter), onChanged = { scope.launch { load() } })
    }
}

@Composable
fun CloudTimelineScreen(r: Route.CloudTimeline) {
    val acc = remember { CloudAccounts.get(r.accountId) }
    val photos = remember { mutableStateListOf<Photo>() }
    var scanning by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(r, retry) {
        val ch = kotlinx.coroutines.channels.Channel<List<CloudEntry>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val conv = launch { for (b in ch) photos.addAll(CloudPhotos.toPhotos(r.accountId, b)) }
        suspendRunCatching {
            val src = CloudPhotos.source(r.accountId) ?: error("账户不存在")
            src.scanMedia("/", 5000) { batch -> ch.trySend(batch) }
        }.onFailure { err = it.message ?: "扫描失败" }
        ch.close(); conv.join()
        scanning = false
    }
    val entries by remember { derivedStateOf { buildEntries(photos.sortedByDescending { it.time }, true) } }
    Page(acc?.title ?: "网盘", if (scanning) "正在扫描… 已找到 ${photos.size} 项" else "${photos.size} 项") {
        when {
            photos.isEmpty() && scanning -> Loading()
            photos.isEmpty() && err != null -> ErrorState(err, onRetry = { err = null; scanning = true; retry++ })
            photos.isEmpty() -> StateMessage(KI.photos(), "没有找到照片或视频", "")
            else -> {
                val sorted = remember(photos.size) { photos.sortedByDescending { it.time } }
                PhotoGrid(entries, 4, scanning, onEnd = {}, onOpen = { Nav.push(Route.Viewer(sorted, it)) }, top = 0.dp, bottom = 120.dp)
            }
        }
        SelectionBar(Modifier.align(Alignment.BottomCenter))
    }
}

/** The system photo picker rejects (crashes on) a max above its own limit. */
fun pickLimit(): Int = runCatching {
    if (Build.VERSION.SDK_INT >= 33 || (Build.VERSION.SDK_INT >= 30 && android.os.ext.SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2))
        android.provider.MediaStore.getPickImagesMaxLimit() else 100
}.getOrDefault(100).coerceIn(2, 100)

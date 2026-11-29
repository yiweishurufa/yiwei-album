package com.hark.shiguang.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hark.shiguang.*
import com.hark.shiguang.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.NumberFormat

private fun n(v: Int) = NumberFormat.getIntegerInstance().format(v)

// 1.1.0 拆分自 Home.kt（只移动代码，行为不变）：发现页（飞牛 / WebDAV）及其卡片组件。
// ============================================================ discover (NAS)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DiscoverTab() {
    val ctx = LocalContext.current
    var menuPerson by remember { mutableStateOf<Person?>(null) }
    var menuPlace by remember { mutableStateOf<Place?>(null) }
    var folded by remember { mutableStateOf(CollectionLayout.loadDiscoverFolded()) }
    // 1.7.41：人物长按菜单统一（命名 / 置顶 / 合并 / 隐藏 / 创建相册），见 ui/Persons.kt
    menuPerson?.let { p -> FnPersonMenu(p, onDismiss = { menuPerson = null }) }
    menuPlace?.let { pl ->
        ActionListDialog(pl.city.ifEmpty { pl.country }, "${pl.count} 张照片", onDismiss = { menuPlace = null }, actions = listOf(
            "创建相册" to { menuPlace = null; makeNasAlbum(ctx, pl.city.ifEmpty { pl.country }) { o, l -> Repo.placePhotos(pl, o, l) } },
        ))
    }
    LaunchedEffect(Unit) { if (HomeState.places == null) loadPlacesWithRetry() }
    // 1.7.39：人物统一走 FnPersons（失败显示原因 + 重试，不再记成空列表、整栏消失）
    EnsureFnPersons("发现页")   // 1.7.42：进页面请求，状态被清空后自动补拉
    // 1.0.9: optional AI labelling of NAS photos runs alongside, same ScanPolicy rules (waits instead of quitting)
    // 1.0.2: 重复/相似 detection belongs to 整理 — ask 飞牛 to re-check at most once every 12 h (server-side, incremental)
    LaunchedEffect(Unit) {
        val k = "fn.repeatCheck." + NasAccounts.currentId
        if (!ScanPolicy.paused && System.currentTimeMillis() - (Store.getStr(k).toLongOrNull() ?: 0L) > 12 * 3600_000L)
            runCatching { NasX.repeatCheck(true) }.onSuccess { Store.putStr(k, System.currentTimeMillis().toString()) }
    }
    LaunchedEffect(HomeState.timeline.photos.size, AiConfig.nasToo) { if (AiConfig.nasToo && AiRunner.on && !ScanPolicy.paused) AiRunner.startNas(ctx, HomeState.timeline.photos.toList()) }
    val list = rememberMemList("fn-discover")
    val places = HomeState.places
    var fnMemories by remember { mutableStateOf<List<MemoryGroup>>(emptyList()) }
    LaunchedEffect(HomeState.timeline.days) { fnMemories = runCatching { OnThisDay.loadFn(HomeState.timeline, NasAccounts.currentId) }.getOrDefault(emptyList()) }
    val all = HomeState.persons
    val ps = FnPersons.shown(all).orEmpty()
    val err = HomeState.personsError
    // 1.7.42：骨架最多 20 秒，之后显示「加载超时 · 重试」（PersonsLoad.view）
    val pWaited = skeletonWaited(ps.isEmpty() && (all == null || HomeState.personsLoading) && !(err != null && all.isNullOrEmpty()), FnPersons.attempt)
    val pView = PersonsLoad.view(if (all == null) null else ps.size, all == null || HomeState.personsLoading, if (all.isNullOrEmpty()) err else null, pWaited)
    // 1.7.39：飞牛发现页下拉刷新——重新拉人物和地点（以前没有，人物没出来时只能杀掉 App 重进）
    PullRefreshBox(enabled = !HomeState.personsLoading, onRefresh = {
        FnPersons.request("下拉刷新", force = true)
        Ops.launch { runCatching { Repo.places() }.onSuccess { HomeState.places = it } }
    }) {
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = homeListBottom() + 30.dp)) {
        item { TopSwitch(search = SearchScope.None) }   // 发现页有自己的搜索框，顶栏不再重复一个搜索图标
        item { BigTitle("发现", "") }
        item { SearchBar() }
        // ================= 回忆（用户 2026-10-23：回忆 / 整理 / 工具 三区）
        item { ZoneHeader("回忆", rise = 1) }
        item { MemoriesRow(fnMemories) }
        val peopleOpen = "people" !in folded
        // 1.7.39：人物一栏常驻（加载中骨架、失败原因 + 重试、为空说明）
        // 1.7.41：参考飞牛相册——「人物 ›」进全部人物页，右侧折叠钮（本机记住），大圆头像，未命名点「添加名字」直接命名
        item {
            FoldHeader("人物", if (ps.isNotEmpty()) "${ps.size} 位" else "", peopleOpen,
                onFold = { folded = CollectionLayout.toggled(folded, "people"); CollectionLayout.saveDiscoverFolded(folded) }, onOpen = { openAllPersons(null) })
        }
        if (peopleOpen) item {
            when (pView) {
                PersonsView.GRID -> LazyRow(contentPadding = PaddingValues(horizontal = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    itemsIndexed(ps, key = { _, p -> p.id }) { i, p ->
                        PersonAvatar(p.name, FnPersons.image(p), pinned = FnPersons.pinned(p), index = i, onName = { HomeState.renamePerson = p }, onLong = { menuPerson = p }) { openPerson(p) }
                    }
                }
                PersonsView.ERROR -> PeopleNote(err.orEmpty(), "重试", danger = true) { FnPersons.request("重试", force = true) }
                PersonsView.TIMEOUT -> PeopleNote(PersonsLoad.TIMEOUT_TEXT, "重试", danger = true) { FnPersons.request("超时重试", force = true) }
                PersonsView.SKELETON -> LazyRow(contentPadding = PaddingValues(horizontal = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.xs), userScrollEnabled = false) {
                    items(4) { PersonAvatarSkeleton() }
                }
                else -> if (!all.isNullOrEmpty()) PeopleNote("人物都已在本机隐藏，可以在全部人物页底部恢复。", "查看") { openAllPersons(null) }
                    else PeopleNote(FN_NO_PERSONS, "刷新") { FnPersons.request("刷新", force = true) }
            }
        }
        // 地点：没有地点时整块不显示；地图入口只留标题右侧这一个
        if (places == null || places.isNotEmpty()) {
            item { RowHeader("地点", places?.let { "${it.size} 处" } ?: "", "地图") { Nav.push(Route.X(ExtScreen.Map(false))) } }
            item {
                if (places == null) LazyRow(contentPadding = PaddingValues(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(CoverSize.gap)) {
                    items(3) { CoverCardSkeleton() }
                }
                else LazyRow(contentPadding = PaddingValues(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(CoverSize.gap)) {
                    itemsIndexed(places) { i, pl ->
                        CoverCard(pl.city.ifEmpty { pl.country }, "${pl.country} · ${n(pl.count)}", pl.poster, index = i, onLong = { menuPlace = pl }) {
                            Nav.push(Route.Collection(pl.city.ifEmpty { pl.country }, pl.country, PhotoSource(pageSize = 200, grouped = true) { o, l -> Repo.placePhotos(pl, o, l) }))
                        }
                    }
                }
            }
        }
        // ================= 整理
        item { ZoneHeader("整理") }
        item {
            GroupCard {
                ToolRow(LI.sparkle(), "分类") { Nav.push(Route.Smart) }
                GroupDivider()
                ToolRow(LI.copy(), "重复与相似") { Nav.push(Route.Duplicates) }
            }
        }
        // 1.7.29：删掉「工具」区的折叠行「文件夹 · 回收站 · 传输」（用户 11-28 同意）。文件夹、回收站移到「相册」页
        // （和最近添加 / 隐藏相册并列）；传输队列在设置 → 备份顶栏、上传后自动打开、下载提示条的「查看」。
    }
    }
}

@Composable
private fun SearchBar() {
    Row(
        Modifier.padding(horizontal = Space.l, vertical = Space.xs).fillMaxWidth().height(50.dp).skeuoInset(RoundedCornerShape(Radius.m), C.Surface)
            .clickable(role = Role.Button, onClickLabel = "搜索") { Nav.push(Route.GlobalSearch) }.padding(horizontal = Space.l), verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(LI.search(), null, tint = C.Sub, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        // 优化 18：一个框搜照片、影视、歌曲
        Text("搜照片、电影剧集、歌曲", color = C.Sub, style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.weight(1f))
        if (!AiConfig.configured && HomeState.source == "dav") Text("需配置 AI", color = C.Gold, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(C.Gold.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 3.dp))
    }
}

/** 发现页三区（回忆 / 整理 / 工具）的区标题：比 [RowHeader] 大一号。 */
@Composable
private fun ZoneHeader(title: String, rise: Int = Motion.STAGGER_MAX) {
    // 1.6.2：headlineMedium（26/32 Bold），读屏「标题」；上 32 下 4：区与区之间明显分开
    // U4（1.7.27）：字阶理顺为 页面大标题 40 → 区标题 26 → 分组标题 16（人物 / 地点 / 那年今天同一款）→ 正文 14；首屏的区标题随列表错开上浮
    Text(title, color = C.Text, style = MaterialTheme.typography.headlineMedium,
        modifier = Modifier.enterRise(rise).padding(start = Space.l, end = Space.l, top = Space.xxl, bottom = Space.xs).semantics { heading() })
}

/** 发现页里成组的入口卡片（白色卡片 + 细分隔线）。 */
@Composable
private fun GroupCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(horizontal = Space.l, vertical = Space.xs).fillMaxWidth().skeuoCard(RoundedCornerShape(Radius.l)), content = content)
}

@Composable
private fun GroupDivider() = Div()

// ============================================================ discover (WebDAV)

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun DavDiscoverTab() {
    val ctx = LocalContext.current
    val lib = Dav.lib()
    if (lib == null) { Column { TopSwitch(); Box(Modifier.weight(1f)) { StateMessage(LI.drive(), "还没有 WebDAV", "", "添加") { Nav.push(Route.DavAccounts) } } }; return }
    val fl = remember(lib) { Faces.lib(lib.accountId) }
    // Only new photos are processed: both runners return at once when everything is already done.
    LaunchedEffect(lib) {
        // 1.7.39：人物先按本机索引聚类，不等 ensure() 里的联网刷新（根目录列表、虚拟相册清单）结束——
        // WebDAV 慢或连不上时，以前要等这些请求超时才出人物，期间人物一栏一直是空的。照片读进来（数量变化）就重算一次（签名不变则跳过）。
        launch {
            androidx.compose.runtime.snapshotFlow { lib.photos.size }.distinctUntilChanged().collect { n ->
                if (n > 0 && fl.faces.isNotEmpty()) { delay(400); Faces.clusterNow(fl, lib, "发现页·索引 $n 项") }
            }
        }
        lib.ensure()
        // 用户 2026-10-24 要求排查：聚类放到后台，打开发现页不再卡一下
        Faces.clusterNow(fl, lib, "发现页", force = fl.persons.isEmpty())
        // 1.0.9: AI labelling starts together with analysis and faces; it waits for the ScanPolicy conditions by itself
        if (!ScanPolicy.paused) ScanStarter.startAll(ctx, lib, manual = false)
    }
    val v = lib.metaVersion
    // 用户 2026-10-24 要求继续优化：统计挪到 Dispatchers.Default 计算（DiscoverCalc），主线程只拿结果，大图库整理时不掉帧
    val stats = rememberDiscoverStats(lib, fl)
    val places = stats.places
    val cats = stats.cats
    val analyzedN = stats.analyzedN
    val aiN = stats.aiN
    val imgs = stats.imgs
    val faceTodo = stats.faceTodo   // 不含 AI 已判定无人脸的
    var menuPerson by remember { mutableStateOf<com.hark.shiguang.FacePerson?>(null) }
    var folded by remember { mutableStateOf(CollectionLayout.loadDiscoverFolded()) }
    var menuPlace by remember { mutableStateOf<Pair<String, List<Photo>>?>(null) }
    val list = rememberMemList("dav-discover-" + lib.accountId)
    // 1.7.39：WebDAV 发现页下拉刷新 = 立即识别还没识别的照片（不看 Wi-Fi / 充电）+ 重新归类人物
    PullRefreshBox(enabled = !fl.running, onRefresh = { Faces.refresh(ctx, lib, "下拉刷新") }) {
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = homeListBottom() + 30.dp)) {
        item { TopSwitch(search = SearchScope.None) }   // 发现页有自己的搜索框，顶栏不再重复一个搜索图标
        item { BigTitle("发现", "") }
        item { SearchBar() }

        // ================= 回忆（用户 2026-10-23：回忆 / 整理 / 工具 三区）
        item { ZoneHeader("回忆", rise = 1) }
        item { MemoriesRow(stats.memories) }
        // 1.7.41：「人物 ›」进全部人物页（已隐藏的在那一页底部）、折叠钮、大圆头像、置顶在前
        val peopleOpen = "people" !in folded
        val pins = PersonPins.version.let { PersonPins.list(PersonPins.davScope(lib.accountId)) }
        val ps = PersonOrder.sort(fl.persons, { it.group }, { it.name }, { it.photos.size }, pins)
        item {
            FoldHeader("人物", if (ps.isNotEmpty()) "${ps.size} 位" else "", peopleOpen,
                onFold = { folded = CollectionLayout.toggled(folded, "people"); CollectionLayout.saveDiscoverFolded(folded) },
                onOpen = { openAllPersons(lib.accountId) }, action = "识别设置", onAction = { HomeState.showFaceCfg = true })
        }
        if (peopleOpen) item {
            if (ps.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                itemsIndexed(ps, key = { _, p -> p.key }) { i, p ->
                    PersonAvatar(p.name, fl.cropFile(p.cover).absolutePath, pinned = p.group.isNotEmpty() && p.group in pins, index = i,
                        onName = { HomeState.renameFace = p }, onLong = { menuPerson = p }) { openDavPerson(lib.accountId, p) }
                }
            }
            else if (fl.hiddenPersons.isNotEmpty()) PeopleNote("人物都已隐藏，可以在全部人物页底部恢复。", "查看") { openAllPersons(lib.accountId) }
            FaceStatusLine(lib, fl, imgs, faceTodo)   // 用户 2026-10-23 反馈 #7：人脸识别状态 / 原因 / 重试
        }
        if (places.isNotEmpty()) {
            item { RowHeader("地点", "${places.size} 处", "地图") { Nav.push(Route.X(ExtScreen.Map(true))) } }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(CoverSize.gap)) {
                    itemsIndexed(places, key = { _, pl -> pl.first }) { i, pl ->
                        CoverCard(pl.first, "${n(pl.second.size)} 张", pl.second.firstOrNull()?.thumbM, index = i, onLong = { menuPlace = pl }) { openGroup(pl.first, "地点", pl.second) }
                    }
                }
            }
        }
        // 1.1.0 回忆 → 旅行（自动旅行相册，设置 → 智能整理 里可关；没有旅行就不显示）
        item { TravelAlbumsRow(lib, v) }

        // ================= 整理
        item { ZoneHeader("整理") }
        // 整理进度：全部完成后整张卡隐藏（有新照片时自己会再出现）
        item {
            ScanStatusCard(
                rows = (if (lib.scanning) listOf(Triple("读取文件", lib.scanListed to maxOf(lib.scanKnown, lib.scanListed), true)) else emptyList()) + listOf(
                    Triple("本地分析", (if (lib.analyzing) lib.analyzed else analyzedN) to imgs, lib.analyzing),
                    Triple("人脸识别", (imgs - faceTodo).coerceAtLeast(0) to imgs, fl.running),
                ) + if (AiRunner.on) listOf(Triple(AiRunner.rowLabel, aiN to imgs, AiRunner.running)) else emptyList(),
                running = lib.scanning || lib.analyzing || fl.running || AiRunner.running,
                note = run {
                    val base = fl.status.ifEmpty { if (lib.analyzing || fl.running || AiRunner.running) "离开页面也会继续" else if (ScanPolicy.paused) "已暂停，点「立即继续」恢复" else ScanPolicy.waitingText() }
                    val ai = if (AiRunner.on && AiRunner.cardNote.isNotEmpty() && (aiN < imgs || AiPool.switched.isNotEmpty())) "AI 分类：" + AiRunner.cardNote else ""
                    if (ai.isEmpty() || lib.analyzing || fl.running) base else ai
                },
                onToggle = {
                    if (lib.analyzing || fl.running || AiRunner.running) ScanPolicy.pauseAll()
                    else ScanPolicy.resumeAll(ctx, startAiDav = AiRunner.on)
                },
            )
        }
        item { RowHeader("分类", if (cats.isNotEmpty()) "${cats.size} 类" else "", if (AiConfig.configured) "AI 设置" else null) { Nav.push(Route.AiSettings) } }
        item {
            // 分类与合集页的「事物场景」同一款方形封面（标题在下）
            if (cats.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(CoverSize.gap)) {
                itemsIndexed(cats, key = { _, it -> it.first }) { i, (c, ps) -> CoverTile(c, "${n(ps.size)} 张", ps.firstOrNull()?.thumbM, index = i) { openGroup(c, "分类", ps) } }
            }
            else InfoRow(LI.sparkle(), if (AiConfig.configured) "等待 AI 整理" else "接入 AI 后自动分类", null,
                null, if (AiRunner.on) "立即整理" else "去配置") { if (!AiRunner.on) Nav.push(Route.AiSettings) else AiRunner.startDav(ctx, lib, manual = true) }
        }
        item { RowHeader("清理空间") }
        item {
            var dupN by remember { mutableIntStateOf(0) }
            var shotN by remember { mutableIntStateOf(0) }
            LaunchedEffect(v, lib.photos.size) {
                kotlinx.coroutines.delay(1500) // debounce: metaVersion ticks every few seconds while analysing
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching { (lib.duplicates().size + lib.similar().size) to lib.photos.count { !it.isVideo && AdvFilter.isScreenshot(it) } }.getOrNull()
                }
                if (r != null) { dupN = r.first; shotN = r.second }
            }
            GroupCard {
                // 用户 2026-10-23：重复和相似合并成一个入口，进去再切换
                ToolRow(LI.copy(), "重复与相似", if (dupN > 0) "$dupN 组" else null) { Nav.push(Route.DavGroups("重复与相似", lib.accountId, "dup")) }
                GroupDivider()
                ToolRow(LI.photos(), "截图", if (shotN > 0) "${n(shotN)} 张" else null) {
                    openGroup("截图", "清理空间", Hidden.visible(lib.photos.filter { !it.isVideo && AdvFilter.isScreenshot(it) }))
                }
                GroupDivider()
                ToolRow(LI.drive(), "大文件") { Nav.push(Route.DavBigFiles(lib.accountId)) }
            }
        }

        // ================= 工具
        item { ZoneHeader("工具") }
        item {
            // 用户 2026-10-23：一大批照片正在后台整理、而通知 / 电池优化没设置时，提示一次
            // 用户 2026-10-24 要求排查：首页在其他页面下面一直保持组合，只在用户正看着首页时才弹，不会盖在大图 / 播放器 / 设置页上
            BgGuidePrompt.Host(need = Nav.stack.lastOrNull() == Route.Home &&
                (lib.analyzing || fl.running || AiRunner.running) && (imgs - analyzedN).coerceAtLeast(faceTodo) >= BgGuidePrompt.MIN_PENDING)
            GroupCard {
                ToolRow(LI.swap(), "传输队列", if (Transfers.active > 0) "${Transfers.active} 个进行中" else null) { Nav.push(Route.Transfers) }
                GroupDivider()
                // 优化 5：网盘照片删除后先进「最近删除」，30 天内可恢复
                val recycleN = remember(HomeState.dirty) { DavRecycle.list(lib.accountId).size }
                ToolRow(LI.trash(), "最近删除", if (recycleN > 0) "$recycleN 项" else null) { Nav.push(Route.DavRecycle(lib.accountId)) }
            }
        }
    }
    }
    menuPerson?.let { p -> DavPersonMenu(fl, lib, p, onDismiss = { menuPerson = null }) }
    menuPlace?.let { pl ->
        ActionListDialog(pl.first, "${pl.second.size} 张照片", onDismiss = { menuPlace = null }, actions = listOf(
            "创建相册" to { menuPlace = null; makeDavAlbum(ctx, lib, pl.first, pl.second) },
        ))
    }
}

/** 上次算好的统计（进程内，按账号）：回到发现页先显示它，不会先空一下再跳出地点 / 分类（列表滚动位置也不会因此错位）。 */
private object DiscoverStatsCache { val map = java.util.concurrent.ConcurrentHashMap<String, DiscoverStats>() }

/** 两次重算之间至少隔这么久：整理时 metaVersion / 人脸进度每秒变好几次，合并成一次算（节流，不是防抖，不会一直等不到结果）。 */
private const val DISCOVER_STATS_THROTTLE_MS = 1000L

/**
 * WebDAV 发现页统计：监听照片数、metaVersion、人脸进度、隐藏版本，变化后在 Dispatchers.Default 上用照片列表的
 * 只读快照重算（[DiscoverCalc.compute]），结果通过 produceState 发布。conflate + 计算后小憩 = 节流。
 */
@Composable
private fun rememberDiscoverStats(lib: DavLib, fl: com.hark.shiguang.FaceLib): DiscoverStats {
    val state = produceState(DiscoverStatsCache.map[lib.accountId] ?: DiscoverStats(), lib, fl) {
        snapshotFlow { listOf(lib.metaVersion, lib.photos.size, fl.done, if (fl.running) 1 else 0, Hidden.version) }
            .distinctUntilChanged()
            .conflate()
            .collect {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching {
                        // SnapshotStateList 在后台线程读：进入一个只读快照，拿到一致的列表副本
                        val photos = androidx.compose.runtime.snapshots.Snapshot.takeSnapshot().let { snap -> try { snap.enter { lib.photos.toList() } } finally { snap.dispose() } }
                        DiscoverCalc.compute(photos, { Hidden.visible(it) }, { lib.meta[it] }, lib.meta.values, { it in fl.scanned })
                    }.onFailure { Diag.e("DISCOVER", it) }.getOrNull()
                }
                if (r != null) { value = r; DiscoverStatsCache.map[lib.accountId] = r }
                delay(DISCOVER_STATS_THROTTLE_MS)
            }
    }
    return state.value
}

internal fun makeDavAlbum(ctx: android.content.Context, lib: DavLib, name: String, photos: List<Photo>) {
    val existing = lib.albums.orEmpty().firstOrNull { it.name == name }
    Ops.launch {
        runCatching {
            if (existing != null) lib.addTo(existing.id, photos.map { it.cloudPath }) else lib.createAlbum(name, photos.map { it.cloudPath })
        }.onSuccess { toast(ctx, if (existing != null) "已把 ${photos.size} 张加入「$name」" else "已创建相册「$name」，${photos.size} 张") }
            .onFailure { failToast(ctx, it, "创建失败") }
    }
}

/** 飞牛: page through a person / place and put every photo into a new NAS album. */
internal fun makeNasAlbum(ctx: android.content.Context, name: String, load: suspend (Int, Int) -> Pair<List<Photo>, Boolean>) {
    toast(ctx, "正在创建相册「$name」…")
    Ops.launch {
        runCatching {
            val ids = ArrayList<Int>(); var off = 0; var guard = 0
            while (guard++ < 100) { val (l, more) = load(off, 200); ids.addAll(l.map { it.id }); off += l.size; if (!more || l.isEmpty()) break }
            val id = NasX.createAlbum(name)
            ids.chunked(200).forEach { NasX.addToAlbum(id, it, name) }
            HomeState.albums = null
            ids.size
        }.onSuccess { toast(ctx, "已创建相册「$name」，$it 张") }.onFailure { failToast(ctx, it, "创建失败") }
    }
}

@Composable
private fun ScanStatusCard(rows: List<Triple<String, Pair<Int, Int>, Boolean>>, running: Boolean, note: String, onToggle: () -> Unit) {
    val allDone = rows.all { it.second.second > 0 && it.second.first >= it.second.second }
    // 用户 2026-10-23：全部整理完毕时整张卡隐藏，不再留一张「全部整理完毕 · 扫描设置」卡
    if (allDone) return
    Column(Modifier.padding(horizontal = Space.l, vertical = Space.s).fillMaxWidth().skeuoCard(RoundedCornerShape(Radius.l)).padding(Space.l)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (running) "正在整理" else "整理暂停", color = C.Text, style = MaterialTheme.typography.titleMedium)
                Text(note, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            Text(if (running) "暂停" else "立即继续", color = C.Accent, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.pressScale().clip(RoundedCornerShape(Radius.s)).background(C.AccentSoft).clickable(role = Role.Button, onClick = onToggle).padding(horizontal = Space.m, vertical = Space.s))
        }
        rows.forEach { (label, pr, on) ->
            val (d, t) = pr
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = if (on) C.Text else C.Sub, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(64.dp))
                Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(if (t > 0) (d.toFloat() / t).coerceIn(0f, 1f) else 0f).background(if (on) C.Accent else C.Faint))
                }
                Text("${n(d)}/${n(t)}", color = C.Sub, style = MaterialTheme.typography.labelMedium.merge(Type.num), modifier = Modifier.padding(start = 10.dp).widthIn(min = 72.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
}

private fun openGroup(name: String, sub: String, ps: List<Photo>) =
    Nav.push(Route.Collection(name, sub, PhotoSource(pageSize = 100000) { o, _ -> if (o > 0) emptyList<Photo>() to false else ps to false }))

/** 发现页的内容分区标题：与合集页同一款（[ContentHeader]）。 */
@Composable
private fun RowHeader(title: String, trailing: String = "", action: String? = null, extra: Pair<String, () -> Unit>? = null, onAction: () -> Unit = {}) =
    ContentHeader(title, trailing, action, extra, onAction)

@Composable
private fun InfoRow(icon: ImageVector, title: String, sub: String?, progress: Float?, action: String?, onAction: () -> Unit) {
    Column(Modifier.padding(horizontal = Space.l, vertical = Space.xs).fillMaxWidth().skeuoCard(RoundedCornerShape(Radius.l)).padding(Space.l)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 1.6.2：AI 整理卡去掉彩色图标底（DESIGN §1），图标跟随次要色，与设置行同一列宽
            RowIcon(icon, false)
            Spacer(Modifier.width(Space.m))
            Column(Modifier.weight(1f)) {
                Text(title, color = C.Text, style = MaterialTheme.typography.titleSmall)
                if (!sub.isNullOrEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (action != null) Text(action, color = C.Accent, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.pressScale().clip(RoundedCornerShape(Radius.s)).background(C.AccentSoft).clickable(role = Role.Button, onClick = onAction).padding(horizontal = Space.m, vertical = Space.s))
        }
        if (progress != null) LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, color = C.Accent, trackColor = C.Surface2,
            modifier = Modifier.padding(top = 12.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)))
    }
}

/** 发现页的入口行。用户 2026-10-23：去掉说明小字和不准确的「扫描」字样，右侧只放状态值（「14 组」「230 张」）。1.6.2：就是设置页的 [NavRow]（图标次要色、标题起点对齐 60dp）。 */
@Composable
private fun ToolRow(icon: ImageVector, title: String, value: String? = null, onClick: () -> Unit) = NavRow(icon, title, value = value, onClick = onClick)

@Composable
fun FaceSettingsDialog(onDismiss: () -> Unit) {
    val dctx = LocalContext.current
    var conf by remember { mutableFloatStateOf(FaceConfig.conf) }
    var minP by remember { mutableFloatStateOf(FaceConfig.minPhotos.toFloat()) }
    var diff by remember { mutableFloatStateOf(FaceConfig.diff) }
    var confirmClear by remember { mutableStateOf(false) }
    // 用户 2026-10-23：最常调的「至少几张」留在外面，另外两个阈值和恢复默认收进「高级参数」；解释改成 ⓘ
    var adv by remember { mutableStateOf(false) }
    AppAlertDialog(onDismissRequest = onDismiss, containerColor = C.Surface, title = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("人脸识别设置", color = C.Text)
            InfoDot("人脸只在本机识别，不会上传。长按人物可以命名、合并或建相册。", "人脸识别")
        }
    }, text = {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text("至少出现几张才算一个人  ${minP.toInt()} 张", color = C.Text, style = MaterialTheme.typography.bodyMedium)
            Slider(minP, { minP = it }, valueRange = 1f..20f, steps = 18)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { adv = !adv }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("高级参数", color = C.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Icon(if (adv) KI.up() else KI.down(), null, tint = C.Faint)
            }
            if (adv) {
                Text("人脸置信度  %.2f".format(conf), color = C.Text, style = MaterialTheme.typography.bodyMedium)
                Slider(conf, { conf = (it * 100).toInt() / 100f }, valueRange = 0.3f..0.95f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("人物差异阈值  %.2f".format(diff), color = C.Text, style = MaterialTheme.typography.bodyMedium)
                    InfoDot("越小越严格：同一人容易被拆成几个；越大越宽松：不同人容易被并在一起。置信度越高越只认清晰的正脸，侧脸、模糊、太小的会被忽略。", "人脸参数")
                }
                Slider(diff, { diff = (it * 100).toInt() / 100f }, valueRange = 0.15f..0.6f)
                Text("恢复默认（%.2f · %d 张 · %.2f）".format(FaceConfig.DEF_CONF, FaceConfig.DEF_MIN, FaceConfig.DEF_DIFF), color = C.Accent, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clickable { conf = FaceConfig.DEF_CONF; minP = FaceConfig.DEF_MIN.toFloat(); diff = FaceConfig.DEF_DIFF }.padding(vertical = 8.dp))
            }
            Text("清除识别结果并重新识别", color = C.Danger, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clickable { confirmClear = true }.padding(vertical = 8.dp))
        }
    }, confirmButton = {
        TextButton(onClick = {
            FaceConfig.conf = conf; FaceConfig.minPhotos = minP.toInt(); FaceConfig.diff = diff; FaceConfig.save()
            // 1.7.39：以前只在主线程重新归类；现在后台归类，并立即识别还没识别的照片（人物为空时点这里就能出结果）
            Dav.lib()?.let { Faces.refresh(dctx, it, "识别设置") }
            onDismiss()
        }) { Text("保存并重新归类", color = C.Accent) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.Sub) } })
    if (confirmClear) ConfirmDialog("清除人脸识别结果？", "人物和名字都会清空，之后重新识别。", "清除", onDismiss = { confirmClear = false }) {
        confirmClear = false; Faces.stop(); Dav.lib()?.let { Faces.lib(it.accountId).clear() }; onDismiss()
    }
}



// 用户 2026-10-23：回忆短片（生成短片）整个功能删除；那年今天没有内容时不显示，也不再放空状态说明。


/** 1.7.40：地点加载失败先等 3 秒再试一次（以前一次失败就当「没有地点」，本次运行不再重试）。 */
suspend fun loadPlacesWithRetry() {
    var r = runCatching { Repo.places() }
    if (r.isFailure && r.exceptionOrNull() !is kotlinx.coroutines.CancellationException) { kotlinx.coroutines.delay(3000); r = runCatching { Repo.places() } }
    r.onSuccess { HomeState.places = it }.onFailure { if (it !is kotlinx.coroutines.CancellationException) HomeState.places = emptyList() }
}

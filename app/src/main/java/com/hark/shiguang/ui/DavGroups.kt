package com.hark.shiguang.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hark.shiguang.*
import com.hark.shiguang.data.Photo
import java.text.NumberFormat

private fun n(v: Int) = NumberFormat.getIntegerInstance().format(v)

/** Picks the photo to keep: highest resolution, then largest file (less compression), then a clean original name, then the oldest. */
object Quality {
    private val copyName = Regex("""(\(\d+\)|副本|copy|_\d{1,2})(\.\w+)?$""", RegexOption.IGNORE_CASE)
    fun score(p: Photo): Double {
        val px = p.width.toLong() * p.height
        val nameBonus = if (copyName.containsMatchIn(p.fileName.substringBeforeLast('.') + "." )) 0.0 else 1.0
        return px * 1e3 + p.size / 1024.0 + nameBonus * 0.5
    }
    fun best(g: List<Photo>): Photo = g.maxWith(compareBy<Photo>({ score(it) }).thenByDescending { -it.fileName.length })
    fun why(best: Photo, g: List<Photo>): String = when {
        best.width > 0 && g.any { it !== best && it.width.toLong() * it.height < best.width.toLong() * best.height } -> "分辨率最高"
        g.any { it !== best && it.size < best.size } -> "文件最大 · 压缩最少"
        else -> "原始文件名"
    }
}

/**
 * 用户 2026-10-23：发现页「重复照片」「相似照片」合并成一个入口「重复与相似」，进来后用分段切换。
 * 两种列表各自计算、各自保存勾选（key(kind) 让切换时重新建状态，不会把重复的勾选带到相似里）。
 *
 * 用户 2026-10-24 要求继续优化：以前切到「相似」点进大图再返回，会跳回「重复」、勾选和滚动位置都没了。
 * 现在分段（rememberSaveable）、两边各自的勾选改动、各自的滚动位置都提到这一层保存；页面被大图盖住时由
 * MainActivity 的 SaveableStateHolder 存下，返回时恢复。勾选只存「用户手动改过的照片 key」，不存整份分组。
 */
@Composable
fun DavGroupsScreen(r: Route.DavGroups) {
    if (r.kind != "dup" && r.kind != "sim") { DavGroupsBody(r, rememberSelOverrides(), androidx.compose.foundation.lazy.rememberLazyListState()) {}; return }
    var kind by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(r.kind) }
    val dupSel = rememberSelOverrides()
    val simSel = rememberSelOverrides()
    val dupList = androidx.compose.foundation.lazy.rememberLazyListState()
    val simList = androidx.compose.foundation.lazy.rememberLazyListState()
    key(kind) {
        val isDup = kind == "dup"
        DavGroupsBody(r.copy(title = "重复与相似", kind = kind), if (isDup) dupSel else simSel, if (isDup) dupList else simList) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Segmented(listOf("重复", "相似"), if (kind == "dup") 0 else 1) { kind = if (it == 0) "dup" else "sim" }
            }
        }
    }
}

/**
 * 用户手动改过的勾选：照片 key → 是否删除。默认勾选规则（除推荐保留外都勾上）不存，只存改动，
 * 所以写进 Bundle 的只是少量 key 字符串；超过 [SelOverrides.MAX_SAVED] 条只保存前面这些（防 TransactionTooLarge）。
 */
@Composable
private fun rememberSelOverrides(): MutableMap<String, Boolean> =
    androidx.compose.runtime.saveable.rememberSaveable(saver = SelOverrides.saver) { mutableStateMapOf() }

internal object SelOverrides {
    const val MAX_SAVED = 1000
    /** "1key" = 要删除，"0key" = 保留。纯函数，便于单测。 */
    fun encode(m: Map<String, Boolean>): ArrayList<String> =
        m.entries.asSequence().take(MAX_SAVED).mapTo(ArrayList()) { (if (it.value) "1" else "0") + it.key }
    fun decode(l: List<String>): Map<String, Boolean> =
        l.filter { it.length > 1 && (it[0] == '1' || it[0] == '0') }.associate { it.substring(1) to (it[0] == '1') }
    val saver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>, ArrayList<String>>(
        save = { encode(it) },
        restore = { l -> mutableStateMapOf<String, Boolean>().apply { putAll(decode(l)) } },
    )
}

/** 进程内缓存上次算好的分组：从大图返回时直接显示、滚动位置能立刻落到原处，不再先转圈重算。 */
private object DavGroupsCache {
    val map = HashMap<String, List<List<Photo>>>()
}

/** 重复 / 相似: each group on its own, best one marked 「推荐保留」, the rest pre-selected for deletion. */
@Composable
private fun DavGroupsBody(r: Route.DavGroups, overrides: MutableMap<String, Boolean>, listState: androidx.compose.foundation.lazy.LazyListState, header: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val lib = Dav.lib(r.accountId)
    val dup = r.kind == "dup"
    fun compute() = if (dup) lib.duplicates() else lib.similar()
    val cacheKey = r.accountId + "/" + r.kind
    // 1.0.2: this page never scans by itself. Detection (headMd5 / dHash) is part of the AI tab's 整理 (本地分析);
    // here we only show what that analysis has found so far, and refresh when it adds more.
    val cached = remember(cacheKey) { DavGroupsCache.map[cacheKey] }
    var ready by remember { mutableStateOf(cached != null) }
    val groups = remember { mutableStateListOf<List<Photo>>().apply { cached?.let { addAll(it) } } }
    val del = remember {
        mutableStateMapOf<String, Boolean>().apply { cached?.forEach { gg -> val b = Quality.best(gg); val auto = SimilarCluster.autoSelect(gg.size); gg.forEach { p -> (overrides[p.key] ?: if (p !== b && auto) true else null)?.let { put(p.key, it) } } } }
    }
    fun setDel(key: String, v: Boolean) { del[key] = v; overrides[key] = v }
    val v = lib.metaVersion
    LaunchedEffect(r) { lib.ensure() }
    // 1.7.81：分组计算失败（第一次进来、还没有缓存）时以前直接 return，页面一直转圈；现在显示失败页 + 重试
    var failed by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(r, v, lib.photos.size, retry) {
        if (ready) kotlinx.coroutines.delay(1500)
        val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { suspendRunCatching { compute() } }
        val g = res.getOrElse { e ->
            com.hark.shiguang.Diag.log("FAIL", "dav groups ${r.kind}: ${e.javaClass.simpleName} ${e.message}")
            if (!ready) failed = e.message ?: e.javaClass.simpleName
            return@LaunchedEffect
        }
        failed = null
        val keepSel = del.toMap()
        groups.clear(); groups.addAll(g)
        DavGroupsCache.map[cacheKey] = g
        // 用户 2026-11-01：超过 SimilarCluster.AUTO_SELECT_MAX 张的组不默认勾选，免得一键清理误删一大片
        del.clear(); g.forEach { gg -> val b = Quality.best(gg); val auto = SimilarCluster.autoSelect(gg.size)
            gg.forEach { if (it !== b) (overrides[it.key] ?: keepSel[it.key] ?: auto.takeIf { a -> a })?.let { v -> del[it.key] = v } else if (overrides[it.key] == true) del[it.key] = true } }
        ready = true
    }
    val imgs = lib.imagesCount()
    val analyzedN = remember(v, lib.photos.size) { runCatching { lib.meta.values.count { it.done } }.getOrDefault(0) }
    val pending = imgs > 0 && analyzedN < imgs
    if (!ready) { Page(r.title, "") { Column(Modifier.fillMaxSize()) { header(); Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        val f = failed
        if (f != null) ErrorState(f, onRetry = { failed = null; retry++ }) else AppSpinner(color = C.Accent)
    } } }; return }
    var confirmAll by remember { mutableStateOf(false) }
    // 用户 2026-11-01：单组「删除 N 张」以前点了直接删，现在也先确认
    var confirmGroup by remember { mutableStateOf<Pair<List<Photo>, List<Photo>>?>(null) }
    var busy by remember { mutableStateOf(false) }
    /** [after] 收到实际删掉的照片 key（重复模式下全文校验排除的不在里面，留在分组里）。 */
    fun doDelete(list: List<Photo>, after: (Set<String>) -> Unit) {
        if (list.isEmpty()) return
        busy = true
        Ops.launch {
            // B2: secondary confirmation for duplicates — full-file SHA-256 vs the kept photo of each group.
            // A candidate whose full hash differs is excluded (head-only collision); one that cannot be
            // verified (too large / unreadable) stays selected but is reported. The confirm dialog is unchanged.
            var verified = list
            val listKeys = list.mapTo(HashSet()) { it.key }
            if (dup) {
                var excluded = 0; var unverified = 0
                val keep = ArrayList<Photo>()
                for (g in groups) {
                    val best = Quality.best(g)
                    val selected = g.filter { p -> p.key in listKeys && p !== best }
                    if (selected.isEmpty()) continue
                    val bestHash = suspendRunCatching { lib.fullSha256(best.cloudPath) }.getOrNull()
                    for (p in selected) {
                        val h = suspendRunCatching { lib.fullSha256(p.cloudPath) }.getOrNull()
                        when {
                            h == null || bestHash == null -> { unverified++; keep.add(p) }
                            h == bestHash -> keep.add(p)
                            else -> excluded++
                        }
                    }
                }
                verified = keep
                if (excluded > 0) toast(ctx, "全文校验排除了 $excluded 张（头部相同但全文不同）")
                if (unverified > 0) toast(ctx, "$unverified 张未能全文校验（文件过大或读取失败），请自行确认")
                if (verified.isEmpty()) { busy = false; return@launch }
            }
            suspendRunCatching { Ops.delete(verified) }.onSuccess {
                val keys = verified.map { it.key }.toSet()
                lib.photos.removeAll { it.key in keys }
                keys.forEach { overrides.remove(it) }
                after(keys); DavGroupsCache.map[cacheKey] = groups.toList(); toast(ctx, "已删除 ${verified.size} 张")
            }.onFailure { failToast(ctx, it, "删除失败") }
            busy = false
        }
    }
    val total = groups.sumOf { g -> g.count { del[it.key] == true } }
    Page(r.title, "${groups.size} 组 · 已选 $total 张待删除", actions = {
        if (dup) InfoDot("重复判定仅比对文件头部（前 128KB）+ 大小；删除前会做全文哈希二次校验，全文不同者自动排除。", "重复照片")
    }) {
        Column(Modifier.fillMaxSize()) {
            header()
            // 1.7.10 v2：分析进度横幅改成玻璃卡（圆角 24），右侧「去发现页」是强调色胶囊
            if (pending) Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().glass(RoundedCornerShape(Radius.l), null, tint = C.Surface, shadow = 6.dp).clip(RoundedCornerShape(Radius.l))
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { HomeState.openAiTab() }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (lib.analyzing) "发现页正在分析 ${n(analyzedN)}/${n(imgs)} 张" else "已分析 ${n(analyzedN)}/${n(imgs)} 张", color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (lib.analyzing) "结果会自动出现在这里" else "其余照片在「发现」页的整理里继续分析", color = C.Sub, fontSize = 12.sp)
                }
                Text("去发现页", color = C.Accent, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clip(CircleShape).background(C.Accent.copy(alpha = 0.16f)).padding(horizontal = 12.dp, vertical = 6.dp))
            }
            if (groups.isEmpty()) Box(Modifier.weight(1f)) {
                StateMessage(if (dup) LI.copy() else LI.layers(), if (pending) "还没分析完" else "没有${if (dup) "重复" else "相似"}照片",
                    if (pending) "检测随「发现」页的整理一起进行，完成后结果会显示在这里" else "有新照片时会在 AI 整理里自动检测")
            }
            else LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                itemsIndexed(groups, key = { _, g -> g.first().key }) { gi, g ->
                    val best = Quality.best(g)
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().skeuoCard(RoundedCornerShape(Radius.l)).padding(14.dp)) {
                        // 1.7.10 v2：组标题 titleMedium 粗体 + 张数胶囊；推荐理由单独一行
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("第 ${gi + 1} 组", color = C.Text, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), modifier = Modifier.semantics { heading() })
                            Text("${g.size} 张", color = C.Sub, style = MaterialTheme.typography.labelMedium.merge(Type.num), modifier = Modifier.padding(start = 8.dp)
                                .clip(CircleShape).background(C.Text.copy(alpha = 0.07f)).padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                        Text("推荐保留：" + Quality.why(best, g), color = C.Sub, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                        if (!SimilarCluster.autoSelect(g.size)) Text("这组照片较多，没有自动勾选，请点开逐张确认后再勾选要删的", color = C.Gold, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        LazyRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(g, key = { _, p -> p.key }) { i, p ->
                                val sel = del[p.key] == true
                                Column(Modifier.width(120.dp)) {
                                    // 1.7.10 v2：圆角 16；推荐保留 = 底部一枚深色玻璃胶囊（绿点 + 白字，不只靠颜色）；删除勾 48dp 触摸区、读屏「标记删除」复选框
                                    Box(Modifier.size(120.dp).clip(RoundedCornerShape(16.dp)).border(if (p === best) 2.dp else 0.dp, if (p === best) C.Green else Color.Transparent, RoundedCornerShape(16.dp))
                                        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "查看大图") { Nav.push(Route.Viewer(g, i)) }) {
                                        NetImage(p.thumbM, Modifier.fillMaxSize())
                                        if (p === best) Row(Modifier.align(Alignment.BottomStart).padding(6.dp).glass(CircleShape, null, tint = Color.Black.copy(alpha = 0.6f), shadow = 0.dp, highlight = 0.6f, onDark = true)
                                            .padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.size(6.dp).clip(CircleShape).background(C.Green))
                                            Text("推荐保留", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 5.dp))
                                        }
                                        Box(Modifier.align(Alignment.TopEnd).size(48.dp)
                                            .toggleable(sel, role = androidx.compose.ui.semantics.Role.Checkbox) { setDel(p.key, it) }
                                            .semantics { contentDescription = "标记删除" }, contentAlignment = Alignment.Center) {
                                            Box(Modifier.size(26.dp).clip(CircleShape).background(if (sel) C.Danger else Color(0x66000000)).border(1.5.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                                                if (sel) Icon(KI.check(), null, tint = Color.White, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                    val res = if (p.width > 0) "${p.width}×${p.height} · " else ""
                                    Text(res + fmtBytes(p.size), color = C.Sub, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                                    Text(p.fileName, color = C.Sub, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                        }
                        val gd = g.filter { del[it.key] == true }
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("红色勾选的会删除", color = C.Sub, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            TextButton(enabled = !busy && gd.isNotEmpty() && gd.size < g.size, onClick = {
                                confirmGroup = g to gd
                            }) { Text(if (gd.size >= g.size) "至少保留一张" else "删除 ${gd.size} 张", color = if (gd.isNotEmpty() && gd.size < g.size) C.Danger else C.Faint) }
                        }
                    }
                }
            }
            if (groups.isNotEmpty()) GradientButton(if (busy) "处理中…" else "一键清理：删除已选 $total 张，每组保留推荐的", Modifier.padding(16.dp).navigationBarsPadding().fillMaxWidth()) {
                if (!busy && total > 0) confirmAll = true
            }
        }
    }
    if (confirmAll) ConfirmDialog("删除 $total 张照片？", "将从 ${groups.count { g -> g.any { del[it.key] == true } }} 组里删除共 $total 张，会从 WebDAV 上直接删除文件，不能恢复。每组至少保留一张。" +
        (if (!dup) "相似照片并不完全相同，请确认每组都看过。" else ""), "删除 $total 张", onDismiss = { confirmAll = false }) {
        confirmAll = false
        val list = groups.flatMap { g -> g.filter { del[it.key] == true }.let { if (it.size >= g.size) it.drop(1) else it } }
        // 以前删完把所有分组都清空（没勾选的组也消失）；现在只去掉删掉的照片，剩 2 张以上的组保留
        doDelete(list) { gone ->
            val left = groups.map { g -> g.filter { it.key !in gone } }.filter { it.size > 1 }
            groups.clear(); groups.addAll(left)
        }
    }
    confirmGroup?.let { (g, gd) ->
        ConfirmDialog("删除这组里的 ${gd.size} 张？", "会从 WebDAV 上直接删除文件，不能恢复。这组保留 ${g.size - gd.size} 张。", "删除 ${gd.size} 张", onDismiss = { confirmGroup = null }) {
            confirmGroup = null
            doDelete(gd) { gone -> val left = g.filter { it.key !in gone }; val idx = groups.indexOf(g); if (idx >= 0) { if (left.size > 1) groups[idx] = left else groups.removeAt(idx) } }
        }
    }
}

package com.hark.shiguang.ui

import com.hark.shiguang.suspendRunCatching
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.togetherWith
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import com.hark.shiguang.App
import com.hark.shiguang.Diag
import com.hark.shiguang.ImageAuth
import com.hark.shiguang.Nav
import com.hark.shiguang.Route
import com.hark.shiguang.Transfers
import com.hark.shiguang.Store
import com.hark.shiguang.cloud.CloudAccounts
import com.hark.shiguang.cloud.CloudEntry
import com.hark.shiguang.cloud.CloudSource
import com.hark.shiguang.cloud.CloudSources
import com.hark.shiguang.data.Album
import com.hark.shiguang.data.FnClient
import com.hark.shiguang.data.NasX
import com.hark.shiguang.data.Photo
import com.hark.shiguang.data.Repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** 1.6.6：App 在前台时用 App 自己画的提示条（[Snack]，跟随主题、在底栏上方、可读屏），后台时仍是系统 Toast。 */
fun toast(ctx: Context, msg: String) { if (Snack.hostActive) Snack.show(msg) else Toast.makeText(ctx.applicationContext, msg, Toast.LENGTH_SHORT).show() }

/** B6: a failed action as one plain Chinese line (FriendlyError); the raw message goes to the diagnostic log. */
fun failToast(ctx: Context, e: Throwable, action: String) {
    com.hark.shiguang.Diag.log("FAIL", "$action: ${e.javaClass.simpleName}: ${e.message}")
    toast(ctx, com.hark.shiguang.FriendlyError.message(e.message, action))
}

/** Bridge between cloud drive entries and the app's Photo model. */
object CloudPhotos {
    private val sources = ConcurrentHashMap<String, CloudSource>()
    private val entries = ConcurrentHashMap<String, CloudEntry>()   // photo.key -> entry
    private val entryOwner = ConcurrentHashMap<String, String>()    // photo.key -> account id (for S22 forget)
    private val urlOwner = ConcurrentHashMap<String, String>()      // url -> account id
    @Volatile private var registered = false

    fun source(accountId: String): CloudSource? {
        sources[accountId]?.let { return it }
        val a = CloudAccounts.get(accountId) ?: return null
        return CloudSources.create(a).also { sources[accountId] = it }
    }
    /**
     * S22: dropping an account also drops its cached entries + url owners, so a re-added account with the
     * same urls never resolves auth through the old account's headers.
     */
    fun forget(accountId: String) {
        sources.remove(accountId)
        entryOwner.entries.filter { it.value == accountId }.map { it.key }.forEach { k -> entries.remove(k); entryOwner.remove(k) }
        urlOwner.entries.removeIf { it.value == accountId }
    }

    /**
     * H13: 「清理缓存」时调用。照片地址表原来只增不减（浏览过的文件夹、删掉的照片都留在内存里）；
     * 这里只保留 [live]（当前图库里还在的照片）和仍存在的账户，其余条目丢掉。
     * 被丢掉的文件夹页重新进入时会重新登记，不影响使用。
     */
    fun trimTo(live: Collection<Photo>) {
        val keys = HashSet<String>(live.size * 2); val urls = HashSet<String>(live.size * 3)
        for (p in live) { keys += p.key; urls += p.thumbS; urls += p.thumbM; urls += p.original; p.video?.let { urls += it }; p.liveVideo?.let { urls += it } }
        val accounts = CloudAccounts.all.map { it.id }.toHashSet()
        sources.keys.retainAll(accounts)
        entries.keys.retainAll(keys)
        entryOwner.keys.retainAll(keys)
        urlOwner.entries.removeIf { it.key !in urls || it.value !in accounts }
        com.hark.shiguang.Diag.log("CACHE", "url tables trimmed: entries=${entries.size} urls=${urlOwner.size}")
    }

    private fun ensureAuth() {
        if (registered) return
        registered = true
        ImageAuth.register { url ->
            val id = urlOwner[url] ?: return@register null
            sources[id]?.headers(url)
        }
    }

    fun entryOf(p: Photo): CloudEntry? = entries[p.key]

    private val fmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)

    /** Turns media entries into Photos; resolves raw urls (bounded concurrency) where no thumbnail exists. */
    suspend fun toPhotos(accountId: String, list: List<CloudEntry>): List<Photo> {
        ensureAuth()
        val src = source(accountId) ?: return emptyList()
        // 优化 5：服务器不支持移动、在「最近删除」里等待删除的文件不显示
        val pending = com.hark.shiguang.DavRecycle.pendingPaths(accountId)
        return toPhotosInner(accountId, if (pending.isEmpty()) list else list.filter { it.path !in pending }, src)
    }

    private suspend fun toPhotosInner(accountId: String, list: List<CloudEntry>, src: CloudSource): List<Photo> = coroutineScope {
        val gate = Semaphore(6)
        fun build(e: CloudEntry, raw: String?): Photo? {
            val thumb = e.thumbUrl ?: raw?.let { com.hark.shiguang.DavThumb.mark(it) } ?: return null
            listOfNotNull(thumb, raw).forEach { urlOwner[it] = accountId }
            val time = if (e.modified > 0) synchronized(fmt) { fmt.format(Date(e.modified)) } else "1970:01:01 00:00:00"
            val p = Photo(
                id = e.id.hashCode(), uuid = e.id, isVideo = e.isVideo, isLive = false, fileName = e.name, time = time,
                width = 0, height = 0, duration = 0, collected = false,
                thumbS = thumb, thumbM = thumb, original = if (e.isImage) (raw ?: thumb) else thumb,
                video = if (e.isVideo) raw else null,
                make = "", model = "", fNumber = "", exposure = "", iso = "", focal = "", size = e.size, geo = "",
                path = e.path, source = accountId, cloudPath = e.path,
            )
            entries[p.key] = e
            entryOwner[p.key] = accountId
            return p
        }
        val media = list.filter { it.isImage || it.isVideo }
        val needRaw = { e: CloudEntry -> e.thumbUrl == null || e.isVideo }
        if (src is com.hark.shiguang.cloud.WebDavSource) {
            // H13: a WebDAV raw url is only string building — no coroutine per item (60 000 items = 60 000 coroutines before)
            // (off the caller's thread: the cold-start index load calls this from the main thread)
            withContext(Dispatchers.Default) { media.mapNotNull { e -> build(e, if (needRaw(e)) suspendRunCatching { src.rawUrl(e) }.getOrNull() else null) } }
        } else {
            // sources whose raw url needs a network call: concurrent, but in chunks instead of one coroutine per item at once
            media.chunked(256).flatMap { chunk ->
                chunk.map { e -> async(Dispatchers.IO) { build(e, if (needRaw(e)) gate.withPermit { suspendRunCatching { src.rawUrl(e) }.getOrNull() } else null) } }.awaitAll()
            }.filterNotNull()
        }
    }
}

/** One place for every action on photos, NAS or cloud. */
object Ops {
    private val app = MainScope()

    fun launch(block: suspend () -> Unit) { app.launch { block() } }

    /**
     * B26: the ONE logout path for 飞牛 — Home's account sheet and Settings used to duplicate it (and
     * drift: one fell back to the WebDAV home, the other to Login). Removes the account, clears
     * per-account state, and lands on Login — or the WebDAV home when DAV accounts remain.
     */
    fun logoutNas(id: String? = null, clearDisk: Boolean = false) {
        val target = id ?: com.hark.shiguang.NasAccounts.current?.id ?: return
        HomeState.forget(target)
        com.hark.shiguang.NasAccounts.remove(target)
        // 全面审查 B5：顺带删掉这个账号在本机的索引、人脸、影视海报、音乐封面
        com.hark.shiguang.Movies.forget("fn:$target"); com.hark.shiguang.Music.forget("fn:$target")
        if (clearDisk) launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { suspendRunCatching { java.io.File(App.ctx.filesDir, "fn/$target").deleteRecursively() } } }
        // 1.7.24：账号移除后首页离线缓存（文件名、地点）也不再留着
        else launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.hark.shiguang.TimelineCache.clear(target) } }
        HomeState.clear()
        if (com.hark.shiguang.NasAccounts.current == null) {
            Store.clear()
            FnClient.token = ""
            if (com.hark.shiguang.Dav.accounts.isNotEmpty()) { HomeState.useSource("dav"); Nav.reset(Route.Home) }
            else Nav.reset(Route.Login)
        } else Nav.reset(Route.Home)
    }

    private fun nas(photos: List<Photo>) = photos.filter { !it.isCloud }
    private fun cloud(photos: List<Photo>) = photos.filter { it.isCloud }

    /**
     * 1.7.49（审计 P1-8）：Android 8 / 9 保存到 Pictures|Movies/一维相册 要 WRITE_EXTERNAL_STORAGE。清单里声明了、但以前
     * 从没在运行时申请过，所以 8 / 9 上下载和「存实况视频」每一项都 EACCES 失败。没有权限时弹系统申请，返回 false。
     */
    fun ensureGalleryWrite(ctx: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 29) return true
        val perm = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true
        val act = ctx.findActivity()
        if (act != null) androidx.core.app.ActivityCompat.requestPermissions(act, arrayOf(perm), REQ_WRITE)
        toast(ctx, "保存到手机相册需要存储权限，允许后请再点一次")
        return false
    }
    private const val REQ_WRITE = 4301
    private tailrec fun Context.findActivity(): android.app.Activity? = when (this) {
        is android.app.Activity -> this
        is android.content.ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    fun download(ctx: Context, photos: List<Photo>) {
        if (photos.isNotEmpty() && !ensureGalleryWrite(ctx)) return
        val c = ctx.applicationContext
        nas(photos).forEach { p ->
            val url = if (p.isVideo) p.video ?: p.original else p.original
            Transfers.download(c, url, p.fileName.ifEmpty { "${p.id}.jpg" }, NasX.streamHeaders(url), p.isVideo)
        }
        cloud(photos).forEach { p ->
            launch {
                suspendRunCatching {
                    val src = CloudPhotos.source(p.source) ?: error("网盘账户已移除")
                    val e = CloudPhotos.entryOf(p) ?: error("文件信息丢失，请刷新后再试")
                    val url = withContext(Dispatchers.IO) { src.rawUrl(e) }
                    Transfers.download(c, url, p.fileName, src.headers(url), p.isVideo)
                }.onFailure { failToast(c, it, "下载失败") }
            }
        }
        // 1.7.29：发现页的「传输」折叠行删了，提示条带「查看」直达传输队列（看进度、重试失败项）
        if (photos.isNotEmpty()) {
            val msg = "已加入传输队列（${photos.size}）"
            if (Snack.hostActive) Snack.show(msg, "查看") { Nav.push(Route.Transfers) } else toast(c, msg)
        }
    }

    fun downloadLiveVideo(ctx: Context, p: Photo) {
        if (!ensureGalleryWrite(ctx)) return
        val c = ctx.applicationContext
        // 1.0.1: every live kind (飞牛 1/2/3, WebDAV MOV pair / Motion Photo) through LiveMotion
        launch { com.hark.shiguang.LiveMotion.save(c, p) }
    }

    /** Fetches files into cache and opens the system share sheet. */
    fun share(ctx: Context, photos: List<Photo>) {
        if (photos.isEmpty()) return
        toast(ctx, "正在准备分享…")
        launch {
            suspendRunCatching {
                // 1.7.49（审计 P1-9）：每次分享独立子目录（不再删掉上一次分享还在被读的文件）、同名加序号、超过 30 张时说明
                val picked = photos.take(com.hark.shiguang.ShareFiles.MAX)
                com.hark.shiguang.ShareFiles.limitNote(photos.size)?.let { toast(ctx, it) }
                val files = withContext(Dispatchers.IO) {
                    val dir = File(File(ctx.cacheDir, "share"), System.currentTimeMillis().toString()).apply { mkdirs() }
                    val names = com.hark.shiguang.ShareFiles.names(picked.map { it.fileName }) { i -> "${picked[i].id}" }
                    picked.mapIndexed { i, p -> fetchTo(p, File(dir, names[i])) }
                }
                val uris = ArrayList(files.map { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) })
                val mime = if (picked.all { it.isVideo }) "video/*" else if (picked.none { it.isVideo }) "image/*" else "*/*"
                val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                i.type = mime; i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(Intent.createChooser(i, "分享").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { Diag.e("SHARE", it); failToast(ctx, it, "分享失败") }
        }
    }

    /**
     * F9（1.7.26）大图「⋯ → 复制」：把这张照片的屏幕清晰度版本（大图页正在显示的中图，多半已在缓存里，不用再下原图）
     * 存成 JPEG 放进剪贴板（content:// 地址，系统会授权给粘贴的 App）。Android 13+ 系统会自己弹出剪贴板预览，
     * 所以只在 12 及以下给一句「已复制」。视频不支持（按钮不显示）。
     */
    fun copyImage(ctx: Context, p: Photo) {
        if (p.isVideo) return
        launch {
            suspendRunCatching {
                val f = withContext(Dispatchers.IO) {
                    val req = coil.request.ImageRequest.Builder(ctx).data(p.thumbM.ifEmpty { p.original }).allowHardware(false)
                        // 1.7.30：没有中图时会退到原图——几十兆像素的原图整张解码进内存会 OOM，限制到 2560 像素（够聊天里看）
                        .size(2560).build()
                    val r = coil.Coil.imageLoader(ctx).execute(req)
                    // 1.7.49（审计 P2-10）：GIF / 动图时 Coil 给的是 AnimatedImageDrawable 而不是 BitmapDrawable，以前报「图片还没加载出来」。
                    // 其它 Drawable 画成位图（取第一帧）。
                    val d = (r as? coil.request.SuccessResult)?.drawable ?: error("图片还没加载出来")
                    val bmp = (d as? android.graphics.drawable.BitmapDrawable)?.bitmap
                        ?: d.takeIf { it.intrinsicWidth > 0 && it.intrinsicHeight > 0 }?.toBitmap(config = android.graphics.Bitmap.Config.ARGB_8888)
                        ?: error("图片还没加载出来")
                    val dir = File(ctx.cacheDir, "clip").apply { deleteRecursively(); mkdirs() }
                    val base = p.fileName.substringBeforeLast('.').ifEmpty { "${p.id}" }.replace('/', '_')
                    File(dir, "$base.jpg").also { out -> out.outputStream().use { o -> bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, o) } }
                }
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newUri(ctx.contentResolver, p.fileName.ifEmpty { "照片" }, uri))
                if (android.os.Build.VERSION.SDK_INT < 33) toast(ctx, "已复制图片，可以到聊天里粘贴")
            }.onFailure { Diag.e("COPY", it); failToast(ctx, it, "复制失败") }
        }
    }

    private suspend fun fetchTo(p: Photo, f: File): File {
        val (url, headers) = if (p.isCloud) {
            val src = CloudPhotos.source(p.source) ?: error("网盘账户已移除")
            val e = CloudPhotos.entryOf(p) ?: error("文件信息丢失")
            val u = src.rawUrl(e); u to src.headers(u)
        } else {
            val u = if (p.isVideo) p.video ?: p.original else p.original
            u to NasX.streamHeaders(u)
        }
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        FnClient.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("下载失败（HTTP ${r.code}）")
            val body = r.body ?: error("下载失败（空响应）")
            f.outputStream().use { o -> body.byteStream().copyTo(o) }
        }
        return f
    }

    /** NAS: to recycle bin. Cloud: deleted on the drive. */
    /**
     * Deletes on the server, then drops the items from every local cache so they do not come back
     * from the index before the next re-scan. 飞牛: into its recycle bin (or for good when the user chose so).
     */
    suspend fun delete(photos: List<Photo>) {
        val n = nas(photos)
        if (n.isNotEmpty()) {
            NasX.delete(n.map { it.id })
            if (Store.getStr("nas.deleteForever") == "1") suspendRunCatching { NasX.recycleDeleteForever(n.map { it.id }) }
            val gone = n.map { it.id }.toSet()
            suspendRunCatching { HomeState.timeline.photos.removeAll { it.id in gone && !it.isCloud } }
            HomeState.dirty = true
        }
        val c = cloud(photos)
        val failed = ArrayList<String>()
        c.groupBy { it.source }.forEach { (acc, ps) ->
            val src = CloudPhotos.source(acc) ?: error("网盘账户已移除")
            val ok = ArrayList<String>()
            ps.forEach { p ->
                val e = CloudPhotos.entryOf(p) ?: com.hark.shiguang.cloud.CloudEntry(p.fileName, p.cloudPath, false, p.size, 0, null, !p.isVideo, p.isVideo)
                // 优化 5：WebDAV 删除先进 App 内回收站（最近删除，30 天）；关掉开关时照旧直接删除
                suspendRunCatching { if (src is com.hark.shiguang.cloud.WebDavSource && com.hark.shiguang.DavRecycle.enabled) com.hark.shiguang.DavRecycle.trash(acc, src, e) else src.delete(e) }
                    .onSuccess { ok.add(p.cloudPath) }.onFailure { com.hark.shiguang.Diag.log("FAIL", "delete ${p.fileName}: ${it.message}"); failed.add(com.hark.shiguang.FriendlyError.reason(it.message) ?: p.fileName) }
            }
            if (ok.isNotEmpty()) com.hark.shiguang.Dav.lib(acc).removeLocal(ok)
        }
        if (failed.isNotEmpty()) error("有 ${failed.size} 项没删掉：${failed.first()}")
    }

    suspend fun addToAlbum(album: Album, photos: List<Photo>) {
        val n = nas(photos)
        if (n.isEmpty()) error("网盘照片不能加入 NAS 相册")
        NasX.addToAlbum(album.id, n.map { it.id }, album.name)
        HomeState.albums = null
    }

    suspend fun collect(photos: List<Photo>, on: Boolean) {
        val n = nas(photos)
        NasX.collect(n.map { it.id }, on)
        n.forEach { it.collected = on }
    }

    fun openSimilar(p: Photo) {
        Nav.push(Route.Collection("相似照片", p.fileName, PhotoSource(grouped = false) { o, _ ->
            if (o > 0) emptyList<Photo>() to false else NasX.similarSearch(p.id) to false
        }))
    }
}

fun openAlbum(a: Album) {
    Nav.push(Route.Collection(a.name, a.range, PhotoSource(pageSize = 100, grouped = false) { o, l -> Repo.albumPhotos(a.id, o, l) }, AlbumRef(a.id.toString(), null)))
}

/** An album being viewed: a NAS album (id) or a WebDAV virtual album (davAccount != null). */
data class AlbumRef(val id: String, val davAccount: String?)

object AlbumCtx { var current by mutableStateOf<AlbumRef?>(null) }

fun openDavAlbum(lib: com.hark.shiguang.DavLib, a: com.hark.shiguang.VAlbum) {
    Nav.push(Route.Collection(a.name, "WebDAV 相册", PhotoSource(pageSize = 100000, grouped = true) { o, _ ->
        if (o > 0) emptyList<Photo>() to false else lib.photosOf(lib.albums?.firstOrNull { it.id == a.id } ?: a) to false
    }, AlbumRef(a.id, lib.accountId)))
}

/** Album writes, NAS (via NasX) or WebDAV manifest. */
object AlbumOps {
    suspend fun rename(a: AlbumRef, name: String) {
        if (a.davAccount != null) com.hark.shiguang.Dav.lib(a.davAccount).renameAlbum(a.id, name) else { NasX.renameAlbum(a.id.toInt(), name); HomeState.albums = null }
    }
    suspend fun delete(a: AlbumRef) {
        if (a.davAccount != null) com.hark.shiguang.Dav.lib(a.davAccount).deleteAlbum(a.id) else { NasX.deleteAlbum(a.id.toInt()); HomeState.albums = null }
    }
    suspend fun setCover(a: AlbumRef, p: Photo) {
        if (a.davAccount != null) com.hark.shiguang.Dav.lib(a.davAccount).setCover(a.id, p.cloudPath) else { NasX.setAlbumCover(a.id.toInt(), p.id); HomeState.albums = null }
    }
    suspend fun remove(a: AlbumRef, l: List<Photo>) {
        if (a.davAccount != null) com.hark.shiguang.Dav.lib(a.davAccount).removeFrom(a.id, l.map { it.cloudPath }) else { NasX.removeFromAlbum(a.id.toInt(), l.filter { !it.isCloud }.map { it.id }); HomeState.albums = null }
    }
}

/** Pick (or create) a WebDAV virtual album of the current WebDAV account. */
@Composable
fun DavAlbumPicker(lib: com.hark.shiguang.DavLib, onDismiss: () -> Unit, onPick: (com.hark.shiguang.VAlbum) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (lib.albums == null) lib.refreshAlbums() }
    AppAlertDialog(onDismissRequest = onDismiss, containerColor = C.Surface, title = { Text("加入 WebDAV 相册", color = C.Text) }, text = {
        LazyColumn(Modifier.heightIn(max = 380.dp)) {
            item { Text("＋ 新建相册", color = C.Accent, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 12.dp)) }
            items(lib.albums.orEmpty(), key = { it.id }) { a ->
                Text("${a.name}（${a.items.size}）", color = C.Text, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { onPick(a) }.padding(vertical = 12.dp))
            }
        }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.Sub) } })
    if (creating) CreateAlbumDialog(onDismiss = { creating = false }, create = { name -> lib.createAlbum(name) }, onPick = onPick)
}

/** 1.7.41：飞牛人物进人物详情页（大头像 + 命名 / 置顶 / 合并 / 移出 / 封面），不再是普通合集页。 */
fun openPerson(p: com.hark.shiguang.data.Person) {
    Nav.push(Route.X(ExtScreen.FnPerson(p.id)))
}

/**
 * 全面审查 B5：移除来源（WebDAV 账户 / 退出飞牛）时可以顺带删掉本机为它存的索引、人脸、影视海报、音乐封面和歌词。
 * [dir] 是这个来源在 filesDir 下的目录；默认勾选。
 */
@Composable
fun RemoveSourceDialog(title: String, msg: String, okText: String, dir: java.io.File, onDismiss: () -> Unit, onOk: (clearDisk: Boolean) -> Unit) {
    var clear by remember { mutableStateOf(true) }
    val size by produceState(-1L, dir) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { suspendRunCatching { dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L) } }
    AppAlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Surface,
        title = { Text(title, color = C.Text) },
        text = { Column {
            if (msg.isNotEmpty()) Text(msg, color = C.Sub)
            Row(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { clear = !clear }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = clear, onCheckedChange = { clear = it })
                Text("同时删除本机缓存的索引、海报和封面" + when { size < 0 -> "（正在计算…）"; size == 0L -> ""; else -> "（约 ${android.text.format.Formatter.formatShortFileSize(App.ctx, size)}）" },
                    color = C.Text, fontSize = 14.sp)
            }
        } },
        confirmButton = { TextButton(onClick = { onOk(clear) }) { Text(okText, color = C.Danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.Sub) } },
    )
}

@Composable
fun ConfirmDialog(title: String, msg: String, okText: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AppAlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Surface,
        title = { Text(title, color = C.Text) },
        text = { if (msg.isNotEmpty()) Text(msg, color = C.Sub) },
        confirmButton = { TextButton(onClick = onOk) { Text(okText, color = C.Danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.Sub) } },
    )
}

@Composable
fun InputDialog(title: String, initial: String, hint: String, okText: String = "确定", onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AppAlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Surface,
        title = { Text(title, color = C.Text) },
        text = {
            // 1.7.9：v2 玻璃输入框（浮层内样式），按键盘「完成」直接确定
            Field(null, v, { v = it }, null, hint, ime = androidx.compose.ui.text.input.ImeAction.Go, onGo = { if (v.isNotBlank()) onOk(v.trim()) }, onGlass = true)
        },
        confirmButton = { TextButton(onClick = { if (v.isNotBlank()) onOk(v.trim()) }) { Text(okText, color = C.Accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.Sub) } },
    )
}

/**
 * The one action-list dialog (was Home GroupActions + the Settings sync chooser): a title, an optional
 * subtitle, and a vertical list of text actions. Anything with inputs / sliders / forms keeps its own
 * AlertDialog (DavDialog, free-model / provider pickers, face settings).
 */
@Composable
fun ActionListDialog(title: String, sub: String = "", onDismiss: () -> Unit, actions: List<Pair<String, () -> Unit>>) {
    AppAlertDialog(onDismissRequest = onDismiss, containerColor = C.Surface, title = {
        Column {
            Text(title, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (sub.isNotEmpty()) Text(sub, color = C.Sub, fontSize = 13.sp)
        }
    }, text = {
        Column {
            actions.forEach { (label, act) ->
                Text(label, color = C.Text, fontSize = 16.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { act() }.padding(vertical = 14.dp, horizontal = 4.dp))
            }
        }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.Sub) } })
}

/**
 * The one picker dialog (was PersonPicker + GroupPicker): a scrollable list of [items] with a caller-drawn
 * [row] each. The row decides its own visuals; picking just calls [onPick] — navigation stays with the caller.
 */
@Composable
fun <T> PickDialog(title: String, items: List<T>, key: (T) -> Any, emptyText: String, dismissText: String = "取消",
                   onDismiss: () -> Unit, onPick: (T) -> Unit, row: @Composable (T) -> Unit) {
    AppAlertDialog(onDismissRequest = onDismiss, containerColor = C.Surface, title = { Text(title, color = C.Text, fontSize = 17.sp) }, text = {
        if (items.isEmpty()) Text(emptyText, color = C.Sub)
        else LazyColumn(Modifier.heightIn(max = 440.dp)) {
            items(items, key = { key(it) }) { item ->
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(item) }) { row(item) }
            }
        }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text(dismissText, color = C.Sub) } })
}

/**
 * The shared “新建相册” step of both album pickers: one InputDialog + one create call + one toast on failure.
 * The backends stay separate (NAS NasX vs WebDAV manifest) — only the dialog + error handling is shared,
 * so a photo can never land in the wrong kind of album.
 */
@Composable
fun <T> CreateAlbumDialog(onDismiss: () -> Unit, create: suspend (String) -> T, onPick: (T) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    InputDialog("新建相册", "", "相册名称", "创建", onDismiss = onDismiss) { name ->
        onDismiss()
        Ops.launch { suspendRunCatching { create(name) }.onSuccess { onPick(it) }.onFailure { failToast(ctx, it, "创建失败") } }
    }
}

/** Pick an existing NAS album or create a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumPicker(onDismiss: () -> Unit, onPick: (Album) -> Unit) {
    // 1.7.44：共用 FnAlbums 加载器（以前失败只会一直转圈）。打开面板时强制拉一次最新列表，先显示缓存
    val albums = HomeState.albums
    var creating by remember { mutableStateOf(false) }
    FnAlbums.Ensure("加入相册")
    LaunchedEffect(Unit) { FnAlbums.request("加入相册", force = true) }
    AppBottomSheet(onDismissRequest = onDismiss, containerColor = C.Surface) {
        Text("加入相册", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp), contentPadding = PaddingValues(bottom = 30.dp)) {
            item {
                Row(Modifier.fillMaxWidth().clickable { creating = true }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(C.Surface2), contentAlignment = Alignment.Center) { Icon(KI.plus(), null, tint = C.Accent) }
                    Spacer(Modifier.width(14.dp)); Text("新建相册", color = C.Text, fontSize = 15.sp)
                }
            }
            val l = albums
            val err = FnAlbums.error
            if (l == null && err != null) item {
                PeopleNote("$err 也可以先新建相册。", "重试", danger = true) { FnAlbums.request("加入相册·重试", force = true) }
            }
            else if (l == null) item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { AppSpinner(color = C.Accent, modifier = Modifier.size(24.dp)) } }
            else items(l, key = { it.id }) { a ->
                Row(Modifier.fillMaxWidth().clickable { onPick(a) }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(C.Surface2), contentAlignment = Alignment.Center) {
                        if (a.poster != null) NetImage(a.poster, Modifier.fillMaxSize()) else Icon(KI.album(), null, tint = C.Sub)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column { Text(a.name, color = C.Text, fontSize = 15.sp); Text("${a.photos + a.videos} 项", color = C.Sub, fontSize = 12.sp) }
                }
            }
        }
    }
    if (creating) CreateAlbumDialog(onDismiss = { creating = false },
        create = { name -> NasX.createAlbum(name).let { id -> Album(id, name, 0, 0, null, "") } }, onPick = onPick)
}

/** Bottom bar shown while multi-selecting: favourite / download / add to album / delete. */
@Composable
fun SelectionBar(modifier: Modifier = Modifier, onChanged: () -> Unit = {}) {
    // 审查 4 / 5：多选时第一次返回只取消选择（首页不再直接退出 App，二级页也不会把选择带回上一页）
    androidx.activity.compose.BackHandler(enabled = Selection.active) { Selection.clear() }
    // 1.6.2：多选栏从底部滑上来、退出更快（DESIGN §7 进入 / 退出）；数量用等宽数字，变化时上下滚动
    androidx.compose.animation.AnimatedVisibility(Selection.active, modifier = modifier,
        enter = androidx.compose.animation.slideInVertically(Motion.enter()) { it } + androidx.compose.animation.fadeIn(Motion.enter()),
        exit = androidx.compose.animation.slideOutVertically(Motion.exit()) { it } + androidx.compose.animation.fadeOut(Motion.exit())) {
        SelectionBarContent(onChanged)
    }
}

/** 删除进行中不让再点一次删除（重复删除会报错）。 */
private var deleteBusy = false

@Composable
private fun SelectionBarContent(onChanged: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var albumPick by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val sel = Selection.list
    val anyNas = sel.any { !it.isCloud }
    val allCloud = sel.isNotEmpty() && sel.all { it.isCloud }
    val inAlbum = AlbumCtx.current
    var davPick by remember { mutableStateOf<String?>(null) } // 打开时记下网盘来源，期间选择被清空也不会闪退
    // 退出动画期间选择已经清空：数量停在最后一个非零值，不闪成 0
    var shownCount by remember { mutableIntStateOf(sel.size) }
    if (sel.isNotEmpty()) shownCount = sel.size
    // 1.7.0 v2：多选栏 = 悬浮的玻璃面板（和底栏同样离底、左右 14dp，圆角 32），不再是贴底的整条
    val selShape = androidx.compose.foundation.shape.RoundedCornerShape(Radius.sheet)
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 10.dp)
        .glass(selShape, null, tint = C.Surface, shadow = 18.dp).clip(selShape).padding(vertical = Space.xs)) {
        Row(Modifier.fillMaxWidth().padding(start = Space.l, end = Space.xs, top = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                Text("已选 ", color = C.Text, style = MaterialTheme.typography.titleMedium)
                androidx.compose.animation.AnimatedContent(shownCount, transitionSpec = {
                    val up = targetState > initialState
                    (androidx.compose.animation.slideInVertically(Motion.enter()) { if (up) it / 2 else -it / 2 } + androidx.compose.animation.fadeIn(Motion.enter()))
                        .togetherWith(androidx.compose.animation.slideOutVertically(Motion.exit()) { if (up) -it / 2 else it / 2 } + androidx.compose.animation.fadeOut(Motion.exit()))
                }, label = "selCount") { n ->
                    Text("$n", color = C.Accent, style = MaterialTheme.typography.titleMedium.copy(fontFamily = C.P.display, fontWeight = FontWeight.SemiBold, fontFeatureSettings = Type.TNUM))
                }
                Text(" 项", color = C.Text, style = MaterialTheme.typography.titleMedium)
            }
            // U5（1.7.27）全选本页：页面登记了网格时出现；全部选中后变「全不选」。按日期全选仍在每天的标题旁
            val page = Selection.page
            if (page != null) {
                val allOn = remember(sel.size, page) { page().let { all -> all.isNotEmpty() && all.all { Selection.has(it) } } }
                TextButton(onClick = { Selection.selectAll(!allOn) }) {
                    Text(if (allOn) "全不选" else "全选", color = C.Accent, style = MaterialTheme.typography.labelLarge)
                }
            }
            TextButton(onClick = { Selection.clear() }) { Text("取消", color = C.Sub, style = MaterialTheme.typography.labelLarge) }
        }
        // 1.7.28：多选栏升起时，操作按钮从左到右错开上浮淡入（前 6 个；每次进入多选播一次，移除动画时直接显示）
        var k = 0
        Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = Space.xs).padding(bottom = Space.s), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (anyNas) SelAction(k++, KI.heart(), "收藏") {
                val l = Selection.list
                Ops.launch { suspendRunCatching { Ops.collect(l, true) }.onSuccess { toast(ctx, "已收藏 ${l.size} 项"); Selection.finish(l) }.onFailure { failToast(ctx, it, "收藏失败") } }
            }
            SelAction(k++, KI.download(), "下载") { Ops.download(ctx, Selection.list); Selection.clear() }
            SelAction(k++, KI.share(), "分享") { Ops.share(ctx, Selection.list) }
            if (anyNas) SelAction(k++, KI.album(), "加入相册") { albumPick = true }
            if (allCloud) SelAction(k++, KI.album(), "加入相册") { davPick = sel.first().source }
            if (inAlbum != null) {
                if (sel.size == 1) SelAction(k++, KI.photos(), "设为封面") {
                    val p = sel.first()
                    Ops.launch { suspendRunCatching { AlbumOps.setCover(inAlbum, p) }.onSuccess { toast(ctx, "已设为封面"); Selection.clear() }.onFailure { failToast(ctx, it, "设置封面失败") } }
                }
                SelAction(k++, KI.minusCircle(), "移出相册") {
                    val l = Selection.list
                    Ops.launch { suspendRunCatching { AlbumOps.remove(inAlbum, l) }.onSuccess { toast(ctx, "已移出 ${l.size} 项"); Selection.finish(l); onChanged() }.onFailure { failToast(ctx, it, "移出失败") } }
                }
            }
            SelExtra.actions.forEach { a -> SelAction(k++, a.icon, a.label, if (a.danger) C.Danger else C.Text) { a.run(Selection.list) } }
            if (SelExtra.actions.none { it.label.contains("隐藏") }) SelAction(k++, KI.eye(), "隐藏") {
                val l = Selection.list
                com.hark.shiguang.Hidden.hide(l, true); toast(ctx, "已隐藏 ${l.size} 项，可在「相册 · 隐藏相册」查看"); Selection.clear(); onChanged()
            }
            SelAction(k++, KI.trash(), "删除", C.Danger) { confirm = true }
        }
    }
    if (albumPick) AlbumPicker(onDismiss = { albumPick = false }) { a ->
        albumPick = false
        val l = Selection.list
        Ops.launch { suspendRunCatching { Ops.addToAlbum(a, l) }.onSuccess { toast(ctx, "已加入「${a.name}」"); Selection.finish(l) }.onFailure { failToast(ctx, it, "加入相册失败") } }
    }
    davPick?.let { src ->
        val lib = com.hark.shiguang.Dav.lib(src)
        DavAlbumPicker(lib, onDismiss = { davPick = null }) { a ->
            davPick = null
            val l = Selection.list
            Ops.launch { suspendRunCatching { lib.addTo(a.id, l.map { it.cloudPath }) }.onSuccess { toast(ctx, "已加入「${a.name}」"); Selection.finish(l) }.onFailure { failToast(ctx, it, "加入相册失败") } }
        }
    }
    if (confirm) {
        val cloudN = sel.count { it.isCloud }
        ConfirmDialog("删除 ${sel.size} 项？", if (cloudN > 0 && !com.hark.shiguang.DavRecycle.enabled) "其中 $cloudN 项网盘文件会被直接删除，NAS 照片移到回收站。" else "会移到「最近删除」（回收站），30 天内可以恢复。", "删除",
            onDismiss = { confirm = false }) {
            confirm = false
            if (deleteBusy) return@ConfirmDialog
            deleteBusy = true
            val l = Selection.list
            // 部分删除失败时，已删掉的那些也要从列表里消失：以前失败只弹提示，不刷新，已删的照片还留在网格和选择里
            Ops.launch { suspendRunCatching { Ops.delete(l) }.onSuccess { toast(ctx, "已删除 ${l.size} 项"); Selection.finish(l); onChanged() }.onFailure { failToast(ctx, it, "删除失败"); Selection.finish(l); onChanged() }; deleteBusy = false }
        }
    }
}

@Composable
private fun SelAction(index: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: androidx.compose.ui.graphics.Color = C.Text, onClick: () -> Unit) {
    // 1.6.2：图标 24dp + 标签 labelMedium；整块 ≥ 56dp 宽、按下缩 0.94（底栏项同款），读屏是「按钮：标签」
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.enterRise(index).widthIn(min = 56.dp).pressScale(0.94f).clip(RoundedCornerShape(Radius.m))
        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = Space.m, vertical = Space.s)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, color = if (tint == C.Text) C.Sub else tint, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = Space.xs))
    }
}

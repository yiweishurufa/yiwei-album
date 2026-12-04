package com.hark.shiguang

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hark.shiguang.data.FnClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

enum class TState { QUEUED, RUNNING, DONE, FAILED }

class TransferTask(val id: Long, val name: String, val upload: Boolean, val target: String) {
    var progress by mutableFloatStateOf(0f)
    var state by mutableStateOf(TState.QUEUED)
    var error by mutableStateOf<String?>(null)
    internal var retry: (() -> Unit)? = null
}

/** One queue for every upload and download, NAS or cloud. */
object Transfers {
    val tasks = mutableStateListOf<TransferTask>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(3)
    private var seq = 0L
    val active: Int get() = tasks.count { it.state == TState.QUEUED || it.state == TState.RUNNING }

    fun clearFinished() { tasks.removeAll { it.state == TState.DONE } }

    /** Generic job: [work] reports progress 0..1. */
    fun enqueue(name: String, upload: Boolean, target: String, work: suspend (progress: (Float) -> Unit) -> Unit): TransferTask {
        val t = TransferTask(++seq, name, upload, target)
        fun run() {
            t.state = TState.QUEUED; t.error = null; t.progress = 0f
            scope.launch {
                gate.withPermit {
                    t.state = TState.RUNNING
                    suspendRunCatching { work { p -> t.progress = p.coerceIn(0f, 1f) } }
                        .onSuccess { t.progress = 1f; t.state = TState.DONE }
                        .onFailure { e -> t.state = TState.FAILED; t.error = FriendlyError.message(e.message, "传输失败"); Diag.e("XFER", e) }
                }
            }
        }
        t.retry = { run() }
        tasks.add(0, t); run(); return t
    }

    fun retry(t: TransferTask) { t.retry?.invoke() }

    /** Download [url] (with [headers]) into the phone gallery: Pictures/一维相册 or Movies/一维相册. */
    fun download(c: Context, url: String, fileName: String, headers: Map<String, String>, video: Boolean): TransferTask =
        enqueue(fileName, false, "手机相册") { progress ->
            val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
            FnClient.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw Exception("下载失败（HTTP ${r.code}）")
                val body = r.body ?: throw Exception("空响应")
                val total = body.contentLength()
                val g = openGalleryOutput(c, fileName, video, r.header("Content-Type"))
                g.writeOrDiscard {
                    g.out.use { o ->
                        val buf = ByteArray(64 * 1024); var done = 0L
                        body.byteStream().use { ins ->
                            while (true) {
                                val n = ins.read(buf); if (n < 0) break
                                o.write(buf, 0, n); done += n
                                if (total > 0) progress(done.toFloat() / total)
                            }
                        }
                    }
                }
            }
        }

    /** 1.0.1: copies a local file (extracted live video, 回忆短片) into Pictures|Movies/一维相册. */
    fun saveFile(c: Context, f: File, name: String, video: Boolean): TransferTask =
        enqueue(name, false, "手机相册") { progress ->
            val g = openGalleryOutput(c, name, video, null)
            g.writeOrDiscard { g.out.use { o -> f.inputStream().use { it.copyTo(o) } } }
            progress(1f)
        }

    /** 「a.jpg」已存在时依次试「a (1).jpg」「a (2).jpg」…（单测）。 */
    internal fun uniqueName(name: String, exists: (String) -> Boolean): String {
        if (!exists(name)) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1..9999) { val n = "$base ($i)$ext"; if (!exists(n)) return n }
        return "$base (${System.currentTimeMillis()})$ext"
    }

    private fun mimeOf(name: String, video: Boolean, header: String?): String {
        if (!header.isNullOrBlank() && !header.startsWith("application/octet")) return header.substringBefore(";")
        val ext = name.substringAfterLast('.', "").lowercase()
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: if (video) "video/mp4" else "image/jpeg"
    }

    /**
     * 写到手机相册的一个文件：[finish] 写完后调用（Android 10+ 去掉 IS_PENDING / 旧版扫描）；[discard] 失败时调用。
     * 1.7.49（审计 P2-23）：以前下载失败 / 中途取消时 IS_PENDING=1 的半截条目留在 MediaStore，重试又插一条
     * （系统按「name (1)」改名）；旧版留下半截文件。现在失败就删掉。
     */
    internal class GalleryOut(val out: OutputStream, val finish: () -> Unit, val discard: () -> Unit) {
        suspend fun writeOrDiscard(block: suspend () -> Unit) {
            try { block(); finish() } catch (t: Throwable) {
                runCatching { out.close() }; runCatching { discard() }   // 同步
                throw t
            }
        }
    }

    private fun openGalleryOutput(c: Context, name: String, video: Boolean, ct: String?): GalleryOut {
        val mime = mimeOf(name, video, ct)
        val isVideo = video || mime.startsWith("video")
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/一维相册")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val coll: Uri = if (isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = c.contentResolver.insert(coll, cv) ?: throw Exception("无法写入相册")
            val os = try { c.contentResolver.openOutputStream(uri) ?: throw Exception("无法写入相册") }
                catch (t: Throwable) { runCatching { c.contentResolver.delete(uri, null, null) }; throw t }
            return GalleryOut(os, {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                c.contentResolver.update(uri, done, null, null)
            }, { c.contentResolver.delete(uri, null, null); Diag.log("XFER", "discarded unfinished gallery item $name") })
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES), "一维相册").apply { mkdirs() }
            // 1.7.49（审计 P1-8）：两张都叫 IMG_0001.JPG（不同文件夹 / 不同相机）时，以前后下的覆盖先下的。同名时加 (1)、(2)…
            val f = File(dir, uniqueName(name) { File(dir, it).exists() })
            return GalleryOut(FileOutputStream(f), { android.media.MediaScannerConnection.scanFile(c, arrayOf(f.absolutePath), arrayOf(mime), null) }, { f.delete() })
        }
    }
}

/** Phone media picked by the user or found by backup, ready to upload. */
data class LocalMedia(val uri: Uri, val name: String, val size: Long, val mime: String, val taken: Long)

object LocalMediaReader {
    suspend fun describe(c: Context, uri: Uri): LocalMedia = withContext(Dispatchers.IO) {
        var name = uri.lastPathSegment ?: "file"; var size = -1L
        suspendRunCatching {
            c.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) { name = cur.getString(0) ?: name; size = cur.getLong(1) }
            }
        }
        LocalMedia(uri, name, size, c.contentResolver.getType(uri) ?: "application/octet-stream", System.currentTimeMillis())
    }

    /** Images and videos added to the phone after [since] (epoch seconds). */
    fun newSince(c: Context, since: Long): List<LocalMedia> {
        val out = ArrayList<LocalMedia>()
        val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATE_ADDED)
        listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).forEach { coll ->
            runCatching {
                c.contentResolver.query(coll, proj, "${MediaStore.MediaColumns.DATE_ADDED} > ?", arrayOf(since.toString()), "${MediaStore.MediaColumns.DATE_ADDED} ASC")?.use { cur ->
                    while (cur.moveToNext()) {
                        val id = cur.getLong(0)
                        out += LocalMedia(android.content.ContentUris.withAppendedId(coll, id), cur.getString(1) ?: "$id", cur.getLong(2), cur.getString(3) ?: "", cur.getLong(4))
                    }
                }
            }
        }
        return out.sortedBy { it.taken }
    }

    /**
     * 1.7.44：重新读出备份待传清单里的照片（[BackupLedger]）。手机里已经删掉 / 读不到的不返回，调用方据此把它们移出清单。
     */
    fun byLedger(c: Context, entries: List<BackupLedger.Entry>): List<LocalMedia> {
        // 1.7.49（审计 P1-4）：以前每个条目一次 query（「把已有照片也备份」后几千次）。现在按集合分批 _ID IN (…) 查，
        // 认不出编号的 uri 仍逐条查。
        val (batches, single) = ledgerBatches(entries.map { it.uri })
        val byUri = entries.associateBy { it.uri }
        val out = ArrayList<LocalMedia>(entries.size)
        val bproj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.MIME_TYPE)
        batches.forEach { (coll, ids) ->
            ids.chunked(BATCH).forEach { chunk ->
                val ok = runCatching {
                    val base = Uri.parse(coll)
                    c.contentResolver.query(base, bproj, "${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",") { "?" }})", chunk.map { it.toString() }.toTypedArray(), null)?.use { cur ->
                        while (cur.moveToNext()) {
                            val id = cur.getLong(0); val key = "$coll/$id"
                            val e = byUri[key] ?: continue
                            val uri = Uri.parse(key)
                            out += LocalMedia(uri, cur.getString(1) ?: "$id", cur.getLong(2), cur.getString(3) ?: "", e.taken)
                        }
                    } != null
                }.getOrDefault(false)
                if (!ok) out += byLedgerOneByOne(c, chunk.mapNotNull { byUri["$coll/$it"] })
            }
        }
        out += byLedgerOneByOne(c, single.mapNotNull { byUri[it] })
        return out
    }

    private const val BATCH = 400

    /** 把 content://…/<集合>/<id> 按集合分组（单测）。返回 (集合 → id 列表, 认不出编号的 uri)。 */
    internal fun ledgerBatches(uris: List<String>): Pair<Map<String, List<Long>>, List<String>> {
        val m = LinkedHashMap<String, MutableList<Long>>(); val single = ArrayList<String>()
        for (u in uris) {
            val i = u.lastIndexOf('/')
            val id = if (i > 0 && u.startsWith("content://")) u.substring(i + 1).toLongOrNull() else null
            if (id == null) single += u else m.getOrPut(u.substring(0, i)) { ArrayList() }.add(id)
        }
        return m to single
    }

    private fun byLedgerOneByOne(c: Context, entries: List<BackupLedger.Entry>): List<LocalMedia> {
        val proj = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.MIME_TYPE)
        return entries.mapNotNull { e ->
            runCatching {
                val uri = Uri.parse(e.uri)
                c.contentResolver.query(uri, proj, null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) LocalMedia(uri, cur.getString(0) ?: (uri.lastPathSegment ?: "file"), cur.getLong(1), cur.getString(2) ?: "", e.taken) else null
                }
            }.getOrNull()
        }
    }
}

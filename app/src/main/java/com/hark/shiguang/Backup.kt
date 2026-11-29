package com.hark.shiguang

import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.Context
import com.hark.shiguang.data.FnClient
import com.hark.shiguang.data.NasX
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Periodic phone-gallery backup through JobScheduler (no WorkManager dependency). */
object BackupScheduler {
    private const val JOB_ID = 7301

    /**
     * Backup and the library run go through [BgWork] (WorkManager); the old 1.0.x JobScheduler job is always cancelled.
     * 1.7.29：「系统定时后台整理」开关已删除，行为固定为原默认值（开）。[BackupJob] 仍留在 manifest 里，
     * 让旧版本排下、还没被取消的任务能找到它的服务。
     */
    fun schedule(c: Context) {
        c.getSystemService(JobScheduler::class.java)?.let { js -> runCatching { js.cancel(JOB_ID) } }
        BgWork.schedule(c)
    }

    fun cancel(c: Context) {
        c.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        runCatching { androidx.work.WorkManager.getInstance(c.applicationContext).cancelUniqueWork(BgWork.BACKUP) }
    }
}

object BackupRunner {
    private val lock = Mutex()
    var lastResult: String = ""

    /** B23: enqueued (viaQueue — still in the transfer queue) vs actually uploaded are reported separately. */
    data class Result(val enqueued: Int, val completed: Int, val failures: List<String>)

    private fun ensureClient() {
        if (FnClient.baseUrl.isEmpty() && Store.url.isNotEmpty()) {
            FnClient.setCredentials(Store.url, Store.user, Store.pass); FnClient.token = Store.token
        }
    }

    /**
     * Uploads everything added since the last backup. [viaQueue] shows each file in the transfer queue.
     * B23: viaQueue used to count an enqueue as "done" at once — now the result separates enqueued from
     * completed, lists failures, and [lastResult] never claims success when something failed.
     */
    suspend fun run(c: Context, viaQueue: Boolean): Result = lock.withLock {
        ensureClient()
        if (FnClient.baseUrl.isEmpty()) { lastResult = "未连接飞牛"; return Result(0, 0, listOf("未连接飞牛")) }
        // 1.7.44（审计 P0-3）：失败的照片留在待传清单里下次补传，游标只越过已经记进清单的照片（见 BackupLedger）
        val dir = c.filesDir
        val since = Store.backupSince
        val pendingEntries = BackupLedger.pending(dir)
        val retry = LocalMediaReader.byLedger(c, pendingEntries)
        val gone = pendingEntries.map { it.uri }.toSet() - retry.map { it.uri.toString() }.toSet()
        if (gone.isNotEmpty()) { BackupLedger.remove(dir, gone); Diag.log("BACKUP", "pending gone from phone: ${gone.size}") }
        val fresh = LocalMediaReader.newSince(c, since)
        val (order, cursor) = BackupLedger.plan(since,
            retry.map { BackupLedger.Entry(it.uri.toString(), it.taken) }, fresh.map { BackupLedger.Entry(it.uri.toString(), it.taken) })
        val byUri = (retry + fresh).associateBy { it.uri.toString() }
        val items = order.mapNotNull { byUri[it.uri] }
        BackupLedger.addAll(dir, fresh.map { BackupLedger.Entry(it.uri.toString(), it.taken) })
        Store.backupSince = cursor
        Diag.log("BACKUP", "found ${fresh.size} new since $since, retry ${retry.size}, cursor -> $cursor")
        var enqueued = 0; var completed = 0; val failures = ArrayList<String>()
        for (m in items) {
            val key = m.uri.toString()
            val work: suspend ((Float) -> Unit) -> Unit = { progress ->
                NasX.upload(m.name, m.size, m.mime.ifEmpty { "application/octet-stream" },
                    { c.contentResolver.openInputStream(m.uri) ?: throw Exception("无法读取 ${m.name}") },
                    lastModifiedMs = m.taken * 1000,
                    onProgress = { s, t -> if (t > 0) progress(s.toFloat() / t) })
                BackupLedger.remove(dir, listOf(key))
            }
            if (viaQueue) {
                suspendRunCatching { Transfers.enqueue(m.name, true, "NAS 备份", work) }
                    .onSuccess { enqueued++ }
                    .onFailure { e -> Diag.e("BACKUP", e); failures += "${m.name}：${e.message}" }
            } else {
                suspendRunCatching { work {} }
                    .onSuccess { completed++ }
                    .onFailure { e -> Diag.e("BACKUP", e); failures += "${m.name}：${e.message}" }
            }
        }
        BackupLedger.flush()
        lastResult = when {
            failures.isNotEmpty() -> "备份失败 ${failures.size} 项（下次自动补传）：${failures.take(3).joinToString("；")}"
            viaQueue -> "已加入传输队列 $enqueued 项"
            else -> "备份了 $completed 项"
        }
        Result(enqueued, completed, failures)
    }
}

class BackupJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        if (!Store.backupOn) return false
        job = scope.launch {
            // B23: reschedule only on a real failure (throw, or any file failed) — not on a partial queue.
            val r = suspendRunCatching { BackupRunner.run(applicationContext, false) }.getOrNull()
            jobFinished(params, r == null || r.failures.isNotEmpty())
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return true }
}

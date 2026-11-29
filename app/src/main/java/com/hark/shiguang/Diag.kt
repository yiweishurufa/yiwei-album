package com.hark.shiguang

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Local diagnostic log. Never uploads anything; the user exports it by sharing a file. */
object Diag {
    private lateinit var dir: File
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val buf = ArrayDeque<String>()
    // S21: also scrub signing material (si / otp / sign / signature) — the fnOS file API signs with si,
    // and a login OTP must never land in a log the user might forward.
    private val secret = Regex("(?<![A-Za-z0-9_])(accesstoken|token|password|pass|secret|authx|access_token|Authorization|si|otp|sign|signature)([\"'=:\\s]+)([^\"'&\\s,\\}]+)", RegexOption.IGNORE_CASE)
    /** S21: userinfo in a URL ("https://user@host/…") — the user part is masked, the host stays readable. */
    private val userinfo = Regex("([a-zA-Z][a-zA-Z0-9+.-]*://)([^/@\\s]+)@")   // 优化 10：「用户名:密码@」整段打码（以前带冒号的不匹配）
    /** 优化 10：链接的查询参数（签名、令牌、过期时间…）整段打码，只留主机和路径。 */
    private val query = Regex("(https?://[^\\s?#\"']+)\\?[^\\s\"']+", RegexOption.IGNORE_CASE)

    /** 1.7.44：崩溃记录单独存放（filesDir，系统清缓存也不丢），每次崩溃一份。 */
    private var crashDir: File? = null

    /** 1.7.44（审计 P0-6）：除本次外再保留几次启动的日志。以前只留 1 份 previous.log，闪退后重开两次崩溃那次就没了。 */
    const val KEEP_RUNS = 3
    const val KEEP_CRASHES = 5

    fun init(c: Context) {
        dir = File(c.cacheDir, "diag").apply { mkdirs() }
        crashDir = File(c.filesDir, "diag-crash").apply { mkdirs() }
        rotate(dir)
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { log("CRASH", "${t.name}: ${e.stackTraceToString()}"); flush() }
            runCatching { saveCrash("Java 崩溃（线程 ${t.name}）", e.stackTraceToString()) }
            old?.uncaughtException(t, e)
        }
        log("APP", "start ${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}) v${BuildInfo.version}")
    }

    /** 上一次启动的日志名：previous.log（最近）、previous-2.log、previous-3.log。 */
    internal fun runLog(dir: File, n: Int) = File(dir, if (n <= 1) "previous.log" else "previous-$n.log")

    /** 启动时轮转：current → previous → previous-2 → previous-3，最老的删掉。 */
    internal fun rotate(dir: File) {
        val cur = File(dir, "current.log")
        if (!cur.exists()) return
        runLog(dir, KEEP_RUNS).delete()
        for (n in KEEP_RUNS - 1 downTo 1) runLog(dir, n).takeIf { it.exists() }?.renameTo(runLog(dir, n + 1))
        cur.renameTo(runLog(dir, 1))
    }

    /**
     * 1.7.44：把一次崩溃（Java 崩溃，或 [CrashLog.recordSystemExit] 读到的原生崩溃 / 无响应）连同崩溃前最近的日志行
     * 另存一份 crash-时间.log，只留最近 [KEEP_CRASHES] 份。导出诊断日志时一并带上。
     */
    fun saveCrash(kind: String, detail: String, recent: Boolean = true) {
        val d = crashDir ?: return
        val lines = if (recent) synchronized(this) { buf.toList() } else emptyList()
        writeCrash(d, System.currentTimeMillis(), buildString {
            append("一维相册 ").append(kind).append(" v").append(runCatching { BuildInfo.version }.getOrDefault("?")).append('\n')
            append(mask(detail)).append('\n')
            if (lines.isNotEmpty()) append("\n==== 崩溃前的日志（最近 ").append(lines.size).append(" 行）====\n")
            lines.forEach { append(it).append('\n') }
        })
    }

    internal fun writeCrash(d: File, at: Long, text: String): File {
        val f = File(d, "crash-${SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(at))}.log")
        f.writeText(text.take(400_000))
        crashFiles(d).drop(KEEP_CRASHES).forEach { it.delete() }
        return f
    }

    /** 新的在前。 */
    internal fun crashFiles(d: File): List<File> =
        d.listFiles { f -> f.name.startsWith("crash-") && f.name.endsWith(".log") }?.sortedByDescending { it.name }.orEmpty()

    fun mask(s: String): String = query.replace(userinfo.replace(secret.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + "***" }) { m -> m.groupValues[1] + "***@" }) { m -> m.groupValues[1] + "?***" }

    /**
     * H14: lines queue up and one background thread appends them in batches (about once a second), instead of an
     * open-write-close of the file for every line — log() is also called on the main thread.
     */
    private val pending = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val writer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "yw-diag").apply { isDaemon = true } }
    @Volatile private var scheduled = false
    private const val MAX_LOG = 2L * 1024 * 1024

    @Synchronized fun log(tag: String, msg: String) {
        val line = "${fmt.format(Date())} [$tag] ${mask(msg)}"
        buf.addLast(line); if (buf.size > 400) buf.removeFirst()
        if (!::dir.isInitialized) return
        pending.add(line)
        if (!scheduled) { scheduled = true; runCatching { writer.schedule({ scheduled = false; flush() }, 1, java.util.concurrent.TimeUnit.SECONDS) }.onFailure { scheduled = false } }
    }

    fun e(tag: String, t: Throwable) = log(tag, "ERROR ${t.javaClass.simpleName}: ${t.message}")

    /** 1.7.16：关键步骤的面包屑——写一行并立即落盘（不等 1 秒批量），进程随后被原生崩溃杀掉时日志里也有最后一步。少用（主线程写文件）。 */
    fun logNow(tag: String, msg: String) { log(tag, msg); runCatching { flush() } }

    /** Writes every queued line now (crash handler, export, background batch). */
    private fun flush() {
        if (!::dir.isInitialized || pending.isEmpty()) return
        synchronized(pending) {
            val sb = StringBuilder()
            while (true) { sb.append(pending.poll() ?: break).append('\n') }
            if (sb.isEmpty()) return
            runCatching {
                val f = File(dir, "current.log")
                if (f.length() > MAX_LOG) { val keep = f.readText().takeLast((MAX_LOG / 2).toInt()); f.writeText(keep) }
                f.appendText(sb.toString())
            }
        }
    }


    /** 优化 10：写出导出文件（IO 线程调用）。只保留最近 3 份。 */
    fun writeExport(): File {
        flush()
        dir.listFiles { f -> f.name.startsWith("shiguang-diag-") }?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.delete() }
        val out = File(dir, "shiguang-diag-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.txt")
        val sb = StringBuilder()
        sb.append("一维相册 诊断日志 v${BuildInfo.version}\n设备 ${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE}\n\n")
        // 1.7.44：带上最近 3 次启动 + 本次，以及单独保存的崩溃记录（最多 5 份）
        val runs = (KEEP_RUNS downTo 1).map { runLog(dir, it) } + File(dir, "current.log")
        val crashes = crashDir?.let { crashFiles(it) }.orEmpty()
        val logs = runs.mapNotNull { f -> f.takeIf { it.exists() }?.readText() }
        val errCount = logs.sumOf { t -> t.lineSequence().count { it.contains("ERROR ") } }
        val crashCount = logs.sumOf { t -> t.lineSequence().count { it.contains("[CRASH]") } }
        sb.append("摘要：崩溃 $crashCount 次，错误 $errCount 条；单独保存的崩溃记录 ${crashes.size} 份\n\n")
        crashes.forEach { f -> sb.append("==== 崩溃记录 ").append(f.name.removePrefix("crash-").removeSuffix(".log")).append(" ====\n").append(f.readText().takeLast(120_000)).append("\n\n") }
        for (n in KEEP_RUNS downTo 1) runLog(dir, n).takeIf { it.exists() }?.let {
            sb.append(if (n == 1) "==== 上次运行 ====\n" else "==== 前 $n 次运行 ====\n").append(it.readText().takeLast(if (n == 1) 200_000 else 100_000)).append("\n")
        }
        File(dir, "current.log").takeIf { it.exists() }?.let { sb.append("==== 本次运行 ====\n").append(it.readText().takeLast(200_000)) }
        out.writeText(mask(sb.toString()))
        log("APP", "diag exported (${out.length() / 1024} KB)")
        return out
    }

    fun share(c: Context, out: File) {
        val uri = FileProvider.getUriForFile(c, c.packageName + ".files", out)
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(Intent.createChooser(i, "导出诊断日志").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

object BuildInfo { val version: String get() = BuildConfig.VERSION_NAME; val code: Int get() = BuildConfig.VERSION_CODE; /** CI run number of a GitHub nightly (0 = local build); nightlies share a versionCode. */ val build: Int get() = BuildConfig.CI_RUN; val label: String get() = "$version（$code）" }

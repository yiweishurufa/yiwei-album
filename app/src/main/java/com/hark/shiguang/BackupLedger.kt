package com.hark.shiguang

import java.io.File

/**
 * 1.7.44（审计 P0-3）：手机相册备份的「待传清单」。
 *
 * 以前游标 [Store.backupSince] 在每个文件上传成功后取 max(已成功的加入时间)——第 k 张失败、第 k+1 张成功，游标就越过 k；
 * 队列模式 3 个并发、完成顺序乱，更容易越过。下次只找游标之后的新照片，失败的那张永远不会再传。
 *
 * 现在：一轮开始时先把这轮要传的新照片**写进待传清单**（文件 filesDir/backup-pending.txt，一行一条「加入时间\tURI」），
 * 再把游标推到它们之中最新的那张；每张上传成功才从清单里划掉。失败、取消、App 被杀都留在清单里，下次先补传。
 * 游标的含义与存储（prefs backupSince，秒）不变；清单是新增文件，旧版本不读它，降级不受影响。
 * 手机里已删掉的照片在下次读不到时从清单移除。
 */
object BackupLedger {
    data class Entry(val uri: String, val taken: Long)

    private const val FILE = "backup-pending.txt"
    private var cache: LinkedHashMap<String, Entry>? = null
    private var file: File? = null

    // ---------------------------------------------------------------- 纯逻辑（有单测）

    fun encode(entries: Collection<Entry>): String = entries.joinToString("") { "${it.taken}\t${it.uri}\n" }

    fun decode(text: String): List<Entry> = text.lineSequence().mapNotNull { l ->
        val tab = l.indexOf('\t'); if (tab <= 0) return@mapNotNull null
        val t = l.substring(0, tab).toLongOrNull() ?: return@mapNotNull null
        val u = l.substring(tab + 1).trim(); if (u.isEmpty()) null else Entry(u, t)
    }.toList()

    /**
     * 这一轮的计划：先补传清单里的（[pending]），再传游标之后的新照片（[fresh]，去掉已在清单里的）。
     * 返回（要传的全部，新游标）。新游标 = max(旧游标, 新照片里最新的加入时间)——这些新照片此时都已在清单里，越过它们不会丢。
     */
    fun plan(since: Long, pending: List<Entry>, fresh: List<Entry>): Pair<List<Entry>, Long> {
        val inLedger = pending.mapTo(HashSet()) { it.uri }
        val add = fresh.filter { it.uri !in inLedger }
        val cursor = maxOf(since, fresh.maxOfOrNull { it.taken } ?: since)
        return (pending.sortedBy { it.taken } + add) to cursor
    }

    // ---------------------------------------------------------------- 持久化

    @Synchronized private fun map(dir: File): LinkedHashMap<String, Entry> {
        cache?.let { return it }
        val f = File(dir, FILE); file = f
        val m = LinkedHashMap<String, Entry>()
        runCatching { if (f.exists()) decode(f.readText()).forEach { m[it.uri] = it } }.onFailure { Diag.e("BACKUP", it) }
        cache = m; return m
    }

    @Synchronized private fun save() {
        val f = file ?: return; val m = cache ?: return
        runCatching {
            if (m.isEmpty()) { f.delete(); return }
            val tmp = File(f.parentFile, "$FILE.tmp")
            tmp.writeText(encode(m.values)); if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }.onFailure { Diag.e("BACKUP", it) }
    }

    @Synchronized fun pending(dir: File): List<Entry> = map(dir).values.toList()

    @Synchronized fun count(dir: File): Int = map(dir).size

    /** 先写清单（同步落盘），调用方随后才能推进游标。 */
    @Synchronized fun addAll(dir: File, entries: List<Entry>) {
        if (entries.isEmpty()) return
        val m = map(dir); entries.forEach { m[it.uri] = it }; save()
    }

    private var lastSave = 0L
    private var flushPending = false

    /**
     * 上传成功后划掉。清单很长（补传几千张）时每张都整文件重写太重：两秒内最多写一次，其余合并到稍后的一次写入。
     * 没来得及写就被杀，只会让那几张下次再传一遍（重复，不会漏）。
     */
    @Synchronized fun remove(dir: File, uris: Collection<String>) {
        if (uris.isEmpty()) return
        val m = map(dir); var changed = false
        uris.forEach { if (m.remove(it) != null) changed = true }
        if (!changed) return
        val now = System.currentTimeMillis()
        if (m.size <= 200 || now - lastSave >= SAVE_GAP_MS) { lastSave = now; save() }
        else if (!flushPending) {
            flushPending = true
            Thread { Thread.sleep(SAVE_GAP_MS); flush() }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
        }
    }

    @Synchronized fun flush() { flushPending = false; lastSave = System.currentTimeMillis(); save() }

    private const val SAVE_GAP_MS = 2000L

    /** 「把已有照片也备份」从头补传：清单里的也会被重新找到，清空避免重复。 */
    @Synchronized fun clear(dir: File) { map(dir).clear(); save() }
}

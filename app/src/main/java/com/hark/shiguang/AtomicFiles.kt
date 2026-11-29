package com.hark.shiguang

import java.io.File
import java.io.FileOutputStream

/**
 * 1.7.49（审计 P0-6）：用户自己整理的小 JSON 文件（隐藏相册清单、WebDAV 人物整理、网盘最近删除、观看进度、
 * 音乐我喜欢 / 最近播放…）的原子写。以前 `File.writeText` 先截断再写，进程恰好在写的瞬间被杀就只剩半个文件，
 * 下次读不出来当成空表，再保存一次就把空的写回去 → 永久丢失。格式不变，只多了旁边的 .tmp / .bak / .broken。
 *
 * 写：先写 `x.tmp` 并 fsync → 旧的 `x` 改名为 `x.bak` → `x.tmp` 改名为 `x`（改名失败时直接覆盖写，和以前一样）。
 * 读：依次试 `x` → `x.tmp`（写完未来得及改名）→ `x.bak`；`x` 读坏了改名为 `x.broken` 留着（不被下次写覆盖），记一行诊断日志。
 */
object AtomicFiles {
    private fun tmp(f: File) = File(f.parentFile, f.name + ".tmp")
    fun bak(f: File) = File(f.parentFile, f.name + ".bak")
    fun broken(f: File) = File(f.parentFile, f.name + ".broken")

    /** 原子写 [text]。失败时抛异常（调用方自己 runCatching / 记日志）。 */
    fun write(f: File, text: String) {
        f.parentFile?.mkdirs()
        val t = tmp(f)
        FileOutputStream(t).use { out -> out.write(text.toByteArray(Charsets.UTF_8)); out.flush(); runCatching { out.fd.sync() } }
        if (f.exists()) { val b = bak(f); b.delete(); f.renameTo(b) }
        if (!t.renameTo(f)) { f.writeText(text); t.delete() }
    }

    /**
     * 读并用 [parse] 解析；都读不出来时返回 null（调用方当成空）。[tag] 用于诊断日志（例如 "HIDDEN"）。
     * 主文件不存在且没有备份 = 第一次用，安静返回 null。
     */
    fun <T> read(f: File, tag: String, parse: (String) -> T): T? {
        if (f.exists()) {
            val r = runCatching { parse(f.readText()) }
            if (r.isSuccess) return r.getOrNull()
            val b = broken(f); b.delete()
            val moved = f.renameTo(b)
            log(tag, "${f.name} unreadable (${r.exceptionOrNull()?.javaClass?.simpleName}), kept as ${if (moved) b.name else "-"}; trying backup")
        }
        for (c in listOf(tmp(f), bak(f))) {
            if (!c.exists()) continue
            val r = runCatching { parse(c.readText()) }
            if (r.isSuccess) { log(tag, "${f.name} restored from ${c.name}"); return r.getOrNull() }
        }
        return null
    }

    /** 删掉主文件和它的 .tmp / .bak（清空某个库时用，免得下次读到备份又「复活」）。.broken 留着。 */
    fun delete(f: File) { f.delete(); tmp(f).delete(); bak(f).delete() }

    private fun log(tag: String, msg: String) { runCatching { Diag.log(tag, msg) } }
}

package com.hark.shiguang

import java.io.File

/**
 * 1.7.39 WebDAV 人脸记录文件（dav/<账号>/faces/）的读写顺序。faces.json 的内容格式不变，只多了两个兜底文件：
 *  - faces.json.bak：每次保存前把上一份 faces.json 改名留下（改名不复制，几乎不花时间）；
 *  - faces.json.broken：读不出来的 faces.json，保存时改名留着，不再被新内容直接覆盖。
 * 读取依次试 faces.json、faces.json.bak，用第一个能解析的。纯 java.io，有单测（FacesRecoveryTest）。
 */
internal object FaceFiles {
    const val MAIN = "faces.json"
    const val BAK = "faces.json.bak"
    const val BROKEN = "faces.json.broken"
    private const val TMP = "faces.json.tmp"

    /** 依次解析 faces.json、faces.json.bak；返回（文件名, 结果），都没有或都读不出时返回 null。每个读失败的文件回调 [onError]。 */
    fun <T> readFirst(dir: File, parse: (String) -> T, onError: (String, Throwable) -> Unit): Pair<String, T>? {
        for (name in listOf(MAIN, BAK)) {
            val f = File(dir, name)
            if (!f.isFile) continue
            try { return name to parse(f.readText()) }
            catch (e: Throwable) { onError(name, e) }   // 含 OutOfMemoryError：人脸很多时整份读进内存可能读爆
        }
        return null
    }

    /**
     * 写入：先写 faces.json.tmp，旧的 faces.json 改名为 .bak（[mainBroken] 时改名为 .broken，不覆盖好的 .bak），
     * 再把 tmp 改名为 faces.json；改名失败时直接写 faces.json（和 1.7.38 以前一样）。
     */
    fun commit(dir: File, text: String, mainBroken: Boolean) {
        val tmp = File(dir, TMP)
        tmp.writeText(text)
        val main = File(dir, MAIN)
        if (main.exists()) main.renameTo(File(dir, if (mainBroken) BROKEN else BAK))
        if (!tmp.renameTo(main)) { main.writeText(text); tmp.delete() }
    }
}

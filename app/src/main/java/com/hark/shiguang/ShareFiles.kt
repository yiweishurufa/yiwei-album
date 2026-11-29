package com.hark.shiguang

/**
 * 1.7.49（审计 P1-9）：分享前把照片下载到 cache/share 的规则。
 *  - 每次分享一个独立子目录：以前每次分享先清空整个 share 目录，第一个目标 App 还在读时再分享一次，就把它的文件删了。
 *  - 同一次分享里同名的文件加 (1)、(2)…：以前多选里两张都叫 IMG_0001.JPG 时后下的覆盖先下的，发出去的是同一张的两份。
 *  - 一次最多 [MAX] 张，超过时要告诉用户（以前默默只发前 30 张）。
 * 旧的子目录由 [CacheTrim] 按「1 天前」清理。
 */
object ShareFiles {
    const val MAX = 30

    /** 每张照片在这次分享目录里的文件名（同名去重，空名用 [fallback]）。 */
    fun names(raw: List<String>, fallback: (Int) -> String): List<String> {
        val used = HashSet<String>()
        return raw.mapIndexed { i, n ->
            val base = n.ifEmpty { fallback(i) }.replace('/', '_')
            Transfers.uniqueName(base) { it.lowercase() in used }.also { used.add(it.lowercase()) }
        }
    }

    /** 超过上限时给用户的提示；没超过返回 null。 */
    fun limitNote(count: Int): String? = if (count > MAX) "一次最多分享 $MAX 张，已分享前 $MAX 张（共选了 $count 张）" else null
}

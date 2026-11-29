package com.hark.shiguang

/**
 * 1.7.49（审计 P0-3）：大图翻页的照片列表去重。HorizontalPager 的 key 不能重复：时间线翻页时 NAS 上新增了照片
 * （offset 错位）会让同一张照片在列表里出现两次，以前 key 用 photo.id，翻到这两张附近就闪退
 * （「Key … was already used」）。WebDAV 的 id 是路径哈希，大库里撞号也会这样。
 */
object ViewerPages {
    /**
     * 按 [key] 去重（保留第一次出现的），并把起始下标 [start] 换算到去重后的列表：
     * 点的那张在列表里第一次出现的位置。
     */
    fun <T, K> distinct(list: List<T>, start: Int, key: (T) -> K): Pair<List<T>, Int> {
        if (list.isEmpty()) return list to 0
        val seen = HashSet<K>(list.size)
        val firstIndex = HashMap<K, Int>()
        val out = ArrayList<T>(list.size)
        for (p in list) { val k = key(p); if (seen.add(k)) { firstIndex[k] = out.size; out.add(p) } }
        if (out.size == list.size) return list to start.coerceIn(0, list.size - 1)
        val s = list.getOrNull(start)?.let { firstIndex[key(it)] } ?: 0
        return out to s
    }
}

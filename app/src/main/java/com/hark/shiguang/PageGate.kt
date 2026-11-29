package com.hark.shiguang

/**
 * 1.7.49（审计 P0-2 / P0-4）：分页列表的「单飞 + 代次」守卫（主线程用）。
 *
 * 以前回收站、重复照片翻页没有「正在加载」守卫：滑到底时最后几格各发一次翻页，都用同一个 offset，
 * 同一页被追加好几次 → Lazy 列表 key 重复闪退；翻页中点「刷新」，旧请求的结果又被追加进清空后的列表。
 *
 * 用法：`val t = gate.begin(reset) ?: return` → 请求 → `if (gate.isCurrent(t))` 才写结果 → finally `gate.end(t)`。
 * 翻页时已有请求在跑就不再发（返回 null）；刷新（reset）总是发，并让之前所有请求的结果作废。
 */
class PageGate {
    /** 当前这一代的请求正在跑。 */
    var busy = false
        private set
    private var gen = 0

    fun begin(reset: Boolean = false): Int? {
        if (!reset && busy) return null
        if (reset) gen++
        busy = true
        return gen
    }

    /** 这次请求的结果还算数（中途没有刷新过）。 */
    fun isCurrent(token: Int): Boolean = token == gen

    /** 请求结束（成功、失败、取消都要调）。被刷新作废的旧请求结束时不复位：新请求还在跑。 */
    fun end(token: Int) { if (token == gen) busy = false }

    companion object {
        /** 把 [add] 里 [list] 还没有的（按 [key]）追加进去，返回实际追加的条数。同一批里重复的也只留第一条。 */
        fun <T, K> appendDistinct(list: MutableList<T>, add: List<T>, key: (T) -> K): Int {
            val seen = HashSet<K>(list.size + add.size); list.forEach { seen.add(key(it)) }
            val fresh = add.filter { seen.add(key(it)) }
            list.addAll(fresh)
            return fresh.size
        }
    }
}

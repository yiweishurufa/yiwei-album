package com.hark.shiguang

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.hark.shiguang.data.Person
import org.json.JSONArray
import org.json.JSONObject

/**
 * 1.7.41 人物整理（用户 2026-11-29「参考飞牛相册的人物功能」）：飞牛与 WebDAV 共用的排序 / 搜索 / 置顶。
 * 纯函数放这里（PersonOrganizeTest），界面只调用。
 *
 * 排序：置顶的在最前（最近置顶的排第一）→ 已命名按张数从多到少 → 未命名按张数从多到少；张数相同按名字。
 */
object PersonOrder {
    fun <T> sort(items: List<T>, id: (T) -> String, name: (T) -> String, count: (T) -> Int, pinned: List<String>): List<T> {
        val rank = HashMap<String, Int>().apply { pinned.forEachIndexed { i, k -> putIfAbsent(k, i) } }
        return items.sortedWith(compareBy<T>({ rank[id(it)] ?: Int.MAX_VALUE }, { name(it).isBlank() }, { -count(it) }, { name(it) }))
    }

    /** 名字里含有搜索词（不分大小写、去掉首尾空格）；空搜索全部算匹配。 */
    fun matches(name: String, q: String): Boolean {
        val k = q.trim()
        return k.isEmpty() || name.contains(k, ignoreCase = true)
    }

    /**
     * 全部人物页的两组：已命名 / 未命名（各自保持 [sorted] 的顺序）。
     * 有搜索词时未命名人物没有名字可配，所以只在空搜索时出现。
     */
    fun <T> sections(sorted: List<T>, name: (T) -> String, q: String): Pair<List<T>, List<T>> {
        val hit = sorted.filter { matches(name(it), q) }
        return hit.filter { name(it).isNotBlank() } to hit.filter { name(it).isBlank() }
    }

    /**
     * 合并几位人物的照片：按 id 去重、去掉移出的、按拍摄时间从新到旧（时间字符串 "YYYY:MM:DD HH:MM:SS" 可直接比较）。
     * 飞牛「本机合并」的人物详情页用它把几位人物的照片拼成一个网格。
     */
    fun <T> mergePhotos(lists: List<List<T>>, id: (T) -> Int, time: (T) -> String, removed: Set<Int>): List<T> {
        val seen = HashSet<Int>()
        val out = ArrayList<T>()
        for (l in lists) for (p in l) { val k = id(p); if (k !in removed && seen.add(k)) out.add(p) }
        return out.sortedByDescending(time)
    }
}

/** 置顶列表（逗号分隔，最近置顶的在前）。纯函数。 */
object PinList {
    fun parse(s: String): List<String> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    fun toggle(list: List<String>, id: String): List<String> = if (id in list) list - id else listOf(id) + list
    fun encode(l: List<String>): String = l.joinToString(",")
}

/**
 * 置顶存在本机：飞牛按人物 id（`fn.<账号>`），WebDAV 按手动分组 id（`dav.<账号>`，置顶时先给人物一个分组，重新识别后不丢）。
 * 只是新增的偏好键，不碰飞牛 / faces.json / edits.json。
 */
object PersonPins {
    var version by mutableIntStateOf(0)
    private fun key(scope: String) = "persons.pinned.$scope"
    fun fnScope() = "fn." + NasAccounts.currentId
    fun davScope(accountId: String) = "dav.$accountId"
    fun list(scope: String): List<String> = PinList.parse(Store.getStr(key(scope)))
    fun has(scope: String, id: String) = id.isNotEmpty() && id in list(scope)
    /** 返回切换后是否置顶。 */
    fun toggle(scope: String, id: String): Boolean {
        val l = PinList.toggle(list(scope), id)
        Store.putStr(key(scope), PinList.encode(l)); version++
        return id in l
    }
}

/**
 * 飞牛人物的本机整理（1.7.41）。飞牛官方相册网页端能合并人物、把照片移出人物、换封面，但这些接口没有公开文档，
 * 公开的协议笔记（fn-tv-photo docs/fnos-photo-api.md、fnAlbum PROTOCOL.md）也只有人物列表 / 照片两个读接口，
 * 我们没有 NAS 可以抓包验证——往用户的 NAS 上乱试写接口风险太大。所以这三样只在本机生效（界面上写明「仅本机」）：
 *  - [into]：被合并的人物 → 合并到的人物（可多级，[root] 顺着找到最终的那位）；
 *  - [removed]：人物（根）→ 移出的照片 id；
 *  - [cover]：人物（根）→ 封面照片 "id/uuid"（用这张照片的缩略图当头像）。
 * 纯数据 + 纯函数（PersonOrganizeTest），存储见 [FnPersonEdits]。
 */
data class FnPersonEditsData(
    val into: Map<Int, Int> = emptyMap(),
    val removed: Map<Int, Set<Int>> = emptyMap(),
    val cover: Map<Int, String> = emptyMap(),
    /**
     * 1.7.48：本机名字，人物（根）→ 名字（可选键 "n"，旧数据没有也照常读）。飞牛的改名接口没有公开文档，
     * 以前猜 4 种写法去试用户的 NAS（从没确认过能用）；现在和合并 / 封面一样只存本机，盖过飞牛给的名字。
     */
    val names: Map<Int, String> = emptyMap(),
) {
    /** 顺着合并关系找到最终的人物；遇到环（不该出现，防坏数据）就当没合并。 */
    fun root(id: Int): Int {
        var cur = id
        val seen = HashSet<Int>()
        while (true) {
            val n = into[cur] ?: return cur
            if (!seen.add(cur)) return id
            cur = n
        }
    }

    /** [root] 这一组里的人物 id：根在最前，其余按 [all] 的顺序。 */
    fun members(root: Int, all: Collection<Int>): List<Int> = listOf(root) + all.filter { it != root && root(it) == root }

    fun removedOf(root: Int): Set<Int> = removed[root].orEmpty()

    /** 把 [from] 合并到 [to]。同一组（含自己合并自己）返回 null。移出记录并到新的根，封面新的根没有时沿用。 */
    fun merge(from: Int, to: Int): FnPersonEditsData? {
        val f = root(from); val r = root(to)
        if (f == r) return null
        val m = HashMap<Int, Int>()
        into.forEach { (k, v) -> m[k] = if (root(v) == f) r else v }
        m[f] = r
        val rm = removed.toMutableMap()
        val moved = rm.remove(f).orEmpty()
        if (moved.isNotEmpty()) rm[r] = rm[r].orEmpty() + moved
        val cv = cover.toMutableMap()
        cv.remove(f)?.let { if (r !in cv) cv[r] = it }
        val nm = names.toMutableMap()
        nm.remove(f)?.let { if (r !in nm) nm[r] = it }
        return FnPersonEditsData(m, rm, cv, nm)
    }

    /** 取消 [root] 这一组的全部合并（各人物回到自己）。 */
    fun unmergeAll(root: Int): FnPersonEditsData = copy(into = into.filter { (k, _) -> root(k) != root })

    fun remove(root: Int, photoIds: Collection<Int>): FnPersonEditsData =
        if (photoIds.isEmpty()) this else copy(removed = removed + (root to (removedOf(root) + photoIds)))

    fun restore(root: Int): FnPersonEditsData = copy(removed = removed - root)

    fun withCover(root: Int, ref: String?): FnPersonEditsData = copy(cover = if (ref.isNullOrEmpty()) cover - root else cover + (root to ref))

    /** 1.7.48 本机命名；空白 = 清掉本机名字（回到飞牛给的名字）。名字没变返回 null。 */
    fun withName(root: Int, name: String): FnPersonEditsData? {
        val n = name.trim()
        if (names[root].orEmpty() == n) return null
        return copy(names = if (n.isEmpty()) names - root else names + (root to n))
    }

    /**
     * 套用到飞牛的人物列表：每组只留一位代表（根在列表里就是根，否则张数最多的那位），
     * 张数 = 组内相加 − 移出的张数，名字 = 本机名字（1.7.48）> 根的名字 > 组里第一个有名字的。
     */
    fun apply(persons: List<Person>): List<Person> {
        if (into.isEmpty() && removed.isEmpty() && names.isEmpty()) return persons
        val groups = LinkedHashMap<Int, MutableList<Person>>()
        persons.forEach { groups.getOrPut(root(it.id)) { mutableListOf() }.add(it) }
        return groups.map { (r, ms) ->
            val rep = ms.firstOrNull { it.id == r } ?: ms.maxBy { it.count }
            val name = names[r] ?: rep.name.ifEmpty { ms.firstOrNull { it.name.isNotEmpty() }?.name.orEmpty() }
            val count = (ms.sumOf { it.count } - removedOf(r).size).coerceAtLeast(0)
            rep.copy(name = name, count = count)
        }
    }

    val isEmpty: Boolean get() = into.isEmpty() && removed.isEmpty() && cover.isEmpty() && names.isEmpty()

    fun encode(): String {
        val m = JSONObject(); into.forEach { (k, v) -> m.put(k.toString(), v) }
        val x = JSONObject(); removed.forEach { (k, v) -> if (v.isNotEmpty()) x.put(k.toString(), JSONArray(v.sorted())) }
        val c = JSONObject(); cover.forEach { (k, v) -> c.put(k.toString(), v) }
        return JSONObject().put("m", m).put("x", x).put("c", c).apply {
            if (names.isNotEmpty()) put("n", JSONObject().also { n -> names.forEach { (k, v) -> n.put(k.toString(), v) } })
        }.toString()
    }

    companion object {
        /** 读坏 / 空字符串都当成没有整理过（只是本机偏好，不影响飞牛上的数据）。 */
        fun decode(s: String): FnPersonEditsData = runCatching {
            if (s.isBlank()) return FnPersonEditsData()
            val o = JSONObject(s)
            val m = HashMap<Int, Int>()
            o.optJSONObject("m")?.let { j -> j.keys().forEach { k -> k.toIntOrNull()?.let { m[it] = j.optInt(k) } } }
            val x = HashMap<Int, Set<Int>>()
            o.optJSONObject("x")?.let { j ->
                j.keys().forEach { k ->
                    val id = k.toIntOrNull() ?: return@forEach
                    val a = j.optJSONArray(k) ?: return@forEach
                    x[id] = (0 until a.length()).map { a.optInt(it) }.toSet()
                }
            }
            val c = HashMap<Int, String>()
            o.optJSONObject("c")?.let { j -> j.keys().forEach { k -> k.toIntOrNull()?.let { c[it] = j.optString(k) } } }
            val n = HashMap<Int, String>()
            o.optJSONObject("n")?.let { j -> j.keys().forEach { k -> k.toIntOrNull()?.let { id -> j.optString(k).trim().takeIf { it.isNotEmpty() }?.let { n[id] = it } } } }
            FnPersonEditsData(m, x, c, n)
        }.getOrDefault(FnPersonEditsData())
    }
}

/** [FnPersonEditsData] 按飞牛账号存在本机（`fn.personEdits.<账号>`）。 */
object FnPersonEdits {
    var version by mutableIntStateOf(0)
    private fun key() = "fn.personEdits." + NasAccounts.currentId
    private var cacheKey = ""
    private var cache = FnPersonEditsData()

    @Synchronized fun data(): FnPersonEditsData {
        val k = key()
        if (k != cacheKey) { cache = FnPersonEditsData.decode(Store.getStr(k)); cacheKey = k }
        return cache
    }

    @Synchronized fun set(d: FnPersonEditsData) {
        cache = d; cacheKey = key()
        Store.putStr(cacheKey, if (d.isEmpty) "" else d.encode())
        version++
    }

    /** 改一下再存；[f] 返回 null 表示没变。返回改之前的那份（给「撤销」用），没变返回 null。 */
    fun update(f: (FnPersonEditsData) -> FnPersonEditsData?): FnPersonEditsData? {
        val old = data()
        val n = f(old) ?: return null
        set(n); return old
    }
}

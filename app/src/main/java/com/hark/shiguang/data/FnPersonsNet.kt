package com.hark.shiguang.data

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 飞牛回了东西，但不是我们要的（网页、HTTP 错误、业务错误码、不是 JSON）。[what] 是给用户看的一小句。 */
class FnBadResponse(val http: Int, val what: String, val challenge: Boolean = false) : Exception("飞牛返回了意外的内容：$what")

/**
 * 1.7.47 用户 2026-11-30 03:36「好像还是」+ 截图：全部人物页「人物加载超时（20 秒没有结果）」。
 *
 * 人物列表以前和时间线、缩略图、扫描共用 [FnClient.http]，走 `withContext(Dispatchers.IO) { execute() }`：
 *  - execute() 不响应取消：20 秒超时后线程仍被占着，最长到 30 秒读超时；连续重试会叠加占用 IO 线程；
 *  - IO 线程池（64）被缩略图解码、WebDAV / 音乐扫描等阻塞任务占满时，请求连发都发不出去，日志里也看不出卡在哪；
 *  - `getAll=true&limit=-1` 一次要全部人物，人物多（未命名的小簇成百上千）或飞牛正在识别时服务端本身就慢，20 秒不够。
 * 现在人物列表走这里：
 *  - 独立的 OkHttp 客户端（自己的 Dispatcher 和连接池，不和缩略图抢连接 / 线程），enqueue + 挂起，协程超时 / 取消会真正取消请求；
 *  - 每一步（排队、解析地址、建立连接、已发出等回应、收到回应头、读完）记进 [Trace]，超时时 [FACES] 日志写明卡在哪一步；
 *  - 401 重新登录一次；访问码拦截、网页、HTTP 错误、业务错误码分别抛 [FnBadResponse] / [ApiException]，界面给不同说明。
 * 接口和参数与公开协议笔记一致（kungfucode-rex/fn-tv-photo docs/fnos-photo-api.md、ljmljz/fnphoto-tv、SMTM-PH/NasPhotoTV：
 * `GET /p/api/v1/ai-person/list?getAll=true&limit=-1&orderBy=0`），只读，不往 NAS 写任何东西。
 */
object FnPersonsNet {
    const val PATH = "/api/v1/ai-person/list"
    /** 先要这么多位（人多时先出第一屏）；服务端不认 limit 时会直接给全部，也没关系。 */
    const val FIRST_PAGE = 60
    const val READ_TIMEOUT_S = 60L
    const val CALL_TIMEOUT_S = 100L

    fun listParams(limit: Int): Map<String, String> = mapOf("getAll" to "true", "limit" to limit.toString(), "orderBy" to "0")

    /** 日志里显示的查询串（不含 token / 签名）。 */
    fun query(params: Map<String, String>): String = params.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }

    /** 一次请求经过的步骤（给 [FACES] 诊断日志）。线程安全：OkHttp 回调线程写、协程读。 */
    class Trace(val label: String) {
        val t0: Long = System.currentTimeMillis()
        private val steps = StringBuffer()
        @Volatile var step: String = "排队"; private set
        @Volatile var stepAt: Long = t0; private set
        @Volatile var http: Int = -1
        @Volatile var chars: Int = 0
        @Volatile var head: String = ""
        fun mark(s: String) {
            val now = System.currentTimeMillis()
            synchronized(steps) { if (steps.length < 600) steps.append(s).append(' ').append(now - t0).append("ms; ") }
            step = s; stepAt = now
        }
        fun steps(): String = synchronized(steps) { steps.toString().trimEnd(' ', ';') }
        /** 卡在哪一步、卡了多久。 */
        fun waiting(): String = "「$step」已等 ${System.currentTimeMillis() - stepAt}ms"
    }

    private val tracer = EventListener.Factory { call ->
        val t = call.request().tag(Trace::class.java) ?: return@Factory EventListener.NONE
        object : EventListener() {
            override fun dnsStart(call: Call, domainName: String) = t.mark("解析地址")
            override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) = t.mark("建立连接")
            override fun secureConnectStart(call: Call) = t.mark("TLS 握手")
            override fun connectionAcquired(call: Call, connection: Connection) = t.mark("已连上")
            override fun requestHeadersEnd(call: Call, request: Request) = t.mark("已发出、等飞牛回应")
            override fun responseHeadersEnd(call: Call, response: Response) = t.mark("收到回应头 HTTP ${response.code}")
            override fun responseBodyEnd(call: Call, byteCount: Long) = t.mark("读完 $byteCount 字节")
            override fun callFailed(call: Call, ioe: IOException) = t.mark("失败 ${ioe.javaClass.simpleName}")
            override fun canceled(call: Call) = t.mark("已取消")
        }
    }

    /** 人物列表专用客户端：沿用 [FnClient.http] 的 DNS / 绕过 VPN / 证书设置，但 Dispatcher 和连接池独立。 */
    val http: OkHttpClient by lazy {
        FnClient.http.newBuilder()
            .dispatcher(Dispatcher().apply { maxRequests = 8; maxRequestsPerHost = 4 })
            .connectionPool(ConnectionPool(2, 1, TimeUnit.MINUTES))
            .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS)
            .eventListenerFactory(tracer)
            .build()
    }

    /** 带签名的 GET，可取消。401 / 5001（登录过期）重新登录一次。 */
    suspend fun get(path: String, params: Map<String, String>, trace: Trace, retry: Boolean = true): JSONObject {
        val req = FnClient.signed(path, params).tag(Trace::class.java, trace).build()
        trace.mark("排队")
        val r = await(http.newCall(req))
        trace.http = r.code; trace.chars = r.text.length; trace.head = preview(r.text)
        val j = parseJson(r.text)
        val api = j?.optInt("code", 0) ?: 0
        val expired = r.code == 401 || api == 401 || api == 5001 || api == 4224
        if (expired && retry) {
            trace.mark("登录过期、重新登录")
            if (FnClient.reloginOnce()) return get(path, params, trace, false)
        }
        check(r.code, r.text, j, r.challenge)
        return j ?: throw FnBadResponse(r.code, "内容看不懂")
    }

    /** 回应是否可用（纯函数，单测）。不可用时抛出带分类的异常。 */
    internal fun check(code: Int, text: String, j: JSONObject?, challenge: Boolean) {
        val api = j?.optInt("code", 0) ?: 0
        if (challenge) throw FnBadResponse(code, "飞牛开启了访问码", challenge = true)
        if (code == 401 || api == 401 || api == 5001 || api == 4224) throw ApiException(401, "飞牛登录已过期，请重新登录")
        val html = text.trimStart().startsWith("<")
        if (code !in 200..299) throw FnBadResponse(code, if (html) "返回的是网页" else "服务器报错")
        if (j == null) throw FnBadResponse(code, if (html) "返回的是网页，可能被访问码或反向代理拦住" else "内容看不懂")
        if (api != 0) throw FnBadResponse(code, "接口返回错误" + j.optString("msg").takeIf { it.isNotBlank() && it != "null" }?.let { "：" + it.take(24) }.orEmpty())
    }

    internal fun parseJson(text: String): JSONObject? {
        if (!text.trimStart().startsWith("{")) return null
        return try { JSONObject(text) } catch (e: org.json.JSONException) { null }
    }

    private val NAME = Regex("\"(name|personName)\"\\s*:\\s*\"[^\"]*\"")

    /** 回应前 200 个字符（人物名字打码、去换行），写进诊断日志看接口是否变了。 */
    internal fun preview(text: String): String =
        NAME.replace(text.take(400)) { m -> "\"${m.groupValues[1]}\":\"*\"" }.replace(Regex("\\s+"), " ").take(200)

    private class Raw(val code: Int, val text: String, val challenge: Boolean)

    private suspend fun await(call: Call): Raw = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                val raw = try {
                    response.use { Raw(it.code, it.body?.string().orEmpty(), it.header("X-Trim-Safe-Code-Challenge") != null) }
                } catch (e: IOException) { if (cont.isActive) cont.resumeWithException(e); return }
                if (cont.isActive) cont.resume(raw)
            }
        })
    }
}

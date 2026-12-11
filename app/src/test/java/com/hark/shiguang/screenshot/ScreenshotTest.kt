package com.hark.shiguang.screenshot

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.hark.shiguang.App
import com.hark.shiguang.Music
import com.hark.shiguang.NasAccounts
import com.hark.shiguang.Nav
import com.hark.shiguang.Route
import com.hark.shiguang.SearchHistory
import com.hark.shiguang.Store
import com.hark.shiguang.Track
import com.hark.shiguang.data.DayCount
import com.hark.shiguang.data.Photo
import com.hark.shiguang.ui.AdvancedSettingsScreen
import com.hark.shiguang.ui.BackupScreen
import com.hark.shiguang.ui.MusicListScreen
import com.hark.shiguang.ui.MusicUi
import com.hark.shiguang.ui.SearchScreen
import com.hark.shiguang.ui.SearchState
import com.hark.shiguang.ui.ViewerScreen
import com.hark.shiguang.ui.ConfirmDialog
import com.hark.shiguang.ui.GlassOptics
import com.hark.shiguang.ui.HomeScreen
import com.hark.shiguang.ui.HomeState
import com.hark.shiguang.ui.LensBroken
import com.hark.shiguang.ui.ShiGuangTheme
import com.hark.shiguang.ui.ThemeMode
import com.hark.shiguang.ui.ThemeState
import com.hark.shiguang.ui.TimelineSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/**
 * 1.7.78 界面截图检查（没有真机时看界面有没有错位、空白、文字看不清、崩溃）。
 *
 * 在 JVM 上用 Robolectric 跑真正的 Compose 页面（假数据，不连网、不连 NAS），Roborazzi 存 PNG。
 * - 默认不跑（普通 testDebugUnitTest 排除了 screenshot 包），`gradle :app:testDebugUnitTest -Pscreenshots --tests '*screenshot*'` 才跑。
 * - 每个页面：浅色 / 深色 / 浅色 + 130% 字体；API 33（玻璃折射着色器路径）和 API 30（降级外观）各一套。
 * - Robolectric 原生图形只有 Linux x86_64 / macOS / Windows 的本机库：Linux arm64 上退回 LEGACY，
 *   页面照常组合、布局、跑副作用（能抓渲染时崩溃），只是不写 PNG。
 * - PNG 在 app/build/outputs/roborazzi/api<级别>/<页面>-<变体>.png；CI 上传为 artifact「screenshots」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 33], qualifiers = "w393dp-h851dp-xhdpi")
class ScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val native = System.getProperty("robolectric.graphicsMode") == "NATIVE"
    private val outDir: File get() = File(System.getProperty("shots.dir") ?: "build/outputs/roborazzi", "api${Build.VERSION.SDK_INT}").apply { mkdirs() }

    private class Variant(val tag: String, val dark: Boolean, val font: Float)
    private val variants = listOf(Variant("light", false, 1f), Variant("dark", true, 1f), Variant("light-font130", false, 1.3f))

    // ------------------------------------------------------------------ pages

    @Test fun home_grid() = shoot("home_grid", expect = "26 张照片", crop = "bottom_bar", prepare = { fakeAccount(); home(photos = fakePhotos()) }) { HomeScreen() }

    @Test fun home_empty() = shoot("home_empty", expect = "还没有照片", prepare = { fakeAccount(); home(photos = emptyList()) }) { HomeScreen() }

    @Test fun load_error() = shoot("load_error", expect = "连不上服务器", prepare = {
        fakeAccount(); home(photos = emptyList(), error = "java.net.ConnectException: Failed to connect to /192.168.1.8:5666")
    }) { HomeScreen() }

    @Test fun music_songs() = shoot("music_songs", expect = "14 首", prepare = { fakeAccount(); fakeMusic(); MusicUi.sub = 0; home(photos = emptyList(), tab = 6) }) { HomeScreen() }

    // 1.7.81 新增页面：专辑网格、歌手页、照片搜索（空 / 有结果）、大图、手机备份
    @Test fun music_albums() = shoot("music_albums", expect = "张专辑", prepare = { fakeAccount(); fakeMusic(); MusicUi.sub = 1; home(photos = emptyList(), tab = 6) }) {
        HomeScreen()
    }

    @Test fun music_artist() = shoot("music_artist", expect = "2 首", prepare = {
        fakeAccount(); fakeMusic(); home(photos = emptyList()); Nav.push(Route.MusicList("artist", "周杰伦", "周杰伦"))
    }) { MusicListScreen(Route.MusicList("artist", "周杰伦", "周杰伦")) }

    @Test fun search_empty() = shoot("search_empty", expect = "试试这样搜", prepare = {
        fakeAccount(); home(photos = emptyList()); SearchState.reset(); SearchState.query = ""
        SearchHistory.clear(); SearchHistory.add("去年的海边"); SearchHistory.add("猫"); Nav.push(Route.Search)
    }) { SearchScreen() }

    @Test fun search_results() = shoot("search_results", expect = "找到 12 项", prepare = {
        fakeAccount(); home(photos = emptyList()); SearchState.reset(); SearchState.query = "海边的日落"; SearchState.results = fakePhotos().take(12); Nav.push(Route.Search)
    }) { SearchScreen() }

    @Test fun viewer() {
        val photos = fakePhotos()
        shoot("viewer", expect = "1 / ${photos.size}", prepare = { fakeAccount(); home(photos = photos); Nav.push(Route.Viewer(photos, 0)) }) { ViewerScreen(photos, 0, false, false) }
    }

    @Test fun backup() = shoot("backup", expect = "手机相册备份", prepare = { fakeAccount(); home(photos = emptyList()); Nav.push(Route.Backup) }) { BackupScreen() }

    @Test fun settings() = shoot("settings", expect = "家里的飞牛", prepare = { fakeAccount(); home(photos = emptyList(), tab = 4) }) { HomeScreen() }

    @Test fun settings_advanced() = shoot("settings_advanced", expect = if (Build.VERSION.SDK_INT >= 33) "玻璃折射与跟手高光" else "彻底删除", prepare = {
        fakeAccount(); home(photos = emptyList()); Nav.push(Route.AdvancedSettings)
    }) { AdvancedSettingsScreen() }

    @Test fun dialog_confirm() = shoot("dialog_confirm", expect = "删除 3 张照片？", prepare = { fakeAccount(); home(photos = fakePhotos()) }) {
        HomeScreen()
        ConfirmDialog("删除 3 张照片？", "删除的照片先进飞牛回收站，30 天内可以在「相册 → 回收站」恢复。", "删除", onDismiss = {}, onOk = {})
    }

    // ------------------------------------------------------------------ harness

    private fun shoot(name: String, expect: String, crop: String? = null, prepare: () -> Unit, content: @Composable () -> Unit) {
        for (v in variants) {
            RuntimeEnvironment.setQualifiers(if (v.dark) "+night" else "+notnight")
            RuntimeEnvironment.setFontScale(v.font)
            ThemeState.mode = if (v.dark) ThemeMode.DARK else ThemeMode.LIGHT
            prepare()
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            ActivityScenario.launch(ComponentActivity::class.java).use { sc ->
                sc.onActivity { it.setContent { ShiGuangTheme { content() } } }
                settle()
                // 假数据真的进了页面（不是空白 / 骨架 / 别的状态）
                assertTrue("$name-${v.tag}: 页面上找不到「$expect」",
                    compose.onAllNodesWithText(expect, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
                val file = File(outDir, "$name-${v.tag}.png")
                if (native) {
                    captureScreenRoboImage(file.path)
                    if (crop != null && v.font == 1f) cropBottom(file, File(outDir, "$crop-${v.tag}.png"), 112)
                } else println("SHOT $name-${v.tag}: rendered without pixels (Robolectric LEGACY graphics on this machine)")
                if (Build.VERSION.SDK_INT >= 33)
                    File(outDir, "glass-status.txt").appendText("$name-${v.tag}: LensBroken=${LensBroken.value} GlassOptics.enabled=${GlassOptics.enabled}\n")
            }
        }
        RuntimeEnvironment.setFontScale(1f)
    }

    /** 让组合、副作用、Coil 读图（IO 线程）和入场动画都走完。 */
    private fun settle() {
        // 每个页面的第一个变体 Coil 要从磁盘解码缩略图（IO 线程，真实时间），等久一点。
        // 1.7.81：还要推进 Robolectric 的系统时钟（PAUSED looper 下 SystemClock 不随真实时间走）。Coil 的淡入（CrossfadePainter）
        // 按 SystemClock.uptimeMillis 算进度，时钟不动就永远停在第 0 帧 = 透明：所以每页第一个变体只有第一格出图，
        // 后面的变体走内存缓存（不淡入）才正常。只推 compose.mainClock 推不动它。
        val main = shadowOf(Looper.getMainLooper())
        repeat(16) {
            main.idleFor(Duration.ofMillis(250))
            compose.mainClock.advanceTimeBy(250)
            compose.waitForIdle()
            Thread.sleep(250)
        }
        main.idleFor(Duration.ofMillis(500))
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    /** 底栏特写：整屏截图最下面 [dp] dp（悬浮底栏 66dp + 离底 10dp + 上方淡出区）。 */
    private fun cropBottom(src: File, dst: File, dp: Int) {
        val img = android.graphics.BitmapFactory.decodeFile(src.path) ?: return
        val h = (dp * RuntimeEnvironment.getApplication().resources.displayMetrics.density).toInt().coerceAtMost(img.height)
        dst.outputStream().use { Bitmap.createBitmap(img, 0, img.height - h, img.width, h).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ------------------------------------------------------------------ fake data

    private fun fakeAccount() {
        // 127.0.0.1:9 连不上（立即拒绝），首页测速 / 选线路的联网都秒失败，不会去碰真 NAS
        if (NasAccounts.current == null) NasAccounts.saveLogin("http://127.0.0.1:9", "yiwei", "", "", "家里的飞牛")
        Store.source = "fn"
    }

    private fun home(photos: List<Photo>, error: String? = null, tab: Int = 0) {
        Nav.reset(Route.Home)
        com.hark.shiguang.ui.ViewerReturn.lastKey = null   // 别让上一个用例（大图）把网格滚到半中间
        HomeState.source = "fn"
        HomeState.tab = tab
        HomeState.switching = false
        HomeState.timeline = TimelineSource().apply {
            autoLoad = false
            this.photos.addAll(photos)
            this.error = error
            done = error == null
            stats = photos.count { !it.isVideo } to photos.count { it.isVideo }
            total = photos.size
            val byDay = photos.groupBy { it.day }
            days = byDay.map { (d, l) -> val p = d.split(':'); DayCount(p[0].toInt(), p[1].toInt(), p[2].toInt(), l.size) }
            months = byDay.keys.groupBy { it.take(7) }.map { (m, ds) -> m to ds.sumOf { byDay[it]!!.size } }
        }
    }

    private val colors = listOf(0xFF7FA6C9, 0xFFE3B37A, 0xFF8DBF8B, 0xFFC98B9F, 0xFF9C8FD1, 0xFF6FB7B0, 0xFFD9906A, 0xFF5D7FA8).map { it.toInt() }

    /** 三天、共 30 张的假照片（含视频、实况、收藏角标）。有原生图形时生成渐变小图，Coil 从本机文件读。 */
    private fun fakePhotos(): List<Photo> {
        val dir = File(App.ctx.cacheDir, "shots").apply { mkdirs() }
        val days = listOf("2026:12:06" to 11, "2026:11:28" to 9, "2026:10:03" to 10)
        var id = 0
        return days.flatMap { (day, n) ->
            (0 until n).map { k ->
                val i = id++
                val url = if (native) thumb(dir, i) else ""
                Photo(id = i, uuid = "u$i", isVideo = i % 7 == 3, isLive = i % 9 == 5, fileName = "IMG_$i.jpg", time = "$day %02d:%02d:00".format(18 - k % 10, k),
                    width = 4032, height = 3024, duration = if (i % 7 == 3) 37 + i else 0, collected = i % 8 == 1, thumbS = url, thumbM = url, original = url,
                    video = null, make = "", model = "", fNumber = "", exposure = "", iso = "", focal = "", size = 2_400_000L, geo = if (k == 0) "中国,浙江省,杭州市" else "", path = "/照片/IMG_$i.jpg")
            }
        }
    }

    private fun thumb(dir: File, i: Int): String {
        val f = File(dir, "p$i.jpg")
        if (!f.exists()) {
            val b = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 240f, 240f, colors[i % colors.size], colors[(i * 3 + 2) % colors.size], Shader.TileMode.CLAMP) })
            c.drawCircle(60f + (i * 37) % 120, 70f + (i * 53) % 100, 34f, Paint().apply { color = 0x66FFFFFF; isAntiAlias = true })
            f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
        return "file://" + f.absolutePath
    }

    /** 假曲库：写成 App 自己的库文件（config.json / library.json），和真机读到的一样走 MusicLib 的加载路径。 */
    private fun fakeMusic() {
        val key = "fn:" + NasAccounts.currentId
        Music.forget(key)
        // 刚扫过：进音乐页不触发后台扫描（会去连 NAS）
        Store.putStr("music.last.$key", System.currentTimeMillis().toString())
        val dir = File(App.ctx.filesDir, "fn/${NasAccounts.currentId}/music").apply { mkdirs() }
        File(dir, "config.json").writeText(JSONObject().put("dirs", JSONArray().put(JSONObject().put("path", "/音乐").put("name", "音乐"))).toString())
        val songs = listOf(
            Triple("晴天", "周杰伦", "flac"), Triple("后来", "刘若英", "mp3"), Triple("夜空中最亮的星", "逃跑计划", "ape"), Triple("平凡之路", "朴树", "flac"),
            Triple("小幸运", "田馥甄", "m4a"), Triple("稻香", "周杰伦", "wav"), Triple("光年之外（电影《太空旅客》中文推广曲）", "G.E.M. 邓紫棋", "flac"),
            Triple("成都", "赵雷", "mp3"), Triple("Hotel California", "Eagles", "dsf"), Triple("红豆", "王菲", "flac"), Triple("起风了", "买辣椒也用券", "ogg"),
            Triple("海阔天空", "Beyond", "wma"), Triple("消愁", "毛不易", "mp3"), Triple("Yellow", "Coldplay", "flac"),
        )
        val arr = JSONArray()
        songs.forEachIndexed { i, (t, a, ext) ->
            arr.put(Track(id = "t$i", path = "/音乐/$a - $t.$ext", name = "$a - $t.$ext", size = 30_000_000L, mtime = 1_700_000_000_000L + i, title = t, artist = a,
                album = "精选", durationMs = 240_000L + i * 7_000L, codec = ext, folder = "/音乐", tagged = true, scanned = true, online = true, tagVer = Music.TAG_VER).json())
        }
        File(dir, "library.json").writeText(arr.toString())
    }
}

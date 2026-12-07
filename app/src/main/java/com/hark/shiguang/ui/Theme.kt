package com.hark.shiguang.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hark.shiguang.R
import com.hark.shiguang.Store

/*
 * 1.7.0 设计语言 v2「液态玻璃 + 沉浸照片」（完整规范见 docs/DESIGN.md）。
 * 用户 2026-11-26：「现在的 UI 变化并不大，我要完全不同的」。照片铺满、导航与面板是悬浮的玻璃、背景是极深的蓝黑
 * （浅色为带冷调的近白）并带从照片取色的环境光晕；强调色更饱和、更亮。
 * 风格：玻璃 = 半透明 + 模糊 + 高光边（Android 12 以下降级外观，见 Glass.kt）。1.7.29 删掉「简洁」风格：旧存储键 ui.style 不再读取，
 * 之前选了简洁（"flat"）的用户自动用玻璃。
 * 对比度由 /workspace/work/yiwei-album-iteration/redesign/contrast_v2.py 计算，数值写在 DESIGN.md §2。
 */
enum class ThemeMode(val title: String) { LIGHT("浅色"), DARK("深色"), SYSTEM("跟随系统") }

/** [color] 用于深色主题（亮一档），[soft] 用于浅色主题（暗一档）；两者作文字时对卡片面都 ≥ 4.5:1。 */
data class Accent(val name: String, val color: Color, val soft: Color)
// 1.7.0：比 1.6 更饱和、更亮（深色档在近黑底上 ≥ 6.5:1，按钮字用近黑；浅色档按钮字用白 ≥ 5.3:1）
val Accents = listOf(
    Accent("蓝", Color(0xFF5EA2FF), Color(0xFF1D5BE0)),
    Accent("绿", Color(0xFF34DB8C), Color(0xFF0B7A4A)),
    Accent("橙", Color(0xFFFF9A3D), Color(0xFFAD4F00)),
    Accent("粉", Color(0xFFFF6B9E), Color(0xFFC0185A)),
    Accent("紫", Color(0xFFA68BFF), Color(0xFF6A3DE8)),
    // 索引 5「石墨」：不带色相（冷调），让照片成为唯一的颜色
    Accent("石墨", Color(0xFFDDE3EE), Color(0xFF2A3040)),
)

data class Palette(
    val dark: Boolean,
    val bg: Color, val surface: Color, val surface2: Color, val line: Color,
    val text: Color, val sub: Color, val faint: Color,
    val accent: Color, val accent2: Color, val onAccent: Color,
    /** 1.7.0：照片铺满——网格间隙 1.5dp、缩略图直角。 */
    val gap: Dp = 1.5.dp, val corner: Dp = 0.dp, val card: Dp = 24.dp,
    val display: FontFamily = FontFamily.Default,
)

/** 深色主题的强调色是亮色，按钮上的字用近黑（白字对比度只有 2 左右）。 */
private val InkOnAccent = Color(0xFF070A12)

// 玻璃 · 浅色：带冷调的近白。text/surface 18.5，sub/bg 6.8，faint/bg 3.3
private fun lightGlassPalette(a: Accent) = Palette(
    false, bg = Color(0xFFEEF2F8), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFE3E8F1), line = Color(0x14000000),
    text = Color(0xFF0E1320), sub = Color(0xFF4B5468), faint = Color(0xFF7A8498),
    accent = a.soft, accent2 = a.color, onAccent = Color.White, display = Type.numFamily,
)

// 玻璃 · 深色：极深的蓝黑，层级靠玻璃（半透明 + 高光边），不靠阴影。text/bg 18.1，sub/surface 8.1
private fun darkGlassPalette(a: Accent) = Palette(
    true, bg = Color(0xFF070A12), surface = Color(0xFF121827), surface2 = Color(0xFF1B2335), line = Color(0x1AFFFFFF),
    text = Color(0xFFF3F5FA), sub = Color(0xFFA7B0C2), faint = Color(0xFF737D92),
    accent = a.color, accent2 = a.soft, onAccent = InkOnAccent, display = Type.numFamily,
)

/**
 * 1.7.30：主题存储值的解析集中在这里（纯函数，ThemeStateTest 覆盖）。任何读不懂的旧值都回落默认，绝不抛异常：
 * - themeMode：大小写、首尾空格都认；未知值（旧版本或手改）→ 深色。
 * - accent：越界（旧版本有过更多 / 更少的强调色）→ 夹到合法范围；负数 → 0。
 * 存储格式不变（themeMode 字符串、accent 整数）。
 */
internal object ThemePrefs {
    val DEFAULT_MODE = ThemeMode.DARK
    fun parseMode(raw: String?): ThemeMode {
        val k = raw?.trim()?.uppercase(java.util.Locale.ROOT).orEmpty()
        return ThemeMode.values().firstOrNull { it.name == k } ?: DEFAULT_MODE
    }
    fun accentIndex(raw: Int?): Int = (raw ?: 0).coerceIn(0, Accents.lastIndex)
    fun isDark(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) { ThemeMode.LIGHT -> false; ThemeMode.DARK -> true; ThemeMode.SYSTEM -> systemDark }
    fun palette(mode: ThemeMode, accent: Int, systemDark: Boolean): Palette {
        val a = Accents[accentIndex(accent)]
        return if (isDark(mode, systemDark)) darkGlassPalette(a) else lightGlassPalette(a)
    }
}

/**
 * 1.7.30：把动画值变成合法的颜色透明度。弹簧（Motion.liquid / pop / materialize…）会过冲到 1 以上或回弹到 0 以下，
 * Compose 的 Color.copy(alpha = 1.08f) 直接抛 IllegalArgumentException（「alpha = 1.08 outside the range」）——
 * 1.7.9–1.7.29 点强调色色球闪退就是这个。凡是拿动画值当 alpha 的地方都过一遍它。NaN → 0。
 */
fun unitAlpha(v: Float): Float = if (v.isNaN()) 0f else v.coerceIn(0f, 1f)

object ThemeState {
    var mode by mutableStateOf(ThemePrefs.parseMode(runCatching { Store.themeMode }.getOrNull()))
    var accent by mutableIntStateOf(ThemePrefs.accentIndex(runCatching { Store.accent }.getOrNull()))
    var systemDark by mutableStateOf(true)
    val isDark: Boolean get() = ThemePrefs.isDark(mode, systemDark)
    val current: Palette get() = ThemePrefs.palette(mode, accent, systemDark)
    fun pickMode(m: ThemeMode) { mode = m; runCatching { Store.themeMode = m.name } }
    fun pickAccent(i: Int) { val k = ThemePrefs.accentIndex(i); accent = k; runCatching { Store.accent = k } }
    fun reload() {
        mode = ThemePrefs.parseMode(runCatching { Store.themeMode }.getOrNull())
        accent = ThemePrefs.accentIndex(runCatching { Store.accent }.getOrNull())
    }
}

/** Theme tokens. Every getter reads snapshot state, so composables recompose on theme switch. */
object C {
    val P: Palette get() = ThemeState.current
    val Bg get() = P.bg
    val Surface get() = P.surface
    val Surface2 get() = P.surface2
    val Line get() = P.line
    val Text get() = P.text
    val Sub get() = P.sub
    val Faint get() = P.faint
    val Accent get() = P.accent
    val Accent2 get() = P.accent2
    val OnAccent get() = P.onAccent
    /** 强调色的浅底（选中的胶囊、底栏选中块）：强调色 14%。 */
    val AccentSoft get() = P.accent.copy(alpha = if (P.dark) 0.16f else 0.12f)
    // 功能色：只表达含义（成功 / 警告 / 错误），比原来低一档饱和度，放进中性界面里不跳
    val Orange get() = if (P.dark) Color(0xFFFF9A3D) else Color(0xFFAD4F00)
    val Violet get() = if (P.dark) Color(0xFFA68BFF) else Color(0xFF6A3DE8)
    val Gold get() = if (P.dark) Color(0xFFF7C64A) else Color(0xFF8A6410)
    val Green get() = if (P.dark) Color(0xFF34DB8C) else Color(0xFF0B7A4A)
    val Pink get() = if (P.dark) Color(0xFFFF6B9E) else Color(0xFFC0185A)
    val Blue get() = if (P.dark) Color(0xFF5EA2FF) else Color(0xFF1D5BE0)
    val Danger get() = if (P.dark) Color(0xFFFF6B5E) else Color(0xFFC4372B)
    /** 1.7.0：玻璃上的文字。玻璃后面的内容在变，次要文字不用灰色，用正文色 78%（最差背景下仍 ≥ 4.8:1，见 contrast_v2.py）。 */
    val OnGlass get() = P.text
    val OnGlassSub get() = P.text.copy(alpha = 0.78f)
    val Scrim: Brush get() = Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))
    val TopScrim: Brush get() = Brush.verticalGradient(listOf(P.bg, P.bg.copy(alpha = 0.92f), P.bg.copy(alpha = 0f)))
    /** 不带强调色的小控件底（圆形按钮、未选中胶囊）。 */
    val Chip get() = if (P.dark) Color(0x14FFFFFF) else Color(0x0D000000)
    val Gap get() = P.gap
    val Corner get() = P.corner
    val Card get() = P.card
}

/**
 * 间距：4 的倍数，同组小、组间大（unslop §1、layout-system）。页面左右边距 16，卡片内边距 16，列表行最小高 56。
 */
object Space {
    val xxs = 2.dp; val xs = 4.dp; val s = 8.dp; val m = 12.dp; val l = 16.dp; val xl = 24.dp; val xxl = 32.dp; val xxxl = 48.dp
    /** Page side margin. */
    val page = 16.dp
    /** Minimum touch target (Material 48 dp). */
    val touch = 48.dp
    /** 列表行 / 设置行最小高度。 */
    val row = 56.dp
}

/** 圆角（unslop §7 嵌套圆角：内圆角 = 外圆角 − 内边距，最小 4）。 */
object Radius {
    /** 照片缩略图（1.7.0 照片铺满：直角）。 */
    val photo = 0.dp
    /** 角标、小徽章。 */
    val xs = 6.dp
    /** 胶囊、小控件、分段内的选中块。 */
    val s = 10.dp
    /** 按钮、输入框、列表行按压底。 */
    val m = 14.dp
    /** 卡片、封面（= C.Card）。1.7.0：20 → 24。 */
    val l = 24.dp
    /** 底部面板上沿、对话框。1.7.0：28 → 32（玻璃面板）。 */
    val sheet = 32.dp
}

/** 旧字号 token（保留给已有调用）。新代码用 MaterialTheme.typography 的角色。 */
/**
 * 1.7.46（审计 P2-6）：压在照片 / 海报上的半透明黑（角标底、遮罩、渐变），与深浅主题无关——照片上永远是深色底白字。
 * 页面里不再写裸 Color(0x…000000)。
 */
object OnPhoto {
    /** 角标、已看完圆标的底（60%）。 */
    val badge = Color(0x99000000)
    /** 未选中勾选圈、返回钮的底（33%）。 */
    val soft = Color(0x55000000)
    /** 播放钮圆底（40%）。 */
    val button = Color(0x66000000)
    /** 选择圈未选中（20%）。 */
    val faint = Color(0x33000000)
    /** 底部渐变终点：标题压在照片上（70%）。 */
    val scrimBottom = Color(0xB3000000)
    /** 更深的底部渐变（72%，大图标题）。 */
    val scrimDeep = Color(0xB8000000)
    /** 海报底部渐变（55%）。 */
    val scrimPoster = Color(0x8C000000)
    /** 顶部渐变（50%）。 */
    val scrimTop = Color(0x80000000)
    /** 文字阴影（45%）。 */
    val textShadow = Color(0x73000000)
}

/** 1.7.46：存储空间环形图的分类色（数据可视化的分类色，深浅主题通用，已与卡片底对比检查）。 */
object ChartColors {
    val video = Color(0xFFF5A524)
    val other = Color(0xFFEF5DA8)
    val media = Color(0xFF8B7CFF)
    val index = Color(0xFF2EC4A6)
}

object TextSize {
    val caption = 12.sp; val body = 14.sp; val bodyL = 15.sp; val title = 17.sp; val headline = 20.sp; val display = 32.sp
}

/**
 * 字体（typography-system、unslop §5）：中文正文用系统字体；数字与拉丁字母的展示位（月份大标题、年份、时长、计数）
 * 用 Allo（SIL OFL 1.1，只取了 ASCII 子集，约 28 KB/字重），并开 tabular 等宽数字，滚动时数字不跳。
 * Allo 没有的字（中文）由系统字体按字回退。
 */
object Type {
    val numFamily: FontFamily = FontFamily(
        Font(R.font.allo_num_medium, FontWeight.Medium),
        Font(R.font.allo_num_semibold, FontWeight.SemiBold),
        Font(R.font.allo_num_semibold, FontWeight.Bold),
    )
    const val TNUM = "tnum"
    /** 计数、时长、文件大小等：系统字体 + 等宽数字。 */
    val num: TextStyle get() = TextStyle(fontFeatureSettings = TNUM)
    /** 照片上的时长角标。 */
    val badge: TextStyle get() = TextStyle(fontFamily = numFamily, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp, fontFeatureSettings = TNUM)
}

/**
 * 1.7.0 字号阶梯 v2：大标题极大且紧（负字距约 −0.035em、粗体），正文不变。层级 = 极大的展示字 + 正常正文，
 * 中间的小标题大号粗体左对齐，不加小字说明。数字 / 拉丁字母走 Allo（等宽数字），中文由系统字体回退。
 */
private fun typo(p: Palette) = Typography(
    displayLarge = TextStyle(fontFamily = Type.numFamily, fontSize = 60.sp, lineHeight = 62.sp, fontWeight = FontWeight.Bold, letterSpacing = (-2.2).sp, color = p.text, fontFeatureSettings = Type.TNUM),
    displayMedium = TextStyle(fontFamily = Type.numFamily, fontSize = 46.sp, lineHeight = 50.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.6).sp, color = p.text, fontFeatureSettings = Type.TNUM),
    displaySmall = TextStyle(fontFamily = Type.numFamily, fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.3).sp, color = p.text, fontFeatureSettings = Type.TNUM),
    headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.9).sp, color = p.text),
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, color = p.text),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, color = p.text),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, color = p.text),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = p.text),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = p.text),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, color = p.text),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, color = p.text),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp, color = p.sub),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = p.text),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = p.sub),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = p.sub, letterSpacing = 0.2.sp),
)

/**
 * 动效（emil-design-eng、interaction-physics、animate、choreograph、android.md）。所有动画参数集中在这里，页面不写裸数值。
 * - 按压：按下快（无回弹、约 100 ms 到位），松手稍慢带一点点余量；缩放 0.97（大卡片 0.985），不从 0 放大。
 * - 状态变化（颜色、选中）：180 ms 强 ease-out。进入 240 ms，退出更快 160 ms。
 * - 面板 / 页面 / 大图：弹簧（可被手势打断并保留速度），bounce ≤ 0.1。
 * - 系统「移除动画」（开发者选项动画时长 0）或「关闭动画」时 [reduced] = true：位移、缩放改成直接切换，只保留短淡入淡出。
 */
object Motion {
    /** 由 [ShiGuangTheme] 每次组合时从系统动画时长缩放读取。 */
    var reduced by mutableStateOf(false)
        internal set

    /** emil-design-eng 的强 ease-out：cubic-bezier(0.23, 1, 0.32, 1)。 */
    val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    /** 屏幕内位移：ease-in-out。 */
    val EaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    const val FAST = 120
    const val STATE = 180
    const val ENTER = 240
    const val EXIT = 160
    const val PAGE = 300
    /** 列表进入的错开间隔（30–80 ms，只给前几项）。 */
    const val STAGGER = 32
    const val STAGGER_MAX = 6

    const val PRESS_SCALE = 0.97f
    const val PRESS_SCALE_LARGE = 0.985f

    fun <T> pressIn(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 1f, stiffness = 1600f)
    fun <T> pressOut(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.75f, stiffness = 900f)
    /** 颜色 / 透明度 / 选中态。减少动画时仍保留（颜色变化不会引起晕动）。 */
    fun <T> state(): FiniteAnimationSpec<T> = tween(if (reduced) 90 else STATE, easing = EaseOut)
    fun <T> enter(): FiniteAnimationSpec<T> = if (reduced) tween(90) else tween(ENTER, easing = EaseOut)
    fun <T> exit(): FiniteAnimationSpec<T> = if (reduced) tween(60) else tween(EXIT, easing = EaseOut)
    /** 位移类（开关钮、指示块滑动）：临界阻尼弹簧，约 250 ms 到位。 */
    fun <T> move(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 1f, stiffness = 700f)
    /** 底部面板 / 对话框弹出：bounce 0.1。 */
    fun <T> sheet(): FiniteAnimationSpec<T> = if (reduced) tween(90) else spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
    /** 页面转场的缩放弹簧（1.7.12 起是缩放 + 淡入，见 [pageEnter]）。 */
    fun <T> page(): FiniteAnimationSpec<T> = if (reduced) tween(90) else spring(dampingRatio = 1f, stiffness = 420f)
    /** 大图打开 / 关闭（共享元素式放大）：带一点点余量。 */
    fun <T> zoom(): FiniteAnimationSpec<T> = if (reduced) tween(90) else spring(dampingRatio = 0.86f, stiffness = 320f)
    /** 1.7.0 玻璃指示器 / 气泡：明显的弹性（bounce ≈ 0.35），移动中横向拉伸。 */
    fun <T> liquid(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.62f, stiffness = 380f)
    /** 1.7.0 玻璃出现：缩放 + 透明度一起（「材质到来」，不只是淡入）。 */
    fun <T> materialize(): FiniteAnimationSpec<T> = if (reduced) tween(90) else spring(dampingRatio = 0.72f, stiffness = 520f)
    /**
     * 1.7.26 强调弹跳（收藏心形、底栏图标选中、勾选、成功提示的勾）：bounce ≈ 0.5，约 350 ms 落定，比 [liquid] 更脆。
     * 只用于「刚刚发生了一件事」的一次性反馈，不用于位移。移除动画时直接到位。
     */
    fun <T> pop(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.5f, stiffness = 600f)
    /** 1.7.26 手势松手后的归位（大图双击缩放、拖动回弹）：几乎不过冲，跟手后的「落定」。 */
    fun <T> settle(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.9f, stiffness = 500f)
    /** 1.7.26 慢呼吸（正在播放封面随播放 / 暂停轻缩）：柔和、不抢眼。 */
    fun <T> breathe(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.8f, stiffness = 260f)
    /** 1.7.36 迷你播放条 → 正在播放「容器展开」：bounce 很小，约 420 ms 落定。 */
    fun <T> expand(): FiniteAnimationSpec<T> = if (reduced) tween(90) else spring(dampingRatio = 0.86f, stiffness = 380f)
    /** M3 Emphasized accelerate：收起 / 退出。 */
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    /** 1.7.36 正在播放 → 迷你播放条「收起」：300 ms 加速退出。 */
    fun <T> collapse(): FiniteAnimationSpec<T> = tween(if (reduced) 90 else 300, easing = if (reduced) LinearEasing else EmphasizedAccelerate)
    // ---------------------------------------------------------------- 1.7.75 液态玻璃光学（Glass.kt GlassLens）
    // 弹簧取自 Liquid Glass UI（github.com/bilalgursen/liquid-glass，MIT）engine.ts 的 SPRINGS / LIGHT：
    // 它的弹簧写作 ω（rad/s）+ ζ（阻尼比），换成 Compose：stiffness = ω²，dampingRatio = ζ。
    /** 按压：SPRINGS.press ω16 ζ0.6。 */
    fun <T> lensPress(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.6f, stiffness = 256f)
    /** 膨胀的宽：SPRINGS.hoverX ω17 ζ0.42；高用 [lensSwellY]，两者速度不同、不同步过冲，玻璃像一滴液体那样晃一下。 */
    fun <T> lensSwellX(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.42f, stiffness = 289f)
    /** 膨胀的高：SPRINGS.hoverY ω12 ζ0.34。 */
    fun <T> lensSwellY(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.34f, stiffness = 144f)
    /** 选中透镜滑到新的一项：SPRINGS.slide ω14 ζ0.75。 */
    fun <T> lensSlide(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.75f, stiffness = 196f)
    /** 跟手（高光跟着手指）：SPRINGS.drag ω40 ζ≈1。 */
    fun <T> lensDrag(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 1f, stiffness = 1600f)
    /** 按下时高光亮起：LIGHT.rise 0.24 s、riseBounce 0.2 → ω = 2π/0.24 ≈ 26.2，ζ = 0.8。 */
    fun <T> lightRise(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.8f, stiffness = 686f)
    /** 松手后高光熄灭：LIGHT.fade 0.42 s、无回弹 → ω ≈ 15，ζ = 1。 */
    fun <T> lightFade(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 1f, stiffness = 224f)

    /** 1.7.26 一次性装饰动画（收藏粒子、成功勾的描线）的时长；移除动画时调用方不播。 */
    const val BURST = 520
    /** 按下底栏图标时缩到的比例（比卡片的 [PRESS_SCALE] 更明显：图标小、需要看得出）。 */
    const val PRESS_SCALE_ICON = 0.86f

    /** 列表 / 面板内容进入时上浮的距离。 */
    val RISE = 8.dp

    // ---------------------------------------------------------------- 1.7.12 统一页面转场（DESIGN §7）
    /** 进栈时新页面从这个比例放大到位；出栈时被弹出的页面缩到这个比例淡出。 */
    const val PAGE_SCALE_IN = 0.92f
    /** 进栈时下层页面放大到这个比例淡出（「往里走」）；出栈时露出来的页面从这个比例缩回到位。 */
    const val PAGE_SCALE_OUT = 1.04f
    /** 照片网格首屏错落淡入：每格按（行 + 列）延迟这么多 ms，单格淡入 [GRID_INTRO_CELL] ms，只给前 [GRID_INTRO_MAX] 格。 */
    const val GRID_INTRO_STEP = 22
    const val GRID_INTRO_CELL = 280
    const val GRID_INTRO_MAX = 60

    /** 普通页面进入：缩放 + 淡入。[forward] = 进栈。移除动画时只做 90ms 淡入。 */
    fun pageEnter(forward: Boolean): androidx.compose.animation.EnterTransition =
        if (reduced) androidx.compose.animation.fadeIn(tween(90))
        else androidx.compose.animation.fadeIn(tween(ENTER, delayMillis = if (forward) 40 else 0, easing = EaseOut)) +
            androidx.compose.animation.scaleIn(page(), initialScale = if (forward) PAGE_SCALE_IN else PAGE_SCALE_OUT)

    /** 普通页面离开：缩放 + 淡出。[forward] = 进栈（离开的是下层页面）。 */
    fun pageExit(forward: Boolean): androidx.compose.animation.ExitTransition =
        if (reduced) androidx.compose.animation.fadeOut(tween(60))
        else androidx.compose.animation.fadeOut(tween(if (forward) PAGE - 60 else EXIT, easing = EaseOut)) +
            androidx.compose.animation.scaleOut(page(), targetScale = if (forward) PAGE_SCALE_OUT else PAGE_SCALE_IN)

    /** 大图 / 播放器（不是从缩略图打开时）：放大淡入；关闭时略缩淡出。 */
    fun mediaEnter(): androidx.compose.animation.EnterTransition =
        if (reduced) androidx.compose.animation.fadeIn(tween(90))
        else androidx.compose.animation.fadeIn(enter()) + androidx.compose.animation.scaleIn(zoom(), initialScale = 0.94f)
    fun mediaExit(): androidx.compose.animation.ExitTransition =
        if (reduced) androidx.compose.animation.fadeOut(tween(60))
        else androidx.compose.animation.fadeOut(exit()) + androidx.compose.animation.scaleOut(exit(), targetScale = 0.96f)

    /** 1.7.32 首页 Tab 切换：旧页 [TAB_OUT] ms 快速淡出，新页延后 [TAB_IN_DELAY] ms、用 [TAB_IN] ms 淡入——两页几乎不同时半透明叠着（不再重影）。移除动画时直接切换。 */
    const val TAB_OUT = 90
    const val TAB_IN = 170
    const val TAB_IN_DELAY = 50
    fun tabEnter(): androidx.compose.animation.EnterTransition =
        if (reduced) androidx.compose.animation.EnterTransition.None else androidx.compose.animation.fadeIn(tween(TAB_IN, delayMillis = TAB_IN_DELAY, easing = EaseOut))
    fun tabExit(): androidx.compose.animation.ExitTransition =
        if (reduced) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.fadeOut(tween(TAB_OUT, easing = EaseOut))

    /** 首页 Tab 切换：内容交叉淡入（不位移）。移除动画时直接切换。1.7.32 起首页改用 [tabEnter] / [tabExit]。 */
    fun <T> crossfade(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(220, easing = EaseOut)
}

@Composable
fun ShiGuangTheme(content: @Composable () -> Unit) {
    ThemeState.systemDark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    // 每次回到前台都重读系统「移除动画」：在系统里开关后不用重启 App
    fun readReduced() = runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) Motion.reduced = readReduced() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Motion.reduced = remember(ThemeState.systemDark) { readReduced() }
    val p = ThemeState.current
    val bg by animateColorAsState(p.bg, Motion.state(), label = "bg")
    val scheme = if (p.dark) darkColorScheme(
        primary = p.accent, secondary = p.accent2, tertiary = p.accent2, background = p.bg, surface = p.surface,
        surfaceVariant = p.surface2, onBackground = p.text, onSurface = p.text, onPrimary = p.onAccent,
        surfaceContainer = p.surface, surfaceContainerHigh = p.surface2, surfaceContainerHighest = p.surface2, surfaceContainerLow = p.surface,
        surfaceContainerLowest = p.bg, onSurfaceVariant = p.sub, outline = p.faint, outlineVariant = p.line,
        primaryContainer = p.accent.copy(alpha = 0.16f).compositeOver(p.surface), onPrimaryContainer = p.text, error = Color(0xFFFF6B5E),
    ) else lightColorScheme(
        primary = p.accent, secondary = p.accent2, tertiary = p.accent2, background = p.bg, surface = p.surface,
        surfaceVariant = p.surface2, onBackground = p.text, onSurface = p.text, onPrimary = p.onAccent,
        surfaceContainer = p.surface, surfaceContainerHigh = p.surface2, surfaceContainerHighest = p.surface2, surfaceContainerLow = p.surface,
        surfaceContainerLowest = p.bg, onSurfaceVariant = p.sub, outline = p.faint, outlineVariant = p.line,
        primaryContainer = p.accent.copy(alpha = 0.12f).compositeOver(p.surface), onPrimaryContainer = p.text, error = Color(0xFFC4372B),
    )
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(Radius.xs), small = RoundedCornerShape(Radius.s), medium = RoundedCornerShape(Radius.m),
        large = RoundedCornerShape(Radius.l), extraLarge = RoundedCornerShape(Radius.sheet),
    )
    // 1.7.0 环境光晕：颜色从当前照片 / 封面取（Ambient.target），缓慢过渡
    val amb by animateColorAsState(Ambient.target ?: p.accent, tween(if (Motion.reduced) 0 else 1400), label = "ambient")
    SideEffect { Ambient.shown = amb }
    MaterialTheme(colorScheme = scheme, typography = typo(p), shapes = shapes) {
        Box(Modifier.fillMaxSize().background(bg).ambientGlow()) { content() }
    }
}

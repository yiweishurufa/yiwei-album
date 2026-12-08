package com.hark.shiguang.ui

import com.hark.shiguang.suspendRunCatching
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Outline
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * 1.7.0 v2「液态玻璃」材质（docs/DESIGN.md §4）。
 *
 * 一个组件 [GlassSurface]（或 Modifier.[glass]），四个参数：tint（着色）、blur（模糊半径）、highlight（高光边强度）、shadow（投影）。
 *
 * 真模糊（Android 12 / API 31+，玻璃风格）：页面内容所在的容器挂 Modifier.[glassSource]，把内容录进一个 RenderNode；
 * 浮在它上面的玻璃（底栏、顶栏胶囊、迷你播放条…）各自用一个带 RenderEffect 模糊的小 RenderNode 引用这份内容、
 * 平移到自己的位置再画——只模糊玻璃自己那一块，不对整屏实时模糊。内容滚动时子层的显示列表更新，玻璃里跟着变，
 * 不需要重录。玻璃必须在 glassSource 外面（否则会自己引用自己）；在里面的玻璃用 backdrop = null，走降级外观。
 *
 * 降级（API < 31、没有 backdrop、软件绘制）：更高不透明度的着色（74%）+ 极细噪点 + 高光边——像磨砂玻璃，不会是一块脏灰。
 * 1.7.29：「简洁」风格已删除，界面固定为玻璃；Android 12 以下照旧走上面的降级外观。
 *
 * 数量上限：同屏带真模糊的玻璃 ≤ [Glass.MAX_BLUR] 块（底栏、顶栏胶囊、迷你播放条）；其余玻璃都是降级外观。
 */
object Glass {
    val blurSupported: Boolean get() = Build.VERSION.SDK_INT >= 31
    const val MAX_BLUR = 3

    val BLUR = 22.dp
    val SHADOW = 14.dp

    /** 着色底色：深色 = 深蓝黑，浅色 = 白。 */
    val tint: Color get() = if (C.P.dark) Color(0xFF0D1322) else Color.White
    /** 着色透明度：有真模糊时 58%（模糊层先压暗 / 提亮过，见 [backdropFilter]）；降级 74%。最差背景下文字仍 ≥ 4.5:1（contrast_v2.py）。 */
    fun tintAlpha(blurred: Boolean): Float = if (blurred) 0.58f else 0.74f
    /**
     * 1.7.33（用户 2026-11-28 截图：音乐页最后一行「1376心想事成 / 1首」从底栏后面透出来，和底栏图标叠在一起）：
     * 底部常驻的玻璃（底栏、迷你播放条）着色更实：真模糊 72%、降级 90%。配合首页内容在底栏区域淡出（Home 里的 bottomFade），
     * 图标和文字对比度在最差背景下也 ≥ 4.5:1（浅色：#0E1320 78% 字在 72% 白 + 纯黑背景上约 6.0:1；深色 72% 着色 + 纯白背景约 4.9:1，90% 约 8.5:1）。
     */
    fun tintAlphaSolid(blurred: Boolean): Float = if (blurred) 0.72f else 0.90f

    /** 高光边：上沿亮、下沿弱，像光落在玻璃边上。 */
    fun rimBrush(strength: Float, dark: Boolean = C.P.dark): Brush {
        val top = if (dark) 0.30f else 0.95f
        val bottom = if (dark) 0.08f else 0.45f
        return Brush.verticalGradient(listOf(Color.White.copy(alpha = top * strength), Color.White.copy(alpha = 0.04f * strength), Color.White.copy(alpha = bottom * strength)))
    }

    /** 1.7.75 着色器边缘光强度：参考库 rimIntensity 0.55（深色）；浅色玻璃是白底，白光要更亮才看得出（沿用旧高光边的 0.95）。 */
    fun rimStrength(highlight: Float, dark: Boolean): Float = highlight * (if (dark) 0.55f else 0.95f)

    /** 玻璃内上半部的柔光（「镜面反光」），只在玻璃风格下画。 */
    fun sheenBrush(h: Float, dark: Boolean = C.P.dark): Brush = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (dark) 0.10f else 0.35f), 0.55f to Color.Transparent, startY = 0f, endY = h)

    private var noise: ImageBitmap? = null
    /** 72×72 的随机细噪点（白黑各半、透明度 ≤ 7%），平铺；降级玻璃上用它去掉「塑料感」。 */
    fun noiseBrush(): ShaderBrush {
        val img = noise ?: run {
            val n = 72
            val rnd = java.util.Random(7)
            val px = IntArray(n * n) {
                val a = rnd.nextInt(18)
                if (rnd.nextBoolean()) android.graphics.Color.argb(a, 255, 255, 255) else android.graphics.Color.argb(a, 0, 0, 0)
            }
            android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap().also { noise = it }
        }
        return ShaderBrush(ImageShader(img, TileMode.Repeated, TileMode.Repeated))
    }
}

/** 一个可被玻璃「看到」的内容区（见文件头）。 */
@Stable
class GlassBackdrop {
    internal var node: Any? = null
    internal var ready = false
    /** 正在录制时，任何引用它的玻璃都不画模糊层（防止玻璃误放进 glassSource 里面时自己引用自己）。 */
    internal var recording = false
    internal var origin by mutableStateOf(Offset.Zero)
}

/** 把这块内容录成玻璃可以引用的 RenderNode（API 31+；其余情况原样绘制）。 */
fun Modifier.glassSource(b: GlassBackdrop): Modifier =
    if (Build.VERSION.SDK_INT < 31) this
    else this.onGloballyPositioned { b.origin = it.positionInRoot() }
        .drawWithContent { if (!BackdropImpl.record(this, b)) { b.ready = false; drawContent() } }

private class GlassHolder {
    var node: Any? = null
    var radius = -1f
    var dark: Boolean? = null
    var pos by mutableStateOf(Offset.Zero)
    // 1.7.75 光学（API 33+）：上一次的折射参数和据此建好的 RenderEffect（参数不变就复用，静止时不重建）
    var lensKey: Any? = null
    var lensFx: Any? = null
    var applied: Any? = null
}

/**
 * 玻璃材质。[backdrop] 为 null 或系统不支持时走降级外观。[highlight] 0–1 为高光边强度；[shadow] 为投影高度（只画在形状外面，
 * 不会透过半透明的玻璃看到投影）。
 */
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(Radius.sheet),
    backdrop: GlassBackdrop? = null,
    tint: Color = Color.Unspecified,
    blur: Dp = Glass.BLUR,
    shadow: Dp = Glass.SHADOW,
    highlight: Float = 1f,
    onDark: Boolean = false,
    solid: Boolean = false,
    lens: GlassLens? = null,
): Modifier = composed {
    val holder = remember { GlassHolder() }
    // onDark：大图查看器、播放器这类永远是黑底的界面，不随浅色主题变白玻璃
    val dark = onDark || C.P.dark
    val baseTint = if (tint.isSpecified) tint else if (onDark) Color(0xFF0D1322) else Glass.tint
    val useBackdrop = backdrop != null && Glass.blurSupported
    (if (useBackdrop) Modifier.onGloballyPositioned { holder.pos = it.positionInRoot() } else Modifier).then(
        Modifier.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val path = Path().apply { addOutline(outline) }
            val shadowPx = shadow.toPx()
            val layers = if (shadowPx > 0f) SkeuoShadow.layers(shadowPx, if (dark) 0.55f else 0.16f) else emptyList()
            val shadowOutlines = layers.map { l -> shape.createOutline(Size(size.width + 2 * l.spread, size.height + 2 * l.spread), layoutDirection, this) }
            val rim = Glass.rimBrush(highlight, dark)
            val sheen = Glass.sheenBrush(size.height, dark)
            val noise = Glass.noiseBrush()
            val stroke = Stroke(1.dp.toPx())
            val blurPx = blur.toPx()
            val corner = cornerOf(outline, size)
            val dp1 = 1.dp.toPx()
            onDrawBehind {
                if (layers.isNotEmpty()) clipPath(path, ClipOp.Difference) {
                    layers.forEachIndexed { i, l ->
                        translate(-l.spread, -l.spread + l.dy) { drawOutline(shadowOutlines[i], Color.Black.copy(alpha = l.alpha)) }
                    }
                }
                val blurred = useBackdrop && backdrop != null && Build.VERSION.SDK_INT >= 31 &&
                    BackdropImpl.draw(this, holder, backdrop, path, blurPx, dark,
                        if (lens != null && Build.VERSION.SDK_INT >= 33) lens.optics(this, corner) else null)
                drawPath(path, baseTint.copy(alpha = baseTint.alpha * (if (solid) Glass.tintAlphaSolid(blurred) else Glass.tintAlpha(blurred))))
                if (!blurred) drawPath(path, noise)
                drawPath(path, sheen)
                // 1.7.75：API 33+ 有光学时，高光边换成着色器画的边缘光 + 菲涅尔 + 跟手镜面高光（见 [GlassLens]）
                val lit = lens != null && Build.VERSION.SDK_INT >= 33 &&
                    LensImpl.drawLight(this, corner, dp1, Glass.rimStrength(highlight, dark), lens.lightNow(size), 0f)
                if (!lit) drawPath(path, rim, style = stroke)
            }
        })
}

/** 统一的玻璃容器：材质画在后面，内容按 [shape] 裁剪。 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radius.sheet),
    backdrop: GlassBackdrop? = null,
    tint: Color = Color.Unspecified,
    blur: Dp = Glass.BLUR,
    shadow: Dp = Glass.SHADOW,
    highlight: Float = 1f,
    onDark: Boolean = false,
    solid: Boolean = false,
    lens: GlassLens? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.glass(shape, backdrop, tint, blur, shadow, highlight, onDark, solid, lens).clip(shape), content = content)
}

/**
 * 按压时玻璃轻微形变：横向鼓出、纵向压扁（像按在一滴液体上），松手带弹性回位。移除动画时只做透明度提示。
 */
fun Modifier.glassPress(interaction: InteractionSource, amount: Float = 1f): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val t by animateFloatAsState(if (pressed) 1f else 0f, if (pressed) Motion.pressIn() else Motion.liquid(), label = "glassPress")
    graphicsLayer {
        if (Motion.reduced) { alpha = 1f - 0.12f * t; return@graphicsLayer }
        scaleX = 1f + 0.035f * amount * t
        scaleY = 1f - 0.05f * amount * t
    }
}

@RequiresApi(31)
private object BackdropImpl {
    fun record(scope: ContentDrawScope, b: GlassBackdrop): Boolean {
        val nc = scope.drawContext.canvas.nativeCanvas
        if (!nc.isHardwareAccelerated) return false
        val w = scope.size.width.toInt(); val h = scope.size.height.toInt()
        if (w <= 0 || h <= 0) return false
        val node = (b.node as? RenderNode) ?: RenderNode("glassSource").also { b.node = it }
        node.setPosition(0, 0, w, h)
        val rc = node.beginRecording()
        b.recording = true
        try {
            scope.draw(scope, scope.layoutDirection, androidx.compose.ui.graphics.Canvas(rc), scope.size) { scope.drawContent() }
        } finally { node.endRecording(); b.recording = false }
        nc.drawRenderNode(node)
        b.ready = true
        return true
    }

    /** 模糊层的颜色处理：饱和度 ×1.5；深色压暗到 70%，浅色提亮（×0.75 + 64）——保证玻璃上的字在任何背景上都读得清。 */
    private fun backdropFilter(dark: Boolean): ColorMatrixColorFilter {
        val m = ColorMatrix().apply { setSaturation(1.5f) }
        val k = if (dark) 0.7f else 0.75f
        val add = if (dark) 0f else 64f
        m.postConcat(ColorMatrix(floatArrayOf(k, 0f, 0f, 0f, add, 0f, k, 0f, 0f, add, 0f, 0f, k, 0f, add, 0f, 0f, 0f, 1f, 0f)))
        return ColorMatrixColorFilter(m)
    }

    fun draw(scope: DrawScope, holder: GlassHolder, b: GlassBackdrop, path: Path, blurPx: Float, dark: Boolean, optics: LensOptics? = null): Boolean {
        val src = b.node as? RenderNode ?: return false
        if (!b.ready || b.recording) return false
        val nc = scope.drawContext.canvas.nativeCanvas
        if (!nc.isHardwareAccelerated) return false
        val w = scope.size.width.toInt(); val h = scope.size.height.toInt()
        if (w <= 0 || h <= 0) return false
        val node = (holder.node as? RenderNode) ?: RenderNode("glass").also { holder.node = it }
        // 1.7.75：API 33+ 有光学时在「颜色 ∘ 模糊」外面再链一层 AGSL 折射（先模糊、再按圆角形状把边缘往里弯）。
        val lensFx = if (optics != null && Build.VERSION.SDK_INT >= 33) LensImpl.effect(holder, optics) else null
        if (holder.radius != blurPx || holder.dark != dark || holder.applied !== lensFx) {
            val base = RenderEffect.createChainEffect(
                RenderEffect.createColorFilterEffect(backdropFilter(dark)),
                RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
            node.setRenderEffect(if (lensFx != null) RenderEffect.createChainEffect(lensFx, base) else base)
            holder.radius = blurPx; holder.dark = dark; holder.applied = lensFx
        }
        node.setPosition(0, 0, w, h)
        val rc = node.beginRecording()
        try {
            val o = b.origin; val p = holder.pos
            rc.translate(o.x - p.x, o.y - p.y)
            rc.drawRenderNode(src)
        } finally { node.endRecording() }
        scope.clipPath(path) { drawIntoCanvas { it.nativeCanvas.drawRenderNode(node) } }
        return true
    }
}

/**
 * 1.7.0 环境光晕：页面底色上两团很大的柔光——一团取自当前照片 / 封面（[Ambient.target]，没有时用强调色），一团固定冷蓝。
 * 只在玻璃风格下画；颜色由 [ShiGuangTheme] 缓慢过渡（1.4 s）。
 */
object Ambient {
    /** 想要的光晕颜色；null = 用强调色。 */
    var target by mutableStateOf<Color?>(null)
    /** 正在显示的（过渡中的）颜色，由主题写入。 */
    var shown by mutableStateOf(Color.Unspecified)

    private val cache = android.util.LruCache<String, Int>(96)

    /** 从一张图取一个「有颜色的平均色」：按饱和度加权平均，再把明度 / 饱和度拉到适合做光晕的范围。 */
    suspend fun colorOf(ctx: android.content.Context, url: String): Color? = withContext(Dispatchers.IO) {
        cache.get(url)?.let { return@withContext Color(it) }
        val req = coil.request.ImageRequest.Builder(ctx).data(url).size(32).allowHardware(false).build()
        val bmp = (suspendRunCatching { coil.Coil.imageLoader(ctx).execute(req).drawable }.getOrNull() as? android.graphics.drawable.BitmapDrawable)?.bitmap
            ?: return@withContext null
        val c = AmbientMath.pick(IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }) ?: return@withContext null
        cache.put(url, c)
        Color(c)
    }
}

/** 光晕取色（纯计算，便于单测）。 */
internal object AmbientMath {
    /** 返回 ARGB；全是灰（饱和度都很低）时返回 null，交给强调色。 */
    fun pick(px: IntArray): Int? {
        if (px.isEmpty()) return null
        var r = 0.0; var g = 0.0; var b = 0.0; var wsum = 0.0
        val hsv = FloatArray(3)
        for (p in px) {
            val pr = (p shr 16) and 0xFF; val pg = (p shr 8) and 0xFF; val pb = p and 0xFF
            rgbToHsv(pr, pg, pb, hsv)
            val w = (hsv[1] * hsv[1]) * (0.2 + hsv[2])
            r += pr * w; g += pg * w; b += pb * w; wsum += w
        }
        if (wsum < px.size * 0.01) return null
        rgbToHsv((r / wsum).toInt(), (g / wsum).toInt(), (b / wsum).toInt(), hsv)
        hsv[1] = hsv[1].coerceIn(0.45f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.70f, 0.95f)
        return hsvToRgb(hsv)
    }

    fun rgbToHsv(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f; val gf = g / 255f; val bf = b / 255f
        val max = maxOf(rf, gf, bf); val min = minOf(rf, gf, bf); val d = max - min
        val h = when {
            d == 0f -> 0f
            max == rf -> 60f * (((gf - bf) / d) % 6f)
            max == gf -> 60f * (((bf - rf) / d) + 2f)
            else -> 60f * (((rf - gf) / d) + 4f)
        }
        out[0] = if (h < 0) h + 360f else h
        out[1] = if (max == 0f) 0f else d / max
        out[2] = max
    }

    fun hsvToRgb(hsv: FloatArray): Int {
        val h = hsv[0]; val s = hsv[1]; val v = hsv[2]
        val c = v * s; val x = c * (1 - kotlin.math.abs((h / 60f) % 2f - 1)); val m = v - c
        val (r, g, b) = when ((h / 60f).toInt().coerceIn(0, 5)) {
            0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        fun ch(f: Float) = ((f + m) * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }
}

/** 让环境光晕跟随这张图（离开时不清除，下一张图接着过渡）。 */
@Composable
fun AmbientFrom(url: String?) {
    val ctx = LocalContext.current
    LaunchedEffect(url) { if (url != null) Ambient.colorOf(ctx, url)?.let { Ambient.target = it } }
}

private val CoolGlow = Color(0xFF3D5BFF)

/** 页面底上的环境光晕。 */
fun Modifier.ambientGlow(): Modifier = drawBehind {
    val c = Ambient.shown.takeIf { it.isSpecified } ?: C.Accent
    val dark = C.P.dark
    val r = size.maxDimension * 0.7f
    drawRect(Brush.radialGradient(listOf(c.copy(alpha = if (dark) 0.30f else 0.20f), c.copy(alpha = 0f)),
        center = Offset(size.width * 0.12f, size.height * 0.04f), radius = r))
    drawRect(Brush.radialGradient(listOf(CoolGlow.copy(alpha = if (dark) 0.16f else 0.09f), CoolGlow.copy(alpha = 0f)),
        center = Offset(size.width * 1.0f, size.height * 0.62f), radius = r * 0.85f))
}


/**
 * 玻璃圆钮（44dp，触摸区 48）：顶栏的日历 / 搜索、照片上的操作。[overPhoto] = 压在照片上：深色着色 + 白色图标，不画投影。
 */
@Composable
fun GlassIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, modifier: Modifier = Modifier, overPhoto: Boolean = false,
                    backdrop: GlassBackdrop? = null, tint: Color = Color.Unspecified, onClick: () -> Unit) {
    val inter = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val shape = androidx.compose.foundation.shape.CircleShape
    // 1.7.75：按下像一滴液体鼓起来（glassSwell），API 33+ 背后内容在边缘弯折、手指处亮起镜面高光（GlassLens）
    val lens = rememberGlassLens()
    Box(
        modifier.size(48.dp).glassSwell(lens, 1.4f).glassTouch(lens)
            .clickable(inter, null, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = null) { onClick() }
            .semantics { contentDescription = desc },
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        // 有 backdrop（真模糊）时着色用默认深色玻璃；没有时压在照片上用 60% 黑
        Box(Modifier.size(42.dp).glass(shape, backdrop, tint = if (overPhoto && backdrop == null) Color.Black.copy(alpha = 0.6f) else Color.Unspecified,
            shadow = if (overPhoto) 0.dp else 8.dp, highlight = if (overPhoto) 0.7f else 1f, onDark = overPhoto, lens = lens), contentAlignment = androidx.compose.ui.Alignment.Center) {
            androidx.compose.material3.Icon(icon, null, tint = if (tint.isSpecified) tint else if (overPhoto) Color.White else C.OnGlass, modifier = Modifier.size(21.dp))
        }
    }
}

/**
 * 1.7.0：只画玻璃的高光边（在内容之上），给自身已经是半透明底色的容器用：对话框、底部面板、下拉菜单。
 * 高光只在上沿明显，往下很快淡出，所以面板下边没有亮线。
 */
fun Modifier.glassRim(shape: Shape, strength: Float = 1f, fadeAt: Dp = 56.dp): Modifier =
    this.drawWithCache {
        val dark = C.P.dark   // 在缓存块里读主题状态：深浅色切换时自动重建，不需要 composed
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = Path().apply { addOutline(outline) }
        val rim = Brush.verticalGradient(0f to Color.White.copy(alpha = (if (dark) 0.32f else 0.95f) * strength), 1f to Color.Transparent, startY = 0f, endY = fadeAt.toPx())
        val stroke = Stroke(1.dp.toPx())
        // 1.7.75：API 33+ 换成着色器画的边缘光（主光左上、菲涅尔带、从上往下在 fadeAt 内淡出），浮层里仍不叠玻璃材质
        val corner = cornerOf(outline, size)
        val dp1 = 1.dp.toPx()
        val fade = fadeAt.toPx()
        onDrawWithContent {
            drawContent()
            val lit = Build.VERSION.SDK_INT >= 33 && LensImpl.drawLight(this, corner, dp1, Glass.rimStrength(strength, dark) * 1.4f, null, fade)
            if (!lit) drawPath(path, rim, style = stroke)
        }
    }

/** 对话框 / 面板 / 菜单这类「浮层」的底色：半透明（窗口背后有模糊时更透）。 */
fun glassOverlayColor(base: Color, windowBlur: Boolean): Color =
    base.copy(alpha = if (windowBlur) 0.80f else 0.95f)

/**
 * 1.7.0：在对话框 / 底部面板所在的窗口上打开「背后模糊」（API 31+；系统关闭了跨窗口模糊时自动无效）。
 * 返回是否请求了模糊（据此决定浮层底色透明度）。
 */
@Composable
fun rememberWindowBlurBehind(radius: Dp = 30.dp): Boolean {
    if (Build.VERSION.SDK_INT < 31) return false
    val view = androidx.compose.ui.platform.LocalView.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { radius.roundToPx() }
    val wm = remember(view) { view.context.getSystemService(android.content.Context.WINDOW_SERVICE) as? android.view.WindowManager }
    val enabled = remember(wm) { wm?.isCrossWindowBlurEnabled == true }
    androidx.compose.runtime.DisposableEffect(view, px, enabled) {
        if (enabled) runCatching {
            val win = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            if (win != null) {
                win.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                win.attributes = win.attributes.also { it.blurBehindRadius = px }
            } else {
                val root = view.rootView
                val lp = root.layoutParams as? android.view.WindowManager.LayoutParams
                if (lp != null && root.isAttachedToWindow) {
                    lp.flags = lp.flags or android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                    lp.blurBehindRadius = px
                    wm?.updateViewLayout(root, lp)
                }
            }
        }
        onDispose {}
    }
    return enabled
}

// ============================================================================================= 1.7.75 液态玻璃光学
/*
 * 参考 Liquid Glass UI（https://liquidglass.onemorethink.dev ，源码 github.com/bilalgursen/liquid-glass ，MIT，React + WebGL2）
 * 的着色器（engine.ts 片元着色器、controls/glass/refractionMap.ts、physics.ts）用 AGSL 移植的一小部分，只取「看得出来」的几项：
 *
 * 1. 边缘折射：圆角矩形 SDF，离边 bevel 以内把背后的内容往里弯 —— bend = −dir · refract · edge^1.6
 *    （engine.ts：`vec2 bend = -bendDir * refract * pow(bendEdge, bendCurve)`，bendCurve 默认 1.6；
 *    edge = 1 − smoothstep(0, bevel, −d)；静止 bevel = 0.42 × 短边，来自 physics.ts pressedLens 的 `rest.h * 0.42`）。
 * 2. 轻微色散：R / B 两个通道沿弯折方向各多 / 少读 dispersion × 0.35（engine.ts `split = uDisp * 0.35`，dispersion 默认 0.12）。
 * 3. 菲涅尔边缘光：fresnel = (1 − n.z)^6（engine.ts `pow(clamp(1.0 - normal.z, 0, 1), 6.0)`），加一条 1.1dp 的边缘光线；
 *    主光从左上来，朝光的边 facing² × 0.9、背光的边 away² × 0.55（engine.ts 的 `aimed`），按下时光向手指偏 40%（`lean = uLightMix * 0.4`）。
 * 4. 跟手镜面高光：按下时在手指处亮起一团高光（主要落在边缘光和菲涅尔带上，玻璃中间只有很淡的一层），手指拖动时跟着走。
 *    亮起 / 熄灭的弹簧是参考库 LIGHT.rise 0.24 s / fade 0.42 s；高光半径参考 LIGHT.size（0.9 × 长边，36–180 px），
 *    这里改成 1.4 × 短边、限制在 36–120dp —— 底栏很长，按长边算会把整条底栏都照亮、压低文字对比度。
 * 5. 选中透镜（底栏指示器）：在同一个着色器里给指示器那一块再叠一个小透镜（放大 + 自己的边缘折射），随指示器滑动。
 *
 * 分级：API 33+ 全部；API 31–32 真模糊 + 静态高光边（原样）；API < 31 降级外观（原样）。膨胀 / 透镜滑动等形变动效是 Compose 弹簧，
 * 所有版本都有；移除动画（Motion.reduced）时不膨胀、不跟手，只在按下时稍微变暗。
 * 性能：折射只挂在玻璃自己那块小 RenderNode 的 RenderEffect 上；参数没变就复用同一个 RenderEffect（静止时不重建、不重绘）；
 * 高光是一次 drawRect，读的弹簧值只在动画时变化。播放器（MoviePlayer / PlayerPanels / MiniPlayer）不用这些。
 */

/** 指示器透镜（玻璃坐标，px）：中心、半宽、半高、放大率。 */
class InnerLens(val cx: Float, val cy: Float, val hw: Float, val hh: Float, val mag: Float)

/** 一次折射所需的全部参数（data class：参数相同 = 复用上次的 RenderEffect）。 */
internal data class LensOptics(
    val w: Float, val h: Float, val radius: Float, val bevel: Float, val refract: Float, val disp: Float,
    val icx: Float, val icy: Float, val ihw: Float, val ihh: Float, val imag: Float,
)

/** 一次高光所需的参数：手指位置（玻璃坐标 px）、强度、半径。 */
internal class LightNow(val x: Float, val y: Float, val strength: Float, val radius: Float)

/**
 * 一块玻璃的「光学状态」：按压、膨胀、高光位置与亮度（Compose 弹簧，见 Motion.lensPress 等）。
 * 用法：`val lens = rememberGlassLens()`，玻璃 `.glass(…, lens = lens)`，可按的那一层加 `.glassTouch(lens)`，要膨胀的那一层加 `.glassSwell(lens)`。
 * 手指坐标按触摸层的中心记，玻璃按自己的中心还原——触摸层与玻璃同心即可（圆钮的 48dp 触摸区包着 42dp 玻璃）。
 */
@Stable
class GlassLens internal constructor(private val scope: CoroutineScope) {
    internal val press = Animatable(0f)
    internal val swellX = Animatable(0f)
    internal val swellY = Animatable(0f)
    internal val lit = Animatable(0f)
    internal val lx = Animatable(0f)
    internal val ly = Animatable(0f)
    /** 折射强度倍数（1 = 默认）。 */
    var strength = 1f
    /** 指示器透镜，在绘制阶段求值（里面读的动画值变化时玻璃会重画）；null = 没有。 */
    var inner: (DrawScope.() -> InnerLens?)? = null

    /** 按压进度（0–1，弹簧，可略过冲），给调用方做自己的联动（例如指示器跟着膨胀）。 */
    val pressed: Float get() = press.value

    internal fun down(x: Float, y: Float) {
        scope.launch { lx.snapTo(x) }; scope.launch { ly.snapTo(y) }
        if (Motion.reduced) { scope.launch { press.snapTo(1f) }; return }
        scope.launch { press.animateTo(1f, Motion.lensPress()) }
        scope.launch { swellX.animateTo(1f, Motion.lensSwellX()) }
        scope.launch { swellY.animateTo(1f, Motion.lensSwellY()) }
        scope.launch { lit.animateTo(1f, Motion.lightRise()) }
    }

    internal fun move(x: Float, y: Float) {
        if (Motion.reduced) return
        scope.launch { lx.animateTo(x, Motion.lensDrag()) }
        scope.launch { ly.animateTo(y, Motion.lensDrag()) }
    }

    internal fun up() {
        scope.launch { press.animateTo(0f, Motion.lensPress()) }
        scope.launch { swellX.animateTo(0f, Motion.lensSwellX()) }
        scope.launch { swellY.animateTo(0f, Motion.lensSwellY()) }
        scope.launch { lit.animateTo(0f, Motion.lightFade()) }
    }

    /** 折射参数（在绘制阶段求值）：静止 refract = 0.24 × 短边，按下到 0.30 × 短边（参考库按钮 37–44 px 的量级按尺寸换算，需真机再调）。 */
    internal fun optics(scope: DrawScope, corner: Float): LensOptics {
        val size = scope.size
        val minSide = kotlin.math.min(size.width, size.height)
        val p = press.value.coerceIn(0f, 1f)
        val inn = inner?.invoke(scope)
        return LensOptics(size.width, size.height, corner, minSide * 0.42f, minSide * (0.24f + 0.06f * p) * strength, 0.12f,
            inn?.cx ?: 0f, inn?.cy ?: 0f, inn?.hw ?: 0f, inn?.hh ?: 0f, inn?.mag ?: 0f)
    }

    internal fun lightNow(size: Size): LightNow {
        val minSide = kotlin.math.min(size.width, size.height)
        return LightNow(size.width / 2f + lx.value, size.height / 2f + ly.value, lit.value.coerceIn(0f, 1.2f), minSide * 1.4f)
    }
}

/** 记住一块玻璃的光学状态。 */
@Composable
fun rememberGlassLens(strength: Float = 1f): GlassLens {
    val scope = rememberCoroutineScope()
    return remember { GlassLens(scope) }.also { it.strength = strength }
}

/**
 * 记录手指（按下 / 拖动 / 抬起）喂给 [lens]：只在 Initial 阶段旁听，不消费事件，不影响 clickable / 滚动。
 */
fun Modifier.glassTouch(lens: GlassLens): Modifier = pointerInput(lens) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val cx = size.width / 2f; val cy = size.height / 2f
        lens.down(down.position.x - cx, down.position.y - cy)
        try {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                lens.move(c.position.x - cx, c.position.y - cy)
            }
        } finally { lens.up() }
    }
}

/**
 * 按压膨胀：宽、高用两根速度不同的低阻尼弹簧（参考库 hoverX / hoverY），像一滴液体那样鼓起来再晃一下落定。
 * [amount] 1 = 宽 +5%、高 +3.5%。移除动画时不形变，只在按下时变暗一点。
 */
fun Modifier.glassSwell(lens: GlassLens, amount: Float = 1f): Modifier = graphicsLayer {
    if (Motion.reduced) { alpha = 1f - 0.12f * lens.press.value.coerceIn(0f, 1f); return@graphicsLayer }
    scaleX = 1f + 0.05f * amount * lens.swellX.value
    scaleY = 1f + 0.035f * amount * lens.swellY.value
}

/**
 * 只画光（API 33+）：给自己不是 [glass] 的面（主按钮的彩色胶囊）加跟手镜面高光；[rim] > 0 时再画菲涅尔边缘光。
 * 画在背景之后、内容之前。API < 33 什么都不画。
 */
fun Modifier.glassLight(lens: GlassLens?, shape: Shape, rim: Float = 0f): Modifier =
    if (Build.VERSION.SDK_INT < 33) this
    else this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val corner = cornerOf(outline, size)
        val dp1 = 1.dp.toPx()
        onDrawBehind { if (Build.VERSION.SDK_INT >= 33) LensImpl.drawLight(this, corner, dp1, rim, lens?.lightNow(size), 0f) }
    }

/** 形状的圆角半径（px）：圆角矩形取左上角，矩形 0，其它（圆 / 胶囊 / 自定义）按短边一半。 */
internal fun cornerOf(o: Outline, size: Size): Float = when (o) {
    is Outline.Rounded -> o.roundRect.topLeftCornerRadius.x
    is Outline.Rectangle -> 0f
    else -> kotlin.math.min(size.width, size.height) / 2f
}

/**
 * 1.7.77：「设置 → 高级 → 玻璃折射与跟手高光」（API 33+ 才显示）。个别手机的 AGSL 着色器不报错但画面发花 / 变黑时，
 * 用户可以自己关掉，回到 Android 12 的外观（真模糊 + 静态高光边）；按压膨胀等形变动效不受影响。默认开，存 ui.glassOptics。
 * 是 Compose 状态：切换后所有玻璃下一帧重画，不用重启。
 */
object GlassOptics {
    var enabled by mutableStateOf(runCatching { com.hark.shiguang.Store.getStr("ui.glassOptics", "1") != "0" }.getOrDefault(true))
        private set
    fun set(on: Boolean) { enabled = on; com.hark.shiguang.Store.putStr("ui.glassOptics", if (on) "1" else "0") }
    /** 这台手机能用：API 33+ 且着色器没出过错。 */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 33 && !LensBroken.value
}

/** LensImpl 是 @RequiresApi(33) 的私有对象，设置页要读「是否出过错」就放这里（[LensImpl] 失败时写）。 */
internal object LensBroken { @Volatile var value = false }

@RequiresApi(33)
private object LensImpl {
    private const val SDF = """
float sdRR(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r, r);
    return length(max(q, float2(0.0, 0.0))) + min(max(q.x, q.y), 0.0) - r;
}
float2 dirOf(float2 p, float2 b, float r, float d) {
    float2 g = float2(sdRR(p + float2(1.0, 0.0), b, r) - d, sdRR(p + float2(0.0, 1.0), b, r) - d);
    return normalize(g + float2(0.000001, 0.000001));
}
"""

    /** 折射（RenderEffect，输入 content = 已经调色 + 模糊过的背后内容）。 */
    private const val LENS = """
uniform shader content;
uniform float2 uSize;
uniform float uRadius;
uniform float uBevel;
uniform float uRefract;
uniform float uDisp;
uniform float4 uInner;
uniform float uInnerMag;
""" + SDF + """
half4 main(float2 xy) {
    float2 hs = uSize * 0.5;
    float2 p = xy - hs;
    float r = min(uRadius, min(hs.x, hs.y));
    float d = sdRR(p, hs, r);
    float2 dir = dirOf(p, hs, r, d);
    float edge = 1.0 - smoothstep(0.0, max(uBevel, 1.0), -d);
    float2 bend = -dir * uRefract * pow(edge, 1.6);
    float2 at = xy;
    if (uInner.z > 0.5) {
        float2 lp = xy - uInner.xy;
        float lr = min(uInner.z, uInner.w);
        float ld = sdRR(lp, uInner.zw, lr);
        if (ld < 0.0) {
            at = uInner.xy + lp / (1.0 + uInnerMag);
            float2 ldir = dirOf(lp, uInner.zw, lr, ld);
            float le = 1.0 - smoothstep(0.0, max(lr * 0.84, 1.0), -ld);
            bend += -ldir * lr * 0.5 * pow(le, 1.6);
        }
    }
    float s = uDisp * 0.35;
    half4 c = content.eval(at + bend);
    c.r = content.eval(at + bend * (1.0 + s)).r;
    c.b = content.eval(at + bend * (1.0 - s)).b;
    return c;
}
"""

    /** 光（直接画）：菲涅尔边缘光 + 跟手镜面高光，输出预乘白光。 */
    private const val LIGHT = """
uniform float2 uSize;
uniform float uRadius;
uniform float uBevel;
uniform float uPx;
uniform float2 uKey;
uniform float uRim;
uniform float4 uPointer;
uniform float uFadeY;
""" + SDF + """
half4 main(float2 xy) {
    float2 hs = uSize * 0.5;
    float2 p = xy - hs;
    float r = min(uRadius, min(hs.x, hs.y));
    float d = sdRR(p, hs, r);
    float mask = 1.0 - smoothstep(-0.5, 0.5, d);
    if (mask <= 0.0) { return half4(0.0); }
    float2 dir = dirOf(p, hs, r, d);
    float tilt = 1.0 - clamp(-d / max(uBevel, 1.0), 0.0, 1.0);
    float nz = sqrt(max(1.0 - tilt * tilt, 0.0));
    float fresnel = pow(1.0 - nz, 6.0);
    float rw = 1.1 * uPx;
    float rimLine = 1.0 - smoothstep(0.0, rw * 1.6, abs(d + rw * 1.8));
    float facing = clamp(dot(dir, uKey), 0.0, 1.0);
    float away = clamp(-dot(dir, uKey), 0.0, 1.0);
    float aimed = facing * facing * 0.9 + away * away * 0.55;
    float a = (rimLine * aimed + fresnel * (0.25 + 0.75 * facing) * 0.6) * uRim;
    if (uPointer.z > 0.001) {
        float2 lv = xy - uPointer.xy;
        float spot = exp(-dot(lv, lv) / max(uPointer.w * uPointer.w, 1.0));
        a += uPointer.z * spot * (rimLine * 1.1 + fresnel * 0.9 + 0.07);
    }
    if (uFadeY > 0.0) { a *= 1.0 - smoothstep(0.0, uFadeY, xy.y); }
    a = clamp(a, 0.0, 1.0) * mask;
    return half4(a, a, a, a);
}
"""

    private var lensShader: RuntimeShader? = null
    private var lightShader: RuntimeShader? = null
    private val paint = android.graphics.Paint()
    /**
     * 着色器编译或设参失败（个别 GPU / ROM 的 AGSL 实现）时置 true：之后整个 App 回到 31–32 的外观（真模糊 + 静态高光边），不会崩。
     * 失败只记一次诊断日志。
     */
    @Volatile var broken = false
        private set

    private fun fail(t: Throwable) {
        if (broken) return
        broken = true; LensBroken.value = true
        runCatching { com.hark.shiguang.Diag.log("GLASS", "AGSL 光学关闭：${t.javaClass.simpleName}: ${t.message}") }
    }

    /** 折射 RenderEffect；失败返回 null（调用方照旧只用颜色 + 模糊）。 */
    fun effect(holder: GlassHolder, o: LensOptics): RenderEffect? {
        if (broken || !GlassOptics.enabled) return null
        val cached = holder.lensFx as? RenderEffect
        if (cached != null && holder.lensKey == o) return cached
        return try { buildEffect(holder, o) } catch (t: Throwable) { fail(t); null }
    }

    private fun buildEffect(holder: GlassHolder, o: LensOptics): RenderEffect {
        val sh = lensShader ?: RuntimeShader(LENS).also { lensShader = it }
        sh.setFloatUniform("uSize", o.w, o.h)
        sh.setFloatUniform("uRadius", o.radius)
        sh.setFloatUniform("uBevel", o.bevel)
        sh.setFloatUniform("uRefract", o.refract)
        sh.setFloatUniform("uDisp", o.disp)
        sh.setFloatUniform("uInner", o.icx, o.icy, o.ihw, o.ihh)
        sh.setFloatUniform("uInnerMag", o.imag)
        // createRuntimeShaderEffect 取的是此刻的 uniform 快照，所以全局共用一个着色器也安全
        val fx = RenderEffect.createRuntimeShaderEffect(sh, "content")
        holder.lensFx = fx; holder.lensKey = o
        return fx
    }

    /**
     * [rim] 边缘光强度（0 = 只画手指高光）；[light] 手指高光（null / 强度 0 = 静态）；[fadeY] > 0 时从上往下在这个高度内淡出（面板用）。
     * 主光从左上（−0.42, −0.91），按下时向手指方向偏 40%。返回 false = 着色器不可用，调用方画旧的高光边。
     */
    fun drawLight(scope: DrawScope, corner: Float, dp1: Float, rim: Float, light: LightNow?, fadeY: Float): Boolean {
        if (broken || !GlassOptics.enabled) return false
        val w = scope.size.width; val h = scope.size.height
        if (w <= 0f || h <= 0f) return true
        val strength = light?.strength ?: 0f
        if (rim <= 0f && strength <= 0.001f) return true
        return try { paintLight(scope, w, h, corner, dp1, rim, light, strength, fadeY); true } catch (t: Throwable) { fail(t); false }
    }

    private fun paintLight(scope: DrawScope, w: Float, h: Float, corner: Float, dp1: Float, rim: Float, light: LightNow?, strength: Float, fadeY: Float) {
        val sh = lightShader ?: RuntimeShader(LIGHT).also { lightShader = it }
        var kx = -0.42f; var ky = -0.91f
        if (light != null && strength > 0.001f) {
            val dx = light.x - w / 2f; val dy = light.y - h / 2f
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            if (len > 1f) {
                val lean = 0.4f * strength.coerceAtMost(1f)
                kx += (dx / len - kx) * lean; ky += (dy / len - ky) * lean
                val l2 = kotlin.math.sqrt(kx * kx + ky * ky).coerceAtLeast(1e-3f); kx /= l2; ky /= l2
            }
        }
        sh.setFloatUniform("uSize", w, h)
        sh.setFloatUniform("uRadius", corner)
        sh.setFloatUniform("uBevel", kotlin.math.min(w, h) * 0.42f)
        sh.setFloatUniform("uPx", dp1)
        sh.setFloatUniform("uKey", kx, ky)
        sh.setFloatUniform("uRim", rim)
        val radius = (light?.radius ?: 0f).coerceIn(36f * dp1, 120f * dp1)
        sh.setFloatUniform("uPointer", light?.x ?: 0f, light?.y ?: 0f, strength, radius)
        sh.setFloatUniform("uFadeY", fadeY)
        paint.shader = sh
        scope.drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, w, h, paint) }
    }
}

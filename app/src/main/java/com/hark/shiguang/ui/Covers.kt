package com.hark.shiguang.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 1.6.2 阶段 3：合集页与发现页共用的封面组件（DESIGN §3 §5 §7；ROADMAP C3「人物 / 地点卡片统一」）。
 * - [CoverTile]：方形封面 + 下方标题 / 计数。相册、分类、特殊入口（收藏 / 最近 / 隐藏）。
 * - [CoverCard]：竖向封面，标题压在照片底部。地点、旅行。
 * - [PersonAvatar]：1.7.41 大圆头像 + 描边环 + 名字（未命名「添加名字」）。飞牛 / WebDAV 人物同一款。
 * - [ContentHeader]：内容分区标题（titleMedium + 次要色计数 + 右侧文字按钮）。
 * 封面统一圆角 [Radius.l]、按压 0.985；首屏前几张带 [enterRise] 错开进入；读屏把整张卡读成一个按钮。
 */
object CoverSize {
    val tile = 128.dp
    val cardW = 150.dp
    val cardH = 180.dp
    /** 1.7.41 人物大圆头像（参考飞牛相册合集页）。 */
    val personBig = 96.dp
    /** 头像外环与照片之间的缝。 */
    val personRing = 4.dp
    /** 横滑行里卡片之间。 */
    val gap = 12.dp
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverTile(title: String, sub: String, cover: String?, icon: ImageVector? = null, index: Int = Int.MAX_VALUE, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(
        Modifier.enterRise(index).width(CoverSize.tile).pressScale(Motion.PRESS_SCALE_LARGE)
            .clip(RoundedCornerShape(Radius.m))
            .combinedClickable(onLongClick = onLong, onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = if (sub.isEmpty()) title else "$title，$sub" }
    ) {
        Box(Modifier.size(CoverSize.tile).skeuoPhoto(RoundedCornerShape(Radius.l)).background(C.Surface2), contentAlignment = Alignment.Center) {
            if (cover != null) NetImage(cover, Modifier.fillMaxSize())
            // 没有封面的入口：线性图标用次要色，不再铺彩色（DESIGN §1 去 AI 味：彩色圆底 + 图标）
            else if (icon != null) Icon(icon, null, tint = C.Sub, modifier = Modifier.size(28.dp))
        }
        Text(title, color = C.Text, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = Space.xxs, top = Space.s))
        if (sub.isNotEmpty()) Text(sub, color = C.Sub, style = MaterialTheme.typography.bodySmall.merge(Type.num), maxLines = 1,
            modifier = Modifier.padding(start = Space.xxs))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverCard(title: String, sub: String, cover: String?, small: Boolean = false, index: Int = Int.MAX_VALUE, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val w = if (small) 120.dp else CoverSize.cardW; val h = if (small) 120.dp else CoverSize.cardH
    Box(
        Modifier.enterRise(index).size(w, h).pressScale(Motion.PRESS_SCALE_LARGE).skeuoPhoto(RoundedCornerShape(Radius.l))
            .combinedClickable(onLongClick = onLong, onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = if (sub.isEmpty()) title else "$title，$sub" }
    ) {
        NetImage(cover, Modifier.fillMaxSize())
        // 只压暗底部 45%：标题可读，照片上半部分保持干净
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0x99000000))))
        Column(Modifier.align(Alignment.BottomStart).padding(Space.m)) {
            Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall.merge(Type.num), maxLines = 1)
        }
    }
}

/**
 * 1.7.41 人物大圆头像（参考飞牛相册「合集 → 人物」）：96dp 圆形照片 + 一圈细描边环（环与照片之间留 4dp 缝），
 * 按下缩放（移除动画时直接切换，见 [pressScale]），置顶时右下角一枚图钉。
 * 名字在下面；没有名字时显示「添加名字」（给了 [onName] 就是一个单独的按钮，点了直接命名）。
 * 读屏：头像读成「名字，N 张，已置顶」一个按钮，长按有「更多操作」；「添加名字」是另一个按钮。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PersonAvatar(
    name: String, image: String?, count: Int? = null, pinned: Boolean = false, size: Dp = CoverSize.personBig, index: Int = Int.MAX_VALUE,
    onName: (() -> Unit)? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val shown = name.ifEmpty { "未命名人物" }
    Column(Modifier.enterRise(index).width(size + Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size)) {
            Box(
                Modifier.fillMaxSize().pressScale(Motion.PRESS_SCALE).clip(CircleShape)
                    .background(C.Text.copy(alpha = 0.06f)).border(1.dp, C.Text.copy(alpha = 0.16f), CircleShape)
                    .combinedClickable(onLongClick = onLong, onLongClickLabel = if (onLong != null) "更多操作" else null, onClickLabel = "查看照片", onClick = onClick)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = listOfNotNull(shown, count?.let { "$it 张" }, if (pinned) "已置顶" else null).joinToString("，")
                    }
                    .padding(CoverSize.personRing)
            ) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background(C.Surface2)) { NetImage(image, Modifier.fillMaxSize()) }
            }
            if (pinned) Box(
                Modifier.align(Alignment.BottomEnd).size(26.dp).clip(CircleShape).background(C.Surface).border(1.dp, C.Text.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(KI.pin(), null, tint = C.Text, modifier = Modifier.size(14.dp)) }
        }
        if (name.isNotEmpty()) Text(name, style = MaterialTheme.typography.bodyMedium, color = C.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = Space.s))
        // 1.7.46（审计 P1-9）：「添加名字」触控区 ≥ 48dp（以前约 28dp）；视觉位置不变，点按区向上下扩
        else if (onName != null) Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.s))
            .clickable(role = Role.Button, onClickLabel = "给这个人物命名", onClick = onName).padding(horizontal = Space.s), contentAlignment = Alignment.Center) {
            Text("添加名字", style = MaterialTheme.typography.bodyMedium, color = C.Sub, maxLines = 1)
        }
        else Text("未命名", style = MaterialTheme.typography.bodyMedium, color = C.Sub, maxLines = 1, modifier = Modifier.padding(top = Space.s))
        if (count != null) Text("$count 张", style = MaterialTheme.typography.labelSmall.merge(Type.num), color = C.Sub, maxLines = 1)
    }
}

/**
 * 1.7.41 分区折叠钮（截图右侧那颗胶囊箭头）：展开时箭头朝下，收起时朝右；旋转跟随 [Motion.move]（移除动画时直接切换）。
 * 48dp 触控区，读屏「收起人物 / 展开人物」。
 */
@Composable
fun FoldButton(title: String, open: Boolean, onToggle: () -> Unit) {
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 0f else -90f, Motion.move(), label = "fold")
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = if (open) "收起$title" else "展开$title", onClick = onToggle)
        .semantics { contentDescription = if (open) "收起$title" else "展开$title" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 44.dp, height = 32.dp).clip(RoundedCornerShape(16.dp)).background(C.Text.copy(alpha = 0.07f)), contentAlignment = Alignment.Center) {
            Icon(KI.down(), null, tint = C.Text, modifier = Modifier.size(18.dp).rotate(turn))
        }
    }
}

/**
 * 1.7.41 可折叠分区标题：「人物 ›」整段标题是一个按钮（进入全部），右侧可选文字按钮 + 折叠钮。
 */
@Composable
fun FoldHeader(title: String, count: String, open: Boolean, onFold: () -> Unit, onOpen: (() -> Unit)?, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = Space.s, end = Space.xs, top = Space.m), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.s))
                .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = "查看全部$title", onClick = onOpen) else Modifier)
                .semantics(mergeDescendants = true) { heading() }.padding(horizontal = Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = C.Text, style = MaterialTheme.typography.titleMedium)
            if (onOpen != null) Icon(KI.chevron(), null, tint = C.Text, modifier = Modifier.padding(start = 2.dp).size(20.dp))
            if (count.isNotEmpty()) Text(count, color = C.Sub, style = MaterialTheme.typography.bodySmall.merge(Type.num), modifier = Modifier.padding(start = Space.s))
        }
        Spacer(Modifier.weight(1f))
        if (action != null) HeaderTextButton(action, C.Accent, onAction)
        FoldButton(title, open, onFold)
    }
}

/** 封面加载中的占位：形状与真实卡片一致（DESIGN 阶段 7「骨架屏形状与真实布局一致」）。 */
/**
 * 1.7.44：横滑封面行加载失败时的那一格（代替一直转的骨架）：原因 + 「重试」。与封面同高同圆角，放在行里不挤掉前面的固定入口。
 */
@Composable
fun LoadFailTile(message: String, onRetry: () -> Unit) {
    Column(Modifier.width(CoverSize.cardW + 40.dp).height(CoverSize.tile).clip(RoundedCornerShape(Radius.l)).background(C.Surface)
        .padding(horizontal = Space.m, vertical = Space.s), verticalArrangement = Arrangement.SpaceBetween) {
        Text(message, style = MaterialTheme.typography.bodySmall, color = C.Sub, maxLines = 3, overflow = TextOverflow.Ellipsis)
        QuietButton("重试", C.Accent, Modifier.align(Alignment.End), onRetry)
    }
}

@Composable
fun CoverTileSkeleton() {
    Column(Modifier.width(CoverSize.tile)) {
        Box(Modifier.size(CoverSize.tile).clip(RoundedCornerShape(Radius.l)).background(shimmerBrush()))
        Box(Modifier.padding(top = Space.s).size(72.dp, 12.dp).clip(RoundedCornerShape(Radius.xs)).background(shimmerBrush()))
    }
}

@Composable
fun CoverCardSkeleton() {
    Box(Modifier.size(CoverSize.cardW, CoverSize.cardH).clip(RoundedCornerShape(Radius.l)).background(shimmerBrush()))
}

@Composable
fun PersonAvatarSkeleton(size: Dp = CoverSize.personBig) {
    Column(Modifier.width(size + Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size).clip(CircleShape).background(shimmerBrush()))
        Box(Modifier.padding(top = Space.s).size(48.dp, 14.dp).clip(RoundedCornerShape(Radius.xs)).background(shimmerBrush()))
    }
}

/**
 * 内容分区标题：标题（titleMedium，读屏「标题」）+ 次要色计数；右侧最多两个文字按钮（[extra] 次要色，[action] 强调色），
 * 每个按钮 ≥ 40dp 高。
 */
@Composable
fun ContentHeader(title: String, count: String = "", action: String? = null, extra: Pair<String, () -> Unit>? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = Space.l, end = Space.xs, top = Space.l, bottom = Space.xs).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }, verticalAlignment = Alignment.Bottom) {
            Text(title, color = C.Text, style = MaterialTheme.typography.titleMedium)
            if (count.isNotEmpty()) Text(count, color = C.Sub, style = MaterialTheme.typography.bodySmall.merge(Type.num), modifier = Modifier.padding(start = Space.s, bottom = 1.dp))
        }
        if (extra != null) HeaderTextButton(extra.first, C.Sub, extra.second)
        if (action != null) HeaderTextButton(action, C.Accent, onAction)
    }
}

@Composable
fun HeaderTextButton(text: String, color: Color, onClick: () -> Unit) {
    // 1.7.46（审计 P2-1）：触控区 40 → 48dp（DESIGN §5）
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.s)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = Space.m),
        contentAlignment = Alignment.Center) {
        Text(text, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

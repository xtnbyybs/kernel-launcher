package com.example.myapplication.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.ui.theme.MonoFamily
import com.example.myapplication.ui.theme.Palette
import com.example.myapplication.ui.theme.Radius
import com.example.myapplication.ui.theme.Semantic

/** 页面标题：大标题 + 副标题，统一留白。 */
@Composable
fun PageHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = Palette.TextPrimary
        )
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextTertiary
            )
        }
    }
}

/** 区块小标题：全大写字母间距，用来分组，不用来强调。 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        letterSpacing = 1.4.sp,
        color = Palette.TextTertiary
    )
}

/** 基础卡片：一层比背景略亮的容器，可选点击。 */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
    content: @Composable () -> Unit
) {
    val borderColor = if (highlighted) Palette.Accent.copy(alpha = 0.45f) else Palette.Outline
    val base = modifier
        .fillMaxWidth()
        .clip(Radius.card)
        .background(if (highlighted) Palette.SurfaceHigh else Palette.Surface)
        .border(1.dp, borderColor, Radius.card)
    Box(modifier = if (onClick != null) base.clickable(onClick = onClick) else base) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

/** 状态胶囊：小圆点 + 文字，语义色跟随状态变化。 */
@Composable
fun StatusPill(text: String, semantic: Semantic, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(Radius.chip)
            .background(semantic.subtle)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(semantic.color))
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = semantic.color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 主按钮：强调色实心。 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    val alpha by animateFloatAsState(if (enabled) 1f else 0.4f, tween(160), label = "btnAlpha")
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .alpha(alpha)
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Accent)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = Palette.AccentOn,
                strokeWidth = 2.dp
            )
        } else {
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Palette.AccentOn
            )
        }
    }
}

/** 次按钮：描边 + 文字色。 */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    semantic: Semantic = Semantic.Neutral
) {
    val alpha by animateFloatAsState(if (enabled) 1f else 0.4f, tween(160), label = "btnAlpha2")
    Box(
        modifier = modifier
            .height(46.dp)
            .alpha(alpha)
            .clip(RoundedCornerShape(13.dp))
            .background(Palette.SurfaceHigh)
            .border(1.dp, Palette.OutlineStrong, RoundedCornerShape(13.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = semantic.color
        )
    }
}

/** 键值行：左边标签，右边值（等宽可选中），用于设备信息、内核详情。 */
@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    valueColor: Color = Palette.TextPrimary,
    maxLines: Int = 3
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            modifier = Modifier.width(96.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextTertiary
        )
        Text(
            text = value.ifBlank { "—" },
            modifier = Modifier.weight(1f),
            style = if (mono) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = valueColor,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 细分割线。 */
@Composable
fun Divider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Palette.Outline)
    )
}

/** 进度条 + 百分比文字，下载/刷入共用。 */
@Composable
fun ProgressRow(progress: Float?, label: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (progress != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFamily),
                    color = Palette.Accent
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (progress == null) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(Radius.chip),
                color = Palette.Accent,
                trackColor = Palette.SurfaceHighest
            )
        } else {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(Radius.chip),
                color = Palette.Accent,
                trackColor = Palette.SurfaceHighest
            )
        }
    }
}

/** 空状态：图标位用一条强调色细线代替，不引入图标库依赖。 */
@Composable
fun EmptyState(title: String, hint: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .width(28.dp)
                .height(3.dp)
                .clip(Radius.chip)
                .background(Palette.OutlineStrong)
        )
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = Palette.TextSecondary)
        Spacer(Modifier.height(4.dp))
        Text(
            hint,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextTertiary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

/** 可点击的小文字按钮（"重新下载"、"清空" 之类）。 */
@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Palette.Accent
) {
    val animated by animateColorAsState(
        if (enabled) color else Palette.TextTertiary,
        tween(160),
        label = "textAction"
    )
    Text(
        text = text,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = animated
    )
}

/** 开关行：左标题右开关，副标题可选。 */
@Composable
fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Palette.TextPrimary)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.labelMedium, color = Palette.TextTertiary)
            }
        }
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedThumbColor = Palette.AccentOn,
                checkedTrackColor = Palette.Accent,
                uncheckedThumbColor = Palette.TextTertiary,
                uncheckedTrackColor = Palette.SurfaceHighest
            )
        )
    }
}


/** 静态玻璃背景：柔和浅色渐变 + 几团柔光色块，不随手指移动。 */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                listOf(Color(0xFFEAF3FF), Color(0xFFF6F0FF), Color(0xFFE9FAF5))
            )
        )
        drawCircle(Color(0x5564C8FF), radius = size.minDimension * 0.55f, center = Offset(size.width * 0.86f, size.height * 0.16f))
        drawCircle(Color(0x55FFB4E6), radius = size.minDimension * 0.48f, center = Offset(size.width * 0.08f, size.height * 0.52f))
        drawCircle(Color(0x558D9BFF), radius = size.minDimension * 0.42f, center = Offset(size.width * 0.78f, size.height * 0.86f))
    }
}

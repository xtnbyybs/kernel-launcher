package com.example.myapplication

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.ui.components.GlassBackdrop
import com.example.myapplication.ui.screens.AboutScreen
import com.example.myapplication.ui.screens.DriverScreen
import com.example.myapplication.ui.screens.LaunchScreen
import com.example.myapplication.ui.screens.PointsScreen
import com.example.myapplication.ui.screens.RiskNoticeScreen
import com.example.myapplication.ui.screens.SettingsScreen
import com.example.myapplication.ui.theme.Palette
import com.example.myapplication.ui.theme.Radius
import com.example.myapplication.ui.theme.XtbyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            XtbyTheme {
                AppRoot()
            }
        }
    }
}

@Composable
fun AppRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { LauncherState(context.applicationContext, scope) }

    DisposableEffect(Unit) {
        onDispose { state.ptyTerminal.close() }
    }

    LaunchedEffect(state.agreed) {
        if (state.agreed) state.bootstrap()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        GlassBackdrop(modifier = Modifier.fillMaxSize())
        if (!state.agreed) {
            RiskNoticeScreen(state)
        } else {
            MainShell(state)
        }
    }
}

@Composable
private fun MainShell(state: LauncherState) {
    val pickKernel = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) state.importLocalKernel(uri)
    }

    BackHandler(enabled = state.aboutOpen || state.tab != AppTab.Launch) {
        if (state.aboutOpen) state.aboutOpen = false else state.tab = AppTab.Launch
    }
    BackHandler(enabled = state.isDownloading || state.driverState.anyDownloading || state.driverState.anyFlashing) { }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        bottomBar = {
            NavigationBar(containerColor = Color.White.copy(alpha = 0.72f), tonalElevation = 0.dp) {
                AppTab.entries.forEach { tab ->
                    val selected = state.tab == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            state.tab = tab
                            state.aboutOpen = false
                        },
                        icon = { TabGlyph(tab = tab, selected = selected) },
                        label = {
                            Text(
                                text = tab.label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Palette.Accent,
                            selectedTextColor = Palette.Accent,
                            indicatorColor = Palette.AccentDim.copy(alpha = 0.4f),
                            unselectedIconColor = Palette.TextTertiary,
                            unselectedTextColor = Palette.TextTertiary
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                state.aboutOpen -> AboutScreen(state)
                state.tab == AppTab.Launch -> LaunchScreen(state)
                state.tab == AppTab.Driver -> DriverScreen(state)
                state.tab == AppTab.Points -> PointsScreen(state)
                else -> SettingsScreen(state)
            }
        }
    }

    if (state.kernelSourceOpen) {
        KernelSourceDialog(
            state = state,
            onDismiss = { state.kernelSourceOpen = false },
            onLocal = {
                state.kernelSourceOpen = false
                pickKernel.launch(arrayOf("*/*"))
            }
        )
    }
}

/** 底部 Tab 图标：用 Canvas 画，避免引入整套图标库。 */
@Composable
private fun TabGlyph(tab: AppTab, selected: Boolean) {
    val color = if (selected) Palette.Accent else Palette.TextTertiary
    Canvas(Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        when (tab) {
            AppTab.Launch -> {
                val path = Path()
                path.moveTo(w * 0.30f, h * 0.18f)
                path.lineTo(w * 0.82f, h * 0.50f)
                path.lineTo(w * 0.30f, h * 0.82f)
                path.close()
                drawPath(path = path, color = color)
            }
            AppTab.Driver -> {
                val widths = listOf(1f, 0.78f, 0.56f)
                widths.forEachIndexed { index, ratio ->
                    val y = h * (0.24f + index * 0.26f)
                    drawLine(
                        color = color,
                        start = Offset(w * 0.16f, y),
                        end = Offset(w * (0.16f + 0.68f * ratio), y),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
            AppTab.Points -> {
                val path = Path()
                path.moveTo(w * 0.50f, h * 0.14f)
                path.lineTo(w * 0.86f, h * 0.50f)
                path.lineTo(w * 0.50f, h * 0.86f)
                path.lineTo(w * 0.14f, h * 0.50f)
                path.close()
                drawPath(path = path, color = color, style = Stroke(width = 2.dp.toPx()))
                drawCircle(color = color, radius = w * 0.09f, center = Offset(w * 0.50f, h * 0.50f))
            }
            AppTab.Settings -> {
                for (index in 0..2) {
                    val y = h * (0.24f + index * 0.26f)
                    drawLine(
                        color = color,
                        start = Offset(w * 0.14f, y),
                        end = Offset(w * 0.86f, y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    val knobX = if (index % 2 == 0) w * 0.36f else w * 0.66f
                    drawCircle(color = color, radius = w * 0.10f, center = Offset(knobX, y))
                }
            }
        }
    }
}

@Composable
private fun KernelSourceDialog(
    state: LauncherState,
    onDismiss: () -> Unit,
    onLocal: () -> Unit
) {
    LaunchedEffect(Unit) { state.refreshRemoteKernels() }
    // 内核列表不按版本过滤：只要后台发布了内核文件就全部显示。
    val visible = state.remoteKernels
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White.copy(alpha = 0.96f),
        title = {
            Text(
                text = "获取内核",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "以下为后台「内核管理」发布的全部内核文件，不限制内核版本，下载免费。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.TextSecondary
                )
                if (visible.isEmpty()) {
                    Text(
                        text = "管理员还没有在后台「内核管理」发布内核文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.TextTertiary
                    )
                }
                visible.forEach { kernel ->
                    SourceOption(
                        title = kernel.name + (if (kernel.version.isBlank()) "" else " · ${kernel.version}"),
                        subtitle = "内核 ${kernel.kernelKey.ifBlank { "通用" }} · ${kernel.fileSize / 1024} KB · 免费下载",
                        onClick = {
                            state.downloadRemoteKernelFromPicker(kernel)
                            onDismiss()
                        }
                    )
                }
                SourceOption(
                    title = "本地文件",
                    subtitle = "从设备存储选择内核文件（.sh / ELF / zip）",
                    onClick = onLocal
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = Palette.TextSecondary)
            }
        }
    )
}

private fun normalizeKernelPrefix(raw: String): String? {
    val m = Regex("""^([0-9]+)\.([0-9]+)""").find(raw.trim()) ?: return null
    return "${m.groupValues[1]}.${m.groupValues[2]}"
}

@Composable
private fun SourceOption(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .background(Palette.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = Palette.TextPrimary
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextTertiary
        )
    }
}

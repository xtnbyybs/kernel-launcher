package com.example.myapplication.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.LauncherState
import com.example.myapplication.data.KernelPaths
import com.example.myapplication.ui.components.KeyValueRow
import com.example.myapplication.ui.components.PageHeader
import com.example.myapplication.ui.components.PrimaryButton
import com.example.myapplication.ui.components.ProgressRow
import com.example.myapplication.ui.components.SecondaryButton
import com.example.myapplication.ui.components.SectionLabel
import com.example.myapplication.ui.components.StatusPill
import com.example.myapplication.ui.components.SurfaceCard
import com.example.myapplication.ui.components.TextAction
import com.example.myapplication.ui.theme.MonoFamily
import com.example.myapplication.ui.theme.Palette
import com.example.myapplication.ui.theme.Radius
import com.example.myapplication.ui.theme.Semantic
import kotlinx.coroutines.launch

@Composable
fun LaunchScreen(state: LauncherState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    LaunchedEffect(state.terminalLines.size) {
        if (state.terminalLines.isNotEmpty()) {
            listState.scrollToItem(state.terminalLines.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollStateCompat())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PageHeader(title = "启动", subtitle = "内核 · root · 终端")

        // 远程公告（管理员后台发布）
        if (state.announcement.isNotBlank()) {
            SurfaceCard(highlighted = true) {
                SectionLabel(text = "公告")
                Spacer(Modifier.height(6.dp))
                Text(
                    text = state.announcement,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.TextSecondary
                )
            }
        }

        // 状态总览
        SurfaceCard(highlighted = state.kernelReady && state.rootGranted == true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "设备状态",
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    text = when {
                        state.isExecutingKernel -> "运行中"
                        state.kernelReady -> "就绪"
                        else -> "未就绪"
                    },
                    semantic = when {
                        state.isExecutingKernel -> Semantic.Accent
                        state.kernelReady -> Semantic.Success
                        else -> Semantic.Neutral
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            KeyValueRow("Root", state.rootStatus, mono = false)
            KeyValueRow("内核文件", KernelPaths.ABSOLUTE, mono = true)
            KeyValueRow(
                "终端",
                if (state.ptyTerminal.isRunning) {
                    if (state.ptyTerminal.isNativePty) "PTY（真实终端）" else "管道 shell（无 tty）"
                } else {
                    "空闲"
                }
            )

            Spacer(Modifier.height(12.dp))
            PrimaryButton(
                text = "一键启动",
                onClick = {
                    if (!state.isDownloading) {
                        scope.launch {
                            state.appendLine("> 一键启动")
                            if (state.ptyTerminal.isRunning) {
                                state.appendLine("[内核已在运行]")
                            } else {
                                state.refreshRoot()
                                state.refreshKernelState()
                                var ready = state.kernelReady
                                if (!ready) ready = state.downloadKernel()
                                if (ready) {
                                    state.executeKernel()
                                } else {
                                    state.appendLine("内核准备失败，已停止启动流程。")
                                }
                            }
                        }
                    }
                },
                enabled = !state.isDownloading && !state.isExecutingKernel,
                loading = state.isDownloading
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.ptyTerminal.isRunning) {
                    SecondaryButton(
                        text = "停止内核",
                        onClick = { state.stopKernel() },
                        modifier = Modifier.weight(1f),
                        semantic = Semantic.Danger
                    )
                } else {
                    SecondaryButton(
                        text = "执行内核",
                        onClick = {
                            if (state.kernelReady) {
                                state.executeKernel()
                            } else {
                                state.appendLine("内核尚未就绪，请先获取内核。")
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !state.isDownloading && !state.isExecutingKernel
                    )
                }
                SecondaryButton(
                    text = "获取内核",
                    onClick = { state.kernelSourceOpen = true },
                    modifier = Modifier.weight(1f),
                    enabled = !state.isDownloading && !state.isExecutingKernel
                )
            }
        }

        // 下载进度
        if (state.isDownloading) {
            SurfaceCard {
                ProgressRow(progress = state.downloadProgress, label = state.downloadStatus)
            }
        }

        // 终端
        SurfaceCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(text = "终端")
                Spacer(Modifier.width(8.dp))
                if (state.ptyTerminal.isRunning) {
                    StatusPill(text = "运行中", semantic = Semantic.Accent)
                }
                Spacer(Modifier.weight(1f))
                if (state.ptyTerminal.isRunning) {
                    TextAction(
                        text = "Ctrl+C",
                        onClick = { state.ptyTerminal.write("\u0003") },
                        color = Palette.Danger
                    )
                }
                TextAction(
                    text = "清空",
                    onClick = { state.terminalLines.clear() },
                    color = Palette.TextSecondary
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(Color(0xFF0F1520))
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(state.terminalLines) { line -> TerminalLine(line) }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.command,
                    onValueChange = { state.command = it },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text("输入命令；内核运行中也可在这里输入内容", fontSize = 13.sp, color = Palette.TextTertiary)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = MonoFamily,
                        color = Palette.TextPrimary
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { state.submitCommand() })
                )
                Spacer(Modifier.width(8.dp))
                SecondaryButton(
                    text = "发送",
                    onClick = { state.submitCommand() },
                    modifier = Modifier.width(72.dp),
                    semantic = Semantic.Accent
                )
            }
            Text(
                text = "提示：内核运行中时，这里输入的内容会直接发送给终端（如 y、数字、回车确认）；可用 Ctrl+C 中断。",
                style = MaterialTheme.typography.labelMedium,
                color = Palette.TextTertiary,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}

/** 终端里的一行：按前缀给不同类型的输出上色。 */
@Composable
private fun TerminalLine(line: String) {
    val color = when {
        line.startsWith(">") -> Color(0xFF8AB8FF)
        line.contains("失败") || line.contains("错误") || line.contains("Error") -> Color(0xFFFF8585)
        line.startsWith("[") -> Color(0xFF8C9BB8)
        else -> Color(0xFFDCE6F7)
    }
    Text(
        text = line,
        style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 17.sp
        ),
        color = color
    )
}

/** 简单包装，避免在这个文件里多引一个 import 名字冲突。 */
@Composable
private fun rememberScrollStateCompat() = androidx.compose.foundation.rememberScrollState()

package com.example.myapplication.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.LauncherState
import com.example.myapplication.data.DriverFile
import com.example.myapplication.data.RemoteDriver
import com.example.myapplication.data.formatDriverSize
import com.example.myapplication.data.parseKernelKey
import com.example.myapplication.ui.components.Divider
import com.example.myapplication.ui.components.EmptyState
import com.example.myapplication.ui.components.PageHeader
import com.example.myapplication.ui.components.SecondaryButton
import com.example.myapplication.ui.components.StatusPill
import com.example.myapplication.ui.components.SurfaceCard
import com.example.myapplication.ui.components.TextAction
import com.example.myapplication.ui.theme.MonoFamily
import com.example.myapplication.ui.theme.Palette
import com.example.myapplication.ui.theme.Semantic

/**
 * 驱动页：列表来自管理员后台「驱动管理」。
 * 用户用积分兑换后台发布的驱动，下载后可直接刷入。
 */
@Composable
fun DriverScreen(state: LauncherState, modifier: Modifier = Modifier) {
    LaunchedEffect(Unit) { state.refreshRemoteDrivers() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PageHeader(title = "驱动", subtitle = "仅显示匹配本机内核的驱动 · 免费下载")

        val deviceKey = state.deviceKernelKey
        Text(
            text = when {
                deviceKey == null -> "正在检测本机内核版本…"
                else -> "本机内核：${deviceKey}.x · 只显示 ${deviceKey} 版本驱动"
            },
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextTertiary
        )

        val visibleDrivers = state.remoteDrivers.filter { driver ->
            val key = normalizeKernelKey(driver.kernelKey)
            deviceKey == null || key.isNullOrEmpty() || key == deviceKey
        }

        if (state.remoteDriversBusy) {
            Text("正在加载驱动列表…", style = MaterialTheme.typography.bodySmall, color = Palette.TextTertiary)
        }

        if (visibleDrivers.isEmpty() && !state.remoteDriversBusy) {
            SurfaceCard {
                EmptyState(
                    title = "没有匹配本机内核的驱动",
                    hint = "本机内核 ${deviceKey ?: "未知"}，管理员在后台「驱动管理」上传匹配版本并启用后会显示在这里"
                )
            }
        }

        visibleDrivers.forEach { driver ->
            RemoteDriverCard(state, driver)
        }
    }
}

@Composable
private fun RemoteDriverCard(state: LauncherState, driver: RemoteDriver) {
    val busy = state.remoteDriverBusy[driver.id] == true
    val progress = state.remoteDriverProgress[driver.id]
    val files = state.remoteDriverFiles[driver.id].orEmpty()

    SurfaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = driver.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.TextPrimary
                )
                if (driver.description.isNotBlank()) {
                    Text(
                        text = driver.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.TextTertiary
                    )
                }
            }
            StatusPill(text = "免费下载", semantic = Semantic.Success)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = listOf(
                "版本 ${driver.version.ifBlank { "-" }}",
                "内核 ${driver.kernelKey.ifBlank { "不限" }}",
                formatDriverSize(driver.fileSize)
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = Palette.TextTertiary
        )
        if (!progress.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = progress,
                style = MaterialTheme.typography.bodySmall,
                color = if (busy) Palette.Info else Palette.TextSecondary
            )
        }
        Spacer(Modifier.height(10.dp))
        SecondaryButton(
            text = if (busy) "处理中…" else "下载驱动",
            onClick = { state.downloadRemoteDriver(driver) },
            enabled = !busy,
            semantic = Semantic.Accent,
            modifier = Modifier.fillMaxWidth()
        )

        if (files.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Divider()
            Spacer(Modifier.height(6.dp))
            files.forEach { file ->
                RemoteDriverFileRow(state, file)
            }
        }
    }
}

@Composable
private fun RemoteDriverFileRow(state: LauncherState, file: DriverFile) {
    val flash = state.driverState.flashStates[file.path]
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFamily, fontSize = 12.sp),
                color = Palette.TextPrimary
            )
            Text(
                text = formatDriverSize(file.size),
                style = MaterialTheme.typography.labelMedium,
                color = Palette.TextTertiary
            )
        }
        when {
            flash?.flashing == true -> StatusPill("刷入中", Semantic.Info)
            flash?.flashed == true -> StatusPill("已刷入", Semantic.Success)
            else -> {}
        }
        TextAction(
            text = when {
                flash?.flashing == true -> "刷入中…"
                flash?.flashed == true -> "重新刷入"
                else -> "刷入"
            },
            onClick = { state.flashDriver(file) },
            enabled = flash?.flashing != true,
            color = Palette.Accent
        )
    }
}

/** 驱动内核前缀归一化：6.6.111 -> 6.6，6.6 -> 6.6。 */
private fun normalizeKernelKey(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    return parseKernelKey(text)
        ?: Regex("""^([0-9]+)\.([0-9]+)""").find(text)?.let { "${it.groupValues[1]}.${it.groupValues[2]}" }
}

package com.example.myapplication.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.LauncherState
import com.example.myapplication.core.KernelInputStep
import com.example.myapplication.ui.components.Divider
import com.example.myapplication.ui.components.KeyValueRow
import com.example.myapplication.ui.components.PageHeader
import com.example.myapplication.ui.components.SectionLabel
import com.example.myapplication.ui.components.SurfaceCard
import com.example.myapplication.ui.components.TextAction
import com.example.myapplication.ui.theme.MonoFamily
import com.example.myapplication.ui.theme.Palette
import com.example.myapplication.ui.theme.Semantic
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(state: LauncherState, modifier: Modifier = Modifier) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PageHeader(title = "设置", subtitle = "内核输入 · 设备 · 维护")

        // 内核自动输入
        SurfaceCard {
            SectionLabel(text = "内核自动输入")
            Spacer(Modifier.height(6.dp))
            Text(
                text = "内核第一次运行会连着问几次。下面每一行就是一次询问：填什么就输入什么，" +
                    "可以是数字（3），也可以是别的（y、1 3…）。启动内核时终端会监视输出，" +
                    "一出现选择提示就按顺序填入。内容留空 = 不自动输入。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextSecondary
            )
            Spacer(Modifier.height(10.dp))

            state.kernelSteps.forEachIndexed { index, step ->
                KernelStepRow(
                    index = index,
                    step = step,
                    canDelete = state.kernelSteps.size > 1,
                    onChange = { updated -> state.updateKernelStep(index, updated) },
                    onDelete = { state.updateKernelStep(index, null) }
                )
                Spacer(Modifier.height(8.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextAction(
                    text = if (state.kernelSteps.size >= 12) "已达上限" else "＋ 添加一步",
                    onClick = { state.addKernelStep() },
                    enabled = state.kernelSteps.size < 12
                )
                Spacer(Modifier.weight(1f))
                TextAction(
                    text = "清空",
                    onClick = { state.applyKernelSteps(listOf(KernelInputStep())) },
                    color = Palette.TextSecondary
                )
            }
        }

        // 设备信息
        SurfaceCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(text = "设备信息")
                Spacer(Modifier.weight(1f))
                TextAction(
                    text = "刷新",
                    onClick = {
                        scope.launch {
                            state.refreshDeviceInfo()
                            state.refreshKernelState()
                            state.refreshRoot()
                        }
                    }
                )
            }
            Spacer(Modifier.height(6.dp))
            if (state.deviceInfo.isBlank()) {
                Text("尚未读取", style = MaterialTheme.typography.bodySmall, color = Palette.TextTertiary)
            } else {
                state.deviceInfo.lines().forEach { line ->
                    val index = line.indexOf(':')
                    if (index > 0) {
                        KeyValueRow(
                            label = line.substring(0, index).trim(),
                            value = line.substring(index + 1).trim(),
                            mono = line.startsWith("内核")
                        )
                    } else if (line.isNotBlank()) {
                        Text(line, style = MaterialTheme.typography.bodySmall, color = Palette.TextSecondary)
                    }
                }
            }
        }

        // 维护
        SurfaceCard {
            SectionLabel(text = "维护")
            Spacer(Modifier.height(4.dp))
            TextAction(
                text = "获取内核",
                onClick = { state.kernelSourceOpen = true },
                enabled = !state.isDownloading
            )
            TextAction(
                text = "清理临时缓存",
                onClick = { state.clearTempCache() }
            )
            TextAction(
                text = "关于 xtby",
                onClick = { state.aboutOpen = true }
            )
            TextAction(
                text = "退出应用",
                onClick = { (context as? android.app.Activity)?.finish() },
                color = Palette.Danger
            )
        }

        Text(
            text = "xtby 2.7 · 内核 / 驱动 / 积分管理客户端",
            style = MaterialTheme.typography.labelMedium,
            color = Palette.TextTertiary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun KernelStepRow(
    index: Int,
    step: KernelInputStep,
    canDelete: Boolean,
    onChange: (KernelInputStep) -> Unit,
    onDelete: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = step.value,
            onValueChange = { onChange(step.copy(value = it)) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            label = { Text("第 ${index + 1} 步输入", fontSize = 11.sp) },
            textStyle = MaterialTheme.typography.bodySmall.copy(
                fontFamily = MonoFamily,
                color = Palette.TextPrimary
            )
        )
        OutlinedTextField(
            value = if (step.maxOption > 0) step.maxOption.toString() else "",
            onValueChange = { text ->
                val digits = text.filter { it.isDigit() }.take(1)
                onChange(step.copy(maxOption = digits.toIntOrNull() ?: 0))
            },
            modifier = Modifier.width(68.dp),
            singleLine = true,
            label = { Text("上限", fontSize = 11.sp) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = MaterialTheme.typography.bodySmall.copy(
                fontFamily = MonoFamily,
                color = Palette.TextPrimary
            )
        )
        TextAction(
            text = "删",
            onClick = onDelete,
            enabled = canDelete,
            color = if (canDelete) Palette.Danger else Palette.TextTertiary
        )
    }
}

@Composable
fun AboutScreen(state: LauncherState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val email = "xtbynb@gmail.com"

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextAction(text = "‹ 返回", onClick = { state.aboutOpen = false })
            Spacer(Modifier.weight(1f))
        }
        PageHeader(title = "关于", subtitle = "xtby · Android 内核启动器")

        SurfaceCard {
            Text(
                text = "xtby",
                style = MaterialTheme.typography.headlineMedium,
                color = Palette.Accent
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "版本 2.7.2 · 内核不限制版本",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextSecondary
            )
            Spacer(Modifier.height(10.dp))
            Divider()
            Spacer(Modifier.height(10.dp))
            Text(
                text = "在内核升级后用于获取内核文件、加载对应驱动并通过 root 执行刷入。" +
                    "本应用只是执行壳，不内置内核与驱动。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextSecondary
            )
        }

        SurfaceCard {
            SectionLabel(text = "联系")
            Spacer(Modifier.height(6.dp))
            Text(
                text = email,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFamily),
                color = Palette.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextAction(
                    text = "复制邮箱",
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("email", email))
                        Toast.makeText(context, "已复制邮箱", Toast.LENGTH_SHORT).show()
                    }
                )
                TextAction(
                    text = "发送邮件",
                    onClick = {
                        runCatching {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_SENDTO,
                                android.net.Uri.parse("mailto:$email")
                            )
                            context.startActivity(intent)
                        }.onFailure {
                            Toast.makeText(context, "未找到邮箱应用", Toast.LENGTH_SHORT).show()
                        }
                    },
                    color = Palette.Info
                )
            }
        }
    }
}

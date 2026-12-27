package com.example.myapplication.ui.screens

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.LauncherState
import com.example.myapplication.ui.components.PrimaryButton
import com.example.myapplication.ui.components.SecondaryButton
import com.example.myapplication.ui.components.StatusPill
import com.example.myapplication.ui.components.SurfaceCard
import com.example.myapplication.ui.components.SectionLabel
import com.example.myapplication.ui.theme.Palette
import com.example.myapplication.ui.theme.Semantic

/**
 * 首次进入的说明页。
 *
 * 直接画在当前界面里（不再用 AlertDialog），避免窗口被移除时 onDismissRequest
 * 误触发“不同意 → finish”，导致点同意后应用闪退。
 */
@Composable
fun RiskNoticeScreen(state: LauncherState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        runCatching { state.refreshRoot() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(36.dp))

        // 品牌区
        Text(
            text = "xtby",
            style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
            color = Palette.TextPrimary
        )
        Text(
            text = "Android 内核启动器",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.TextTertiary
        )
        Spacer(Modifier.height(8.dp))

        SurfaceCard {
            SectionLabel(text = "使用前须知")
            Spacer(Modifier.height(10.dp))
            Text(
                text = "这个应用需要 root 权限。它会下载内核或驱动文件，并以高权限执行它们；" +
                    "不同来源的文件行为各不相同，刷写内核、驱动存在变砖与数据丢失的可能。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "同意后进入主页；不同意将退出应用。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextTertiary
            )
        }

        SurfaceCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Root 权限",
                        style = MaterialTheme.typography.titleMedium,
                        color = Palette.TextPrimary
                    )
                    Text(
                        text = state.rootStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.TextTertiary
                    )
                }
                when (state.rootGranted) {
                    true -> StatusPill("已授权", Semantic.Success)
                    false -> StatusPill("未授权", Semantic.Warning)
                    else -> StatusPill("检测中", Semantic.Neutral)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        PrimaryButton(
            text = "同意并进入",
            onClick = { state.agreed = true },
            modifier = Modifier.fillMaxWidth()
        )
        SecondaryButton(
            text = "不同意，退出",
            onClick = { (context as? Activity)?.finish() },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

package com.example.myapplication.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import com.example.myapplication.ui.theme.Radius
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.LauncherState
import com.example.myapplication.data.PointsCardItem
import com.example.myapplication.data.PointsCardRecord
import com.example.myapplication.data.PointsItem
import com.example.myapplication.ui.components.Divider
import com.example.myapplication.ui.components.EmptyState
import com.example.myapplication.ui.components.PageHeader
import com.example.myapplication.ui.components.PrimaryButton
import com.example.myapplication.ui.components.SecondaryButton
import com.example.myapplication.ui.components.SectionLabel
import com.example.myapplication.ui.components.SurfaceCard
import com.example.myapplication.ui.components.TextAction
import com.example.myapplication.ui.theme.MonoFamily
import com.example.myapplication.ui.theme.Palette
import com.example.myapplication.ui.theme.Semantic
import kotlinx.coroutines.launch

@Composable
fun PointsScreen(state: LauncherState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.pointsToken) {
        if (state.pointsToken.isNotBlank()) state.pointsRefresh()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PageHeader(title = "积分", subtitle = "每日签到 · 卡密兑换 · 积分下载")

        if (state.pointsMessage.isNotBlank()) {
            SurfaceCard(highlighted = false) {
                Text(
                    text = state.pointsMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Accent
                )
            }
        }

        if (!state.pointsLoggedIn) {
            PointsAuthCard(state)
        } else {
            PointsAccountCard(state)
            PointsCardRedeemCard(state)
            PointsRedeemCard(state)
            PointsCardHistoryCard(state)
            PointsLogsCard(state)
        }

        Text(
            text = "积分用于签到与兑换；卡密分类、所需积分和库存均由后台配置。",
            style = MaterialTheme.typography.labelMedium,
            color = Palette.TextTertiary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun PointsAuthCard(state: LauncherState) {
    var registerMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    LaunchedEffect(state.registrationOpen) {
        if (!state.registrationOpen) registerMode = false
    }

    SurfaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(text = if (registerMode) "注册账号" else "登录账号")
            Spacer(Modifier.weight(1f))
            if (state.registrationOpen) {
                TextAction(
                    text = if (registerMode) "去登录" else "去注册",
                    onClick = {
                        registerMode = !registerMode
                        state.pointsMessage = ""
                    },
                    color = Palette.Info
                )
            } else {
                Text(
                    text = "当前未开放注册",
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.Warning
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "积分账号在云盘服务端保存，网页端 /points 与 App 通用。注册不赠送积分，可通过每日签到、卡密兑换获得积分。",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextSecondary
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("用户名") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("密码（至少 6 位）") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = if (registerMode) "注册并登录" else "登录",
            onClick = { state.pointsAuth(username, password, registerMode) },
            enabled = !state.pointsBusy,
            loading = state.pointsBusy
        )
    }
}

@Composable
private fun PointsAccountCard(state: LauncherState) {
    SurfaceCard(highlighted = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.pointsUser?.username ?: "",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.TextPrimary
                )
                Text(
                    text = "连续签到 ${state.pointsUser?.streak ?: 0} 天" +
                        if (state.pointsTodaySigned) " · 今日已签到" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.TextTertiary
                )
            }
            TextAction(
                text = "退出",
                onClick = { state.pointsLogout() },
                color = Palette.TextSecondary
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = "${state.pointsUser?.points ?: 0}",
                style = MaterialTheme.typography.displaySmall.copy(
                    fontFamily = MonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = Palette.Accent
            )
            Text(
                text = "  积分",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.TextSecondary,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        Spacer(Modifier.height(14.dp))
        PrimaryButton(
            text = when {
                state.pointsTodaySigned -> "今日已签到"
                state.pointsReward > 0 -> "每日签到 +${state.pointsReward}"
                else -> "每日签到"
            },
            onClick = { state.pointsSignIn() },
            enabled = !state.pointsBusy && !state.pointsTodaySigned,
            loading = state.pointsBusy
        )
    }
}

@Composable
private fun PointsRedeemCard(state: LauncherState) {
    var code by remember { mutableStateOf("") }
    SurfaceCard {
        SectionLabel(text = "积分充值卡密")
        Spacer(Modifier.height(6.dp))
        Text(
            text = "如果你有充值积分用的卡密（管理员在后台生成），在这里输入即可增加积分。",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextSecondary
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase() },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("XTBY-XXXX-XXXX-XXXX", fontSize = 13.sp, color = Palette.TextTertiary) },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily, color = Palette.TextPrimary)
            )
            Spacer(Modifier.width(8.dp))
            SecondaryButton(
                text = "兑换",
                onClick = {
                    state.pointsRedeem(code)
                    code = ""
                },
                enabled = !state.pointsBusy && code.isNotBlank(),
                semantic = Semantic.Accent,
                modifier = Modifier.width(76.dp)
            )
        }
    }
}

@Composable
private fun PointsLogsCard(state: LauncherState) {
    SurfaceCard {
        SectionLabel(text = "积分记录")
        Spacer(Modifier.height(8.dp))
        if (state.pointsLogs.isEmpty()) {
            Text(
                text = "还没有积分记录",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextTertiary
            )
        } else {
            state.pointsLogs.take(30).forEach { log ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = (if (log.delta >= 0) "+" else "") + log.delta,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily),
                        color = if (log.delta >= 0) Palette.Accent else Palette.Danger,
                        modifier = Modifier.width(48.dp)
                    )
                    Text(
                        text = log.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = log.createdAt.replace('T', ' ').take(16),
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.TextTertiary
                    )
                }
            }
        }
    }
}


@Composable
private fun PointsCardRedeemCard(state: LauncherState) {
    val context = LocalContext.current
    SurfaceCard {
        SectionLabel(text = "兑换卡密")
        Spacer(Modifier.height(6.dp))
        Text(
            text = "用积分兑换一张卡密（例如天卡 2 积分、月卡 25 积分），与文件下载无关。兑换成功后该卡密会从库存中删除，同时保留在下面的「我的卡密记录」里，可随时查询。",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextSecondary
        )

        val lastCode = state.pointsLastCardCode
        if (!lastCode.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(Radius.sm))
                    .background(Palette.AccentDim.copy(alpha = 0.55f))
                    .padding(12.dp)
            ) {
                Text(
                    text = "你刚刚兑换到的卡密",
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.Accent
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = lastCode,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = MonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = Palette.TextPrimary
                )
                Spacer(Modifier.height(2.dp))
                Row {
                    TextAction(
                        text = "复制卡密",
                        onClick = { copyCardCode(context, lastCode) },
                        color = Palette.Accent
                    )
                    TextAction(
                        text = "收起",
                        onClick = { state.pointsClearLastCard() },
                        color = Palette.TextSecondary
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        val items = state.pointsCardItems
        if (items.isEmpty()) {
            Text(
                text = "服务端还没有配置可兑换的卡密商品",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextTertiary
            )
        } else {
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    Spacer(Modifier.height(6.dp))
                    Divider()
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.TextPrimary
                        )
                        if (item.description.isNotBlank()) {
                            Text(
                                text = item.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.TextTertiary
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "需 ${item.cost} 积分 · 库存 ${item.stock}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (item.stock > 0) Palette.Warning else Palette.TextTertiary
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    TextAction(
                        text = if (item.stock > 0) "兑换卡密" else "无库存",
                        onClick = { state.pointsRedeemCard(item.id) },
                        enabled = item.stock > 0 && !state.pointsBusy,
                        color = Palette.Accent
                    )
                }
            }
        }
    }
}

@Composable
private fun PointsCardHistoryCard(state: LauncherState) {
    val context = LocalContext.current
    SurfaceCard {
        SectionLabel(text = "我的卡密记录")
        Spacer(Modifier.height(8.dp))
        if (state.pointsCardHistory.isEmpty()) {
            Text(
                text = "还没有兑换过卡密",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextTertiary
            )
        } else {
            state.pointsCardHistory.forEachIndexed { index, record ->
                if (index > 0) Divider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = record.itemName.ifBlank { record.itemId },
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.TextPrimary
                        )
                        Text(
                            text = record.code,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = MonoFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = Palette.Accent
                        )
                        Text(
                            text = "${record.cost} 积分 · " +
                                record.createdAt.replace('T', ' ').take(16),
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.TextTertiary
                        )
                    }
                    TextAction(
                        text = "复制",
                        onClick = { copyCardCode(context, record.code) },
                        color = Palette.Info
                    )
                }
            }
        }
    }
}

private fun copyCardCode(context: Context, code: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("card", code))
    Toast.makeText(context, "已复制卡密", Toast.LENGTH_SHORT).show()
}

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.nativeapp.LanPrefs
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.TrustedTv
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 手机端「连接电视设置」：自动化开关、设备信任列表。
 *
 * 从「连接电视」顶栏右侧齿轮进入，设置即时生效并持久化（[LanPrefs]），仅作用于局域网互动。
 */
@Composable
fun MobileLanSettingsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lanState by vm.lan.state.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<TrustedTv?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas),
    ) {
        MobileTopBar(title = "连接电视设置", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LanSettingSectionHead("自动化")
            LanSettingGroup {
                MobileSwitchRow(
                    title = "自动连接电视",
                    subtitle = "回到同一 Wi-Fi 自动重连上次电视，免输配对码",
                    checked = LanPrefs.autoConnect,
                    onCheckedChange = { LanPrefs.setAutoConnect(context, it) },
                )
                LanSettingDivider()
                MobileSwitchRow(
                    title = "自动同步数据",
                    subtitle = "连接后自动同步收藏、历史、预约与观看进度",
                    checked = LanPrefs.autoSync,
                    onCheckedChange = { LanPrefs.setAutoSync(context, it) },
                )
                LanSettingDivider()
                MobileSwitchRow(
                    title = "自动流转在看视频",
                    subtitle = "进入全屏观看时自动把当前进度流转到电视继续播",
                    checked = LanPrefs.autoHandoff,
                    onCheckedChange = { LanPrefs.setAutoHandoff(context, it) },
                )
                LanSettingDivider()
                MobileSwitchRow(
                    title = "自动流转最近观看",
                    subtitle = "连上电视且电视未在播时，把手机最近观看流转到电视；电视在播不打断",
                    checked = LanPrefs.autoFlowRecent,
                    onCheckedChange = { LanPrefs.setAutoFlowRecent(context, it) },
                )
                LanSettingDivider()
                MobileSwitchRow(
                    title = "同步观看统计",
                    subtitle = "同步观看时长与时段；关闭后两端统计各自独立",
                    checked = LanPrefs.syncWatchStats,
                    onCheckedChange = { LanPrefs.setSyncWatchStats(context, it) },
                )
            }

            LanSettingSectionHead("设备信任列表", meta = "免输配对码")
            LanSettingGroup {
                val trusted = lanState.trustedDevices
                if (trusted.isEmpty()) {
                    Text(
                        "暂无信任的电视 · 配对连接后会出现在这里",
                        color = MobileColors.Subtle,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    )
                } else {
                    trusted.forEachIndexed { index, tv ->
                        if (index > 0) LanSettingDivider()
                        LanTrustedDeviceRow(
                            device = tv,
                            connected = lanState.connected?.id == tv.id,
                            onDelete = { pendingDelete = tv },
                        )
                    }
                }
            }

            Text(
                "设置即时生效并持久化 · 仅作用于局域网互动，不经云端",
                color = MobileColors.Subtle,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp),
            )
        }
    }

    pendingDelete?.let { target ->
        LanConfirmDialog(
            title = "删除信任设备",
            message = "确认删除「${target.name}」？\n删除后再次连接需要重新配对或输入配对码。",
            okText = "删除",
            danger = true,
            onConfirm = {
                vm.lan.removeTrustedTv(target.id)
                vm.toast("已移除 ${target.name}")
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun LanSettingSectionHead(title: String, meta: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        if (meta != null) {
            Text(meta, color = MobileColors.Subtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun LanSettingGroup(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(18.dp)
            .padding(vertical = 3.dp),
    ) {
        content()
    }
}

@Composable
private fun LanSettingDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(1.dp)
            .background(MobileColors.Line),
    )
}

@Composable
private fun LanTrustedDeviceRow(
    device: TrustedTv,
    connected: Boolean,
    onDelete: () -> Unit,
) {
    val timeText = if (device.lastConnectedAt > 0L) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(device.lastConnectedAt))
    } else {
        ""
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (connected) MobileColors.SoftAccent else MobileColors.CanvasDeep),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Tv,
                null,
                tint = if (connected) MobileColors.Accent else MobileColors.Muted,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    device.name,
                    color = MobileColors.Ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (connected) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MobileColors.SoftAccent)
                            .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(6.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text("当前", color = MobileColors.AccentText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                listOfNotNull(
                    device.address.takeIf { it.isNotBlank() },
                    if (connected) "已连接" else "已信任",
                    timeText.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                color = MobileColors.Muted,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MobileColors.CanvasDeep)
                .border(1.dp, MobileColors.Line, CircleShape)
                .clickable(onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.DeleteOutline,
                "删除信任 ${device.name}",
                tint = MobileColors.Danger,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

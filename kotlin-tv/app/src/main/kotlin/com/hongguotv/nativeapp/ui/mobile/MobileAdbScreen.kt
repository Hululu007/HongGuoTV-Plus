// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.LanProtocol
import com.hongguotv.nativeapp.AdbConsole
import com.hongguotv.nativeapp.AdbLink
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 手机端「ADB 调试台」：面向任意安卓电视的正式 ADB 直连通道，与红果TV 应用内配对互相独立。
 *
 * 未连接：电视 IP + 端口直连、自动扫描 IP、Android 11+ 无线调试配对（配对成功自动连接）。
 * 已连接：概览 / 终端 / 截屏录屏 / 管理四页签，顶栏共用遥控图标切换 ADB 全局遥控；
 * 管理页下钻应用管理（安装红果TV、启动/停止/停用/卸载）与文件管理（浏览/上传/下载/改名/删除）。
 */
@Composable
fun MobileAdbScreen(onBack: () -> Unit, initialRemote: Boolean = false) {
    val context = LocalContext.current
    val status by AdbLink.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // 显式持有扫描任务：离开页面立即取消，避免后台继续占用网络与 CPU。
    val scanJob = remember { java.util.concurrent.atomic.AtomicReference<Job?>(null) }
    DisposableEffect(Unit) {
        onDispose { scanJob.getAndSet(null)?.cancel() }
    }
    val remembered = remember(context) { AdbLink.lastTarget(context) }
    val connectState = remember {
        AdbConnectState(
            initialHost = status.host.ifBlank { remembered.first },
            initialPort = status.port.takeIf { it > 0 }?.toString()
                ?: remembered.second.takeIf { it > 0 }?.toString()
                ?: "5555",
        )
    }
    // 终端与截屏录屏的会话态挂在调试台入口：切页签、看全局遥控或进管理子页都不丢。
    val terminalState = remember { AdbTerminalState() }
    val screenState = remember { AdbScreenUiState() }
    var installConfirm by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(AdbTab.OVERVIEW) }
    var subPage by remember { mutableStateOf(AdbSubPage.CONSOLE) }
    // 从「应用内遥控」跳来时直接落到 ADB 全局遥控；当时若未连接，连上后自动进入。
    var showRemote by remember { mutableStateOf(initialRemote && status.connected) }
    var pendingRemote by remember { mutableStateOf(initialRemote) }

    LaunchedEffect(status.host) {
        if (status.host.isNotBlank() && connectState.host.isBlank()) connectState.host = status.host
    }

    LaunchedEffect(status.connected) {
        if (status.connected) {
            connectState.localError = ""
            connectState.pairError = ""
            if (pendingRemote) {
                showRemote = true
                pendingRemote = false
            }
        } else {
            showRemote = false
            subPage = AdbSubPage.CONSOLE
            tab = AdbTab.OVERVIEW
        }
    }

    // 定时探活：电视关机 / 断网 / ADB 失效时自动落回未连接页，避免状态一直停在「已连接」。
    LaunchedEffect(status.connected, status.host, status.port) {
        if (!status.connected) return@LaunchedEffect
        while (true) {
            delay(4_000L)
            if (!AdbLink.probeAlive()) break
        }
    }

    fun validateHost(): String? {
        val ip = LanProtocol.parseLanIpv4(connectState.host.trim())
        if (ip == null) {
            connectState.localError = "请输入正确的电视 IP（如 192.168.1.23）"
            return null
        }
        val portNum = connectState.port.toIntOrNull() ?: 5555
        if (portNum !in 1..65535) {
            connectState.localError = "端口应为 1–65535，ADB 默认 5555"
            return null
        }
        return ip.hostAddress
    }

    fun pairConnect(ip: String, portNum: Int, pairPortNum: Int, code: String) {
        connectState.localError = ""
        connectState.pairError = ""
        AdbLink.rememberTarget(context, ip, portNum)
        scope.launch {
            AdbLink.connect(context = context, host = ip, port = portNum, pairPort = pairPortNum, pairCode = code)
                .onFailure { e ->
                    connectState.pairError = AdbLink.friendlyAdbError(e, "无线调试配对失败，请核对电视上的配对端口与 6 位配对码")
                }
        }
    }

    fun connect() {
        if (status.busy) return
        connectState.localError = ""
        connectState.pairError = ""
        val ip = validateHost() ?: return
        val portNum = connectState.port.toIntOrNull() ?: 5555
        val pairPortNum = connectState.pairPort.toIntOrNull() ?: 0
        val code = connectState.pairCode.filter { it.isDigit() }
        // 与旧版一致：下方已填好配对端口与 6 位配对码时，点「连接」也会先配对再连接。
        if (pairPortNum in 1..65535 && code.length == 6) {
            pairConnect(ip, portNum, pairPortNum, code)
            return
        }
        AdbLink.rememberTarget(context, ip, portNum)
        scope.launch {
            AdbLink.connect(context = context, host = ip, port = portNum)
                .onFailure { e ->
                    connectState.localError = AdbLink.friendlyAdbError(e, "无法连接电视，请确认电视已开启 ADB / 无线调试")
                }
        }
    }

    fun pairAndConnect() {
        if (status.busy) return
        connectState.localError = ""
        connectState.pairError = ""
        val ip = validateHost() ?: return
        val portNum = connectState.port.toIntOrNull() ?: 5555
        val pairPortNum = connectState.pairPort.toIntOrNull() ?: 0
        if (pairPortNum !in 1..65535) {
            connectState.pairError = "请填写电视「无线调试」中的配对端口（1–65535）"
            return
        }
        val code = connectState.pairCode.filter { it.isDigit() }
        if (code.length != 6) {
            connectState.pairError = "请输入电视显示的 6 位配对码"
            return
        }
        pairConnect(ip, portNum, pairPortNum, code)
    }

    fun startScan() {
        if (connectState.scanning) return
        scanJob.getAndSet(null)?.cancel()
        connectState.scanning = true
        connectState.scanRuns += 1
        connectState.scannedHosts = emptyList()
        connectState.scanSummary = ""
        scanJob.set(scope.launch {
            try {
                val found = AdbLink.scanHosts(context)
                if (!isActive) return@launch
                connectState.scannedHosts = found
                connectState.scanSummary = AdbLink.lastScanSummary
                connectState.scanning = false
                when {
                    found.size == 1 -> {
                        connectState.host = found.first()
                        connectState.port = "5555"
                        connectState.localError = ""
                        adbToast(context, "已发现 ${found.first()}，已自动填入")
                    }
                    found.isNotEmpty() -> adbToast(context, "扫描完成 · 发现 ${found.size} 台可连接设备")
                }
            } finally {
                scanJob.set(null)
                if (!isActive) connectState.scanning = false
            }
        })
    }

    fun pickHost(ip: String) {
        connectState.host = ip
        connectState.port = "5555"
        connectState.localError = ""
        connectState.pairError = ""
        AdbLink.rememberTarget(context, ip, 5555)
        adbToast(context, "已填入电视 IP · $ip")
    }

    fun disconnect() {
        if (status.busy) return
        // 录屏会独占一条 ADB 流：先发 SIGINT 并等它把文件拉回归档，再断开，避免刚录完的片子丢失。
        scope.launch {
            AdbConsole.stopRecordingAndAwait()
            AdbLink.disconnect()
            adbToast(context, "已断开 ADB 连接 · 应用内连接保持不变")
        }
    }

    fun goBackInternal(): Boolean = when {
        subPage != AdbSubPage.CONSOLE -> {
            subPage = AdbSubPage.CONSOLE
            tab = AdbTab.MANAGE
            true
        }
        showRemote -> {
            showRemote = false
            true
        }
        else -> false
    }

    BackHandler(enabled = status.connected && (subPage != AdbSubPage.CONSOLE || showRemote)) {
        goBackInternal()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MobileColors.Canvas)
            .imePadding(),
    ) {
        MobileTopBar(
            title = when (subPage) {
                AdbSubPage.APPS -> "应用管理"
                AdbSubPage.FILES -> "文件管理"
                AdbSubPage.CONSOLE -> "ADB 调试台"
            },
            onBack = { if (!goBackInternal()) onBack() },
            trailing = {
                if (status.connected && subPage == AdbSubPage.CONSOLE) {
                    AdbTopBarIcon(
                        icon = Icons.Rounded.SettingsRemote,
                        desc = "ADB 全局遥控",
                        active = showRemote,
                        onClick = { showRemote = !showRemote },
                    )
                }
            },
        )
        when {
            !status.connected -> AdbConnectPage(
                status = status,
                state = connectState,
                onConnect = { connect() },
                onPairConnect = { pairAndConnect() },
                onScan = { startScan() },
                onPickHost = { pickHost(it) },
            )
            subPage == AdbSubPage.APPS -> AdbAppsPage(status = status)
            subPage == AdbSubPage.FILES -> AdbFilesPage()
            showRemote -> AdbRemotePane(
                onBack = { showRemote = false },
                onKey = { code -> scope.launch { AdbLink.sendKey(code) } },
            )
            else -> AdbConsolePane(
                tab = tab,
                onTab = { tab = it },
                status = status,
                terminalState = terminalState,
                screenState = screenState,
                scope = scope,
                onDisconnect = { disconnect() },
                onOpenApps = { subPage = AdbSubPage.APPS },
                onOpenFiles = { subPage = AdbSubPage.FILES },
                onInstall = { installConfirm = true },
                onLaunch = { scope.launch { AdbLink.launchApp() } },
                onRefresh = { scope.launch { AdbLink.refresh() } },
                onOpenInstaller = { scope.launch { AdbLink.openInstallerOnTv() } },
            )
        }
    }

    if (installConfirm) {
        LanConfirmDialog(
            title = "推送并安装到电视",
            message = "会把当前红果TV 安装包推送到电视 /sdcard/Download/红果TV/，再尝试通过 ADB 安装。部分电视（TCL/雷鸟等）会拦截 ADB 安装，届时可在电视上从该目录本地安装。",
            okText = "推送并安装",
            onConfirm = {
                installConfirm = false
                scope.launch { AdbLink.installApp(context) }
            },
            onDismiss = { installConfirm = false },
        )
    }
}

private enum class AdbSubPage { CONSOLE, APPS, FILES }

/** 连接页表单草稿：跨越页面重组保留输入，不随 status 刷新被清空。 */
private class AdbConnectState(initialHost: String, initialPort: String) {
    var host by mutableStateOf(initialHost)
    var port by mutableStateOf(initialPort)
    var pairPort by mutableStateOf("")
    var pairCode by mutableStateOf("")
    var pairExpanded by mutableStateOf(false)
    var localError by mutableStateOf("")
    var pairError by mutableStateOf("")
    var scanning by mutableStateOf(false)
    var scanRuns by mutableIntStateOf(0)
    var scannedHosts by mutableStateOf<List<String>>(emptyList())
    var scanSummary by mutableStateOf("")
}

@Composable
private fun AdbTopBarIcon(icon: ImageVector, desc: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .size(40.dp)
            .clip(shape)
            .background(if (active) MobileColors.SoftAccent else Color.Transparent)
            .border(1.dp, if (active) MobileColors.AccentBorder else Color.Transparent, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            desc,
            tint = if (active) MobileColors.AccentText else MobileColors.Ink,
            modifier = Modifier.size(20.dp),
        )
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 连接页：IP + 端口直连、自动扫描 IP、Android 11+ 无线调试配对
// ──────────────────────────────────────────────────────────────────────────────

@Composable
private fun AdbConnectPage(
    status: AdbLink.Status,
    state: AdbConnectState,
    onConnect: () -> Unit,
    onPairConnect: () -> Unit,
    onScan: () -> Unit,
    onPickHost: (String) -> Unit,
) {
    val busy = status.busy
    val notice = state.localError
        .ifBlank { state.pairError }
        .ifBlank { if (!busy) status.message else "" }
    val authIssue = notice.contains("未授权") || notice.contains("授权未")
    val isError = state.localError.isNotBlank() || state.pairError.isNotBlank() ||
        listOf("失败", "拦截", "拒绝", "超时", "找不到", "中断", "未授权", "授权未").any { status.message.contains(it) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AdbHero(
            busy = busy,
            transferring = status.transferring,
            installing = status.installing,
        )
        AdbConnectCard(
            status = status,
            state = state,
            onConnect = onConnect,
            onPairConnect = onPairConnect,
            onScan = onScan,
            onPickHost = onPickHost,
        )
        if (authIssue) {
            AdbAuthBanner()
        } else if (notice.isNotBlank() && !status.transferring && !status.installing) {
            AdbNotice(text = notice, isError = isError)
        }
        AdbGuideCard()
        Text(
            "仅局域网直连 · 不经云端 · 与红果TV 应用内配对互相独立",
            color = MobileColors.Subtle,
            fontSize = 11.sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
    }
}

/** 顶部状态 Hero：未连接时给出清晰定位与操作预期，连接 / 传输中切换状态点与文案。 */
@Composable
private fun AdbHero(busy: Boolean, transferring: Boolean, installing: Boolean) {
    val pulse = rememberInfiniteTransition(label = "adbPulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.4f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "adbDotAlpha",
    )
    val halo by pulse.animateFloat(
        initialValue = 0.55f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "adbHalo",
    )
    val active = busy || transferring || installing
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    listOf(MobileColors.SoftAccent, MobileColors.Card),
                ),
            )
            .border(1.dp, MobileColors.Line, RoundedCornerShape(22.dp))
            .padding(horizontal = 18.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(52.dp)
                        .graphicsLayer { scaleX = if (active) halo else 0.92f; scaleY = if (active) halo else 0.92f }
                        .clip(CircleShape)
                        .background(MobileColors.Accent.copy(alpha = if (active) 0.16f else 0.08f)),
                )
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.Accent.copy(alpha = if (active) 0.9f else 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Tv, null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    transferring || installing -> MobileColors.Gold
                                    busy -> MobileColors.Gold.copy(alpha = dotAlpha)
                                    else -> MobileColors.Muted
                                },
                            ),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        when {
                            transferring -> "正在传输安装包"
                            installing -> "正在安装"
                            busy -> "正在连接"
                            else -> "任意安卓电视 · ADB"
                        },
                        color = if (active) MobileColors.AccentText else MobileColors.Muted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "未安装红果TV 也能遥控与安装",
                    color = MobileColors.Ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "开启电视无线调试后直连 5555 端口",
                    color = MobileColors.Muted,
                    fontSize = 11.5.sp,
                )
            }
        }
    }
}

/** 连接信息卡：IP + 端口直连、自动扫描 IP（结果点选回填）、可折叠的 Android 11+ 无线调试配对。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdbConnectCard(
    status: AdbLink.Status,
    state: AdbConnectState,
    onConnect: () -> Unit,
    onPairConnect: () -> Unit,
    onScan: () -> Unit,
    onPickHost: (String) -> Unit,
) {
    val busy = status.busy
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(16.dp),
    ) {
        Text("电视连接信息", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("在电视「设置 → 开发者选项 → 无线调试」中查看 IP 与端口", color = MobileColors.Muted, fontSize = 11.5.sp)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.host,
                onValueChange = {
                    state.host = it
                    state.localError = ""
                    state.pairError = ""
                },
                modifier = Modifier.weight(1f),
                label = { Text("电视 IP", fontSize = 12.sp) },
                placeholder = { Text("192.168.1.3", fontSize = 12.sp) },
                singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                shape = RoundedCornerShape(14.dp),
                colors = adbFieldColors(),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = state.port,
                onValueChange = {
                    state.port = it.filter { c -> c.isDigit() }.take(5)
                    state.localError = ""
                },
                modifier = Modifier.width(84.dp),
                label = { Text("端口", fontSize = 12.sp) },
                placeholder = { Text("5555", fontSize = 12.sp) },
                singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp, textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(14.dp),
                colors = adbFieldColors(),
            )
        }
        Spacer(Modifier.height(10.dp))
        // 扫描入口：居中轻描边次按钮，与下方主按钮形成清晰层级，不抢主操作的视觉重心。
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MobileColors.CanvasDeep)
                .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                .clickable(enabled = !state.scanning, onClick = onScan)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.scanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.8.dp,
                    color = MobileColors.Accent,
                )
            } else {
                Icon(Icons.Rounded.Search, null, tint = MobileColors.InkSoft, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(7.dp))
            Text(
                if (state.scanning) "正在扫描局域网…" else "自动扫描 IP",
                color = MobileColors.InkSoft,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        AnimatedVisibility(
            visible = state.scanRuns > 0 && !state.scanning,
            enter = expandVertically(animationSpec = tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(160)),
            exit = shrinkVertically(animationSpec = tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(120)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MobileColors.CanvasDeep)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (state.scannedHosts.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("局域网设备", color = MobileColors.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text("${state.scannedHosts.size} 台", color = MobileColors.Muted, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.scannedHosts.forEach { ip ->
                            val picked = state.host == ip
                            Row(
                                Modifier
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (picked) MobileColors.SoftAccent else MobileColors.Card)
                                    .border(1.dp, if (picked) MobileColors.Accent else MobileColors.Line, RoundedCornerShape(50))
                                    .clickable { onPickHost(ip) }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.Tv,
                                    null,
                                    tint = if (picked) MobileColors.Accent else MobileColors.Muted,
                                    modifier = Modifier.size(13.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    ip,
                                    color = if (picked) MobileColors.AccentText else MobileColors.Ink,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        "未发现开启无线调试的电视，请检查电视 ADB 开关与端口（Android 11+ 无线调试端口随机，可手动填写）",
                        color = MobileColors.Muted,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                    )
                }
                if (state.scanSummary.isNotBlank()) {
                    Spacer(Modifier.height(7.dp))
                    Text(
                        state.scanSummary,
                        color = MobileColors.Subtle,
                        fontSize = 10.5.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !busy) { state.pairExpanded = !state.pairExpanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (state.pairExpanded) "收起无线调试配对" else "Android 11+ 无线调试配对（可选）",
                color = MobileColors.AccentText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Rounded.ChevronRight,
                null,
                tint = MobileColors.Accent,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = if (state.pairExpanded) 90f else 0f },
            )
        }
        AnimatedVisibility(
            visible = state.pairExpanded,
            enter = expandVertically(animationSpec = tween(280, easing = FastOutSlowInEasing)) + fadeIn(tween(200)),
            exit = shrinkVertically(animationSpec = tween(220, easing = FastOutSlowInEasing)) + fadeOut(tween(150)),
        ) {
            Column {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = state.pairPort,
                        onValueChange = {
                            state.pairPort = it.filter { c -> c.isDigit() }.take(5)
                            state.pairError = ""
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text("配对端口", fontSize = 12.sp) },
                        placeholder = { Text("如 37412", fontSize = 12.sp) },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 13.sp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        colors = adbFieldColors(),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = state.pairCode,
                        onValueChange = {
                            state.pairCode = it.filter { c -> c.isDigit() }.take(6)
                            state.pairError = ""
                        },
                        modifier = Modifier.width(110.dp),
                        label = { Text("配对码", fontSize = 12.sp) },
                        placeholder = { Text("6 位", fontSize = 12.sp) },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 13.sp, textAlign = TextAlign.Center),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        colors = adbFieldColors(),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "配对地址沿用上方电视 IP，配对端口与 6 位配对码以电视「无线调试 → 使用配对码配对设备」显示为准；配对成功后自动连接。",
                    color = MobileColors.Muted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
                Spacer(Modifier.height(10.dp))
                AdbGhostButton(
                    text = "配对并连接",
                    onClick = onPairConnect,
                    icon = Icons.Rounded.Security,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    height = 44.dp,
                    fontSize = 12.5.sp,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        AdbAccentButton(
            text = if (busy) "连接中…" else "连接电视",
            onClick = onConnect,
            icon = Icons.Rounded.Tv,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            height = 50.dp,
            fontSize = 14.sp,
        )
    }
}

/** ADB 尚未授权时的强调横幅：说明电视弹窗与无线调试配对两种授权路径。 */
@Composable
private fun AdbAuthBanner() {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0x1AE79B3A))
            .border(1.dp, Color(0x66E79B3A), shape)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Security, null, tint = Color(0xFFE79B3A), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text("ADB 尚未获得电视授权", color = MobileColors.Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "请在电视弹窗勾选「始终允许使用这台计算机」，或在下方通过 Android 11+ 无线调试配对码完成授权。应用内配对不等于 ADB 授权。",
            color = MobileColors.Muted,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
        )
    }
}

/** 电视端开启 ADB 的简明路径，避免用户卡在「找不到开关」。 */
@Composable
private fun AdbGuideCard() {
    val steps = listOf(
        "电视「设置 → 关于」连续点版本号 7 次，开启开发者选项",
        "进入「开发者选项 → 无线调试 / ADB 调试」，打开并记下 IP 与端口",
        "手机与电视连同一 Wi-Fi，点上方连接即可遥控与推送安装包",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text("怎么开启电视 ADB", color = MobileColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        steps.forEachIndexed { index, step ->
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(MobileColors.SoftAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("${index + 1}", color = MobileColors.AccentText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    step,
                    color = MobileColors.Muted,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            if (index < steps.lastIndex) Spacer(Modifier.height(7.dp))
        }
    }
}

@Composable
private fun AdbNotice(text: String, isError: Boolean) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isError) MobileColors.Card else MobileColors.SoftAccent)
            .border(1.dp, if (isError) MobileColors.Line else MobileColors.AccentBorder, shape)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(if (isError) MobileColors.Danger else MobileColors.Accent),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text,
            color = if (isError) MobileColors.Ink else MobileColors.AccentText,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

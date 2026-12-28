// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.AdbCommandSafety
import com.hongguotv.nativeapp.AdbConsole
import com.hongguotv.nativeapp.AdbLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ──────────────────────────────────────────────────────────────────────────────
// 终端：5 类中文预设（可切换显示代码）＋ 暗色终端 ＋ 危险命令二次确认
// ──────────────────────────────────────────────────────────────────────────────

private data class AdbCmd(
    val label: String,
    val cmd: String,
    /** 真正危险的操作（停用/卸载应用）才需要执行前二次确认；重启/关机不弹确认。 */
    val confirm: Boolean = false,
)

private data class AdbCmdCat(val name: String, val danger: Boolean, val cmds: List<AdbCmd>)

/** 预设命令中的包名占位符：点按/执行时弹出输入框，避免写死包名或占位包名导致执行失败。 */
private const val ADB_PKG_TOKEN = "{pkg}"

private val ADB_CMD_CATS = listOf(
    AdbCmdCat(
        "应用与日志",
        danger = false,
        cmds = listOf(
            AdbCmd("列出第三方应用", "pm list packages -3"),
            AdbCmd("查看当前前台应用", "dumpsys activity activities | grep mResumedActivity"),
            AdbCmd("查看红果TV 版本信息", "dumpsys package com.x.hongguotv | grep versionName"),
            AdbCmd("查看最近崩溃日志", "logcat -d -t 200 AndroidRuntime:E *:S"),
            AdbCmd("查看最近错误日志", "logcat -d -t 120 *:E"),
        ),
    ),
    AdbCmdCat(
        "应用控制",
        danger = false,
        cmds = listOf(
            AdbCmd(
                "重启指定应用",
                "am force-stop '$ADB_PKG_TOKEN'; a=\$(cmd package resolve-activity --brief '$ADB_PKG_TOKEN' | tail -n 1); if [ -n \"\$a\" ]; then am start -n \"\$a\"; else monkey -p '$ADB_PKG_TOKEN' -c android.intent.category.LAUNCHER 1; fi",
            ),
            AdbCmd("停止指定应用", "am force-stop '$ADB_PKG_TOKEN'"),
            AdbCmd("启用指定应用", "pm enable '$ADB_PKG_TOKEN'"),
            AdbCmd("停用指定应用", "pm disable-user --user 0 '$ADB_PKG_TOKEN'", confirm = true),
            AdbCmd("卸载指定应用", "pm uninstall --user 0 '$ADB_PKG_TOKEN'", confirm = true),
        ),
    ),
    AdbCmdCat(
        "设备管理",
        danger = false,
        cmds = listOf(
            AdbCmd("重启电视", "reboot"),
            AdbCmd("关闭电视", "reboot -p"),
            AdbCmd("删除下载目录临时文件", "rm -f /sdcard/Download/*.tmp"),
        ),
    ),
)

internal sealed interface AdbTermEntry {
    data class Cmd(val text: String) : AdbTermEntry
    data class Out(val text: String, val error: Boolean = false) : AdbTermEntry
}

/** 终端会话态：由 [AdbConsolePane] 持有，切换页签后输出与草稿仍在。 */
internal class AdbTerminalState {
    var cmdCat by mutableIntStateOf(0)
    var showCode by mutableStateOf(false)
    var input by mutableStateOf("")
    var history by mutableStateOf<List<AdbTermEntry>>(emptyList())
    var running by mutableStateOf(false)
    var pendingDanger by mutableStateOf<Pair<String, String>?>(null)
    /** 危险确认弹窗的理由说明（预设危险操作或手动命令命中的风险类别）。 */
    var pendingDangerReason by mutableStateOf("")
}

private data class AdbPkgPreset(val label: String, val template: String, val confirm: Boolean, val runNow: Boolean)

@Composable
internal fun AdbTerminalTab(status: AdbLink.Status, state: AdbTerminalState, scope: CoroutineScope) {
    val context = LocalContext.current
    val outScroll = rememberScrollState()
    val dialogScroll = rememberScrollState()
    val deviceModel = status.deviceModel.ifBlank { "Android TV" }
    var fullscreen by remember { mutableStateOf(false) }
    var pkgPreset by remember { mutableStateOf<AdbPkgPreset?>(null) }
    var lastPkg by remember { mutableStateOf("com.x.hongguotv") }

    /** 真正下发命令；所有执行路径（预设确认、手动危险确认）都由此进入，不再重复拦截。 */
    fun runCommand(cmd: String) {
        if (cmd.isEmpty() || state.running) return
        state.running = true
        state.input = ""
        state.history = (state.history + AdbTermEntry.Cmd(cmd)).takeLast(60)
        scope.launch {
            val entry = AdbConsole.shell(cmd).fold(
                onSuccess = { AdbTermEntry.Out(it.text, it.exitCode != 0) },
                onFailure = { e ->
                    AdbTermEntry.Out(e.message?.takeIf { m -> m.isNotBlank() } ?: "命令执行失败", error = true)
                },
            )
            state.history = (state.history + entry).takeLast(60)
            state.running = false
        }
    }

    /** 手动输入执行入口：命中高风险命令（删文件/清数据/改系统设置等）时先弹二次确认。 */
    fun execute(raw: String) {
        val cmd = raw.trim()
        if (cmd.isEmpty() || state.running) return
        val risk = AdbCommandSafety.riskyReason(cmd)
        if (risk != null) {
            state.pendingDangerReason = "手动命令命中高风险操作：$risk。ADB 拥有较高设备权限，误执行可能造成不可逆后果，请确认命令全文后继续。"
            state.pendingDanger = "手动输入的高风险命令" to cmd
            return
        }
        state.pendingDangerReason = ""
        runCommand(cmd)
    }

    fun requestRun(label: String, cmd: String, confirm: Boolean) {
        if (confirm) {
            state.pendingDangerReason = "停用或卸载应用会直接影响电视上的应用状态与数据，请确认后继续。"
            state.pendingDanger = label to cmd
        } else {
            state.pendingDangerReason = ""
            runCommand(cmd)
        }
    }

    fun usePreset(label: String, template: String, confirm: Boolean, runNow: Boolean) {
        if (ADB_PKG_TOKEN in template) {
            pkgPreset = AdbPkgPreset(label, template, confirm, runNow)
            return
        }
        if (runNow) {
            requestRun(label, template, confirm)
        } else {
            state.input = template
            adbToast(context, "已填入命令，点执行发送")
        }
    }

    val copyHistory: () -> Unit = {
        val text = state.history.joinToString("\n") { entry ->
            when (entry) {
                is AdbTermEntry.Cmd -> "$ ${entry.text}"
                is AdbTermEntry.Out -> entry.text
            }
        }
        if (text.isBlank()) adbToast(context, "暂无可复制的输出") else adbCopy(context, text, "终端输出已复制")
    }

    LaunchedEffect(state.history.size) {
        if (state.history.isNotEmpty()) outScroll.animateScrollTo(outScroll.maxValue)
    }
    LaunchedEffect(fullscreen, state.history.size) {
        if (fullscreen && state.history.isNotEmpty()) dialogScroll.animateScrollTo(dialogScroll.maxValue)
    }

    val base = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp)
        .padding(bottom = 24.dp)

    Column(base, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 终端优先：输出区与输入行放最上方，避免预设列表把终端顶到首屏之外。
        AdbTerminalBox(
            deviceModel = deviceModel,
            state = state,
            scrollState = outScroll,
            onExecute = { execute(state.input) },
            onCopy = copyHistory,
            onCopyEntry = { text -> adbCopy(context, text, "已复制该段输出") },
            onToggleFullscreen = { fullscreen = true },
            fullscreenLabel = "最大化",
        )

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ADB_CMD_CATS.forEachIndexed { index, cat ->
                    AdbChip(
                        label = cat.name,
                        active = state.cmdCat == index,
                        danger = cat.danger,
                        onClick = { state.cmdCat = index },
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (state.showCode) MobileColors.SoftAccent else MobileColors.Cream)
                    .border(
                        1.dp,
                        if (state.showCode) MobileColors.AccentBorder else MobileColors.Line,
                        RoundedCornerShape(9.dp),
                    )
                    .clickable { state.showCode = !state.showCode }
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (state.showCode) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    null,
                    tint = if (state.showCode) MobileColors.AccentText else MobileColors.Muted,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    if (state.showCode) "隐藏代码" else "显示代码",
                    color = if (state.showCode) MobileColors.AccentText else MobileColors.Muted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }

        val catIndex = state.cmdCat.coerceIn(0, ADB_CMD_CATS.lastIndex)
        val cat = ADB_CMD_CATS[catIndex]
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            cat.cmds.forEach { preset ->
                AdbCmdPresetRow(
                    label = preset.label,
                    cmd = preset.cmd,
                    danger = preset.confirm,
                    showCode = state.showCode,
                    onFill = { usePreset(preset.label, preset.cmd, preset.confirm, runNow = false) },
                    onRun = { usePreset(preset.label, preset.cmd, preset.confirm, runNow = true) },
                )
            }
        }

        Text(
            "预设只显示中文用途，发送到终端的始终是对应命令 · 停用/卸载应用会二次确认，重启/关机直接执行 · 手动输入命中删文件/清数据/改系统设置等高风险命令时也会先确认 · 带「指定应用」的预设会先询问包名",
            color = MobileColors.Subtle,
            fontSize = 11.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }

    if (fullscreen) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(TermBg)
                    .imePadding()
                    .padding(12.dp),
            ) {
                AdbTerminalBox(
                    deviceModel = deviceModel,
                    state = state,
                    scrollState = dialogScroll,
                    onExecute = { execute(state.input) },
                    onCopy = copyHistory,
                    onCopyEntry = { text -> adbCopy(context, text, "已复制该段输出") },
                    onToggleFullscreen = { fullscreen = false },
                    fullscreenLabel = "还原",
                    expanded = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    pkgPreset?.let { pending ->
        var pkgText by remember(pending) { mutableStateOf(lastPkg) }
        var pkgError by remember(pending) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pkgPreset = null },
            containerColor = MobileColors.Card,
            title = {
                Text("填写应用包名", color = MobileColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "「${pending.label}」需要指定电视上的应用包名，例如 com.x.hongguotv",
                        color = MobileColors.Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    OutlinedTextField(
                        value = pkgText,
                        onValueChange = {
                            pkgText = it.trim().take(120)
                            pkgError = ""
                        },
                        singleLine = true,
                        isError = pkgError.isNotEmpty(),
                        placeholder = { Text("如 com.x.hongguotv", color = MobileColors.Subtle, fontSize = 13.sp) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (pkgError.isNotEmpty()) {
                        Text(pkgError, color = MobileColors.Danger, fontSize = 11.5.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pkg = pkgText.trim()
                        if (!Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$").matches(pkg)) {
                            pkgError = "包名格式不正确，如 com.x.hongguotv"
                        } else {
                            lastPkg = pkg
                            val resolved = pending.template.replace(ADB_PKG_TOKEN, pkg)
                            pkgPreset = null
                            if (pending.runNow) {
                                requestRun(pending.label, resolved, pending.confirm)
                            } else {
                                state.input = resolved
                                adbToast(context, "已填入命令，点执行发送")
                            }
                        }
                    },
                ) {
                    Text("确定", color = MobileColors.AccentText, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pkgPreset = null }) {
                    Text("取消", color = MobileColors.Muted)
                }
            },
        )
    }

    state.pendingDanger?.let { (label, cmd) ->
        LanConfirmDialog(
            title = "确认危险操作",
            message = buildString {
                append("确认执行「$label」？\n命令：$cmd\n")
                append(state.pendingDangerReason.ifBlank { "该操作可能影响电视上的应用或数据，请确认后继续。" })
            },
            okText = "确认执行",
            danger = true,
            onConfirm = {
                state.pendingDanger = null
                state.pendingDangerReason = ""
                runCommand(cmd)
            },
            onDismiss = {
                state.pendingDanger = null
                state.pendingDangerReason = ""
            },
        )
    }
}

@Composable
private fun AdbCmdPresetRow(
    label: String,
    cmd: String,
    danger: Boolean,
    showCode: Boolean,
    onFill: () -> Unit,
    onRun: () -> Unit,
) {
    val shape = RoundedCornerShape(11.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MobileColors.Card)
            .border(1.dp, if (danger) MobileColors.Danger.copy(alpha = 0.3f) else MobileColors.Line, shape)
            .clickable(onClick = onFill)
            .padding(start = 10.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = if (danger) MobileColors.Danger else MobileColors.InkSoft,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showCode) {
                Spacer(Modifier.height(3.dp))
                Text(
                    cmd,
                    color = MobileColors.Muted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AdbSquareIconButton(Icons.Rounded.Terminal, "填入命令", onFill)
        Spacer(Modifier.width(6.dp))
        AdbSquareIconButton(Icons.Rounded.PlayArrow, "立即执行", onRun, accent = true)
    }
}

@Composable
private fun AdbSquareIconButton(
    icon: ImageVector,
    desc: String,
    onClick: () -> Unit,
    accent: Boolean = false,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .size(28.dp)
            .clip(shape)
            .background(if (accent) MobileColors.SoftAccent else MobileColors.Cream)
            .border(1.dp, if (accent) Color.Transparent else MobileColors.Line, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = if (accent) MobileColors.AccentText else MobileColors.Muted, modifier = Modifier.size(15.dp))
    }
}

/** 终端盒配色固定为深色（与主题无关，和参考设计一致），保证等宽输出的可读性。 */
private val TermBg = Color(0xFF0B0C10)
private val TermHead = Color(0xFF13151C)
private val TermInput = Color(0xFF11131A)
private val TermBorder = Color(0xFF232631)
private val TermText = Color(0xFFD8DAE3)
private val TermCmd = Color(0xFFF3F4F8)
private val TermMuted = Color(0xFF8E92A3)
private val TermDim = Color(0xFF7C8294)
private val TermGreen = Color(0xFF62D394)
private val TermRed = Color(0xFFFF7878)

@Composable
private fun AdbTerminalBox(
    deviceModel: String,
    state: AdbTerminalState,
    scrollState: androidx.compose.foundation.ScrollState,
    onExecute: () -> Unit,
    onCopy: () -> Unit,
    onCopyEntry: (String) -> Unit,
    onToggleFullscreen: () -> Unit,
    fullscreenLabel: String,
    expanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier
            .then(if (expanded) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .clip(shape)
            .background(TermBg)
            .border(1.dp, TermBorder, shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(TermHead)
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(Color(0xFFFF5F57), Color(0xFFFEBC2E), Color(0xFF28C840)).forEach { dot ->
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dot),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "ADB 终端 · $deviceModel",
                color = TermMuted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onToggleFullscreen)
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (expanded) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    fullscreenLabel,
                    tint = TermMuted,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    fullscreenLabel,
                    color = TermMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "清空",
                color = TermMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { state.history = emptyList() }
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "复制全部",
                color = TermMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onCopy)
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
        Box(
            if (expanded) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(210.dp),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 11.dp, vertical = 10.dp),
            ) {
                if (state.history.isEmpty()) {
                    Text(
                        "输入命令开始调试，或点上方预设填入；停用/卸载应用会二次确认，单条输出可点右侧图标复制。",
                        color = TermDim,
                        fontSize = 11.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                state.history.forEach { entry ->
                    when (entry) {
                        is AdbTermEntry.Cmd -> Text(
                            "\$ ${entry.text}",
                            color = TermCmd,
                            fontSize = 11.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                        is AdbTermEntry.Out -> Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                entry.text,
                                color = if (entry.error) TermRed else TermText,
                                fontSize = 11.sp,
                                lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f),
                            )
                            if (entry.text.isNotBlank()) {
                                Spacer(Modifier.width(6.dp))
                                // 单条输出（如崩溃日志）一键复制，不必复制整段历史。
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onCopyEntry(entry.text) }
                                        .padding(2.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.ContentCopy,
                                        "复制这段输出",
                                        tint = TermDim,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .background(TermInput)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$",
                color = TermGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.width(7.dp))
            BasicTextField(
                value = state.input,
                onValueChange = { state.input = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(TermGreen),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onExecute() }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.input.isEmpty()) {
                            Text(
                                "输入命令，回车执行",
                                color = Color(0xFF6B7080),
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.width(7.dp))
            val canRun = !state.running && state.input.isNotBlank()
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (canRun) MobileColors.Accent else Color(0xFF4A2A24))
                    .clickable(enabled = canRun, onClick = onExecute)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
            ) {
                Text(
                    if (state.running) "执行中" else "执行",
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 截屏与录屏：手机自动归档，电视端不留临时文件
// ──────────────────────────────────────────────────────────────────────────────

/** 截屏 / 录屏页会话态：切换页签后最近一次保存结果仍在。 */
internal class AdbScreenUiState {
    /** 0 = 截屏，1 = 录屏。 */
    var mode by mutableIntStateOf(0)
    /** 15 / 30 / 60 秒，-1 表示手动停止（系统上限 180 秒）。 */
    var preset by mutableIntStateOf(30)
    var quality by mutableStateOf(AdbConsole.RecQuality.FHD)
    var shooting by mutableStateOf(false)
    var lastShot by mutableStateOf<AdbConsole.SavedFile?>(null)
    var shotError by mutableStateOf("")
}

@Composable
internal fun AdbScreenTab(state: AdbScreenUiState, scope: CoroutineScope) {
    val context = LocalContext.current
    val recording by AdbConsole.recording.collectAsStateWithLifecycle()

    // 录制倒计时：StateFlow 只记录起点与上限，本地 250ms 刷新剩余时间与进度条。
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(recording.active, recording.startedAtMs) {
        nowMs = System.currentTimeMillis()
        while (recording.active) {
            nowMs = System.currentTimeMillis()
            delay(250L)
        }
    }

    val shoot: () -> Unit = {
        if (!state.shooting) {
            state.shooting = true
            state.shotError = ""
            scope.launch {
                AdbConsole.screenshot(context)
                    .onSuccess { saved ->
                        state.lastShot = saved
                        state.shotError = ""
                        adbToast(context, "截屏已保存到 Download/红果TV/截屏")
                    }
                    .onFailure { e ->
                        state.shotError = e.message?.takeIf { it.isNotBlank() } ?: "截屏失败，请检查 ADB 连接"
                    }
                state.shooting = false
            }
        }
    }

    val startRecording: () -> Unit = {
        if (!AdbConsole.recording.value.active && !AdbConsole.recording.value.saving) {
            AdbConsole.startRecording(
                context = context,
                limitSec = if (state.preset < 0) REC_MANUAL_LIMIT_SEC else state.preset,
                quality = state.quality,
            )
        }
    }

    val base = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp)
        .padding(bottom = 24.dp)

    Column(base, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AdbSegmented(
            options = listOf("截屏", "录屏"),
            selected = state.mode,
            onSelect = { state.mode = it },
            icons = listOf(Icons.Rounded.CameraAlt, Icons.Rounded.Videocam),
        )
        if (state.mode == 0) {
            AdbShotSection(state = state, onShoot = shoot)
        } else {
            AdbRecordSection(
                state = state,
                recording = recording,
                nowMs = nowMs,
                onPreset = { state.preset = it },
                onQuality = { state.quality = it },
                onStart = startRecording,
                onStop = { AdbConsole.stopRecording() },
                onDismissNotice = { AdbConsole.dismissRecordingNotice() },
            )
        }
    }
}

/** 系统 screenrecord 单段最长 3 分钟，手动档按上限截断。 */
private const val REC_MANUAL_LIMIT_SEC = 180

@Composable
private fun AdbShotSection(state: AdbScreenUiState, onShoot: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .mobileCard(16.dp)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AdbIconSquare(
                Icons.Rounded.CameraAlt,
                MobileColors.AccentText,
                MobileColors.SoftAccent,
                size = 34.dp,
                radius = 10.dp,
                iconSize = 17.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("原画截屏", color = MobileColors.Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    "通过 ADB 抓取电视当前画面，直接拉回手机",
                    color = MobileColors.Muted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        AdbAccentButton(
            text = if (state.shooting) "截屏中…" else "截屏",
            onClick = onShoot,
            icon = Icons.Rounded.CameraAlt,
            enabled = !state.shooting,
            modifier = Modifier.fillMaxWidth(),
        )
        state.shotError.takeIf { it.isNotBlank() }?.let { AdbErrorNote(text = it) }
        state.lastShot?.let { saved ->
            // 截完立即在当前页面显示预览图，再给保存位置；预览放最前面避免被挤到屏幕外。
            if (saved.previewPath.isNotBlank()) AdbImagePreview(saved.previewPath)
            AdbSavedCard(
                saved = saved,
                subtitle = "已保存到 ${saved.displayPath} · ${AdbConsole.formatSize(saved.sizeBytes)}",
            )
        }
        Text(
            "点击「截屏」后由 ADB 生成原画 PNG 并直接拉回手机，保存到 Download/红果TV/截屏；电视端临时文件随即删除，不留残留。命名格式：截屏_日期_时间.png。",
            color = MobileColors.Muted,
            fontSize = 11.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun AdbRecordSection(
    state: AdbScreenUiState,
    recording: AdbConsole.RecordingState,
    nowMs: Long,
    onPreset: (Int) -> Unit,
    onQuality: (AdbConsole.RecQuality) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    val busyRecording = recording.active || recording.saving
    val elapsedSec = if (recording.active) {
        ((nowMs - recording.startedAtMs) / 1000L).coerceAtLeast(0L)
    } else 0L
    val limit = recording.limitSec.coerceAtLeast(1)
    val remainSec = (limit - elapsedSec).coerceAtLeast(0L)
    val progress = (elapsedSec.toFloat() / limit).coerceIn(0f, 1f)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (recording.active) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MobileColors.Cream)
                    .border(1.dp, MobileColors.Danger.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MobileColors.Danger),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        "录制中 ${formatLanCountdown(remainSec)}",
                        color = MobileColors.Danger,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(recording.quality, color = MobileColors.Muted, fontSize = 10.5.sp, maxLines = 1)
                }
                Spacer(Modifier.height(9.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Line),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(MobileColors.Danger),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "剩余 ${formatLanCountdown(remainSec)} · 到点自动结束并保存",
                    color = MobileColors.Muted,
                    fontSize = 10.5.sp,
                )
            }
        }

        Text("录制时长预设", color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                Triple(15, "15 秒", "片头高光"),
                Triple(30, "30 秒", "一段名场面"),
                Triple(60, "1 分钟", "整段高潮"),
                Triple(-1, "手动", "手动停止"),
            ).forEach { (value, label, sub) ->
                val active = state.preset == value
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) MobileColors.SoftAccent else MobileColors.Cream)
                        .border(1.dp, if (active) MobileColors.Accent else MobileColors.Line, RoundedCornerShape(12.dp))
                        .clickable(enabled = !busyRecording) { onPreset(value) }
                        .padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        label,
                        color = if (active) MobileColors.AccentText else MobileColors.Ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(sub, color = MobileColors.Muted, fontSize = 9.5.sp, maxLines = 1)
                }
            }
        }

        Text("分辨率与码率", color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdbConsole.RecQuality.entries.forEach { q ->
                val active = state.quality == q
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (active) MobileColors.SoftAccent else MobileColors.Card)
                        .border(1.dp, if (active) MobileColors.AccentBorder else MobileColors.Line, RoundedCornerShape(11.dp))
                        .clickable(enabled = !busyRecording) { onQuality(q) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        q.label,
                        color = if (active) MobileColors.AccentText else MobileColors.InkSoft,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }

        if (recording.active) {
            AdbAccentButton(
                text = "停止录制 · 剩余 ${formatLanCountdown(remainSec)}",
                onClick = onStop,
                icon = Icons.Rounded.Stop,
                danger = true,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            AdbAccentButton(
                text = if (recording.saving) "正在保存到手机…" else "开始录屏",
                onClick = onStart,
                icon = Icons.Rounded.Videocam,
                enabled = !recording.saving,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        recording.error.takeIf { it.isNotBlank() }?.let { message ->
            AdbErrorNote(text = message, actionText = "知道了", onAction = onDismissNotice)
        }
        recording.lastSaved?.takeIf { !recording.active && !recording.saving }?.let { saved ->
            AdbSavedCard(
                saved = saved,
                subtitle = "已保存到 ${saved.displayPath} · ${AdbConsole.formatSize(saved.sizeBytes)}",
            )
            if (saved.previewPath.isNotBlank()) AdbVideoPreview(saved.previewPath)
        }
        Text(
            "录制结束后自动拉回手机并清理电视端临时文件，保存到 Download/红果TV/录屏。命名格式：录屏_日期_时间_时长.mp4；电视系统录屏不支持内录声音，单段最长 3 分钟（手动档到上限会自动结束）。",
            color = MobileColors.Muted,
            fontSize = 11.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/** 页面内截图预览：直接读取本地缓存原图副本，无需跳转相册；按显示尺寸降采样避免大图解码失败。 */
@Composable
private fun AdbImagePreview(path: String) {
    // 同时取出原图分辨率，明确告诉用户保存的是电视原始分辨率无损 PNG，不是压缩缩略图。
    val loaded = remember(path) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return@runCatching null
            var sample = 1
            while (maxOf(w, h) / sample > 2560) sample *= 2
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return@runCatching null
            Triple(bmp, w, h)
        }.getOrNull()
    } ?: return
    val (bitmap, width, height) = loaded
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(16.dp)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("截屏预览", color = MobileColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("原图 ${width}×${height}", color = MobileColors.Muted, fontSize = 10.sp)
        }
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "截屏预览",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MobileColors.CanvasDeep),
        )
    }
}

/** 页面内录屏预览：静音循环播放本地副本，便于确认录到的画面正常。 */
@Composable
private fun AdbVideoPreview(path: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(16.dp)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("录屏预览", color = MobileColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        key(path) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black),
                factory = { ctx ->
                    android.widget.VideoView(ctx).apply {
                        setVideoPath(path)
                        setOnPreparedListener { mp ->
                            mp.isLooping = true
                            mp.setVolume(0f, 0f)
                            start()
                        }
                        setOnErrorListener { _, _, _ -> true }
                    }
                },
                onRelease = { view -> runCatching { view.stopPlayback() } },
            )
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// ADB 全局遥控：圆盘 + 电源/主页/返回/菜单 + 音量 −/静音/音量 +
// ──────────────────────────────────────────────────────────────────────────────

@Composable
internal fun AdbRemotePane(onBack: () -> Unit, onKey: (Int) -> Unit) {
    var lastLabel by remember { mutableStateOf("") }
    var lastCode by remember { mutableIntStateOf(-1) }
    var count by remember { mutableIntStateOf(0) }

    fun send(label: String, code: Int) {
        lastLabel = label
        lastCode = code
        count += 1
        onKey(code)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .mobileCard(20.dp)
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "ADB 全局遥控",
                    color = MobileColors.Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(MobileColors.Cream)
                        .border(1.dp, MobileColors.Line, CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, "返回概览", tint = MobileColors.InkSoft, modifier = Modifier.size(15.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            LanRemoteDial { code -> send(adbKeyLabel(code), code) }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                AdbRemoteKey("电源", Modifier.weight(1f)) { send("电源", KeyEvent.KEYCODE_POWER) }
                AdbRemoteKey("主页", Modifier.weight(1f)) { send("主页", KeyEvent.KEYCODE_HOME) }
                AdbRemoteKey("返回", Modifier.weight(1f)) { send("返回", KeyEvent.KEYCODE_BACK) }
                AdbRemoteKey("菜单", Modifier.weight(1f)) { send("菜单", KeyEvent.KEYCODE_MENU) }
            }
            Spacer(Modifier.height(7.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                AdbRemoteKey("音量 −", Modifier.weight(1f)) { send("音量 −", KeyEvent.KEYCODE_VOLUME_DOWN) }
                AdbRemoteKey("静音", Modifier.weight(1f)) { send("静音", KeyEvent.KEYCODE_MUTE) }
                AdbRemoteKey("音量 +", Modifier.weight(1f)) { send("音量 +", KeyEvent.KEYCODE_VOLUME_UP) }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.Cream)
                    .border(1.dp, MobileColors.Line, RoundedCornerShape(12.dp))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
            ) {
                Text(
                    if (count == 0) {
                        "尚未发送按键 · 点按上方按键即向电视注入全局按键"
                    } else {
                        "$lastLabel · input keyevent $lastCode · 已发送 $count 次"
                    },
                    color = MobileColors.Muted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AdbRemoteKey(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier
            .height(42.dp)
            .clip(shape)
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = MobileColors.Ink, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

private fun adbKeyLabel(keyCode: Int): String = when (keyCode) {
    KeyEvent.KEYCODE_DPAD_UP -> "方向键 上"
    KeyEvent.KEYCODE_DPAD_DOWN -> "方向键 下"
    KeyEvent.KEYCODE_DPAD_LEFT -> "方向键 左"
    KeyEvent.KEYCODE_DPAD_RIGHT -> "方向键 右"
    KeyEvent.KEYCODE_DPAD_CENTER -> "确定"
    else -> "按键 $keyCode"
}

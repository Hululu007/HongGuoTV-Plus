// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.util.Locale

/**
 * 手动 ADB 命令的高风险识别（纯 JVM，便于单测）。
 *
 * 预设命令中的停用/卸载已有二次确认，但用户在终端手输的命令会直接以 ADB 高权限执行。
 * 这里只做操作安全边界拦截：命中后要求再次确认，不阻止用户进入确认后执行，
 * 不影响只读查询与常规应用管理命令。
 */
object AdbCommandSafety {
    private val RULES: List<Pair<Regex, String>> = listOf(
        Regex("\\brm(?:\\s|$)") to "删除文件/目录",
        Regex("\\b(?:rmdir|unlink|shred|wipe|mkfs(?:\\.[a-z0-9]+)?|dd)(?:\\s|$)") to "擦除或覆盖存储",
        Regex(">\\s*/(?:dev|sys|proc|data|system|vendor|sdcard)\\b") to "覆盖系统或数据分区",
        Regex("\\bpm\\s+(?:clear|uninstall|disable|disable-user|hide|delete|revoke|reset)\\b") to "停用/卸载应用或清除应用数据",
        Regex("\\bcmd\\s+package\\s+(?:clear|uninstall|disable|delete|revoke)\\b") to "停用/卸载应用或清除应用数据",
        Regex("\\b(?:settings\\s+(?:put|delete)|setprop|mount|remount|chmod|chown)\\b") to "修改系统设置、分区挂载或权限",
        Regex("\\breboot\\s+(?:bootloader|recovery)\\b|\\bfastboot\\b") to "刷机或引导模式操作",
        Regex(":\\(\\)\\{") to "异常进程构造",
    )

    /**
     * 返回命中的风险类别；安全或未命中时返回 null。
     * 按 `;` `&` `|` 换行拆段逐段检查，避免 `echo ok; rm -rf /sdcard` 之类拼接绕过。
     */
    fun riskyReason(command: String): String? {
        val normalized = command.lowercase(Locale.ROOT)
        for (rawSegment in normalized.split(Regex("[;&|\n\r]"))) {
            val segment = rawSegment.trim().removePrefix("adb shell").trim()
            if (segment.isEmpty()) continue
            for ((regex, reason) in RULES) {
                if (regex.containsMatchIn(segment)) return reason
            }
        }
        return null
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import java.security.MessageDigest

/**
 * main.js 热更新通道。
 *
 * 源仓库：https://github.com/xycvip/HongGuoAPI
 *   index.json          清单（CI 生成，含密文/明文两道 sha256 + 语义化版本）
 *   output/main.br      脚本（HGJS 头 + AES-256-CBC 密文 + Brotli，解密解压后才是明文 JS）
 *
 * 下载链路与解密校验见 playback-js 的 JsScriptUpdater。
 * 线路实测（2026-11）：gh-proxy / ghfast / ghproxy.net / raw 均可达；
 * jsDelivr 虽可达，但 @main 分支快照会长期缓存旧版（实测停在 v1.0.7），
 * 因此只用于脚本字节下载的兜底，绝不参与清单竞速（见 [MANIFEST_ORDER]）。
 * api.github.com 匿名调用会 403（未认证限流 60 次/小时），只作最后兜底。
 */
enum class ScriptTransport {
    /** 前缀式代理：{proxy}https://raw.githubusercontent.com/... */
    PREFIX,
    /** 官方 raw 直连。 */
    DIRECT,
    /** jsDelivr 的 gh/user/repo@ref/path 形态。 */
    CDN_PATH,
    /** GitHub contents API，返回 base64 包装。 */
    GITHUB_API,
}

enum class ScriptChannel(
    val key: String,
    val label: String,
    val transport: ScriptTransport,
    private val prefix: String = "",
) {
    GH_PROXY("ghproxy", "gh-proxy", ScriptTransport.PREFIX, "https://gh-proxy.com/"),
    GHFAST("ghfast", "ghfast", ScriptTransport.PREFIX, "https://ghfast.top/"),
    GHMIRROR("ghproxy-net", "ghproxy.net", ScriptTransport.PREFIX, "https://ghproxy.net/"),
    RAW("raw", "GitHub", ScriptTransport.DIRECT),
    JSDELIVR("jsdelivr", "jsDelivr", ScriptTransport.CDN_PATH),
    API("api", "GitHub API", ScriptTransport.GITHUB_API);

    /** @param path 仓库内相对路径，如 `dist/index.json`。 */
    fun urlFor(path: String): String = when (transport) {
        ScriptTransport.PREFIX -> prefix + RAW_BASE + path
        ScriptTransport.DIRECT -> RAW_BASE + path
        ScriptTransport.CDN_PATH -> CDN_BASE + path
        ScriptTransport.GITHUB_API -> API_BASE + path + "?ref=" + REPO_REF
    }

    companion object {
        const val REPO_REF = "main"
        const val RAW_BASE = "https://raw.githubusercontent.com/xycvip/HongGuoAPI/$REPO_REF/"
        const val CDN_BASE = "https://cdn.jsdelivr.net/gh/xycvip/HongGuoAPI@$REPO_REF/"
        const val API_BASE = "https://api.github.com/repos/xycvip/HongGuoAPI/contents/"

        const val MANIFEST_PATH = "index.json"
        /** 兼容旧清单路径：新协议始终以清单里的 script.path 为准，此常量仅留作兜底。 */
        const val SCRIPT_PATH = "output/main.br"
        /** 正式版包名；新清单 packageName 是数组，两者都在数组内即放行。 */
        const val PACKAGE_NAME = "com.x.hongguotv"
        /** 测试版包名：新清单用 .beta，旧清单用 .bate，两者都兼容。 */
        const val LEGACY_PACKAGE_NAME = "com.x.hongguotv.beta"
        const val LEGACY_PACKAGE_NAME_OLD = "com.x.hongguotv.bate"

        /** 竞速顺序：国内可达性优先，API 放最后（匿名易 403）。 */
        val ORDER: List<ScriptChannel> =
            listOf(GH_PROXY, GHFAST, GHMIRROR, RAW, JSDELIVR, API)

        /**
         * 清单竞速专用线路：排除 JSDELIVR。
         * index.json 决定版本号与两道摘要，必须实时；jsDelivr 的 @main 分支快照
         * 会长期缓存旧版（实测稳定停在 v1.0.7），抢先返回会让 App 拿旧清单，
         * 表现为「已是最新」从而不再更新，甚至把脚本拉回旧版。
         * jsDelivr 仍留在 [ORDER] 里作为脚本字节下载的兜底，下载后有摘要校验兜底。
         */
        val MANIFEST_ORDER: List<ScriptChannel> =
            listOf(GH_PROXY, GHFAST, GHMIRROR, RAW, API)
    }
}

/**
 * index.json 的内容。任何字段不合规都视为不可信清单。
 *
 * 新协议（HongGuoAPI）：密文脚本 main.br，带 cipherSha256 / plainSha256 两道摘要；
 * 旧协议（RedGuoAPI）：明文脚本，只有 sha256。两者都可解析，由调用方按 [isEncrypted] 分流。
 */
data class ScriptManifest(
    val version: String,
    /** 下载字节数：新协议是密文大小，旧协议是明文大小。 */
    val size: Long,
    /** 明文脚本摘要（新协议 plainSha256，旧协议 sha256），用于本地版本比对。 */
    val sha256: String,
    /** 密文摘要，仅新协议有；为空表示旧协议明文脚本。 */
    val cipherSha256: String,
    val path: String,
    val builtAt: String,
    /** true=需解密解压（新协议）；false=明文脚本（旧协议）。 */
    val isEncrypted: Boolean,
) {
    companion object {
        /** 新协议 size 是密文（~185KB），旧协议是明文（~575KB），下限放宽到能容纳两者。 */
        const val MIN_SIZE = 64L * 1024
        const val MAX_SIZE = 2L * 1024 * 1024
        private val SHA256 = Regex("[0-9a-f]{64}")

        fun parse(raw: String): ScriptManifest {
            val root = JSONObject(raw)
            require(root.optInt("schema") == 1) { "清单格式不支持" }
            // 新协议 packageName 是数组，旧协议是字符串。
            val allowed = root.optJSONArray("packageName")?.let { arr ->
                (0 until arr.length()).any { arr.optString(it) in ACCEPTED_PACKAGES }
            } ?: (root.optString("packageName") in ACCEPTED_PACKAGES)
            require(allowed) { "清单与当前应用不匹配" }
            val script = root.optJSONObject("script") ?: throw IllegalArgumentException("清单缺少 script")
            val path = script.optString("path")
            val size = script.optLong("size")
            require(path.startsWith("dist/") || path.startsWith("output/")) { "脚本路径非法" }
            require(size in MIN_SIZE..MAX_SIZE) { "脚本长度异常（$size）" }
            val cipher = script.optString("cipherSha256").lowercase()
            val plain = script.optString("plainSha256").lowercase()
            val legacySha = script.optString("sha256").lowercase()
            val encrypted = cipher.isNotBlank() && plain.isNotBlank()
            val digest = if (encrypted) plain else legacySha
            require(SHA256.matches(digest)) { "摘要格式非法" }
            if (encrypted) require(SHA256.matches(cipher)) { "密文摘要格式非法" }
            return ScriptManifest(
                version = script.optString("version").ifBlank { "0.0.0" },
                size = size,
                sha256 = digest,
                cipherSha256 = cipher,
                path = path,
                builtAt = script.optString("builtAt"),
                isEncrypted = encrypted,
            )
        }

        private val ACCEPTED_PACKAGES = setOf(
            ScriptChannel.PACKAGE_NAME,
            ScriptChannel.LEGACY_PACKAGE_NAME,
            ScriptChannel.LEGACY_PACKAGE_NAME_OLD,
        )
    }
}

/** 脚本字节的 sha256 小写十六进制。热更新链路上所有比对都用它。 */
fun ByteArray.sha256Hex(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.IOException

data class StreamInfo(
    val url: String,
    val key: ByteArray?,
    val quality: String,
    val mimeType: String = "video/mp4",
    /** P-only OOIUa-compatible MP4/CENC validation. Default false keeps N behavior unchanged. */
    val requireOoiUaMp4Validation: Boolean = false,
    /** 脚本返回的 Referer；为空时读取器回退到内置兜底值。 */
    val referer: String? = null,
    /** 脚本返回的请求头（含 User-Agent）；为空时读取器用内置兜底值。 */
    val headers: Map<String, String> = emptyMap(),
    /** 脚本探活排序后的完整候选地址；正常播放只用 [url]，保留供后续档位/备份切换。 */
    val variants: List<StreamVariant> = emptyList(),
)

/** 单条候选播放地址：来自脚本的 variants 数组，key 为解密后的字节。 */
data class StreamVariant(
    val url: String,
    val key: ByteArray?,
    val referer: String?,
    val userAgent: String?,
    val quality: Int,
    val mediaBytes: Long = 0L,
    val expiresAt: Long = 0L,
)

class UnplayableVideoException(message: String): IOException(message)
class UnsupportedVideoFormatException(message: String): IOException(message)
class EmptyPlaybackResponseException(val detail: String? = null, internal val allCompatibilityModelsEmpty: Boolean = false): IOException("播放接口暂时返回空响应，请稍后重试")

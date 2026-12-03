// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/** Quality selection modes passed through StreamSource.maxQuality. */
object PlaybackQualityMode {
    const val AUTO_HIGH = -1
    const val AUTO_COMPAT = -2

    fun limit(mode: Int, portrait: Boolean?): Int = when (mode) {
        AUTO_HIGH -> 1080
        // Compatibility mode is codec-driven; portrait orientation no longer imposes a quality cap.
        AUTO_COMPAT -> Int.MAX_VALUE
        else -> mode
    }
}

/** One independently replaceable playback-address channel. */
interface StreamSource {
    val name: String
    /**
     * @param avoidUrl 播放中途失效的地址；非空时脚本会强制刷新签名缓存、换线重取，
     *                 并在候选排序中把该地址排到末位。正常播放传 null。
     */
    fun stream(id: String, maxQuality: Int, avoidUrl: String? = null): StreamInfo
}

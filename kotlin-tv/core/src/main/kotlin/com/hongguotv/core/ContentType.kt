// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

enum class ContentType(val storedValue: String, val label: String, val searchTab: Int?) {
    COMIC("comic","漫剧",19),
    SHORT("short","短剧",11),
    /** AI 剧有独立的榜单与分类页，但官网搜索口径与漫剧共用，因此不提供搜索入口。 */
    AI("ai","AI剧",null);

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.storedValue==value }
            // 脚本下发的榜单用数字口径：1=真人短剧、1004=漫剧（详见脚本 contentType 注释）。
            // 旧备份存的是 storedValue 字符串，这里兼容两种，避免榜单剧种全被回退成真人剧。
            ?: when (value) {
                "1", "1001" -> SHORT
                "1004", "4" -> COMIC
                "1003" -> AI
                else -> SHORT
            }
    }
}

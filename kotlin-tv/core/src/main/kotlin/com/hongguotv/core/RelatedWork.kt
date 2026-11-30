// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 账号预约（subscribe）用的待上线作品条目。
 *
 * 相关作品解析器已随详情页热更新迁移删除；模型保留给云账号的预约写入使用。
 */
data class RelatedWork(
    val series: Series,
    val season: String,
    val upcoming: Boolean,
    /** 预约记录 id（row.item_id）；取消预约时作为 item_id 提交，为空回退 series.id。 */
    val reservationId: String = "",
) {
    val label
        get() =
            listOf(season, if (upcoming) "待上线 · 预约" else "已上线")
                .filter { it.isNotBlank() }
                .joinToString(" · ")
}

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * QuickJS 任务并发档位（设置页显示为「任务并发」）。
 *
 * 控制同一时刻可借出的 runtime 数（即脚本任务并发上限）：
 *  - 保守：2 路并发，最稳。官方接口被风控、或某分类偶发空数据时用它可以排除并发因素。
 *  - 均衡：4 路并发，默认值，稳定与速度的折中。
 *  - 极致：8 路并发，首页/搜索/剧场同时拉数据最快，内存与竞态风险略高。
 */
enum class JsConcurrency(
    val key: String,
    val label: String,
    val hint: String,
    val permits: Int,
) {
    CONSERVATIVE("conservative", "保守", "2 路并发 · 最稳", 2),
    BALANCED("balanced", "均衡", "4 路并发 · 默认", 4),
    EXTREME("extreme", "极致", "8 路并发 · 最快", 8);

    companion object {
        fun of(key: String?): JsConcurrency = entries.firstOrNull { it.key == key } ?: BALANCED
    }
}

/**
 * 全局任务并发配置。设置页改完立即生效：JsRuntimeThreads 每次借 runtime 前都读这里，
 * 通过动态闸门调整许可数，不需要重建 runtime（重建会触发 quickjs-kt 的 native 竞态）。
 */
object JsConcurrencySettings {
    @Volatile
    private var current: JsConcurrency = JsConcurrency.BALANCED

    /** 始终返回用户设置档位：已取消冷启动临时提档，不再有内存态覆盖。 */
    fun get(): JsConcurrency = current

    fun set(key: String?) {
        current = JsConcurrency.of(key)
    }
}

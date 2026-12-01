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

    /**
     * 内存态临时档位覆盖：仅用于「启动播放推荐」的冷启动密集期临时放开到 8 路。
     * 不写 prefs、不改变 [current]（用户设置），[get] 优先返回它。
     * JsRuntimeThreads 每次借 runtime 前读 [get]，档位 key 一变动态闸门自动调整许可数，
     * 因此提档/恢复都无需重建 runtime。null 表示无覆盖。
     */
    @Volatile
    private var temporaryOverride: JsConcurrency? = null

    fun get(): JsConcurrency = temporaryOverride ?: current

    fun set(key: String?) {
        current = JsConcurrency.of(key)
    }

    /** 临时提到指定档位（如冷启动 8 路）。不写 prefs，恢复见 [clearTemporary]。 */
    fun setTemporary(level: JsConcurrency) {
        temporaryOverride = level
    }

    /** 清除临时档位，回到用户设置。幂等。 */
    fun clearTemporary() {
        temporaryOverride = null
    }
}

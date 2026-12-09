// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * QuickJS 任务并发档位（设置页显示为「任务并发」）。
 *
 * 控制同一时刻可借出的 runtime 数（即脚本任务并发上限）：
 *  - 保守：2 路并发，最稳。官方接口被风控、或某分类偶发空数据时用它可以排除并发因素。
 *  - 均衡：4 路并发，默认值，稳定与速度的折中。
 *  - 进阶：6 路并发，前台页面与后台预取可同时进场，比均衡更快；线程余量仍有 4 个。
 *  - 极致：8 路并发，首页/搜索/剧场同时拉数据最快，内存与竞态风险略高。
 *
 * 上界受 runtime 池限制：[permits] 超过池内 runtime 数（8）时，多出来的许可拿不到实例，
 * 实际并发会被硬钳在池大小，因此 8 是有效上限。
 */
enum class JsConcurrency(
    val key: String,
    val label: String,
    val hint: String,
    val permits: Int,
) {
    CONSERVATIVE("conservative", "保守", "2 路并发 · 最稳", 2),
    BALANCED("balanced", "均衡", "4 路并发 · 默认", 4),
    ADVANCED("advanced", "进阶", "6 路并发 · 高速", 6),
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
     * 交互预留的**开启请求**：进入「推荐放映」时置 true，退出时置 false。
     *
     * 这只表达「想预留」，真正生效还要看档位（见 [interactiveReserve]）：
     * 保守档只有 2 路，预留 1 个等于把后台从 2 路砍到 1 路，预热吞吐腰斩，
     * 而交互最多只等一个后台任务跑完——不划算，所以 2 路并发不预留。
     */
    @Volatile
    private var reserveRequested: Boolean = false

    /** 始终返回用户设置档位：已取消冷启动临时提档，不再有内存态覆盖。 */
    fun get(): JsConcurrency = current

    fun set(key: String?) {
        current = JsConcurrency.of(key)
    }

    /**
     * 当前**生效**的预留许可数。
     *
     * 语义是「后台任务最多用到 permits − reserve 个」，交互任务仍可用满全部许可——
     * 预留位只对后台关闭，不会因为没交互就锁死。0 表示不预留（首页/搜索、或保守档）。
     * 每次读数时按当前档位重算，因此播放中改档位也能立刻切换（不必重进播放器）。
     */
    fun interactiveReserve(): Int =
        if (reserveRequested && current.permits >= MIN_PERMITS_FOR_RESERVE) 1 else 0

    /** 开关预留请求；是否真正预留由 [interactiveReserve] 按档位裁决。 */
    fun setInteractiveReserve(active: Boolean) {
        reserveRequested = active
    }

    /**
     * 预留的准入门槛：许可 ≥ 3 才预留。
     *
     * 2 路档预留 1 个会让后台只剩 1 路（等于把并发降成 1），而交互等待只从
     * 「排在 1 个后台任务后面」变成「零等待」——收益远小于后台吞吐的损失。
     */
    private const val MIN_PERMITS_FOR_RESERVE = 3
}

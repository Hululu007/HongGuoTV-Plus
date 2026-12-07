// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * 脚本调用的优先级标记，挂在协程上下文上，由 [JsScriptRunner.call] 读取后传给闸门。
 *
 * 为什么用上下文而不是加参数：`JsScriptRunner.call` 的调用点有几十处（内容、账号、
 * 播放、探测），逐个加 `interactive: Boolean` 会污染所有门面函数的签名，而真正需要
 * 标记的只有「取流」一条路径。上下文元素可以由调用方就地包一层
 * `withContext(JsPriority.INTERACTIVE) { ... }`，其余调用点一行都不用改，默认即后台。
 */
class JsPriority private constructor(
    /** true = 交互（播放取流），可占闸门的预留位；false = 后台（预热、翻页、补分集）。 */
    val interactive: Boolean,
) : AbstractCoroutineContextElement(Key) {

    companion object Key : CoroutineContext.Key<JsPriority> {

        val INTERACTIVE = JsPriority(true)
        val BACKGROUND = JsPriority(false)

        /** 当前上下文是否要求交互优先级；没有标记一律按后台处理。 */
        fun isInteractive(context: CoroutineContext): Boolean = context[this]?.interactive == true
    }
}

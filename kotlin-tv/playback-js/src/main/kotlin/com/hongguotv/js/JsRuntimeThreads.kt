// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * QuickJS 专用线程池。
 *
 * 为什么要自建线程：Android 主线程与 [kotlinx.coroutines.Dispatchers.Default] 的线程栈默认
 * 只有 1MB（32 位进程更紧），而 [com.dokar.quickjs.QuickJs.maxStackSize] 设成了 4MB。
 * QuickJS 的栈溢出检查按「当前 SP − maxStackSize」算边界，边界落在真实栈底之下时检查永远
 * 不触发，稍深的调用链会直接越过线程栈 → SIGSEGV（崩溃点落在 JS_CallInternal /
 * js_async_function_resume），而不是抛出可捕获的异常。
 *
 * 这里给每个线程显式申请 8MB 栈，让 4MB 的 maxStackSize 真正生效：超限变成可捕获异常。
 */
internal object JsRuntimeThreads {
    /**
     * QuickJS runtime 的全局串行锁。
     *
     * 为什么必须串行而不是并发：quickjs-kt 1.0.18 的 native 层把 jclass 全局引用
     * （_cls_unit / _cls_ubyte_array 等）和 JavaVM 缓存放在**进程级 static 变量**里，
     * 且全程无锁。每次 QuickJs.create → initGlobals 会先 DeleteGlobalRef 旧引用再
     * NewGlobalRef 新的；close → clear_jni_refs_cache / clear_java_vm_cache 又会删同一批。
     * 两个 runtime 同时创建、或「一个创建另一个销毁」交错时，会对同一引用槽 ABA，
     * ART 直接 SIGABRT: "attempt to remove stale Global ... (should be ...)"。
     * 这是 native 崩溃，Kotlin 的 try/catch 和 runCatching 都挡不住。
     *
     * 库内虽有 jsMutex/interruptMutex，但都是**实例级**，保护不了进程级 static。
     * 唯一可靠规避：把每个 runtime 从 create 到 close 的全生命周期串行化。
     * 代价是脚本调用失去并发（冷启动首页/探针/榜单需排队），换取稳定性。
     *
     * 锁的持有者必须是 [dispatcher] 上的协程：create/close 都要在同一线程上下文，
     * 且 Mutex 的挂起不阻塞线程池里其他线程。
     */
    val runtimeGate = Mutex()

    /**
     * 线程池大小。大于 1 即可：同一时刻只有一个 runtime 在跑（受 [runtimeGate] 保护），
     * 其余线程用于 QuickJs 内部往 dispatcher 派发的任务，避免自我阻塞。
     */
    private const val THREAD_COUNT = 6
    private const val STACK_SIZE = 8L * 1024 * 1024
    private const val KEEP_ALIVE_SECONDS = 30L

    private val sequence = AtomicInteger(0)

    private val executor = ThreadPoolExecutor(
        THREAD_COUNT,
        THREAD_COUNT,
        KEEP_ALIVE_SECONDS,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
    ) { runnable ->
        Thread(null, runnable, "hongguo-js-${sequence.incrementAndGet()}", STACK_SIZE).apply {
            isDaemon = true
        }
    }.apply { allowCoreThreadTimeOut(true) }

    val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()
}

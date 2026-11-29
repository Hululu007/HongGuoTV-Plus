// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
     * QuickJS runtime 初始化锁——只在**预热常驻池**时加锁，不覆盖脚本调用。
     *
     * 为什么 create 必须串行：quickjs-kt 1.0.18 的 native 层把 jclass 全局引用
     * （_cls_unit / _cls_ubyte_array 等）和 JavaVM 缓存放在**进程级 static 变量**里，
     * 且全程无锁。每次 QuickJs.create → initGlobals 会先 DeleteGlobalRef 旧引用再
     * NewGlobalRef 新的；close → clear_jni_refs_cache / clear_java_vm_cache 又会删同一批。
     * 两个 runtime 同时创建、或「一个创建另一个销毁」交错时，会对同一引用槽 ABA，
     * ART 直接 SIGABRT: "attempt to remove stale Global ... (should be ...)"。
     * 这是 native 崩溃，Kotlin 的 try/catch 和 runCatching 都挡不住。
     *
     * 稳定与并发如何兼得：create 全部集中在池预热阶段、在这把锁下串行完成；
     * 预热结束后进程级 static 槽不再变化，运行期只从池借还 runtime、不再 create/close，
     * evaluate 阶段对这些槽只读，于是 [POOL_SIZE] 个 runtime 可以真正并发执行脚本。
     * 库内 jsMutex/interruptMutex 是实例级的，正好保护每个借出的 runtime。
     *
     * 锁的持有者必须是 [dispatcher] 上的协程：create 要在同一线程上下文，
     * 且 Mutex 的挂起不阻塞线程池里其他线程。
     */
    val runtimeGate = Mutex()

    /**
     * 常驻 runtime 池大小 = 脚本并发上限。
     *
     * 取 4 而不是拉满 [THREAD_COUNT]：一个脚本调用在 evaluate 里 await 时，QuickJs 会往
     * dispatcher 派发微任务/promise 回调，需要空闲线程接手；4 个并发 + 2 个余量最稳，
     * 也避免一次性常驻过多 runtime 抬高内存（每个 runtime 上限 96MB，实际常驻远小于此）。
     */
    const val POOL_SIZE = 4

    /**
     * 线程池大小：需大于 [POOL_SIZE]，给 QuickJs 内部派发的任务留余量，避免自我阻塞。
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

    // ---------------------------------------------------------------- 常驻 runtime 池

    /** 单 runtime 内存上限，与 JsScriptRunner 保持一致（32 位进程地址空间紧张）。 */
    private const val MEMORY_LIMIT = 96L * 1024 * 1024

    /**
     * 空闲 runtime 队列。借出 = receive，归还 = send；满/空时协程挂起，不阻塞线程。
     * 池内 runtime 全程不 close（进程生命周期常驻），因此 instance_count 永远 > 0，
     * native 的 clear_jni_refs_cache 从不触发，static 槽在预热后完全冻结。
     */
    private val pool = Channel<QuickJs>(POOL_SIZE)

    /** 进程内所有 QuickJs.create 只发生在 ensurePool 里、且在此锁与 runtimeGate 下串行。 */
    private val initGate = Mutex()
    @Volatile private var poolReady = false

    /**
     * 预热池：一次性串行创建 [POOL_SIZE] 个 runtime。
     *
     * 双重锁：runtimeGate 防止与任何其它 create 路径（如旧的 canCompile）交错；
     * initGate + poolReady 保证只预热一次。全部 create 完成后 static 槽稳定，
     * 之后脚本调用、编译校验都只从池借还，运行期零 create/close。
     */
    suspend fun ensurePool() {
        if (poolReady) return
        initGate.withLock {
            if (poolReady) return
            withContext(dispatcher) {
                runtimeGate.withLock {
                    repeat(POOL_SIZE) {
                        val js = QuickJs.create(dispatcher)
                        js.memoryLimit = MEMORY_LIMIT
                        js.maxStackSize = 4L * 1024 * 1024
                        pool.send(js)
                    }
                }
            }
            poolReady = true
            JsRuntimeDiagnostics.event("JS_POOL_READY", mapOf("size" to POOL_SIZE))
        }
    }

    /** 借一个 runtime；借用者对它有独占使用权，用完必须 [recycle]。 */
    suspend fun borrow(): QuickJs {
        ensurePool()
        return pool.receive()
    }

    /** 归还 runtime。超时/异常同样归还——官方支持中断后复用，下次借出会重建 globalThis。 */
    fun recycle(js: QuickJs) {
        pool.trySend(js)
    }
}

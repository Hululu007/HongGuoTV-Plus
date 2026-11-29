// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import com.dokar.quickjs.QuickJs
import com.hongguotv.core.JsConcurrency
import com.hongguotv.core.JsConcurrencySettings
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import kotlin.coroutines.resume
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
     * evaluate 阶段对这些槽只读，于是 [MAX_POOL_SIZE] 个 runtime 可以真正并发执行脚本。
     * 库内 jsMutex/interruptMutex 是实例级的，正好保护每个借出的 runtime。
     *
     * 锁的持有者必须是 [dispatcher] 上的协程：create 要在同一线程上下文，
     * 且 Mutex 的挂起不阻塞线程池里其他线程。
     */
    val runtimeGate = Mutex()

    /**
     * 常驻 runtime 池大小 = 支持的**最大**并发（对应「极致」档）。
     *
     * 池按最大档一次预热到位，运行期不再 create/close（native static 槽冻结）。实际并发
     * 由 [gate] 动态闸门按 [JsConcurrencySettings] 的档位限制，因此改档位无需重建 runtime。
     * 取 8 且不更高：一个脚本调用在 evaluate 里 await 时，QuickJs 会往 dispatcher 派发
     * 微任务/promise 回调，需要空闲线程接手；8 个并发 + 2 个余量，避免常驻过多 runtime
     * 抬高内存（每个 runtime 上限 96MB，实际常驻远小于此）。
     */
    private const val MAX_POOL_SIZE = 8

    /**
     * 线程池大小：需大于 [MAX_POOL_SIZE]，给 QuickJs 内部派发的任务留余量，避免自我阻塞。
     */
    private const val THREAD_COUNT = 10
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
    private val pool = Channel<QuickJs>(MAX_POOL_SIZE)

    /**
     * 动态并发闸门：许可上限 = 当前档位的 [JsConcurrency.permits]，运行期可调。
     * 借 runtime 前先 acquire 一个许可，归还时 release。降档时把上限调小，已借出的调用
     * 不受影响（归还时 release 会按新上限收敛），新调用排队等待。
     */
    private val gate = DynamicGate(JsConcurrencySettings.get().permits)

    /** 进程内所有 QuickJs.create 只发生在 ensurePool 里、且在此锁与 runtimeGate 下串行。 */
    private val initGate = Mutex()
    @Volatile private var poolReady = false

    /** 当前生效的并发档位 key，仅在变化时同步给闸门并打日志。 */
    @Volatile private var appliedConcurrencyKey: String? = null

    /**
     * 把设置页的档位同步到闸门。每次借 runtime 前调用，因此设置页改档后下一次调用即生效，
     * 无需重建 runtime 或重启 App。
     */
    private fun applyConcurrency() {
        val desired = JsConcurrencySettings.get()
        if (desired.key == appliedConcurrencyKey) return
        appliedConcurrencyKey = desired.key
        gate.setPermits(desired.permits)
        JsRuntimeDiagnostics.event(
            "JS_CONCURRENCY_APPLIED",
            mapOf("level" to desired.key, "permits" to desired.permits),
        )
    }

    /**
     * 许可上限可变的挂起式闸门，语义等同 [kotlinx.coroutines.sync.Semaphore]，但 permits
     * 可在运行期增减。挂起等待而非阻塞线程（线程池要留给 QuickJs 的微任务回调）。
     */
    internal class DynamicGate(initial: Int) {
        private val lock = Any()
        private var permits = initial.coerceAtLeast(1)
        private var inUse = 0
        private val waiters = ArrayDeque<CancellableContinuation<Unit>>()

        /**
         * 申请许可；满额时挂起排队。必须用可取消原语：脚本调用有 withTimeout，
         * 等待期间被取消若只是留下一个永不消费的 CompletableDeferred，后续 drain
         * 会把这个「僵尸 waiter」算作已授权（inUse++）却无人 release，许可逐步泄漏，
         * 最终 inUse 永久占满导致闸门死锁。suspendCancellableCoroutine 在取消时回调
         * 里把 cont 摘出队列，避免幽灵授权。
         */
        suspend fun acquire() = suspendCancellableCoroutine<Unit> { cont ->
            val granted = synchronized(lock) {
                if (inUse < permits && waiters.isEmpty()) {
                    inUse++
                    true
                } else {
                    waiters.addLast(cont)
                    false
                }
            }
            if (granted) cont.resume(Unit)
            cont.invokeOnCancellation {
                // 取消可能发生在入队后：从队列摘除自己；若已被 drain 授权(resume)则不在队列中，
                // 这种情况下 release 责任在调用方的 finally，这里不能重复扣减。
                synchronized(lock) { waiters.remove(cont) }
            }
        }

        fun release() {
            synchronized(lock) {
                // 先冲减持有数；降档后 inUse 可能短暂超过 permits，这里逐次收敛。
                // 再统一放行等待者：仅当 inUse < permits（放行后不超上限）时唤醒。
                inUse = (inUse - 1).coerceAtLeast(0)
                drainWaitersLocked()
            }
        }

        fun setPermits(value: Int) {
            synchronized(lock) {
                permits = value.coerceAtLeast(1)
                drainWaitersLocked()
            }
        }

        /** 许可变宽时唤醒等待者，直到用满许可或无人等待。 */
        private fun drainWaitersLocked() {
            while (inUse < permits && waiters.isNotEmpty()) {
                inUse++
                waiters.pollFirst().resume(Unit)
            }
        }
    }

    /**
     * 预热池：一次性串行创建 [MAX_POOL_SIZE] 个 runtime。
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
                    repeat(MAX_POOL_SIZE) {
                        val js = QuickJs.create(dispatcher)
                        js.memoryLimit = MEMORY_LIMIT
                        js.maxStackSize = 4L * 1024 * 1024
                        pool.send(js)
                    }
                }
            }
            poolReady = true
            applyConcurrency()
            JsRuntimeDiagnostics.event("JS_POOL_READY", mapOf("size" to MAX_POOL_SIZE))
        }
    }

    /** 借一个 runtime；借用者对它有独占使用权，用完必须 [recycle]。 */
    suspend fun borrow(): QuickJs {
        ensurePool()
        applyConcurrency()
        gate.acquire()
        return pool.receive()
    }

    /** 归还 runtime。超时/异常同样归还——官方支持中断后复用，下次借出会重建 globalThis。 */
    fun recycle(js: QuickJs) {
        pool.trySend(js)
        gate.release()
    }
}

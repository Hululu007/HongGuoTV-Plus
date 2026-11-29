package com.hongguotv.js

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证并发闸门 DynamicGate 的许可上限、挂起等待、运行中升降档收敛行为。
 * 这是「任务并发」档位切换即时生效且不破坏 runtime 常驻池的核心保证。
 */
class DynamicGateTest {

    /** 所有计数读写共用一把锁，避免测试自身的统计竞态。 */
    private class Counter {
        val lock = Any()
        var current = 0
        var max = 0

        fun enter(): Int = synchronized(lock) {
            current++
            if (current > max) max = current
            current
        }

        fun leave() = synchronized(lock) { current-- }

        fun maxValue(): Int = synchronized(lock) { max }
    }

    @Test
    fun respectsInitialPermitLimit() = runBlocking {
        val gate = JsRuntimeThreads.DynamicGate(2)
        val counter = Counter()
        val jobs = (1..6).map {
            async(Dispatchers.Default) {
                gate.acquire()
                counter.enter()
                delay(30)
                counter.leave()
                gate.release()
            }
        }
        jobs.awaitAll()
        assertEquals("并发数不应超过初始许可 2", 2, counter.maxValue())
    }

    @Test
    fun raisePermitsAllowsMoreConcurrency() = runBlocking {
        val gate = JsRuntimeThreads.DynamicGate(1)
        gate.setPermits(4)
        val counter = Counter()
        val jobs = (1..6).map {
            async(Dispatchers.Default) {
                gate.acquire()
                counter.enter()
                delay(30)
                counter.leave()
                gate.release()
            }
        }
        jobs.awaitAll()
        assertEquals("升档后并发上限应为 4", 4, counter.maxValue())
    }

    @Test
    fun lowerPermitsConvergesAfterInFlightRelease() = runBlocking {
        val gate = JsRuntimeThreads.DynamicGate(4)
        repeat(4) { gate.acquire() } // 占满 4 个许可
        gate.setPermits(1)
        var waiterAcquired = false
        val waiter = async(Dispatchers.Default) {
            gate.acquire()
            waiterAcquired = true
            gate.release()
        }
        delay(50)
        assertTrue("超额持有时等待者不得被放行", !waiterAcquired)

        repeat(3) { gate.release() } // 仍剩 1 个在途
        delay(50)
        assertTrue("仍超额时等待者不得被放行", !waiterAcquired)

        gate.release() // inUse 归零，放行等待者
        withTimeout(1000) { waiter.await() }
        assertTrue("收敛到新上限后等待者应被放行", waiterAcquired)
    }

    @Test
    fun waitersAreServedInOrder() = runBlocking {
        // 单线程 dispatcher：保证 1/2/3 按顺序入队，否则 Dispatchers.Default 的多线程
        // 启动顺序不确定，测试会把「入队 FIFO」误判成乱序（实际放行是 FIFO 的）。
        val single = Dispatchers.Default.limitedParallelism(1)
        val gate = JsRuntimeThreads.DynamicGate(1)
        gate.acquire() // 占住唯一许可
        val order = mutableListOf<Int>()
        val waiters = (1..3).map { i ->
            async(single) {
                gate.acquire()
                synchronized(order) { order.add(i) }
                gate.release()
            }
        }
        delay(100)
        repeat(3) {
            gate.release()
            delay(100)
        }
        waiters.awaitAll()
        assertEquals("等待者应按 FIFO 放行", listOf(1, 2, 3), order)
    }

    @Test
    fun cancelledWaiterDoesNotLeakPermit() = runBlocking {
        // 回归：脚本超时会取消等待中的 acquire。若取消的 waiter 残留队列，drain 会把它
        // 算作已授权(inUse++) 却无人 release，许可能力永久下降，最终闸门死锁。
        val single = Dispatchers.Default.limitedParallelism(1)
        val gate = JsRuntimeThreads.DynamicGate(1)
        gate.acquire() // 占住唯一许可
        val cancelled = async(single) { gate.acquire() }
        delay(100)
        cancelled.cancelAndJoin() // 等待期间取消，应从队列摘除

        gate.release() // 归还占住的许可
        var acquired = false
        val probe = async(single) {
            withTimeout(500) {
                gate.acquire()
                acquired = true
                gate.release()
            }
        }
        probe.await()
        assertTrue("取消的 waiter 不得泄漏许可导致后续永久挂起", acquired)
    }
}

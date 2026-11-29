package com.hongguotv.js

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
        val gate = JsRuntimeThreads.DynamicGate(1)
        gate.acquire() // 占住唯一许可
        val order = mutableListOf<Int>()
        val waiters = (1..3).map { i ->
            async(Dispatchers.Default) {
                gate.acquire()
                synchronized(order) { order.add(i) }
                gate.release()
            }
        }
        delay(50)
        repeat(3) {
            gate.release()
            delay(50)
        }
        waiters.awaitAll()
        assertEquals("等待者应按 FIFO 放行", listOf(1, 2, 3), order)
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import android.content.Context
import com.hongguotv.core.ScriptChannel
import com.hongguotv.core.ScriptTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 设备身份轮换：从远端 device_pool.json（云端设备身份池）随机抽一台未用过的，
 * 写入 KV 的 [JsEngineHost.DEVICE_IDENTITY_KEY]，让下次新建 runtime 时
 * injectDeviceIdentity() 命中缓存、跳过 device_register。
 *
 * 拉取复用热更新的 6 条线路竞速（[ScriptChannel.ORDER] + urlFor），
 * 与 main.js 走同一套镜像，不新增任何硬编码域名。
 */
object DeviceRotation {
    const val POOL_PATH = "device_pool.json"
    private const val PREFS = "device-rotation"
    private const val KEY_USED = "used_iids"
    private const val KEY_LAST = "last_iid"
    private const val FETCH_TIMEOUT_MS = 12_000L
    private const val MAX_CHARS = 256_000
    private val ID_RE = Regex("\\d{10,24}")

    data class Identity(val iid: String, val deviceId: String)
    data class RotationResult(val identity: Identity?, val message: String)

    /** 抽一台未用过的身份写入；全部用过则清空记录重开一轮。 */
    suspend fun rotate(context: Context, http: OkHttpClient): RotationResult {
        val pool = fetchPool(http)
        if (pool.isEmpty()) return RotationResult(null, "设备池拉取失败，请检查网络后重试")

        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val used = HashSet(prefs.getStringSet(KEY_USED, emptySet()) ?: emptySet())
        var candidates = pool.filter { it.iid !in used }
        var recycled = false
        if (candidates.isEmpty()) {
            candidates = pool
            used.clear()
            recycled = true
        }
        val picked = candidates.random()

        // 写入必须是合法 JS 对象字面量：injectDeviceIdentity 直接拼进
        // `globalThis.__hongguoCachedDevice = $cached;`。 Ot() 只需 iid + device_id
        // 两个 10~24 位数字串即命中缓存，cdid 由 JS 侧自动生成。
        HongguoJsStore.applyDeviceIdentity(app, picked.iid, picked.deviceId)

        used.add(picked.iid)
        prefs.edit().putStringSet(KEY_USED, used).putString(KEY_LAST, picked.iid).commit()

        val msg = if (recycled) {
            "身份已用完一轮，重新开始轮换"
        } else {
            "已切换身份（已用 ${used.size} 台）"
        }
        return RotationResult(picked, msg)
    }

    fun clearUsed(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_USED).remove(KEY_LAST).apply()
    }

    fun usedCount(context: Context): Int =
        (context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_USED, emptySet()) ?: emptySet()).size

    fun lastIdentity(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST, null)

    // ------------------------------------------------------------ 网络（6 线路竞速）

    private suspend fun fetchPool(http: OkHttpClient): List<Identity> = coroutineScope {
        val tasks = ScriptChannel.ORDER.map { channel -> suspend { fetchFrom(http, channel) } }
        raceFirst(tasks) ?: emptyList()
    }

    private fun fetchFrom(http: OkHttpClient, channel: ScriptChannel): List<Identity> {
        val request = Request.Builder()
            .url(channel.urlFor(POOL_PATH))
            .header("Accept", "application/json, text/plain, */*")
            .header("Cache-Control", "no-cache")
            .build()
        val client = http.newBuilder()
            .callTimeout(FETCH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            var body = response.body?.string().orEmpty()
            if (body.isBlank()) throw IOException("空响应")
            if (body.length > MAX_CHARS) throw IOException("响应过大")
            // GitHub contents API 把内容包在 base64 里；其余线路是原文。
            if (channel.transport == ScriptTransport.GITHUB_API) {
                val encoded = JSONObject(body).optString("content")
                if (encoded.isBlank()) throw IOException("接口未返回内容")
                body = String(
                    android.util.Base64.decode(encoded, android.util.Base64.DEFAULT),
                    Charsets.UTF_8,
                )
            }
            return parsePool(JSONArray(body))
        }
    }

    private fun parsePool(arr: JSONArray): List<Identity> {
        val out = ArrayList<Identity>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val iid = o.optString("iid")
            val did = o.optString("device_id")
            if (iid.matches(ID_RE) && did.matches(ID_RE)) out.add(Identity(iid, did))
        }
        if (out.isEmpty()) throw IOException("设备池为空或格式错误")
        return out
    }

    /** 与 JsScriptUpdater 同款：6 线路并发，取第一个成功者，其余取消。 */
    private suspend fun <T : Any> raceFirst(tasks: List<suspend () -> T>): T? = coroutineScope {
        val results = Channel<Result<T>>(tasks.size)
        val jobs = tasks.map { task ->
            launch(Dispatchers.IO) { results.trySend(runCatching { task() }) }
        }
        try {
            repeat(tasks.size) {
                val result = results.receive()
                if (result.isSuccess) {
                    jobs.forEach { it.cancel() }
                    return@coroutineScope result.getOrNull()
                }
            }
            null
        } finally {
            jobs.forEach { it.cancel() }
            results.close()
        }
    }
}

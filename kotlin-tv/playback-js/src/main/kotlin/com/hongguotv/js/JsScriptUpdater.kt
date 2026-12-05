// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import android.content.Context
import android.util.Base64
import com.hongguotv.core.ScriptChannel
import com.hongguotv.core.ScriptManifest
import com.hongguotv.core.ScriptTransport
import com.hongguotv.core.sha256Hex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.brotli.dec.BrotliInputStream
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 一次检查的结果。失败不会影响当前运行中的脚本。 */
sealed class ScriptUpdateOutcome {
    /** 距上次检查太近，本次跳过。 */
    data object Skipped : ScriptUpdateOutcome()

    /** 远端与本地一致，无需下载。 */
    data object UpToDate : ScriptUpdateOutcome()

    /** 新脚本已通过四道校验并落盘，调用方可以立即切换。 */
    data class Installed(
        val version: String,
        val channel: String,
        val size: Long,
    ) : ScriptUpdateOutcome()

    data class Failed(val message: String) : ScriptUpdateOutcome()
}

/**
 * main.js 热更新器。
 *
 * 流程：六条线路并发竞速取清单 → 摘要 + 版本号比对 → 下载（同样竞速）→ 校验 → 原子落盘。
 *
 * 新协议（HongGuoAPI，密文 main.br）校验收尾：
 *  1. 密文长度 + cipherSha256（挡住错误页与损坏）；
 *  2. HGJS 头 + 格式版本校验；
 *  3. AES-256-CBC 解密（key=SHA256(pin)，iv 取自文件头）→ Brotli 解压得明文 JS；
 *  4. 明文 plainSha256 校验（确认解密正确、内容身份）；
 *  5. 明文必须能被 QuickJS 编译（挡住「字节对但语法坏」的发布事故）。
 * 旧协议（明文 .js）沿用：长度 + 首尾特征 + sha256 + 可编译。
 *
 * 任何一步不过都直接放弃本次更新，运行中的脚本保持不变。
 * 校验通过后新脚本（明文）立刻落盘，是否马上切换由调用方决定（见 AppViewModel）。
 */
class JsScriptUpdater(
    private val context: Context,
    private val http: OkHttpClient,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val running = AtomicBoolean(false)

    /** @param force 忽略检查间隔（手动触发时用）。 */
    suspend fun check(force: Boolean = false): ScriptUpdateOutcome = withContext(Dispatchers.IO) {
        if (!running.compareAndSet(false, true)) return@withContext ScriptUpdateOutcome.Skipped
        try {
            performCheck(force)
        } finally {
            running.set(false)
        }
    }

    private suspend fun performCheck(force: Boolean): ScriptUpdateOutcome {
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_CHECKED_AT, 0L) < MIN_INTERVAL_MS) {
            return ScriptUpdateOutcome.Skipped
        }
        prefs.edit().putLong(KEY_CHECKED_AT, now).apply()

        val (manifest, source) = try {
            fetchManifest()
        } catch (error: Throwable) {
            return fail(error)
        }

        // 更新判断 = 摘要 或 版本号任一变化都要更新。
        // 原来只比摘要：若 CI 只 bump 了 version（内容字节恰好没变，如重新打包时间戳未进明文），
        // 摘要一致就被判「已是最新」，界面版本号永远停在旧值。现在把版本号一起纳入。
        val installed = runCatching { HongguoJsStore.get(context, http) }.getOrNull()
        val currentDigest = installed?.contentDigest
        val currentVersion = installed?.version
        val sameDigest = currentDigest != null && currentDigest.equals(manifest.sha256, ignoreCase = true)
        // 版本号归一化：去掉首尾空白、统一大小写、去掉可选的 v 前缀，避免 v1.0.17 / 1.0.17 误判为不同。
        val remoteVersion = normalizeVersion(manifest.version)
        val localVersion = currentVersion?.let(::normalizeVersion).orEmpty()
        // 老清单 / 老脚本没有版本号（回退到构建时间）时两者为空，此时只看摘要，保持旧行为。
        val sameVersion = remoteVersion.isEmpty() || localVersion.isEmpty() || remoteVersion == localVersion
        if (sameDigest && sameVersion) {
            prefs.edit().putString(KEY_ERROR, "").apply()
            return ScriptUpdateOutcome.UpToDate
        }

        // 下载到的原始字节：新协议是密文 main.br，旧协议是明文 .js。
        val downloaded = try {
            fetchScript(manifest, source)
        } catch (error: Throwable) {
            return fail(error)
        }

        // 解密解压成明文 JS；新协议在这里完成密文/明文两道校验。
        val plainScript = try {
            if (manifest.isEncrypted) {
                verifyAndDecrypt(downloaded, manifest)
            } else {
                if (!downloaded.looksLikeScript(manifest.size)) {
                    throw IOException("下载内容不是有效脚本")
                }
                if (!downloaded.sha256Hex().equals(manifest.sha256, ignoreCase = true)) {
                    throw IOException("脚本摘要不匹配")
                }
                downloaded
            }
        } catch (error: Throwable) {
            return fail(error)
        }

        if (!canCompile(plainScript)) {
            return fail(IOException("新脚本无法编译，已放弃本次更新"))
        }
        if (!HongguoJs.installUpdate(context, plainScript, manifest.version, manifest.builtAt)) {
            return fail(IOException("脚本写入失败"))
        }

        prefs.edit()
            .putString(KEY_VERSION, manifest.version)
            .putLong(KEY_INSTALLED_AT, now)
            .putString(KEY_ERROR, "")
            .apply()
        return ScriptUpdateOutcome.Installed(manifest.version, source.label, plainScript.size.toLong())
    }

    // ------------------------------------------------------------------ 网络

    private suspend fun fetchManifest(): Pair<ScriptManifest, ScriptChannel> {
        // 清单必须用实时线路：jsDelivr 的 @main 快照会缓存旧版（实测停在 v1.0.7），
        // 抢先返回会让版本比对拿到旧摘要，导致误判「已是最新」而不再更新。
        val tasks = ScriptChannel.MANIFEST_ORDER.map { channel ->
            suspend {
                val raw = requestText(channel, ScriptChannel.MANIFEST_PATH, MANIFEST_MAX_CHARS)
                ScriptManifest.parse(raw) to channel
            }
        }
        return raceFirst(tasks)
    }

    private suspend fun fetchScript(manifest: ScriptManifest, source: ScriptChannel): ByteArray {
        // 清单既然从某条线路最快取到，就直接用它拉脚本；失败再依次退到备用线路。
        // 不并发下载：528KB × N 条线路的无效流量在移动网下太浪费。
        val order = (listOf(source) + ScriptChannel.ORDER.filter { it != source }).take(SCRIPT_ATTEMPTS)
        var lastError: Throwable? = null
        for (channel in order) {
            try {
                return download(channel, manifest.path, manifest.size)
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw lastError ?: IOException("所有线路均不可用")
    }

    private fun requestText(channel: ScriptChannel, path: String, maxChars: Int): String {
        val request = Request.Builder()
            .url(channel.urlFor(path))
            .header("Accept", "application/json, text/plain, */*")
            .header("Cache-Control", "no-cache")
            .build()
        val client = http.newBuilder()
            .callTimeout(MANIFEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) throw IOException("空响应")
            if (body.length > maxChars) throw IOException("响应过大")
            return decodeApiBody(channel, body)
        }
    }

    private fun download(channel: ScriptChannel, path: String, expectedSize: Long): ByteArray {
        val request = Request.Builder().url(channel.urlFor(path)).build()
        val client = http.newBuilder()
            .callTimeout(DOWNLOAD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("空响应")
            val raw = body.bytes()
            val bytes = if (channel.transport == ScriptTransport.GITHUB_API) {
                decodeApiBytes(raw)
            } else {
                raw
            }
            if (bytes.size.toLong() != expectedSize) {
                throw IOException("长度不符（${bytes.size}/$expectedSize）")
            }
            return bytes
        }
    }

    /** GitHub contents API 把内容包在 base64 里；其它线路是原文。 */
    private fun decodeApiBody(channel: ScriptChannel, body: String): String {
        if (channel.transport != ScriptTransport.GITHUB_API) return body
        return String(decodeApiBytes(body.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)
    }

    private fun decodeApiBytes(raw: ByteArray): ByteArray {
        val json = JSONObject(String(raw, Charsets.UTF_8))
        val encoded = json.optString("content")
        if (encoded.isBlank()) throw IOException("接口未返回内容")
        return Base64.decode(encoded, Base64.DEFAULT)
    }

    // ------------------------------------------------------------------ 校验

    /**
     * 新协议 main.br：HGJS 头 + AES-256-CBC 密文 + Brotli。
     * 密文摘要先验（早发现错误），再解密解压，最后验明文摘要确认身份。
     * 任何一步失败都抛 IOException，由 [fail] 记录并放弃本次更新。
     */
    private fun verifyAndDecrypt(blob: ByteArray, manifest: ScriptManifest): ByteArray {
        if (blob.size.toLong() != manifest.size) {
            throw IOException("密文长度不符（${blob.size}/${manifest.size}）")
        }
        if (!blob.sha256Hex().equals(manifest.cipherSha256, ignoreCase = true)) {
            throw IOException("密文摘要不匹配")
        }
        if (blob.size < HEADER_SIZE) throw IOException("加密脚本文件过短")
        if (String(blob, 0, 4, Charsets.US_ASCII) != MAGIC) throw IOException("加密脚本 magic 不匹配")
        if (blob[4] != FORMAT_VERSION) throw IOException("加密脚本格式版本不支持")

        val iv = blob.copyOfRange(IV_OFFSET, IV_OFFSET + IV_SIZE)
        val cipherBytes = blob.copyOfRange(HEADER_SIZE, blob.size)
        val key = MessageDigest.getInstance("SHA-256").digest(SCRIPT_PIN.toByteArray(Charsets.UTF_8))
        val compressed = try {
            val aes = Cipher.getInstance("AES/CBC/PKCS5Padding")
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            aes.doFinal(cipherBytes)
        } catch (error: Throwable) {
            throw IOException("AES 解密失败：${error.message ?: error.javaClass.simpleName}")
        }

        val plain = try {
            BrotliInputStream(ByteArrayInputStream(compressed)).use { br ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var n: Int
                while (br.read(buf).also { n = it } != -1) out.write(buf, 0, n)
                out.toByteArray()
            }
        } catch (error: Throwable) {
            throw IOException("Brotli 解压失败：${error.message ?: error.javaClass.simpleName}")
        }
        if (!plain.sha256Hex().equals(manifest.sha256, ignoreCase = true)) {
            throw IOException("明文摘要不匹配（密钥错误或内容损坏）")
        }
        if (plain.size < ScriptManifest.MIN_SIZE || plain.size > ScriptManifest.MAX_SIZE * 4) {
            throw IOException("明文脚本长度异常（${plain.size}）")
        }
        return plain
    }

    /** 首尾特征检查（旧协议明文脚本）：HTML 错误页、被截断的半截文件都会在这里被拦下。 */
    private fun ByteArray.looksLikeScript(expectedSize: Long): Boolean {
        if (size.toLong() != expectedSize) return false
        if (size < ScriptManifest.MIN_SIZE || size > ScriptManifest.MAX_SIZE) return false
        val head = String(this, 0, minOf(size, 2048), Charsets.UTF_8).lowercase()
        if (head.contains("<html") || head.contains("<!doctype")) return false
        val text = String(this, Charsets.UTF_8)
        if (!text.contains("module.exports")) return false
        // 模块约定把导出放在文件末尾；尾部没有导出基本可以判定为截断。
        val tailStart = maxOf(0, size - 8192)
        return String(this, tailStart, size - tailStart, Charsets.UTF_8).contains("module.exports")
    }

    /** QuickJS 编译一次，挡住「字节对但语法坏」的脚本。
     *
     * 从全局常驻池借 runtime，不自己 create/close：运行期零创建是避免
     * quickjs-kt 1.0.18 进程级 static 引用槽 ABA（native SIGABRT）的前提。
     * 编译校验低频，且调用方有 [running] 守卫，不会并发借占多个。 */
    private suspend fun canCompile(bytes: ByteArray): Boolean =
        withContext(JsRuntimeThreads.dispatcher) {
            val runtime = JsRuntimeThreads.borrow()
            try {
                runCatching {
                    runtime.compile(String(bytes, Charsets.UTF_8), filename = "main.js")
                    true
                }.getOrDefault(false)
            } finally {
                // 归还；下次脚本调用会重装 host + 重新 evaluate bytecode 覆盖状态。
                JsRuntimeThreads.recycle(runtime)
            }
        }

    // ------------------------------------------------------------------ 工具

    /** 版本号归一化：trim + 小写 + 去掉可选 v 前缀，供「摘要或版本任一变」判断使用。 */
    private fun normalizeVersion(value: String): String =
        value.trim().lowercase().removePrefix("v")

    private suspend fun <T : Any> raceFirst(tasks: List<suspend () -> T>): T = coroutineScope {
        val results = Channel<Result<T>>(tasks.size)
        val jobs = tasks.map { task ->
            launch(Dispatchers.IO) { results.trySend(runCatching { task() }) }
        }
        var last: Throwable? = null
        try {
            repeat(tasks.size) {
                val result = results.receive()
                val value = result.getOrNull()
                if (value != null) {
                    jobs.forEach { it.cancel() }
                    return@coroutineScope value
                }
                last = result.exceptionOrNull()
            }
            throw last ?: IOException("所有线路均不可用")
        } finally {
            jobs.forEach { it.cancel() }
            results.close()
        }
    }

    private fun fail(error: Throwable): ScriptUpdateOutcome {
        val message = when (error) {
            is IOException -> error.message ?: "网络不可用"
            is IllegalArgumentException -> error.message ?: "清单格式异常"
            else -> error.message ?: error.javaClass.simpleName
        }.orEmpty()
        prefs.edit().putString(KEY_ERROR, message).apply()
        return ScriptUpdateOutcome.Failed(message)
    }

    /** 设置页展示用：上次检查时间、已下载待生效版本。 */
    fun lastCheckedAt(): Long = prefs.getLong(KEY_CHECKED_AT, 0L)

    fun installedAt(): Long = prefs.getLong(KEY_INSTALLED_AT, 0L)

    fun pendingVersion(): String = prefs.getString(KEY_VERSION, "").orEmpty()

    /** 新脚本已切到运行中：清掉「待生效」标记，避免重启后仍显示有未生效版本。 */
    fun clearPending() {
        if (prefs.contains(KEY_VERSION)) prefs.edit().remove(KEY_VERSION).apply()
    }

    fun lastError(): String = prefs.getString(KEY_ERROR, "").orEmpty()

    fun forget() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS = "script-update-v1"
        private const val KEY_CHECKED_AT = "checkedAt"
        private const val KEY_INSTALLED_AT = "installedAt"
        private const val KEY_VERSION = "version"
        private const val KEY_ERROR = "lastError"

        /** 同一进程内最短重复检查间隔，防止页面重建导致连环触发。 */
        private const val MIN_INTERVAL_MS = 5 * 60 * 1000L
        private const val MANIFEST_TIMEOUT_MS = 8_000L
        private const val DOWNLOAD_TIMEOUT_MS = 45_000L
        private const val MANIFEST_MAX_CHARS = 64 * 1024
        private const val SCRIPT_ATTEMPTS = 3

        // ---- 新协议加密脚本（HongGuoAPI main.br）----
        /** 与 HongGuoAPI CI 的 SCRIPT_KEY 一致的 9 位数字，SHA-256 派生 AES-256 key。 */
        private const val SCRIPT_PIN = "316311310"
        private const val MAGIC = "HGJS"
        private const val FORMAT_VERSION = 1.toByte()
        private const val IV_OFFSET = 5
        private const val IV_SIZE = 16
        private const val HEADER_SIZE = IV_OFFSET + IV_SIZE
    }
}

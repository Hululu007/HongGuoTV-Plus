// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.hongguotv.core.ApkBuildIdentity
import com.hongguotv.core.AppUpdate
import com.hongguotv.core.UpdateConsistency
import com.hongguotv.core.UpdateFiles
import java.io.File
import java.io.IOException

/**
 * 更新包的最后一道闸门：下载完先校验，安装前再校验一次。
 * 包名、版本号、最低系统版本、SHA-256 与签名证书任一不符都直接拒绝。
 */
internal object AppUpdateInstaller {
    private const val TAG = "AppUpdateInstaller"
    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val ACTION_INSTALL_PACKAGE = "android.intent.action.INSTALL_PACKAGE"
    private const val PUBLIC_SUBDIR = "红果TV"
    private const val PUBLIC_APK_NAME = "HongGuoTV-update.apk"

    @Suppress("DEPRECATION")
    fun validate(context: Context, apk: File, update: AppUpdate) {
        if (!UpdateFiles.verify(apk, update)) throw IOException("安装包校验未通过，请重新下载")
        val pm = context.packageManager
        // API 28/29 只有带 GET_SIGNATURES 才会收集证书，仅传 GET_SIGNING_CERTIFICATES 会让 signingInfo 为空。
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val candidate = pm.getPackageArchiveInfo(apk.path, flags) ?: throw IOException("安装包无法识别")
        val installed = pm.getPackageInfo(context.packageName, flags)
        fun versionCode(info: android.content.pm.PackageInfo): Long =
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        fun signers(info: android.content.pm.PackageInfo) =
            ((if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else null) ?: info.signatures)
                ?.map { it.toCharsString() }?.toSet().orEmpty()
        fun identity(info: android.content.pm.PackageInfo, minSdk: Int?) = ApkBuildIdentity(
            packageName = info.packageName.orEmpty(),
            versionCode = versionCode(info),
            versionName = info.versionName,
            minSdk = minSdk,
            signers = signers(info),
        )
        UpdateConsistency.verifyInstall(
            update = update,
            expectedPackageName = context.packageName,
            installed = identity(installed, null),
            candidate = identity(
                candidate,
                // ApplicationInfo.minSdkVersion 是 API 24 才有；低版本系统安装器会自行校验。
                if (Build.VERSION.SDK_INT >= 24) candidate.applicationInfo?.minSdkVersion else null,
            ),
            runningVersionCode = BuildConfig.VERSION_CODE.toLong(),
            deviceSdk = Build.VERSION.SDK_INT,
        )
    }

    /** 版本更新包：先校验签名/版本，再走通用安装流程。 */
    fun install(activity: Activity, apk: File, update: AppUpdate): Boolean {
        validate(context = activity, apk = apk, update = update)
        return installApk(activity, apk)
    }

    /**
     * 通用 APK 安装（版本更新 / 局域网「传送文件」收到的 APK 共用）：
     * 自动检查并申请「安装未知应用」权限，再拉起系统安装器（由用户点确认，不会静默安装）。
     *
     * @return true 表示已经拉起系统安装器；false 表示先跳到了「允许安装未知应用」页面。
     */
    @Suppress("DEPRECATION")
    fun installApk(activity: Activity, apk: File): Boolean {
        if (!apk.isFile) throw IOException("安装包不存在，请重新传输")
        // canRequestPackageInstalls() 是 API 26 才有的「安装未知应用」权限检查；
        // Android 6/7（API 23-25）无此限制，直接跳过。
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            val permissionIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}"),
            )
            // 很多 TV 系统裁剪了「允许安装未知应用」设置页，直接 startActivity 会抛
            // ActivityNotFoundException。先探测：有页面才跳，没有就继续尝试拉起安装器。
            if (permissionIntent.resolveActivity(activity.packageManager) != null &&
                runCatching { activity.startActivity(permissionIntent) }.isSuccess
            ) {
                return false
            }
        }

        val failures = mutableListOf<String>()

        // 第一组：FileProvider content://（适配 Android 7+，覆盖私有 cache 目录）。
        // 注意：不能在 App 进程里给私有 cache 直接发 file://——API 24+ 必抛 FileUriExposedException，
        // 且系统安装器跨 UID 读不到 /data/data/<pkg>/cache。ADB shell 里能发 file:// 是 shell UID 特殊。
        val fpUri = runCatching {
            FileProvider.getUriForFile(activity, "${activity.packageName}.updates", apk)
        }.onFailure { Log.w(TAG, "FileProvider uri failed: ${it.message}") }.getOrNull()
            ?: throw IOException("安装包无法读取（路径未纳入安装映射），请重新传输后再试")

        val candidates = mutableListOf<Pair<String, Intent>>().apply {
            addAll(installerIntentsFor(fpUri))
            // Android 6 及以下没有 FileUriExposed 限制，file:// 作为额外兜底（仅限公共存储可读路径）。
            if (Build.VERSION.SDK_INT < 24 && isUnderPublicStorage(apk)) {
                add("VIEW(file)" to newApkIntent(Intent.ACTION_VIEW, Uri.fromFile(apk), withClip = false))
            }
        }
        if (tryLaunchCandidates(activity, candidates, failures)) return true

        // 第二组兜底：部分 TV 定制安装器只认公共存储（Download 目录）下的外部存储 URI，
        // 对 App 私有 FileProvider authority 直接过滤。把包复制一份到公共 Download/红果TV/ 再试。
        val publicUri = runCatching { stageApkToPublicDownloads(activity, apk) }
            .onFailure { Log.w(TAG, "stage public apk failed: ${it.message}") }
            .getOrNull()
        if (publicUri != null) {
            // Android 6（API 23）原生安装器 PackageInstallerActivity 只声明 scheme="file"，不支持 content://
            // （content 支持从 Android 7.0 才加入）。部分国产 TV 定制 ROM 也延续这一行为。
            // 因此在 API < 24 上把公共目录 file:// 放在最前，并同时尝试 VIEW 与 INSTALL_PACKAGE。
            val publicCandidates = mutableListOf<Pair<String, Intent>>()
            val pubFile = publicApkFile(activity)
            if (Build.VERSION.SDK_INT < 24 && pubFile != null) {
                val fUri = Uri.fromFile(pubFile)
                publicCandidates += "VIEW(public-file)" to newApkIntent(Intent.ACTION_VIEW, fUri, withClip = false)
                publicCandidates += "INSTALL_PACKAGE(public-file)" to newApkIntent(ACTION_INSTALL_PACKAGE, fUri, withClip = false)
            }
            publicCandidates.addAll(installerIntentsFor(publicUri))
            if (tryLaunchCandidates(activity, publicCandidates, failures)) return true
        }

        val hasSecurity = failures.any { it.contains("SecurityException") }
        Log.w(TAG, "all installer candidates failed: ${failures.joinToString(" | ")}")
        throw if (hasSecurity) {
            IOException("系统拦截了安装，请在系统设置中允许本应用安装未知应用后重试（${failures.first()}）")
        } else {
            IOException("系统安装器未能启动（${failures.firstOrNull().orEmpty()}），可在文件管理中找到安装包手动打开")
        }
    }

    @Suppress("DEPRECATION")
    private fun tryLaunchCandidates(
        activity: Activity,
        candidates: List<Pair<String, Intent>>,
        failures: MutableList<String>,
    ): Boolean {
        val pm = activity.packageManager
        for ((label, intent) in candidates) {
            // 显式向候选安装器包名授予 content URI 读权限：部分 TV ROM 经过中转 Activity 拉起安装器时
            // 不会把 FLAG_GRANT_READ_URI_PERMISSION / ClipData 继续往下传，导致安装器打不开流。
            val uri = intent.data
            if (uri != null && uri.scheme == "content") {
                val pkgs = linkedSetOf<String>()
                runCatching { pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY) }
                    .getOrNull()?.forEach { info -> info.activityInfo?.packageName?.let(pkgs::add) }
                runCatching { pm.resolveActivity(intent, 0) }
                    .getOrNull()?.activityInfo?.packageName?.let(pkgs::add)
                pkgs.filter { it != activity.packageName }.forEach { pkg ->
                    runCatching { activity.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                }
            }
            // 不用 resolveActivity 做前置拦截（很多 TV 安装器 filter 特殊会误判 null），直接 try startActivity。
            val result = runCatching { activity.startActivity(intent) }
            if (result.isSuccess) {
                Log.i(TAG, "installer launched via $label")
                return true
            }
            val e = result.exceptionOrNull()
            val reason = "$label:${e?.javaClass?.simpleName ?: "Unknown"}"
            failures += reason
            Log.w(TAG, "launch $label failed: ${e?.javaClass?.simpleName}: ${e?.message}")
        }
        return false
    }

    private fun newApkIntent(action: String, uri: Uri, withClip: Boolean): Intent =
        Intent(action)
            .setDataAndType(uri, APK_MIME)
            .addCategory(Intent.CATEGORY_DEFAULT)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { if (withClip) clipData = ClipData.newRawUri("红果TV 安装包", uri) }

    private fun installerIntentsFor(uri: Uri): List<Pair<String, Intent>> = listOf(
        "VIEW(content)" to newApkIntent(Intent.ACTION_VIEW, uri, withClip = true),
        "INSTALL_PACKAGE(content)" to newApkIntent(ACTION_INSTALL_PACKAGE, uri, withClip = true),
        // 个别安装器只读 intent.data、被 ClipData 干扰时，用不带 ClipData 的同 URI 再试一次。
        "VIEW-noClip(content)" to newApkIntent(Intent.ACTION_VIEW, uri, withClip = false),
    )

    private fun isUnderPublicStorage(apk: File): Boolean {
        val p = apk.absolutePath
        return p.startsWith("/sdcard/") || p.startsWith("/storage/emulated/") || p.startsWith("/mnt/sdcard/")
    }

    private fun publicApkFile(activity: Activity): File? = runCatching {
        File(publicDownloadDir(activity), PUBLIC_APK_NAME)
    }.getOrNull()

    private fun publicDownloadDir(activity: Activity): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), PUBLIC_SUBDIR)

    /** 把私有 cache 里的 APK 复制到公共 Download/红果TV/ 并返回外部存储 content:// URI（或 API<29 file 路径）。 */
    private fun stageApkToPublicDownloads(activity: Activity, apk: File): Uri? {
        val resolver = activity.contentResolver
        val displayName = PUBLIC_APK_NAME
        if (Build.VERSION.SDK_INT >= 29) {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_SUBDIR"
            // 同名旧副本先清掉，避免每次安装失败兜底都在 Download 里留一个 30MB+ 新文件。
            runCatching {
                resolver.delete(
                    collection,
                    "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
                    arrayOf(displayName, "$relativePath/"),
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, APK_MIME)
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            }
            val uri = resolver.insert(collection, values) ?: return null
            val copied = runCatching {
                resolver.openOutputStream(uri)?.use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                } ?: throw IOException("公共目录写入失败")
                true
            }.getOrDefault(false)
            if (!copied) {
                runCatching { resolver.delete(uri, null, null) }
                return null
            }
            return uri
        }
        // API 24–28：写公共 Download 目录（安装器为 system UID 可直接读公共存储），走 ExternalStorage 文档 URI。
        val dir = publicDownloadDir(activity)
        if (!dir.exists() && !dir.mkdirs()) return null
        // 安装器是独立 UID：确保公共目录可遍历、APK 全局可读（部分 TV sdcard 挂载默认 group 不含安装器）。
        runCatching { dir.setExecutable(true, false); dir.setReadable(true, false) }
        val target = File(dir, displayName)
        apk.inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
        if (!target.isFile || target.length() != apk.length()) return null
        runCatching { target.setReadable(true, false) }
        val docId = "primary:${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_SUBDIR/$displayName"
        val encoded = java.net.URLEncoder.encode(docId, "UTF-8").replace("+", "%20")
        return Uri.parse("content://com.android.externalstorage.documents/document/$encoded")
    }

    /** 应用是否已获得「安装未知应用」权限（API 26 以下天然具备）。 */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()
}

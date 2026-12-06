// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.view.WindowCompat
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics
import com.hongguotv.nativeapp.ui.theme.HongguoTheme

/**
 * 全应用唯一的 Activity。所有页面由 Compose 承载，
 * 播放器、详情、搜索之间共享同一个 ViewModel，切换页面不再重建整棵视图树。
 */
class ComposeActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 覆盖安装后的内存态残留修复：新 APK 复用旧进程时，进程内单例（HongguoJsStore 脚本门面、
        // JsRuntimeThreads 常驻 runtime 池、取流缓存）仍是旧版本遗留，与新代码不匹配，
        // 表现为剧场/播放/feed 一直缓冲，用户关机重启后才恢复。这里在 ViewModel 与 JS runtime
        // 创建之前检测 APK 版本变化，主动重启一次进程，等价于用户关机重启，无需手动操作。
        // 运行期 close/recreate QuickJS runtime 会触发 native 层 static 引用竞态（SIGABRT），
        // 因此只能靠进程重启来彻底清空内存态——这是唯一安全的"重建"方式。
        if (restartForNewApkVersion()) return
        PlaybackDiagnostics.initialize(applicationContext)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyFullscreen()
        // 在组合外读取初值：Compose 中不应直接读 StateFlow.value（会读不到最新值且触发 lint）。
        val initialUiScale = viewModel.state.value.uiScale
        setContent {
            // 界面缩放：主题只订阅 uiScale 这一个字段，避免整棵 AppState 的高频变化
            // （toast/首页列表等）也都触发这一层重组。改动缩放后 distinctUntilChanged
            // 只在数值真正变化时发射，立即按新系数重组整棵视图树。
            val uiScale by remember(viewModel) {
                viewModel.state.map { it.uiScale }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialUiScale)
            HongguoTheme(userScale = uiScale / 100f) {
                HongguoApp(viewModel)
            }
        }
    }

    /**
     * APK 覆盖安装/更新后主动重启进程一次，清空残留的旧内存态。
     *
     * 判定用系统的 lastUpdateTime（每次安装/覆盖都会更新），而不是 versionCode：
     * 这样本次「首次引入」时，用户即使是从没有本机制的旧版覆盖升级上来，
     * 也能被正确识别为一次覆盖安装并重启。SharedPreferences 只记「已为哪次安装时间
     * 处理过」，重启后的新进程读到相同值便不再重启，杜绝死循环。
     *
     * - 全新安装（lastUpdateTime == firstInstallTime，且首次运行本机制）：无旧 runtime
     *   可残留，只记录、不重启。
     * - 覆盖安装 / 应用内更新：先同步 commit 记录，再重启进程。
     * - 普通冷启动：安装时间未变且已处理过，不做任何事。
     *
     * @return  true 表示已发起重启，调用方应立即停止本次 onCreate 的后续初始化。
     */
    private fun restartForNewApkVersion(): Boolean {
        val ctx = applicationContext
        val info = try {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        } catch (e: Exception) {
            return false
        }
        val updateTime = info.lastUpdateTime
        val prefs = ctx.getSharedPreferences("app-runtime-version", android.content.Context.MODE_PRIVATE)
        val handled = prefs.getLong("handled_update_time", -1L)
        // 这次安装/更新已经处理过（含重启后的新进程）→ 直接进入正常初始化。
        if (handled == updateTime) return false

        // 全新安装且首次运行本机制：没有旧 runtime 残留，只记录不重启。
        if (handled < 0L && info.lastUpdateTime == info.firstInstallTime) {
            prefs.edit().putLong("handled_update_time", updateTime).commit()
            return false
        }

        // 覆盖安装 / 更新：先同步落盘，避免新进程重复重启。
        prefs.edit().putLong("handled_update_time", updateTime).commit()
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        } ?: return false
        startActivity(launch)
        finish()
        android.os.Process.killProcess(android.os.Process.myPid())
        return true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreen()
    }

    private fun applyFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // 刘海屏适配：允许画面延伸到屏幕短边（横屏时即左右两侧）的挖孔/刘海区域，
        // 消除黑边。SHORT_EDGES 只铺满短边、不碰长边状态栏，最适合横屏全屏播放。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
}

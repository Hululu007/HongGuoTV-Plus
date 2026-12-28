// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 组件清单数据源：电视端 [ComponentLicenseDialog] 与手机端组件弹窗共用这一份，
 * 避免两端依赖版本/许可说明各自维护后漂移。
 */
data class CoreComponent(
    val name: String,
    val role: String,
    val icon: ImageVector,
    val tint: Color,
)

data class Dependency(
    val name: String,
    val version: String,
    val license: String,
)

val CORE_COMPONENTS = listOf(
    CoreComponent("Jetpack Compose", "界面", Icons.Rounded.AutoAwesome, Color(0xFFE0912F)),
    CoreComponent("Media3 ExoPlayer", "播放", Icons.Rounded.PlayCircle, Color(0xFFE2533C)),
    CoreComponent("QuickJS", "脚本引擎", Icons.Rounded.Code, Color(0xFF3F7BE0)),
)

val ALL_COMPONENTS = listOf(
    Dependency("Jetpack Compose", "BOM 2025.06.01", "Apache-2.0"),
    Dependency("Media3 ExoPlayer (+HLS)", "1.11.1", "Apache-2.0"),
    Dependency("QuickJS (quickjs-kt)", "1.0.18", "MIT"),
    Dependency("OkHttp", "4.12.0", "Apache-2.0"),
    Dependency("Kadb", "2.1.1", "Apache-2.0"),
    Dependency("Coil", "2.7.0", "Apache-2.0"),
    Dependency("ZXing", "3.5.3", "Apache-2.0"),
    Dependency("Kotlin / Coroutines", "2.4.21 / 1.11.0", "Apache-2.0"),
    Dependency("AndroidX Core / RecyclerView", "1.16.0 / 1.3.2", "Apache-2.0"),
    Dependency("AndroidX Activity / Lifecycle", "1.10.1 / 2.9.1", "Apache-2.0"),
    Dependency("Bouncy Castle", "1.79", "Bouncy Castle License"),
    Dependency("jsoup", "1.23.2", "MIT"),
    Dependency("org.json", "20240303", "Public Domain"),
    Dependency("Brotli Decoder", "0.1.2", "MIT"),
    Dependency("Desugar JDK NIO", "2.1.5", "GPL-2.0-only"),
)

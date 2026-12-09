// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

enum class VideoFrameMode(val label: String) {
    FIT("完整画面"), ZOOM("等比铺满"), FILL("拉伸铺满");
    companion object { fun fromStored(value: String?)=entries.firstOrNull { it.name==value } ?: FIT }
}

/** 旋转范围：决定播放页旋转图标可切换的角度集合。设备本地偏好。 */
enum class RotationScope(val label: String) {
    HORIZONTAL_VERTICAL("横竖旋转"), // 只有 0° / 270°
    FULL("360°旋转");                // 0/90/180/270
    companion object {
        /** 默认值横竖旋转 0°：无 key 或非法值（含老用户升级）统一回落到横竖旋转。 */
        fun fromStored(value: String?) = entries.firstOrNull { it.name == value } ?: HORIZONTAL_VERTICAL
    }
}

/** 画面旋转档位：作用于播放页画面的顺时针旋转角度，全局设置，仅在播放页生效。 */
enum class VideoRotation(val label: String, val degree: Int) {
    R0("0°", 0), R90("90°", 90), R180("180°", 180), R270("270°", 270);
    companion object {
        fun fromStored(value: String?)=entries.firstOrNull { it.name==value } ?: R0
        fun fromDegree(degree: Int)=entries.firstOrNull { it.degree==degree } ?: R0
        /** 单击循环：0→90→180→270→0。 */
        fun VideoRotation.next()=entries[(ordinal + 1) % entries.size]

        /**
         * 按旋转范围取下一档。
         * - FULL：原四档循环；
         * - HORIZONTAL_VERTICAL：0°⇄270° 一步到位；若当前是 90/180（范围外的历史值），先归 0°。
         */
        fun VideoRotation.next(scope: RotationScope)=when (scope) {
            RotationScope.FULL -> next()
            RotationScope.HORIZONTAL_VERTICAL -> when (degree) {
                270 -> R0
                0 -> R270
                else -> R0 // 90/180 兜底归横屏
            }
        }

        /** 非 0° 旋转必须走 TextureView（SurfaceView 的 View.rotation 在部分系统上不可靠）。 */
        fun usesTexture(rotation: VideoRotation)=rotation.degree != 0

        /**
         * 只有跨 0° 边界（0°↔非0°）才需要重建 surface：0° 用 SurfaceView、非 0° 用 TextureView，
         * 两者不能热切。90↔180↔270 之间都用 TextureView，只改角度即可，不重建。
         */
        fun requiresSurfaceRebuild(previous: VideoRotation, next: VideoRotation)=
            usesTexture(previous) != usesTexture(next)

        data class Canvas(val width: Int, val height: Int)
        /** 90/270° 时宽高对调，旋转后视觉尺寸正好铺满屏幕。 */
        fun canvas(width: Int, height: Int, rotation: VideoRotation): Canvas =
            if (rotation.degree % 180 != 0) Canvas(height.coerceAtLeast(0), width.coerceAtLeast(0))
            else Canvas(width.coerceAtLeast(0), height.coerceAtLeast(0))
    }
}

/** Session-only timer driven by a monotonic clock, independent of playback speed. */
class SleepTimer(private val now: ()->Long) {
    private var deadline: Long?=null
    var episodesLeft=0; private set
    val active get()=deadline!=null || episodesLeft>0
    fun cancel() { deadline=null; episodesLeft=0 }
    fun afterMinutes(minutes: Int) { require(minutes in 1..999); cancel(); deadline=now()+minutes*60_000L }
    fun afterEpisodes(count: Int) { require(count in 1..999); cancel(); episodesLeft=count }
    fun remainingMillis()=deadline?.let { (it-now()).coerceAtLeast(0) }
    fun poll(): Boolean { if(deadline?.let { now()>=it }!=true) return false; cancel(); return true }
    fun episodeEnded(): Boolean {
        if(poll()) return true
        if(episodesLeft<=0) return false
        episodesLeft--
        return episodesLeft==0
    }
    fun label(): String = remainingMillis()?.let { "${(it+59_999)/60_000} 分钟后" }
        ?: if(episodesLeft>0) "再播完 $episodesLeft 集" else "关闭"
}

package com.hongguotv.nativeapp.ui

import com.hongguotv.core.RotationScope
import com.hongguotv.core.VideoRotation
import com.hongguotv.core.VideoRotation.Companion.next
import org.junit.Assert.assertEquals
import org.junit.Test

/** 旋转范围逻辑：横竖 0⇄270、360 四档循环、90/180 归位、默认值向后兼容。 */
class RotationScopeTest {

    @Test
    fun fullScopeKeepsFourStepCycle() {
        assertEquals(VideoRotation.R90, VideoRotation.R0.next(RotationScope.FULL))
        assertEquals(VideoRotation.R180, VideoRotation.R90.next(RotationScope.FULL))
        assertEquals(VideoRotation.R270, VideoRotation.R180.next(RotationScope.FULL))
        assertEquals(VideoRotation.R0, VideoRotation.R270.next(RotationScope.FULL))
    }

    @Test
    fun horizontalVerticalScopeTogglesTwoEnds() {
        assertEquals(VideoRotation.R270, VideoRotation.R0.next(RotationScope.HORIZONTAL_VERTICAL))
        assertEquals(VideoRotation.R0, VideoRotation.R270.next(RotationScope.HORIZONTAL_VERTICAL))
    }

    @Test
    fun outOfScopeAnglesFallBackToZero() {
        // 90/180 是横竖范围外的历史值，单击应归 0° 而不是留在范围外。
        assertEquals(VideoRotation.R0, VideoRotation.R90.next(RotationScope.HORIZONTAL_VERTICAL))
        assertEquals(VideoRotation.R0, VideoRotation.R180.next(RotationScope.HORIZONTAL_VERTICAL))
    }

    @Test
    fun defaultScopeIsHorizontalVertical() {
        // 默认值横竖 0°：无 key / 非法值（含老用户升级）都回落到横竖旋转。
        assertEquals(RotationScope.HORIZONTAL_VERTICAL, RotationScope.fromStored(null))
        assertEquals(RotationScope.HORIZONTAL_VERTICAL, RotationScope.fromStored("UNKNOWN"))
        assertEquals(RotationScope.FULL, RotationScope.fromStored("FULL"))
        assertEquals(RotationScope.HORIZONTAL_VERTICAL, RotationScope.fromStored("HORIZONTAL_VERTICAL"))
    }
}

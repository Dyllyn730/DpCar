package com.qplay.hicar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 「界面大小」各档位声明给手机的画布与 DPI。
 *
 * 缩小档（<100%）只动 DPI、画布不变；放大档（125% / 150%）优先只提声明 DPI（画布保持原生、零拉伸），
 * DPI 顶到 density 3.0 之后还差的倍数才靠缩小画布补。
 */
class DisplayPlanTest {

    private fun screen(width: Int, height: Int, dpi: Int, fps: Int = 60) = ScreenSpec(width, height, dpi, fps)

    @Test
    fun `100% 保持画布与屏幕 DPI`() {
        val plan = DisplayPlan.resolve(screen(2560, 1296, 160), ResolutionChoice.Auto, 0, 100)
        assertEquals(2560, plan.width)
        assertEquals(1296, plan.height)
        assertEquals(160, plan.dpi)
        assertEquals(1.0, plan.density, 0.0001)
    }

    @Test
    fun `缩小档只动 DPI，画布不变`() {
        val plan = DisplayPlan.resolve(screen(2560, 1296, 160), ResolutionChoice.Auto, 0, 85)
        assertEquals(2560, plan.width)
        assertEquals(1296, plan.height)
        assertEquals(136, plan.dpi)
    }

    @Test
    fun `125% 在 160dpi 车机上只提 DPI，画布保持原生`() {
        val plan = DisplayPlan.resolve(screen(2560, 1296, 160), ResolutionChoice.Auto, 0, 125)
        assertEquals(2560, plan.width)
        assertEquals(1296, plan.height)
        assertEquals(200, plan.dpi)
        assertEquals(1.25, plan.density, 0.0001)
    }

    @Test
    fun `150% 在 160dpi 车机上只提 DPI，画布保持原生`() {
        val plan = DisplayPlan.resolve(screen(2560, 1296, 160), ResolutionChoice.Auto, 0, 150)
        assertEquals(2560, plan.width)
        assertEquals(1296, plan.height)
        assertEquals(240, plan.dpi)
        assertEquals(1.5, plan.density, 0.0001)
    }

    @Test
    fun `320dpi 车机 150% 刚好顶到上限，画布不变`() {
        val plan = DisplayPlan.resolve(screen(2560, 1296, 320), ResolutionChoice.Auto, 0, 150)
        assertEquals(2560, plan.width)
        assertEquals(1296, plan.height)
        assertEquals(480, plan.dpi)
        assertEquals(3.0, plan.density, 0.0001)
    }

    @Test
    fun `480dpi 车机 125% 不提 DPI，改缩画布`() {
        // density 已经到上限 3.0，DPI 不能再提；1.25 倍全部靠缩小画布（车机把画面放大 1.25 倍）实现。
        val plan = DisplayPlan.resolve(screen(2560, 1296, 480), ResolutionChoice.Auto, 0, 125)
        assertEquals(480, plan.dpi)
        assertEquals(2048, plan.width)
        assertEquals(1036, plan.height)
        assertEquals(3.0, plan.density, 0.0001)
    }

    @Test
    fun `400dpi 车机 150% DPI 提到上限后剩余倍数缩画布`() {
        // DPI 最多提到 480（400 × 1.2），还差 1.5 / 1.2 = 1.25 倍靠缩小画布补。
        val plan = DisplayPlan.resolve(screen(2560, 1296, 400), ResolutionChoice.Auto, 0, 150)
        assertEquals(480, plan.dpi)
        assertEquals(2048, plan.width)
        assertEquals(1036, plan.height)
    }

    @Test
    fun `放大档的 density 不超过上限`() {
        // 车机自身 DPI 就在上限以内（density ≤ 3.0）时，放大档不许把 density 顶过上限——超了手机会拒绝推流。
        for (dpi in listOf(120, 160, 240, 320, 400, 480)) {
            for (percent in listOf(125, 150)) {
                val plan = DisplayPlan.resolve(screen(1920, 1080, dpi), ResolutionChoice.Auto, 0, percent)
                assertTrue("dpi=$dpi percent=$percent density=${plan.density}", plan.density <= DisplayPlan.MAX_DECLARED_DENSITY + 1e-6)
                assertTrue("dpi=$dpi percent=$percent", plan.width > 0 && plan.height > 0)
            }
        }
    }

    @Test
    fun `画布宽高始终是偶数`() {
        for (percent in DisplayPlan.UI_SCALE_CHOICES) {
            val plan = DisplayPlan.resolve(screen(2561, 1297, 160), ResolutionChoice.Auto, 0, percent)
            assertEquals("percent=$percent", 0, plan.width % 2)
            assertEquals("percent=$percent", 0, plan.height % 2)
        }
    }

    @Test
    fun `固定分辨率下放大档也成立`() {
        // 画布 1280x720 投到 2560x1296 屏上：车机放大 min(2560/1280, 1296/720) = 1.8 倍，
        // 基准 DPI = 160 / 1.8 ≈ 88.9；125% → 111 dpi，仍远低于上限，画布保持 1280x720。
        val plan = DisplayPlan.resolve(screen(2560, 1296, 160), ResolutionChoice.Fixed(1280, 720), 0, 125)
        assertEquals(1280, plan.width)
        assertEquals(720, plan.height)
        assertEquals(111, plan.dpi)
    }

    @Test
    fun `超出范围的界面大小被拒绝`() {
        for (percent in listOf(0, -10, 151, 200)) {
            try {
                DisplayPlan.resolve(screen(2560, 1296, 160), ResolutionChoice.Auto, 0, percent)
                fail("应当拒绝 $percent%")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message!!.contains("界面大小"))
            }
        }
    }

    @Test
    fun `档位表包含 125 与 150`() {
        assertTrue(125 in DisplayPlan.UI_SCALE_CHOICES)
        assertTrue(150 in DisplayPlan.UI_SCALE_CHOICES)
        assertEquals(150, DisplayPlan.MAX_UI_SCALE)
    }

    @Test
    fun `帧率与关键帧间隔不受界面大小影响`() {
        val auto = DisplayPlan.resolve(screen(2560, 1296, 160), ResolutionChoice.Auto, 0, 150)
        assertEquals(60, auto.fps)
        assertEquals(120, auto.gop)
        val fixed = DisplayPlan.resolve(screen(2560, 1296, 160), ResolutionChoice.Auto, 30, 150)
        assertEquals(30, fixed.fps)
        assertEquals(60, fixed.gop)
    }

    @Test
    fun `最小 DPI 下限生效`() {
        // 极低 DPI 车机再缩：不会算出小于 60 的 DPI。
        val plan = DisplayPlan.resolve(screen(1024, 600, 80), ResolutionChoice.Auto, 0, 65)
        assertEquals(60, plan.dpi)
        assertNull(plan.bitrate)
    }
}

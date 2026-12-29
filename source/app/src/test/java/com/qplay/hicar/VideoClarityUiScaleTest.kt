package com.qplay.hicar

import io.github.gcbond.openhc.core.session.DisplaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 放大档（125% / 150%）的保底码率：界面元素变大、细节变多，同样的码率会发糊，所以放大档抬一档码率；
 * 用户手动选更高的清晰度时不压回去。
 */
class VideoClarityUiScaleTest {

    private fun display(bitrate: Int? = null) = DisplaySettings(
        width = 2560,
        height = 1296,
        fps = 60,
        dpi = 200,
        density = 1.25,
        gop = 120,
        bitrate = bitrate,
    )

    @Test
    fun `100% 与缩小档没有保底码率`() {
        assertNull(minimumBitrateForUiScale(100))
        assertNull(minimumBitrateForUiScale(85))
        assertNull(minimumBitrateForUiScale(65))
    }

    @Test
    fun `125% 保底 12 Mbps，150% 保底 15 Mbps`() {
        assertEquals(12_000_000, minimumBitrateForUiScale(125))
        assertEquals(15_000_000, minimumBitrateForUiScale(150))
    }

    @Test
    fun `标准清晰度 + 放大档用保底码率`() {
        assertEquals(12_000_000, display().withClarity(VideoClarity.STANDARD, 125).bitrate)
        assertEquals(15_000_000, display().withClarity(VideoClarity.STANDARD, 150).bitrate)
    }

    @Test
    fun `标准清晰度 + 100% 仍然不声明码率`() {
        assertNull(display().withClarity(VideoClarity.STANDARD, 100).bitrate)
        assertNull(display().withClarity(VideoClarity.STANDARD).bitrate)
    }

    @Test
    fun `手动选更高的清晰度时不被压回去`() {
        assertEquals(15_000_000, display().withClarity(VideoClarity.HIGHEST, 125).bitrate)
        assertEquals(15_000_000, display().withClarity(VideoClarity.HIGH, 150).bitrate)
    }

    @Test
    fun `手动选高、放大档保底更低时取大的`() {
        assertEquals(12_000_000, display().withClarity(VideoClarity.HIGH, 125).bitrate)
    }

    @Test
    fun `画布参数原样保留`() {
        val plan = display().withClarity(VideoClarity.STANDARD, 150)
        assertEquals(2560, plan.width)
        assertEquals(1296, plan.height)
        assertEquals(60, plan.fps)
        assertEquals(200, plan.dpi)
        assertEquals(1.25, plan.density, 0.0001)
        assertEquals(120, plan.gop)
    }

    @Test
    fun `保底码率不超过协议上限`() {
        for (percent in DisplayPlan.UI_SCALE_CHOICES) {
            val floor = minimumBitrateForUiScale(percent) ?: continue
            assertEquals(true, floor in VideoClarity.MIN_BITRATE..VideoClarity.MAX_BITRATE)
        }
    }
}

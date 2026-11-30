// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SolOnDeviceVoiceBrainTest {
    @Test
    fun evaluateQuickMath_handlesChineseAndSymbols() {
        assertEquals("The result is 1000.", SolOnDeviceVoiceBrain.evaluateQuickMath("125乘以8"))
        assertEquals("The result is 60.", SolOnDeviceVoiceBrain.evaluateQuickMath("360除以6"))
        assertEquals("The result is 1834.", SolOnDeviceVoiceBrain.evaluateQuickMath("520+1314"))
        assertEquals("The result is 12.50.", SolOnDeviceVoiceBrain.evaluateQuickMath("25/2"))
        assertEquals("The divisor can't be zero.", SolOnDeviceVoiceBrain.evaluateQuickMath("10除以0"))
        assertNull(SolOnDeviceVoiceBrain.evaluateQuickMath("今天天气怎么样"))
    }
}

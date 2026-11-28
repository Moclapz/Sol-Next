/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SolOnDeviceVoiceBrainTest {
    @Test
    fun evaluateQuickMath_handlesChineseAndSymbols() {
        assertEquals("计算结果是 1000。", SolOnDeviceVoiceBrain.evaluateQuickMath("125乘以8"))
        assertEquals("计算结果是 60。", SolOnDeviceVoiceBrain.evaluateQuickMath("360除以6"))
        assertEquals("计算结果是 1834。", SolOnDeviceVoiceBrain.evaluateQuickMath("520+1314"))
        assertEquals("计算结果是 12.50。", SolOnDeviceVoiceBrain.evaluateQuickMath("25/2"))
        assertEquals("除数不能为零哦。", SolOnDeviceVoiceBrain.evaluateQuickMath("10除以0"))
        assertNull(SolOnDeviceVoiceBrain.evaluateQuickMath("今天天气怎么样"))
    }
}

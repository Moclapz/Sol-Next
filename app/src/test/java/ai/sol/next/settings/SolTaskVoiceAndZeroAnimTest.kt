/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.settings

import ai.sol.next.os.SolAudioDeviceDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SolTaskVoiceAndZeroAnimTest {

    @Test
    fun taskVoiceBroadcastModeNormalizationIsSafe() {
        assertEquals(SolSettingsStore.TASK_VOICE_OFF, SolSettingsStore.normalizeTaskVoiceBroadcastMode("off"))
        assertEquals(SolSettingsStore.TASK_VOICE_OFF, SolSettingsStore.normalizeTaskVoiceBroadcastMode(" OFF "))
        assertEquals(SolSettingsStore.TASK_VOICE_ALWAYS, SolSettingsStore.normalizeTaskVoiceBroadcastMode("always"))
        assertEquals(SolSettingsStore.TASK_VOICE_HEADSET_BT, SolSettingsStore.normalizeTaskVoiceBroadcastMode("headset_bt"))
        assertEquals(SolSettingsStore.TASK_VOICE_HEADSET_BT, SolSettingsStore.normalizeTaskVoiceBroadcastMode(null))
        assertEquals(SolSettingsStore.TASK_VOICE_HEADSET_BT, SolSettingsStore.normalizeTaskVoiceBroadcastMode("unknown"))
    }

    @Test
    fun headsetAndCarBluetoothGateWorksStrictlyAcrossAllModes() {
        // Mode: OFF -> silent regardless of speaker, headset, or live voice
        assertFalse(SolAudioDeviceDetector.shouldAutoSpeakTask(SolSettingsStore.TASK_VOICE_OFF, headsetOrCarBtConnected = false))
        assertFalse(SolAudioDeviceDetector.shouldAutoSpeakTask(SolSettingsStore.TASK_VOICE_OFF, headsetOrCarBtConnected = true))

        // Mode: HEADSET_BT -> silent on speaker, auto-ON on wired/USB/Bluetooth/Car audio
        assertFalse(SolAudioDeviceDetector.shouldAutoSpeakTask(SolSettingsStore.TASK_VOICE_HEADSET_BT, headsetOrCarBtConnected = false))
        assertTrue(SolAudioDeviceDetector.shouldAutoSpeakTask(SolSettingsStore.TASK_VOICE_HEADSET_BT, headsetOrCarBtConnected = true))

        // Mode: ALWAYS -> speaks on speaker and headset alike
        assertTrue(SolAudioDeviceDetector.shouldAutoSpeakTask(SolSettingsStore.TASK_VOICE_ALWAYS, headsetOrCarBtConnected = false))
        assertTrue(SolAudioDeviceDetector.shouldAutoSpeakTask(SolSettingsStore.TASK_VOICE_ALWAYS, headsetOrCarBtConnected = true))
    }
}

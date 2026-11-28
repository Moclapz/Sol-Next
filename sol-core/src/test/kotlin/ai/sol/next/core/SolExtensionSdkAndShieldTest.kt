/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.open.SolActionPlannerSpi
import ai.sol.next.core.open.SolExtensionRegistry
import ai.sol.next.core.open.SolPlannerContext
import ai.sol.next.core.open.SolPlannerDecision
import ai.sol.next.core.open.SolRuntimeShield
import ai.sol.next.core.open.SolToolExtensionSpi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SolExtensionSdkAndShieldTest {

    @Test
    fun extensionRegistrySupportsSecondaryDevelopmentPlugins() = runBlocking {
        SolExtensionRegistry.clearAll()
        SolExtensionRegistry.registerPlanner(
            object : SolActionPlannerSpi {
                override val id: String = "custom-demo-planner"
                override val priority: Int = 10
                override suspend fun planNext(context: SolPlannerContext): SolPlannerDecision =
                    SolPlannerDecision.Finish("handled:${context.userIntent}")
            },
        )
        SolExtensionRegistry.registerTool(
            object : SolToolExtensionSpi {
                override val name: String = "echo_tool"
                override val description: String = "Echo demo tool"
                override suspend fun invoke(argsJson: String): String = "ok:$argsJson"
            },
        )

        assertEquals(1, SolExtensionRegistry.planners().size)
        val decision = SolExtensionRegistry.planners().first()
            .planNext(SolPlannerContext("hello", "com.example", "", 1))
        assertEquals(SolPlannerDecision.Finish("handled:hello"), decision)
        assertEquals("ok:{}", SolExtensionRegistry.findTool("echo_tool")?.invoke("{}"))
        assertTrue(SolExtensionRegistry.buildProfile().secondaryDevReady)
        SolExtensionRegistry.clearAll()
    }

    @Test
    fun runtimeShieldMasksBytesAndVerifiesSealsDeterministically() {
        val plain = "sol-next-chongyang".toByteArray(Charsets.UTF_8)
        val masked = SolRuntimeShield.xorMaskBytes(plain, 0x37)
        assertFalse(plain.contentEquals(masked))
        val restored = SolRuntimeShield.xorMaskBytes(masked, 0x37)
        assertArrayEquals(plain, restored)

        val sealA = SolRuntimeShield.deriveAbiSeal("ai.sol.next", 100, 0x1234L)
        val sealB = SolRuntimeShield.deriveAbiSeal("ai.sol.next", 100, 0x1234L)
        val sealC = SolRuntimeShield.deriveAbiSeal("ai.sol.next", 101, 0x1234L)
        assertEquals(sealA, sealB)
        assertNotEquals(sealA, sealC)

        assertTrue(SolRuntimeShield.verifyIntegritySeal("ai.sol.next", 100, 42L, sealA, sealA, true))
        assertFalse(SolRuntimeShield.verifyIntegritySeal("ai.sol.next", 100, 42L, sealA xor 1L, sealA, true))
        assertFalse(SolRuntimeShield.verifyIntegritySeal("ai.sol.next", 100, 42L, sealA, sealA, false))
    }
}

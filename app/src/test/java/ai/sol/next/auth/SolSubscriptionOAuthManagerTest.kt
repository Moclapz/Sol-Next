/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SolSubscriptionOAuthManagerTest {

    @Test
    fun `generates RFC 7636 PKCE verifier and S256 challenge without padding`() {
        val verifier = SolSubscriptionOAuthManager.generatePkceVerifier()
        assertTrue(verifier.length >= 43)
        assertFalse(verifier.contains("="))
        assertFalse(verifier.contains("+"))
        assertFalse(verifier.contains("/"))

        val challenge = SolSubscriptionOAuthManager.computePkceChallengeS256(verifier)
        assertTrue(challenge.length == 43)
        assertFalse(challenge.contains("="))

        val url = SolSubscriptionOAuthManager.buildOpenRouterAuthUrl(challenge)
        assertTrue(url.startsWith("https://openrouter.ai/auth?callback_url="))
        assertTrue(url.contains("code_challenge=$challenge"))
        assertTrue(url.contains("code_challenge_method=S256"))
    }

    @Test
    fun `ships all mainstream subscription providers with valid endpoints`() {
        val ids = SolSubscriptionOAuthManager.PROVIDERS.map { it.id }.toSet()
        assertTrue("openrouter" in ids)
        assertTrue("github_models" in ids)
        assertTrue("google_ai" in ids)
        assertTrue("chatgpt_plus" in ids)
        assertTrue("claude_pro" in ids)
        assertTrue(SolSubscriptionOAuthManager.PROVIDERS.all { it.baseUrl.startsWith("https://") && it.defaultModel.isNotBlank() })
    }
}

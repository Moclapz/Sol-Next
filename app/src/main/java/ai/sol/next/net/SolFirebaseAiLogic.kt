/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */

package ai.sol.next.net

import ai.sol.next.BuildConfig
import ai.sol.next.core.net.SolProviderGateway
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

/**
 * Configures Firebase App Check before any Compose UI (`setContent`), ViewModels, or Firebase operations.
 * Uses synchronous `.commit()` in debug mode so `DebugAppCheckProviderFactory` sees `FIREBASE_APPCHECK_DEBUG_TOKEN` immediately.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE,
                )
                // CRITICAL: synchronous commit() so DebugAppCheckProviderFactory reads the secret immediately.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                Log.w(TAG, "No debug token found in Intent extra.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance(),
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
            if (resId != 0) {
                val siteKey = context.getString(resId)
                if (siteKey.isNotBlank()) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey),
                    )
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else {
                    Log.e(TAG, "recaptcha_site_key resource string is blank.")
                }
            } else {
                Log.e(TAG, "recaptcha_site_key string resource not found in package.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

/**
 * Firebase AI Logic (`Firebase.ai`) Gemini bridge for zero-key App Check-attested Gemini inference.
 * Defaults to `gemini-3.8-flash` (`SolProviderGateway.GEMINI_DEFAULT_MODEL`) with lazy initialization
 * and realistic 60-second coroutine timeouts.
 */
object SolFirebaseAiLogic {
    private const val AI_TAG = "SolFirebaseAiLogic"

    private val defaultModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(SolProviderGateway.GEMINI_DEFAULT_MODEL)
    }

    private fun modelFor(modelId: String): GenerativeModel {
        val clean = modelId.trim().removePrefix("models/").ifBlank { SolProviderGateway.GEMINI_DEFAULT_MODEL }
        return if (clean == SolProviderGateway.GEMINI_DEFAULT_MODEL) {
            defaultModel
        } else {
            Firebase.ai.generativeModel(clean)
        }
    }

    suspend fun generateText(
        prompt: String,
        modelId: String = SolProviderGateway.GEMINI_DEFAULT_MODEL,
        timeoutMs: Long = 60_000L,
    ): Result<String> {
        return try {
            val response = withTimeout(timeoutMs) {
                modelFor(modelId).generateContent(prompt)
            }
            val text = response.text
            if (!text.isNullOrBlank()) {
                Result.success(text)
            } else {
                Result.failure(IllegalStateException("Model returned an empty response."))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(AI_TAG, "Firebase AI generation timed out", e)
            Result.failure(IllegalStateException("Generation timed out after ${timeoutMs / 1000} seconds. Please try again.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AI_TAG, "Firebase AI generation failed", e)
            Result.failure(e)
        }
    }

    fun generateTextStream(
        prompt: String,
        modelId: String = SolProviderGateway.GEMINI_DEFAULT_MODEL,
        timeoutMs: Long = 60_000L,
    ): Flow<String> = flow {
        try {
            withTimeout(timeoutMs) {
                modelFor(modelId).generateContentStream(prompt).collect { chunk ->
                    val chunkText = chunk.text.orEmpty()
                    if (chunkText.isNotEmpty()) {
                        emit(chunkText)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(AI_TAG, "Firebase AI streaming timed out", e)
            throw IllegalStateException("Streaming timed out after ${timeoutMs / 1000} seconds.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AI_TAG, "Firebase AI streaming failed", e)
            throw e
        }
    }
}

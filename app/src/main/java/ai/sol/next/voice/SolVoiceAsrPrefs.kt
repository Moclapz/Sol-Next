/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.voice

import ai.sol.next.personal.SolLocalCipher
import android.content.Context
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Optional dedicated speech-recognition key (e.g. SiliconFlow SenseVoice / OpenAI / Groq) used alongside text-only LLMs. */
data class VoiceAsrConfig(
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
) {
    val configured: Boolean get() = baseUrl.isNotBlank() && apiKey.isNotBlank()
    override fun toString(): String = "VoiceAsrConfig(baseUrl=$baseUrl, model=$model, key=${if (apiKey.isBlank()) "none" else "***"})"
}

/** Voice-owned encrypted store for the optional independent ASR key (Android KeyStore AES-GCM). */
class SolVoiceAsrPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val cipher by lazy { SolLocalCipher("sol-next-voice-asr-aes") }

    private val _state = MutableStateFlow(load())
    val state: StateFlow<VoiceAsrConfig> = _state.asStateFlow()

    fun save(baseUrl: String, apiKey: String, model: String = ""): Boolean {
        val url = SolCloudAsrClient.normalizeBaseUrl(baseUrl)
        val key = apiKey.trim()
        if (url.isBlank() || key.isBlank() || !SolCloudAsrClient.isAllowedAsrUrl(url)) return false
        val enc = runCatching {
            Base64.encodeToString(cipher.encrypt(key.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }.getOrNull() ?: return false
        prefs.edit().putString(K_URL, url).putString(K_KEY, enc).putString(K_MODEL, model.trim()).apply()
        _state.value = VoiceAsrConfig(url, key, model.trim())
        return true
    }

    fun clear() {
        prefs.edit().clear().apply()
        _state.value = VoiceAsrConfig()
    }

    private fun load(): VoiceAsrConfig {
        val url = prefs.getString(K_URL, "").orEmpty()
        val enc = prefs.getString(K_KEY, "").orEmpty()
        if (url.isBlank() || enc.isBlank() || !SolCloudAsrClient.isAllowedAsrUrl(url)) return VoiceAsrConfig()
        val key = runCatching {
            cipher.decrypt(Base64.decode(enc, Base64.NO_WRAP)).toString(Charsets.UTF_8)
        }.getOrDefault("")
        return VoiceAsrConfig(url, key, prefs.getString(K_MODEL, "").orEmpty())
    }

    private companion object {
        const val PREFS = "sol_next_voice_asr"
        const val K_URL = "asr_base_url"
        const val K_KEY = "asr_key_enc_v1"
        const val K_MODEL = "asr_model"
    }
}

package com.zmail.feature.settings

import com.zmail.core.sync.translation.AiEndpointPolicy

/**
 * Pure state holder binding an unsaved API key draft strictly to the normalized HTTPS endpoint
 * (scheme + host + port + normalized path) for which it was entered.
 * Changing the endpoint (host, port, path, or validity) clears the draft key immediately so it
 * can never be accidentally saved or sent during connection testing against a different endpoint.
 */
data class AiDraftKeyState(
    val value: String = "",
    val boundEndpoint: String = "",
    val clearedForEndpointChange: Boolean = false
) {
    fun onKeyChanged(newKey: String, currentBaseUrl: String): AiDraftKeyState {
        if (newKey.isEmpty()) {
            return AiDraftKeyState(value = "", boundEndpoint = "", clearedForEndpointChange = false)
        }
        val endpoint = normalizeEndpoint(currentBaseUrl)
        return AiDraftKeyState(
            value = newKey,
            boundEndpoint = endpoint,
            clearedForEndpointChange = false
        )
    }

    fun onBaseUrlChanged(newBaseUrl: String): AiDraftKeyState {
        if (value.isEmpty()) {
            // Preserve the notice until the user enters a new key or saves/clears.
            return this
        }
        val nextEndpoint = normalizeEndpoint(newBaseUrl)
        return if (nextEndpoint == boundEndpoint) {
            this
        } else {
            AiDraftKeyState(
                value = "",
                boundEndpoint = "",
                clearedForEndpointChange = true
            )
        }
    }

    fun cleared(): AiDraftKeyState = AiDraftKeyState()

    /**
     * Returns `Pair(keyToSend, boundEndpoint)` only when the draft key matches `currentBaseUrl`.
     * Returns `null` if the draft key is blank OR does not match `currentBaseUrl`.
     */
    fun matchedFor(currentBaseUrl: String): Pair<String, String>? {
        if (value.isBlank()) return null
        val target = normalizeEndpoint(currentBaseUrl)
        if (target.isEmpty() || boundEndpoint.isEmpty() || target != boundEndpoint) return null
        return value.trim() to target
    }

    fun matches(currentBaseUrl: String): Boolean = matchedFor(currentBaseUrl) != null

    companion object {
        fun normalizeEndpoint(rawBaseUrl: String): String =
            AiEndpointPolicy.validateAndNormalize(rawBaseUrl).getOrNull()?.chatCompletionsUrl.orEmpty()
    }
}

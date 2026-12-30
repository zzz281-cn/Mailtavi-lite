package com.zmail.core.graph

import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.OutlookGrant
import com.zmail.core.model.TokenRefreshOutcome
import com.zmail.core.model.TokenRenewalPolicy
import com.zmail.core.network.readBoundedUtf8
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.network.BucketedRateLimiter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

class OAuthInvalidGrantException(
    message: String,
    val scopeDenied: Boolean = false,
    val errorCode: String? = null
) : IOException(message)

class OAuthHttpException(
    message: String,
    val httpStatus: Int,
    val retryAfterMs: Long? = null,
    val errorCode: String? = null,
    val isRateLimited: Boolean = httpStatus == 429,
    val isTransient: Boolean = httpStatus == 429 || httpStatus in 500..599
) : IOException(message)

data class PkcePair(
    val codeVerifier: String,
    val codeChallenge: String
)

@Serializable
private data class OAuthTokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 3600L,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null
)

/**
 * Microsoft OAuth 2.0 v2 PKCE + Refresh Token client for Outlook / Hotmail / Microsoft 365.
 * Strictly separates Graph and IMAP resource scopes to avoid `AADSTS70011`.
 */
class OutlookOAuthClient(
    private val socketFactory: RoutedSocketFactory = RoutedSocketFactory(),
    private val authorizeEndpoint: String = DEFAULT_AUTHORIZE_ENDPOINT,
    private val tokenEndpoint: String = DEFAULT_TOKEN_ENDPOINT,
    private val rateLimiter: BucketedRateLimiter = BucketedRateLimiter()
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun generatePkce(): PkcePair {
        val verifierBytes = ByteArray(32)
        SecureRandom().nextBytes(verifierBytes)
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        return PkcePair(codeVerifier = verifier, codeChallenge = challenge)
    }

    fun buildAuthorizeUrl(
        clientId: String = DEFAULT_CLIENT_ID,
        redirectUri: String = DEFAULT_REDIRECT_URI,
        codeChallenge: String,
        state: String,
        imapScopeMode: Boolean = false,
        loginHint: String? = null
    ): String {
        val scope = if (imapScopeMode) IMAP_SCOPE else GRAPH_SCOPE
        return buildString {
            append(authorizeEndpoint)
            append("?client_id=").append(enc(clientId))
            append("&response_type=code")
            append("&redirect_uri=").append(enc(redirectUri))
            append("&response_mode=query")
            append("&scope=").append(enc(scope))
            append("&code_challenge=").append(enc(codeChallenge))
            append("&code_challenge_method=S256")
            append("&state=").append(enc(state))
            append("&prompt=select_account")
            if (!loginHint.isNullOrBlank()) {
                append("&login_hint=").append(enc(loginHint.trim()))
            }
        }
    }

    suspend fun exchangeCode(
        clientId: String = DEFAULT_CLIENT_ID,
        code: String,
        codeVerifier: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
        proxy: ProxyConfig = ProxyConfig.DIRECT,
        imapScopeMode: Boolean = false
    ): TokenRefreshOutcome = withContext(Dispatchers.IO) {
        val scope = if (imapScopeMode) IMAP_SCOPE else GRAPH_SCOPE
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("code_verifier", codeVerifier)
            .add("scope", scope)
            .build()
        postTokenRequest(form, oldRefreshToken = null, proxy = proxy)
    }

    suspend fun refreshToken(
        clientId: String?,
        refreshToken: String,
        scopeOverride: String? = null,
        imapScopeMode: Boolean = false,
        proxy: ProxyConfig = ProxyConfig.DIRECT
    ): TokenRefreshOutcome = withContext(Dispatchers.IO) {
        val resolvedClientId = clientId?.takeIf { it.isNotBlank() } ?: DEFAULT_CLIENT_ID
        val scope = scopeOverride?.takeIf { it.isNotBlank() }
            ?: if (imapScopeMode) IMAP_SCOPE else GRAPH_SCOPE

        val form = FormBody.Builder()
            .add("client_id", resolvedClientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("scope", scope)
            .build()
        postTokenRequest(form, oldRefreshToken = refreshToken, proxy = proxy)
    }

    private suspend fun postTokenRequest(
        formBody: FormBody,
        oldRefreshToken: String?,
        proxy: ProxyConfig
    ): TokenRefreshOutcome {
        val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
        val req = Request.Builder()
            .url(tokenEndpoint)
            .post(formBody)
            .build()

        return rateLimiter.withPermit(proxy.bucketIdentity, req.url.host) {
            client.newCall(req).execute().use { resp ->
                val rawBody = resp.body?.source()?.readBoundedUtf8(1024L * 1024).orEmpty()
                val parsed = runCatching { json.decodeFromString<OAuthTokenResponse>(rawBody) }.getOrNull()

                if (!resp.isSuccessful || parsed?.accessToken.isNullOrBlank()) {
                    val errCode = parsed?.error.orEmpty().takeIf { it.isNotBlank() }
                    val safeDesc = TokenRenewalPolicy.sanitizeHistoryMessage(parsed?.errorDescription)
                        .ifBlank { errCode ?: "HTTP ${resp.code}" }
                    val retryAfterMs = TokenRenewalPolicy.parseRetryAfterMs(resp.header("Retry-After"))
                    if (errCode in setOf("invalid_grant", "interaction_required", "consent_required", "unauthorized_client")) {
                        val denied = errCode == "invalid_grant" && OutlookGrant.scopeDenied(parsed?.errorDescription.orEmpty())
                        val hint = when {
                            denied -> OutlookGrant.SCOPE_HINT
                            errCode == "unauthorized_client" -> "请检查应用客户端 ID 和授权配置"
                            else -> OutlookGrant.LOGIN_HINT
                        }
                        throw OAuthInvalidGrantException("$hint ($errCode)", scopeDenied = denied, errorCode = errCode)
                    }
                    if (resp.code == 429) {
                        val waitHint = retryAfterMs?.let { "（建议等待 ${it / 1000}s）" }.orEmpty()
                        throw OAuthHttpException(
                            message = "微软服务限流 HTTP 429$waitHint",
                            httpStatus = 429,
                            retryAfterMs = retryAfterMs,
                            errorCode = errCode ?: "rate_limited",
                            isRateLimited = true,
                            isTransient = true
                        )
                    }
                    if (resp.code in 500..599) {
                        throw OAuthHttpException(
                            message = "微软授权服务暂不可用 (HTTP ${resp.code})",
                            httpStatus = resp.code,
                            retryAfterMs = retryAfterMs,
                            errorCode = errCode,
                            isRateLimited = false,
                            isTransient = true
                        )
                    }
                    throw OAuthHttpException(
                        message = "OAuth Token 请求失败: $safeDesc",
                        httpStatus = resp.code,
                        retryAfterMs = retryAfterMs,
                        errorCode = errCode,
                        isRateLimited = false,
                        isTransient = resp.code == 408
                    )
                }

                val returnedRt = parsed!!.refreshToken?.takeIf { it.isNotBlank() }
                val rotated = oldRefreshToken != null && returnedRt != null && returnedRt != oldRefreshToken
                TokenRefreshOutcome(
                    accessToken = parsed.accessToken!!,
                    newRefreshToken = returnedRt ?: oldRefreshToken,
                    rotated = rotated,
                    expiresInSeconds = parsed.expiresIn
                )
            }
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    companion object {
        // Default public client ID matching outlookEmail / Thunderbird-compatible personal OAuth setup
        const val DEFAULT_CLIENT_ID = "24d9a0ed-8787-4584-883c-2fd79308940a"
        const val DEFAULT_REDIRECT_URI = "zmail://oauth/callback"
        const val DEFAULT_AUTHORIZE_ENDPOINT = "https://login.microsoftonline.com/common/oauth2/v2.0/authorize"
        const val DEFAULT_TOKEN_ENDPOINT = "https://login.microsoftonline.com/common/oauth2/v2.0/token"

        const val GRAPH_SCOPE = "offline_access Mail.Read Mail.ReadWrite Mail.Send User.Read"
        const val IMAP_SCOPE = "offline_access https://outlook.office.com/IMAP.AccessAsUser.All https://outlook.office.com/SMTP.Send"

        fun extractEmailFromJwt(jwt: String): String? {
            val parts = jwt.split('.')
            if (parts.size < 2) return null
            return runCatching {
                val payloadBytes = Base64.getUrlDecoder().decode(parts[1])
                val obj = Json
                    .parseToJsonElement(String(payloadBytes, StandardCharsets.UTF_8))
                    .jsonObject
                listOf("preferred_username", "upn", "email", "unique_name")
                    .firstNotNullOfOrNull { key ->
                        obj[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { '@' in it }
                    }
                    ?.lowercase()
            }.getOrNull()
        }
    }
}

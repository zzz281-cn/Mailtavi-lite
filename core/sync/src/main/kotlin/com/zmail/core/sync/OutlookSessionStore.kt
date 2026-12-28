package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.SecretType
import com.zmail.core.model.TokenRefreshOutcome
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal class StaleAuthorizationException : IllegalStateException("邮箱授权已变更，请重新刷新")

/** Prevent a late network response from replacing newer settings or credentials. */
internal class OutlookSessionStore(
    private val db: ZmailDatabase,
    private val secrets: SecretRepository
) {
    private suspend fun stillCurrent(source: AccountEntity, originalToken: String): Boolean {
        val live = db.accountDao().getById(source.id) ?: return false
        return live.status != AccountStatus.DISABLED.name && live.protocol == source.protocol &&
            live.clientId == source.clientId && live.scopeMode == source.scopeMode &&
            live.preferredChannel == source.preferredChannel &&
            secrets.getSecret(source.id, SecretType.REFRESH_TOKEN) == originalToken
    }

    suspend fun accept(
        source: AccountEntity,
        originalToken: String,
        resource: String,
        graphScope: String?,
        result: TokenRefreshOutcome,
        now: Long = System.currentTimeMillis()
    ) = withContext(NonCancellable) {
        db.withTransaction {
            if (!stillCurrent(source, originalToken)) throw StaleAuthorizationException()
            val id = source.id
            val dao = db.accountDao()
            val rotated = result.newRefreshToken?.takeIf { result.rotated && it.isNotBlank() }
            if (rotated != null) secrets.putSecret(id, SecretType.REFRESH_TOKEN, rotated)
            secrets.putSecret(id, SecretType.ACCESS_TOKEN, result.accessToken)
            if (graphScope != null) dao.rememberScope(id, graphScope)
            dao.updateAccessTokenCache(id, now + result.expiresInSeconds.coerceAtLeast(0L) * 1000L, resource, now)
            dao.updateTokenRefreshResult(
                accountId = id,
                rtExpiresAt = if (rotated == null) source.rtExpiresAt else now + HybridMailBackend.DEFAULT_RT_LIFETIME_MS,
                lastRefreshAt = now,
                lastRotatedAt = if (rotated == null) source.lastRotatedAt else now,
                status = AccountStatus.ACTIVE.name,
                error = null
            )
        }
    }

    suspend fun recordFailure(source: AccountEntity, originalToken: String, status: AccountStatus, error: String?) {
        db.withTransaction {
            if (stillCurrent(source, originalToken)) {
                db.accountDao().updateTokenRefreshResult(source.id, source.rtExpiresAt, System.currentTimeMillis(),
                    source.lastRotatedAt, status.name, error?.take(180))
            }
        }
    }
}

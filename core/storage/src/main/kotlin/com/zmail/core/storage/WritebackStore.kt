package com.zmail.core.storage

import androidx.room.withTransaction
import com.zmail.core.model.WritebackAction

/** A receipt identifies the exact queue rows, even if the same message is deleted again. */
class PendingDelete internal constructor(
    internal val queueIds: List<Long>,
    val messageIds: Set<Long>,
    val expiresAt: Long
)

/** The optimistic flag, the queue entry and the unread badge are one durable edit. */
class WritebackStore(
    private val db: ZmailDatabase,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val queue get() = db.writebackDao()
    private val messages get() = db.messageDao()

    suspend fun enqueueFlags(
        items: List<Pair<Long, Long>>,
        action: WritebackAction,
        value: Boolean
    ): Int = db.withTransaction {
        require(action == WritebackAction.SET_SEEN || action == WritebackAction.SET_STARRED)
        val valid = applyLocalEdit(items, action, value)
        enqueue(valid, action, value.toString(), clock())
        valid.size
    }

    suspend fun enqueueDeletes(items: List<Pair<Long, Long>>, windowMs: Long): PendingDelete? = db.withTransaction {
        val valid = applyLocalEdit(items, WritebackAction.DELETE, true)
        if (valid.isEmpty()) return@withTransaction null
        // Do not spend the undo window waiting for a competing transaction or computing badges.
        val deadline = clock() + windowMs
        val queueIds = enqueue(valid, WritebackAction.DELETE, "{}", deadline)
        PendingDelete(queueIds, valid.mapTo(hashSetOf()) { it.id }, deadline)
    }

    private suspend fun enqueue(
        valid: List<MessageAccountPair>, action: WritebackAction, payload: String, due: Long
    ): List<Long> = if (valid.isEmpty()) emptyList() else queue.insertAll(valid.map {
        WritebackQueueEntity(accountId = it.accountId, messageId = it.id, action = action.name,
            payloadJson = payload, executeAfterUtc = due)
    })

    private suspend fun applyLocalEdit(
        items: List<Pair<Long, Long>>, action: WritebackAction, value: Boolean
    ): List<MessageAccountPair> {
        val requested = items.toHashSet()
        val accepted = mutableListOf<MessageAccountPair>()
        for (chunk in items.map { it.second }.distinct().chunked(BATCH_SIZE)) {
            val valid = messages.getVisibleOwners(chunk).filter { (it.accountId to it.id) in requested }
            if (valid.isEmpty()) continue
            val ownedIds = valid.map { it.id }
            when (action) {
                WritebackAction.SET_SEEN -> messages.setSeen(ownedIds, value)
                WritebackAction.SET_STARRED -> messages.setStarred(ownedIds, value)
                WritebackAction.DELETE -> messages.setLocalDeleted(ownedIds, true)
                WritebackAction.MOVE -> error("Move requires a destination")
            }
            queue.cancelForMessages(ownedIds, action.name)
            accepted.addAll(valid)
        }
        if (action != WritebackAction.SET_STARRED) refreshUnread(accepted.mapTo(hashSetOf()) { it.accountId })
        return accepted
    }

    suspend fun undoDeletes(attempt: PendingDelete): Int = db.withTransaction {
        val now = clock()
        if (now >= attempt.expiresAt) return@withTransaction 0
        val undoable = attempt.queueIds.chunked(BATCH_SIZE).flatMap { queue.undoableDeletes(it, now) }
        restoreDeleted(undoable)
        undoable.size
    }

    suspend fun clearFailed(): Int = db.withTransaction {
        val deleted = queue.failedDeletes()
        val count = queue.clearFailed()
        restoreDeleted(deleted, removePending = false)
        count
    }

    private suspend fun restoreDeleted(items: List<MessageAccountPair>, removePending: Boolean = true) {
        for (chunk in items.map { it.id }.chunked(BATCH_SIZE)) {
            if (removePending) queue.cancelForMessages(chunk, WritebackAction.DELETE.name)
            messages.setLocalDeleted(chunk, false)
        }
        refreshUnread(items.mapTo(mutableSetOf()) { it.accountId })
    }

    private suspend fun refreshUnread(ids: Set<Long>) {
        for (id in ids) db.accountDao().updateUnreadCount(id, messages.countLocalInboxUnread(id))
    }

    private companion object {
        const val BATCH_SIZE = 400
    }
}

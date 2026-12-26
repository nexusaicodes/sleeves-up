package com.checkin.app.testing

import com.checkin.app.data.local.OutboxDao
import com.checkin.app.data.local.OutboxEntity
import com.checkin.app.data.local.SyncPositionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In-memory `outbox` and `sync_position`; sync is off until a test sets [syncOn]. */
class FakeOutboxDao : OutboxDao {
    private val entries = MutableStateFlow<List<OutboxEntity>>(emptyList())
    private val positionRow = MutableStateFlow<SyncPositionEntity?>(null)

    val queued: List<OutboxEntity> get() = entries.value.sortedBy { it.id }

    /** Turns sync on as setup's last transaction does: a position row, from which every write is queued. */
    fun syncOn() {
        positionRow.value = SyncPositionEntity(TEST_DEVICE_ID, 0L, 0L, "anchor")
    }

    override suspend fun insert(entry: OutboxEntity) {
        entries.value = entries.value + entry
    }

    override suspend fun all(): List<OutboxEntity> = queued

    override suspend fun count(): Int = entries.value.size

    override fun countFlow(): Flow<Int> = entries.map { it.size }

    override suspend fun delete(ids: List<String>): Int {
        val before = entries.value.size
        entries.value = entries.value.filterNot { it.id in ids }
        return before - entries.value.size
    }

    override suspend fun clear() {
        entries.value = emptyList()
    }

    override suspend fun position(): SyncPositionEntity? = positionRow.value

    override fun isOnFlow(): Flow<Boolean> = positionRow.map { it != null }

    override suspend fun insertPosition(position: SyncPositionEntity) {
        positionRow.value = position
    }

    override suspend fun setApplied(appliedSeq: Long): Int = update { it.copy(appliedSeq = appliedSeq) }

    override suspend fun setPosition(appliedSeq: Long, anchorSeq: Long, anchorId: String): Int =
        update { it.copy(appliedSeq = appliedSeq, anchorSeq = anchorSeq, anchorId = anchorId) }

    override suspend fun clearPosition() {
        positionRow.value = null
    }

    private fun update(change: (SyncPositionEntity) -> SyncPositionEntity): Int {
        val row = positionRow.value ?: return 0
        positionRow.value = change(row)
        return 1
    }
}

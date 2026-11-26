package com.firepay.app.data

import com.firepay.app.core.VoucherPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class Profile(val uid: String, val name: String, val upi: String, val publicKey: String)

@Serializable
data class RiskNote(val level: String, val messages: List<String>, val engine: String)

@Serializable
data class LedgerEntry(
    val id: String,
    val direction: String, // "sent" | "received"
    val code: String,
    val hash: String,
    val payload: VoucherPayload,
    val status: String, // "pending" | "synced" | "settled"
    val createdAt: Long,
    val syncedAt: Long? = null,
    /** Buyer side: the merchant account that claimed this voucher, once known. */
    val merchantUid: String? = null,
    val risk: RiskNote? = null,
    val receiptTotal: Double? = null,
)

@Serializable
data class KnownMerchant(val name: String, val upi: String? = null, val uid: String? = null, val lastSeen: Long)

@Serializable
data class StoreState(
    val profile: Profile? = null,
    val ledger: List<LedgerEntry> = emptyList(),
    val merchants: List<KnownMerchant> = emptyList(),
    val seq: Long = 0,
    val deviceId: String = "",
)

/**
 * The phone's own copy of everything: profile, voucher ledger, known shops. One JSON file,
 * written atomically, so the app works with no network at all after first setup.
 */
class Store(private val file: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<StoreState> = _state.asStateFlow()

    private fun load(): StoreState =
        runCatching { json.decodeFromString(StoreState.serializer(), file.readText()) }.getOrNull() ?: StoreState()

    suspend fun update(fn: (StoreState) -> StoreState): StoreState = mutex.withLock {
        val next = fn(_state.value)
        withContext(Dispatchers.IO) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(StoreState.serializer(), next))
            if (!tmp.renameTo(file)) error("Could not save the ledger")
        }
        _state.value = next
        next
    }

    suspend fun deviceId(): String {
        _state.value.deviceId.takeIf { it.isNotEmpty() }?.let { return it }
        return update { s -> if (s.deviceId.isNotEmpty()) s else s.copy(deviceId = UUID.randomUUID().toString().take(8)) }.deviceId
    }

    suspend fun nextSeq(): Long = update { it.copy(seq = it.seq + 1) }.seq

    suspend fun putLedger(e: LedgerEntry) = update { s ->
        s.copy(ledger = listOf(e) + s.ledger.filterNot { it.id == e.id })
    }

    suspend fun rememberMerchant(m: KnownMerchant) = update { s ->
        val old = s.merchants.firstOrNull { it.name.equals(m.name, ignoreCase = true) }
        val merged = m.copy(upi = m.upi ?: old?.upi, uid = m.uid ?: old?.uid)
        s.copy(merchants = listOf(merged) + s.merchants.filterNot { it.name.equals(m.name, ignoreCase = true) })
    }
}

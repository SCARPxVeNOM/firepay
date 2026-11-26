package com.firepay.app.data

import com.firepay.app.FirePayApp
import com.firepay.app.core.Crypto
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

// Same Firestore shapes as web/src/lib/sync.ts and web/src/lib/reconcile.ts; firestore.rules validates both apps.

data class ClaimDoc(
    val voucherId: String,
    val role: String, // "payer" | "payee"
    val uploaderUid: String,
    val deviceId: String,
    val payerUid: String,
    val merchantUid: String?,
    val payeeUpi: String,
    val amt: Long,
)

data class SettlementDoc(
    val id: String,
    val payerUid: String,
    val merchantUid: String,
    val amount: Long,
    val voucherIds: List<String>,
    val status: String, // "requested" | "paid" | "confirmed"
)

data class PublicProfile(val name: String, val upi: String, val key: String)

object Account {
    private val profiles = ConcurrentHashMap<String, PublicProfile>()

    /** Profile on this phone, if it still belongs to the signed-in Firebase user. */
    fun current(): Profile? {
        val p = FirePayApp.store.state.value.profile
        return p?.takeIf { it.uid == Firebase.auth.currentUser?.uid }
    }

    /**
     * First-run setup (needs network once): anonymous Firebase account, a Keystore signing key
     * that never leaves the phone, and its public half registered so shops can check signatures.
     */
    suspend fun create(name: String, upi: String): Profile {
        val user = Firebase.auth.currentUser ?: Firebase.auth.signInAnonymously().await().user ?: error("Sign-in failed")
        val profile = Profile(user.uid, name.trim(), upi.trim().lowercase(), Crypto.exportPublicKey(DeviceKey.ensure()))
        Firebase.firestore.collection("users").document(user.uid).set(
            mapOf(
                "name" to profile.name,
                "upi" to profile.upi,
                "key" to profile.publicKey,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        FirePayApp.store.update { it.copy(profile = profile) }
        return profile
    }

    /** Another user's public profile (name, UPI ID, registered key). Cached per session. */
    suspend fun publicProfile(uid: String): PublicProfile? {
        profiles[uid]?.let { return it }
        val d = Firebase.firestore.collection("users").document(uid).get().await()
        val p = d.getString("key")?.let { PublicProfile(d.getString("name").orEmpty(), d.getString("upi").orEmpty(), it) }
        if (p != null) profiles[uid] = p
        return p
    }
}

object Sync {
    private val db get() = Firebase.firestore
    private val running = AtomicBoolean(false)

    private fun claimId(voucherId: String, uid: String, dev: String) = "${voucherId}_${uid}_$dev"

    private fun claimFor(e: LedgerEntry, me: Profile, dev: String): Map<String, Any?> {
        val p = e.payload
        val received = e.direction == "received"
        return mapOf(
            "voucherId" to p.id,
            "role" to if (received) "payee" else "payer",
            "uploaderUid" to me.uid,
            "deviceId" to dev,
            "payerUid" to p.payer.uid,
            "merchantUid" to if (received) me.uid else p.payee.uid,
            "payeeUpi" to (if (received) me.upi else p.payee.upi.orEmpty()).lowercase(),
            "code" to e.code,
            "hash" to e.hash,
            "amt" to p.amt,
            "ts" to p.ts,
            "syncedAt" to FieldValue.serverTimestamp(),
        )
    }

    /**
     * Push every pending voucher on this phone to Firestore. Doc ids are deterministic, so
     * retries are idempotent. Returns the number synced.
     */
    suspend fun syncLedger(me: Profile): Int {
        if (!Connectivity.online.value || !running.compareAndSet(false, true)) return 0
        try {
            val store = FirePayApp.store
            val dev = store.deviceId()
            val ledger = store.state.value.ledger
            val pending = ledger.filter { it.status == "pending" }
            for (e in pending) {
                withTimeout(20_000) { db.collection("claims").document(claimId(e.id, me.uid, dev)).set(claimFor(e, me, dev)).await() }
                store.putLedger(e.copy(status = "synced", syncedAt = System.currentTimeMillis()))
            }
            // The shop may claim a voucher after the buyer synced it, so keep linking until every sent voucher has its merchant.
            if (ledger.any { it.direction == "sent" && it.merchantUid == null }) linkBuyerCopies(me, dev)
            return pending.size
        } finally {
            running.set(false)
        }
    }

    /** Tag the buyer's copy with the merchant account that claimed it, so the shop's audit can cross-check both copies. */
    private suspend fun linkBuyerCopies(me: Profile, dev: String) {
        val docs = withTimeout(20_000) { db.collection("claims").whereEqualTo("payerUid", me.uid).get().await() }.documents
        val claims = docs.mapNotNull { it.toClaim() }
        val merchantOf = claims.filter { it.role == "payee" && it.merchantUid != null }.associate { it.voucherId to it.merchantUid!! }
        for (c in claims) {
            val m = merchantOf[c.voucherId]
            if (c.role == "payer" && c.uploaderUid == me.uid && c.merchantUid == null && m != null) {
                db.collection("claims").document(claimId(c.voucherId, me.uid, c.deviceId.ifEmpty { dev })).update("merchantUid", m).await()
            }
        }
        for (e in FirePayApp.store.state.value.ledger) {
            val m = merchantOf[e.id]
            if (e.direction == "sent" && e.merchantUid == null && m != null) FirePayApp.store.putLedger(e.copy(merchantUid = m))
        }
    }

    fun watchMyClaims(payerUid: String): Flow<List<ClaimDoc>> = callbackFlow {
        val reg = db.collection("claims").whereEqualTo("payerUid", payerUid).addSnapshotListener { snap, _ ->
            if (snap != null) trySend(snap.documents.mapNotNull { it.toClaim() })
        }
        awaitClose { reg.remove() }
    }

    fun watchSettlements(field: String, uid: String): Flow<List<SettlementDoc>> = callbackFlow {
        val reg = db.collection("settlements").whereEqualTo(field, uid).addSnapshotListener { snap, _ ->
            if (snap != null) trySend(snap.documents.mapNotNull { it.toSettlement() })
        }
        awaitClose { reg.remove() }
    }

    suspend fun recordSettlement(s: SettlementDoc) {
        db.collection("settlements").document(s.id).set(
            mapOf(
                "id" to s.id,
                "payerUid" to s.payerUid,
                "merchantUid" to s.merchantUid,
                "amount" to s.amount,
                "voucherIds" to s.voucherIds,
                "status" to s.status,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
            SetOptions.merge(),
        ).await()
    }

    private fun DocumentSnapshot.toClaim(): ClaimDoc? = ClaimDoc(
        voucherId = getString("voucherId") ?: return null,
        role = getString("role") ?: return null,
        uploaderUid = getString("uploaderUid").orEmpty(),
        deviceId = getString("deviceId").orEmpty(),
        payerUid = getString("payerUid").orEmpty(),
        merchantUid = getString("merchantUid"),
        payeeUpi = getString("payeeUpi").orEmpty(),
        amt = getLong("amt") ?: 0,
    )

    @Suppress("UNCHECKED_CAST")
    private fun DocumentSnapshot.toSettlement(): SettlementDoc? = SettlementDoc(
        id = id,
        payerUid = getString("payerUid") ?: return null,
        merchantUid = getString("merchantUid") ?: return null,
        amount = getLong("amount") ?: 0,
        voucherIds = (get("voucherIds") as? List<String>).orEmpty(),
        status = getString("status").orEmpty(),
    )
}

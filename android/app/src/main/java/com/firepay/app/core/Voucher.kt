package com.firepay.app.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import java.security.PrivateKey
import java.util.Locale

// Same shape as web/src/lib/voucher.ts. Amounts are integer paise.

@Serializable
data class Payer(val uid: String, val name: String, val upi: String, val key: String)

@Serializable
data class Payee(val name: String, val upi: String? = null, val uid: String? = null)

@Serializable
data class VoucherItem(
    val n: String,
    @Serializable(with = QuantitySerializer::class) val q: Double,
    val p: Long? = null,
)

@Serializable
data class VoucherPayload(
    val v: Int = 1,
    val id: String,
    val ts: Long,
    val seq: Long,
    val dev: String,
    val payer: Payer,
    val payee: Payee,
    val amt: Long,
    val cur: String = "INR",
    val items: List<VoucherItem> = emptyList(),
    val note: String = "",
    val risk: String = "L",
)

data class SignedVoucher(
    val payload: VoucherPayload,
    /** Exact JSON that was signed. Verification runs over these bytes. */
    val body: String,
    val sig: String,
    /** Compact transport form for QR / paste: FPV1.<b64url(body)>.<sig> */
    val code: String,
    val hash: String,
)

sealed interface Decoded {
    data class Ok(val voucher: SignedVoucher) : Decoded
    data class Bad(val reason: String) : Decoded
}

val VoucherJson = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
}

object Vouchers {
    private const val PREFIX = "FPV1"

    fun sign(payload: VoucherPayload, key: PrivateKey): SignedVoucher {
        val body = VoucherJson.encodeToString(VoucherPayload.serializer(), payload)
        val bytes = body.toByteArray(Charsets.UTF_8)
        val sig = Crypto.sign(key, bytes)
        return SignedVoucher(payload, body, sig, "$PREFIX.${Crypto.b64url(bytes)}.$sig", Crypto.sha256(bytes))
    }

    /** Decode and cryptographically verify a voucher code. Works fully offline. */
    fun decode(code: String): Decoded {
        val parts = code.trim().split(".")
        if (parts.size != 3 || parts[0] != PREFIX) return Decoded.Bad("Not a FirePay voucher")
        val bytes = try {
            Crypto.unb64url(parts[1])
        } catch (e: IllegalArgumentException) {
            return Decoded.Bad("Voucher is corrupted")
        }
        val body = bytes.toString(Charsets.UTF_8)
        val payload = try {
            VoucherJson.decodeFromString(VoucherPayload.serializer(), body)
        } catch (e: Exception) {
            return Decoded.Bad("Voucher is corrupted")
        }
        if (payload.v != 1 || payload.payer.key.isBlank() || payload.amt <= 0) {
            return Decoded.Bad("Voucher format is invalid")
        }
        if (!Crypto.verify(payload.payer.key, bytes, parts[2])) {
            return Decoded.Bad("Signature check failed — voucher was tampered with")
        }
        return Decoded.Ok(SignedVoucher(payload, body, parts[2], code.trim(), Crypto.sha256(bytes)))
    }
}

/** Writes whole quantities as integers ("2", not "2.0") so web and Android vouchers read the same. */
object QuantitySerializer : KSerializer<Double> {
    override val descriptor = PrimitiveSerialDescriptor("Quantity", PrimitiveKind.DOUBLE)

    override fun serialize(encoder: Encoder, value: Double) {
        val whole = value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e15
        if (encoder is JsonEncoder && whole) encoder.encodeJsonElement(JsonPrimitive(value.toLong()))
        else encoder.encodeDouble(value)
    }

    override fun deserialize(decoder: Decoder): Double = decoder.decodeDouble()
}

/** ₹ with Indian digit grouping (1,80,000), done by hand so the JVM and Android agree. */
fun rupees(paise: Long): String {
    val abs = kotlin.math.abs(paise)
    val whole = (abs / 100).toString()
    val grouped = if (whole.length <= 3) whole
    else whole.dropLast(3).reversed().chunked(2).joinToString(",").reversed() + "," + whole.takeLast(3)
    val fraction = abs % 100
    return (if (paise < 0) "-" else "") + "₹" + grouped + if (fraction != 0L) String.format(Locale.US, ".%02d", fraction) else ""
}

fun toPaise(rupeeAmount: Double): Long = Math.round(rupeeAmount * 100)

fun formatQty(q: Double): String = if (q % 1.0 == 0.0) q.toLong().toString() else q.toString()

package com.firepay.app.ai

import android.graphics.Bitmap
import com.firepay.app.core.BillItem
import com.firepay.app.core.ParsedBill
import com.firepay.app.core.RiskInput
import com.firepay.app.core.RiskLevel
import com.firepay.app.core.RiskRules
import com.firepay.app.core.RiskSignal
import com.firepay.app.core.RuleParse
import com.firepay.app.core.formatQty
import com.firepay.app.data.Config
import com.firepay.app.data.Connectivity
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.annotations.Generable
import com.google.firebase.ai.annotations.Guide
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------
// 1. Hinglish billing: on-device first (free, private, offline), cloud fallback.
// ---------------------------------------------------------------------------

@Generable
@Serializable
data class BillDraft(
    @Guide(description = "Total amount in rupees as a number; 0 if no amount was said") val amount: Double,
    @Guide(description = "Shop or person being paid, in Title Case; empty if not mentioned") val payee: String,
    @Guide(description = "Each item bought, with its English name") val items: List<BillDraftItem>,
    @Guide(description = "Short English note for the voucher, like '2 Milk, 1 Bread'") val note: String,
    @Guide(description = "Friends to split the bill with, if any") val splitWith: List<String>,
) {
    companion object
}

@Generable
@Serializable
data class BillDraftItem(
    @Guide(description = "Item name in English") val name: String,
    @Guide(description = "Quantity") val qty: Double,
) {
    companion object
}

@OptIn(PublicPreviewAPI::class)
object BillReader {
    private const val SYSTEM = """You turn quick spoken or typed payment notes from India into a payment voucher.
Input is often Hinglish (Hindi words in Latin script mixed with English) and may contain number words.
Rules:
- amount: the total in rupees as a number. "dedh sau" = 150, "dhai sau" = 250, "paanch sau" = 500, "hazaar" = 1000, "180 rs" = 180.
- payee: the shop or person receiving money, in Title Case, e.g. "Ramesh Kirana". Empty string if not mentioned.
- items: each item with quantity. "2 doodh" -> {"name":"Milk","qty":2}. Translate Hindi item names to English (doodh=Milk, anda=Egg, chai=Tea, sabzi=Vegetables, aata=Flour, chawal=Rice).
- note: a short English summary like "2 Milk, 1 Bread".
- splitWith: names of friends if the user asks to split (e.g. "split with Rahul and Priya"), else [].
Never invent an amount. Return only JSON."""

    val model by lazy { Hybrid.model(InferenceMode.PREFER_ON_DEVICE, Config.string("cloud_parse_model"), SYSTEM) }

    suspend fun read(text: String): Timed<ParsedBill> = try {
        val r = Hybrid.timed(Task.PARSE, failedOn = Engine.IN_CLOUD) { model.generateObject(BillDraft.firebaseAISchema(), text) }
        Timed(normalise(r.value, text), r.engine, r.ms)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // No on-device model AND no network: the deterministic parser keeps the app usable.
        Hybrid.rules(Task.PARSE, "offline fallback") { RuleParse.parse(text) }
    }

    private fun normalise(b: BillDraft, raw: String): ParsedBill {
        val fallback = RuleParse.parse(raw)
        val items = b.items.filter { it.name.isNotBlank() }.map { BillItem(it.name, it.qty) }
        return ParsedBill(
            amount = if (b.amount > 0) b.amount else fallback.amount,
            payee = b.payee.ifBlank { fallback.payee }.trim(),
            items = items,
            note = b.note.ifBlank { items.joinToString(", ") { "${formatQty(it.qty)} ${it.name}" } }.ifBlank { fallback.note }.trim(),
            splitWith = b.splitWith,
        )
    }
}

// ---------------------------------------------------------------------------
// 2. Pre-approval risk gate: STRICTLY on-device. Spending history never leaves the phone,
//    and the language check runs in ONLY_ON_DEVICE mode so the SDK can never route it to
//    the cloud. Without a local model it falls back to keyword rules, never to the cloud.
// ---------------------------------------------------------------------------

@Generable
@Serializable
data class PressureRead(
    @Guide(description = "How much scam or coercion pressure the note shows", enumValues = ["none", "some", "strong"]) val pressure: String,
    @Guide(description = "Short phrases describing the cues found") val cues: List<String>,
) {
    companion object
}

data class RiskReport(val level: RiskLevel, val signals: List<RiskSignal>, val engine: Engine, val ms: Long)

@OptIn(PublicPreviewAPI::class)
object RiskGate {
    private const val SYSTEM = """You check a payment note written by a buyer in India (English or Hinglish) for scam or coercion cues
before they approve an offline payment. Cues include: urgency or threats ("jaldi", "abhi", "warna", "police", "account block"),
KYC/refund/lottery/prize/cashback bait, someone on a call asking to pay, requests to pay a stranger to "receive" money,
OTP/PIN sharing, or pressure from a third party. Ordinary shopping notes like "2 milk 1 bread" have pressure "none".
Return only JSON."""

    val model by lazy { Hybrid.model(InferenceMode.ONLY_ON_DEVICE, "unused-only-on-device", SYSTEM) }

    suspend fun assess(input: RiskInput, text: String): RiskReport {
        val signals = RiskRules.numericSignals(input).toMutableList()
        var engine = Engine.RULES
        var ms = 0L
        val note = text.trim()
        if (note.isNotEmpty()) {
            try {
                val r = Hybrid.timed(Task.RISK, failedOn = Engine.ON_DEVICE) {
                    model.generateObject(PressureRead.firebaseAISchema(), "Payment note: \"$note\"\nPayee: \"${input.payee}\"")
                }
                engine = r.engine
                ms = r.ms
                if (r.value.pressure != "none") {
                    signals += RiskSignal(
                        "scam_cue",
                        if (r.value.pressure == "strong") RiskLevel.H else RiskLevel.M,
                        if (r.value.cues.isNotEmpty()) "Pressure cues: ${r.value.cues.take(3).joinToString(", ")}" else "Note reads like pressure to pay",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val r = Hybrid.rules(Task.RISK, "keyword fallback") { RiskRules.scamWords(note) }
                ms = r.ms
                if (r.value.isNotEmpty()) {
                    signals += RiskSignal(
                        "scam_cue",
                        if (r.value.size > 1) RiskLevel.H else RiskLevel.M,
                        "Pressure words: ${r.value.take(3).joinToString(", ")}",
                    )
                }
            }
        }
        return RiskReport(RiskRules.overall(signals), signals, engine, ms)
    }
}

// ---------------------------------------------------------------------------
// 3. Handwritten bill check: cloud first (handwriting needs the larger model), a lighter
//    cloud model if that one is overloaded, and the on-device model if signal drops.
// ---------------------------------------------------------------------------

@Generable
@Serializable
data class BillPhotoRead(
    @Guide(description = "Shop name if visible, else empty") val merchant: String,
    @Guide(description = "Each line on the bill") val lineItems: List<BillPhotoLine>,
    @Guide(description = "Grand total in rupees; if none is written, the sum of the line amounts") val total: Double,
    @Guide(description = "false if the amounts cannot be read") val legible: Boolean,
) {
    companion object
}

@Generable
@Serializable
data class BillPhotoLine(
    @Guide(description = "Item name in English") val name: String,
    @Guide(description = "Quantity") val qty: Double,
    @Guide(description = "Line amount in rupees") val amount: Double,
) {
    companion object
}

@OptIn(PublicPreviewAPI::class)
object BillPhoto {
    private const val SYSTEM = """You read photos of Indian shop bills, including messy handwritten kirana slips and printed receipts.
Extract each line item (translate Hindi item names to English), its quantity and line amount in rupees, the merchant name if visible,
and the grand total in rupees. If no total is written, add up the line amounts. Set legible=false if you cannot read the amounts.
Return only JSON."""

    private val primary by lazy {
        Hybrid.model(InferenceMode.PREFER_IN_CLOUD, Config.string("cloud_vision_model"), SYSTEM, maxOutputTokens = 512)
    }
    private val backup by lazy {
        Hybrid.model(InferenceMode.ONLY_IN_CLOUD, Config.string("cloud_fallback_model"), SYSTEM, timeoutMs = 40_000, maxOutputTokens = 512)
    }

    suspend fun read(photo: Bitmap, voucherRupees: Double): Timed<BillPhotoRead> {
        val prompt = content {
            image(photo)
            text("Read this bill. The buyer is about to pay ₹$voucherRupees.")
        }
        return try {
            Hybrid.timed(Task.RECEIPT, failedOn = Engine.IN_CLOUD) { primary.generateObject(BillPhotoRead.firebaseAISchema(), prompt) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!Connectivity.online.value) throw e
            val why = "${Config.string("cloud_fallback_model")} after ${Config.string("cloud_vision_model")} failed"
            Hybrid.timed(Task.RECEIPT, failedOn = Engine.IN_CLOUD, detail = why) { backup.generateObject(BillPhotoRead.firebaseAISchema(), prompt) }
        }
    }

    /** Compared against the current voucher amount, so editing the amount re-checks without another AI call. */
    fun matches(read: BillPhotoRead, voucherRupees: Double) = read.legible && kotlin.math.abs(voucherRupees - read.total) <= 1.0
}

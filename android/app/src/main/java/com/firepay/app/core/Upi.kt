package com.firepay.app.core

import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

// Standard UPI deep links (NPCI "upi://pay" intent). FirePay never moves money itself:
// settlement always happens in the user's own UPI app.

data class UpiPayee(val upi: String, val name: String)

object Upi {
    fun link(upi: String, name: String, amountPaise: Long, note: String, ref: String? = null): String {
        val params = buildList {
            add("pa" to upi)
            add("pn" to name)
            add("am" to String.format(Locale.US, "%.2f", amountPaise / 100.0))
            add("cu" to "INR")
            add("tn" to note.take(50))
            if (ref != null) add("tr" to ref)
        }
        return "upi://pay?" + params.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
    }

    /** A shop's own UPI QR: no amount, so the buyer's app asks for one. */
    fun shopLink(upi: String, name: String): String = "upi://pay?pa=${encode(upi)}&pn=${encode(name)}&cu=INR"

    /** Parse a shop's existing UPI QR sticker (works offline: it's just text). */
    fun parseQr(text: String): UpiPayee? {
        val t = text.trim()
        if (!t.lowercase().startsWith("upi://pay?")) return null
        val q = t.substringAfter("?").split("&").mapNotNull { kv ->
            val p = kv.split("=", limit = 2)
            if (p.size == 2) decode(p[0]) to decode(p[1]) else null
        }.toMap()
        val upi = q["pa"]?.takeIf { it.isNotBlank() } ?: return null
        return UpiPayee(upi.lowercase(), q["pn"]?.takeIf { it.isNotBlank() } ?: upi.substringBefore("@"))
    }

    private val VALID = Regex("^[a-z0-9.\\-_]{2,256}@[a-z][a-z0-9.\\-]{1,63}$", RegexOption.IGNORE_CASE)

    fun isValid(s: String) = VALID.matches(s.trim())

    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun decode(s: String) = URLDecoder.decode(s, "UTF-8")
}

package com.firepay.app.core

import java.util.Locale

enum class RiskLevel { L, M, H }

data class RiskSignal(
    val kind: String, // amount | velocity | lookalike | new_payee | scam_cue | cap
    val level: RiskLevel,
    val message: String,
    val suggestion: String? = null,
)

data class SentPayment(val amountPaise: Long, val at: Long)

data class RiskInput(
    val amountPaise: Long,
    val payee: String,
    val history: List<SentPayment>,
    val merchants: List<String>,
    val maxVoucherPaise: Long,
    val dailyCapPaise: Long,
    val amountMultiplier: Double,
    val now: Long = System.currentTimeMillis(),
)

/** The numeric half of the pre-approval gate, a port of numericSignals in web/src/lib/ai/risk.ts. Always local. */
object RiskRules {
    val SCAM_WORDS = listOf(
        "kyc", "refund", "lottery", "prize", "inaam", "cashback", "otp", "pin", "police", "block", "blocked", "urgent",
        "jaldi", "turant", "warna", "fine", "penalty", "customer care", "army", "receive money", "paise milenge",
    )

    fun overall(signals: List<RiskSignal>): RiskLevel = signals.maxOfOrNull { it.level } ?: RiskLevel.L

    fun numericSignals(input: RiskInput): List<RiskSignal> {
        val out = mutableListOf<RiskSignal>()
        val sent = input.history

        if (input.amountPaise > input.maxVoucherPaise) {
            out += RiskSignal("cap", RiskLevel.H, "Above the ₹${input.maxVoucherPaise / 100} offline voucher limit")
        }
        val today = sent.filter { input.now - it.at < 24 * 3_600_000L }.sumOf { it.amountPaise }
        if (today + input.amountPaise > input.dailyCapPaise) {
            out += RiskSignal("cap", RiskLevel.H, "Would exceed today's ₹${input.dailyCapPaise / 100} offline cap")
        }

        val amounts = sent.map { it.amountPaise }.sorted()
        if (amounts.size >= 3) {
            val median = amounts[amounts.size / 2]
            if (input.amountPaise > median * input.amountMultiplier) {
                out += RiskSignal(
                    "amount",
                    if (input.amountPaise > median * input.amountMultiplier * 2) RiskLevel.H else RiskLevel.M,
                    String.format(Locale.US, "%.1f× your usual offline payment", input.amountPaise.toDouble() / median),
                )
            }
        }

        val lastTen = sent.count { input.now - it.at < 10 * 60_000L }
        if (lastTen >= 4) out += RiskSignal("velocity", RiskLevel.M, "$lastTen payments in the last 10 minutes")

        val payee = input.payee.trim()
        if (payee.isNotEmpty()) {
            val exact = input.merchants.any { it.trim().lowercase() == payee.lowercase() }
            if (!exact) {
                val near = input.merchants.firstOrNull { norm(it) == norm(payee) || similarity(norm(it), norm(payee)) >= 0.8 }
                if (near != null) {
                    out += RiskSignal("lookalike", RiskLevel.H, "\"$payee\" looks like \"$near\" but isn't the same", near)
                } else if (input.merchants.isNotEmpty()) {
                    out += RiskSignal("new_payee", RiskLevel.L, "First payment to this payee")
                }
            }
        }
        return out
    }

    fun scamWords(text: String): List<String> = text.lowercase().let { t -> SCAM_WORDS.filter { t.contains(it) } }

    /** Normalise common spoofing tricks: homoglyphs, doubled letters, punctuation. */
    fun norm(s: String): String = s.lowercase()
        .replace("0", "o")
        .replace(Regex("[1|!]"), "l")
        .replace("rn", "m")
        .replace("vv", "w")
        .replace(Regex("[^a-z]"), "")
        .replace(Regex("(.)\\1+"), "$1")

    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return 1.0 - levenshtein(a, b).toDouble() / maxOf(a.length, b.length)
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }
}

package com.firepay.app.core

data class BillItem(val name: String, val qty: Double)

data class ParsedBill(
    val amount: Double, // rupees
    val payee: String,
    val items: List<BillItem>,
    val note: String,
    val splitWith: List<String>,
)

/**
 * Deterministic Hinglish bill parser, a port of ruleParse in web/src/lib/ai/parse.ts.
 * Used when there is no on-device model and no network, so the app still works.
 */
object RuleParse {
    private val HINDI_NUM = mapOf(
        "sau" to 100.0, "hazaar" to 1000.0, "hazar" to 1000.0, "dedh" to 1.5, "dhai" to 2.5, "paanch" to 5.0,
        "panch" to 5.0, "do" to 2.0, "teen" to 3.0, "char" to 4.0, "chaar" to 4.0, "ek" to 1.0, "das" to 10.0,
        "bees" to 20.0, "pachas" to 50.0, "pachaas" to 50.0,
    )
    private val ITEM_EN = mapOf(
        "doodh" to "Milk", "dudh" to "Milk", "anda" to "Egg", "ande" to "Eggs", "chai" to "Tea", "sabzi" to "Vegetables",
        "aata" to "Flour", "atta" to "Flour", "chawal" to "Rice", "bread" to "Bread", "milk" to "Milk", "pav" to "Pav",
        "samosa" to "Samosa",
    )

    private val MONEY = Regex(
        """(?:₹|rs\.?|inr)\s*(\d+(?:\.\d+)?)|(\d+(?:\.\d+)?)\s*(?:₹|rs\.?|rupees?|rupaye|rupay)""",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_NUMBER = Regex("""\b(\d{2,6})\b""")
    private val PAYEE = Regex(
        """(?:to|ko|at)\s+([A-Za-z]+(?:\s+[A-Za-z]+)?)|([A-Z][a-z]+\s+(?:Kirana|Store|Stores|Mart|Dairy|Bakery|Tea|Chai|Medical|Auto|General))""",
    )
    private val ITEM = Regex("""\b(\d{1,2})\s+([A-Za-z]+)""")
    private val SPLIT = Regex("""split.*?with\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val SPLIT_NAMES = Regex("""\s+(?:and|aur|&)\s+|\s*,\s*""", RegexOption.IGNORE_CASE)
    private val WORD = Regex("""\w\S*""")

    fun parse(text: String): ParsedBill {
        val t = text.replace(",", " ").replace(Regex("\\s+"), " ").trim()

        var amount = MONEY.find(t)?.let { m -> (m.groups[1]?.value ?: m.groups[2]?.value)?.toDoubleOrNull() } ?: 0.0
        if (amount == 0.0) {
            val words = t.lowercase().split(" ")
            for (i in words.indices) {
                if (words[i] == "sau" || words[i].startsWith("hazar")) {
                    val mult = HINDI_NUM[words[i]] ?: 1000.0
                    val prev = words.getOrNull(i - 1)?.let { HINDI_NUM[it] ?: it.toDoubleOrNull() } ?: 1.0
                    amount = prev * mult
                    break
                }
            }
        }
        if (amount == 0.0) amount = FIRST_NUMBER.find(t)?.groupValues?.get(1)?.toDouble() ?: 0.0

        val payeeMatch = PAYEE.find(t)
        val payee = titleCase((payeeMatch?.groups?.get(1)?.value ?: payeeMatch?.groups?.get(2)?.value ?: "").trim())

        val items = ITEM.findAll(t).mapNotNull { m ->
            ITEM_EN[m.groupValues[2].lowercase()]?.let { BillItem(it, m.groupValues[1].toDouble()) }
        }.toList()

        val splitWith = SPLIT.find(t)?.groupValues?.get(1)
            ?.split(SPLIT_NAMES)?.map(::titleCase)?.filter { it.isNotBlank() }
            ?: emptyList()

        return ParsedBill(
            amount = amount,
            payee = payee,
            items = items,
            note = items.joinToString(", ") { "${formatQty(it.qty)} ${it.name}" },
            splitWith = splitWith,
        )
    }

    fun titleCase(s: String): String = WORD.replace(s) { m ->
        m.value.first().uppercase() + m.value.drop(1).lowercase()
    }
}

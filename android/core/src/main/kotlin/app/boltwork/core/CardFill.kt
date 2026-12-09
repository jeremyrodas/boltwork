package app.boltwork.core

/** The parts of a payment form, filled from a Credit Card item. */
enum class CardPart { Number, Name, GivenName, FamilyName, Expiry, ExpMonth, ExpYear, Cvv, Type }

/** A card's details as a payment form wants them. [month] and [year] are the expiry split up ("05", "2027"). */
data class CardValues(val values: Map<CardPart, String>, val month: String?, val year: String?) {
    operator fun get(part: CardPart): String? = values[part]

    /** The value for one field: a two-digit year where the field only takes two characters, "05/2027" where it takes seven. */
    fun valueFor(part: CardPart, maxLength: Int = 0): String? = when {
        part == CardPart.ExpYear && year != null && maxLength == 2 -> year.takeLast(2)
        part == CardPart.Expiry && month != null && year != null && maxLength >= 7 -> "$month/$year"
        else -> values[part]
    }
}

/**
 * Filling payment forms from Credit Card items, and which Identity is "me". The same rules as the desktop's
 * core/cardFill.ts and the Apple apps, so a checkout form is understood the same way everywhere.
 */
object CardFill {
    /**
     * The Identity that's you: the one marked "me" (the most recently changed, if a sync left two), or failing that the
     * only Identity in the vault. Its details are offered first on every form, and it names cards with no cardholder.
     */
    fun me(items: List<Item>): Item? {
        val ids = items.filter { it.category == ItemCategory.identity && it.state == ItemState.active }
        return ids.filter { it.isMe }.maxByOrNull { it.updatedAt } ?: ids.singleOrNull()
    }

    /** "2027-05", "05/27", "5/2027" → "05" and "2027". */
    fun parseExpiry(text: String): Pair<String, String>? {
        val t = text.trim()
        Regex("""^(\d{4})[-/.](\d{1,2})$""").find(t)?.let { return it.groupValues[2].padStart(2, '0') to it.groupValues[1] }
        Regex("""^(\d{1,2})\s*[-/.]\s*(\d{2}|\d{4})$""").find(t)?.let {
            val y = it.groupValues[2]
            return it.groupValues[1].padStart(2, '0') to (if (y.length == 2) "20$y" else y)
        }
        return null
    }

    /** A Credit Card item's details. A card without a cardholder takes your name. */
    fun values(card: Item, me: Item? = null): CardValues {
        fun f(id: String) = card.content.allFields.firstOrNull { it.id == id }?.value?.trim().orEmpty()
        val name = f("cardholder").ifEmpty { me?.let { IdentityFill.values(it)[IdentityPart.Name] }.orEmpty() }
        val words = name.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val exp = parseExpiry(f("expiry"))
        val out = linkedMapOf(
            CardPart.Number to f("number").filter { it.isDigit() },
            CardPart.Name to name,
            CardPart.GivenName to words.firstOrNull().orEmpty(),
            CardPart.FamilyName to words.drop(1).joinToString(" "),
            CardPart.Cvv to f("cvv"),
            CardPart.Type to f("type"),
        )
        if (exp != null) {
            out[CardPart.Expiry] = "${exp.first}/${exp.second.takeLast(2)}"
            out[CardPart.ExpMonth] = exp.first
            out[CardPart.ExpYear] = exp.second
        }
        return CardValues(out.filterValues { it.isNotEmpty() }, exp?.first, exp?.second)
    }

    private val byHint = mapOf(
        "cc-number" to CardPart.Number, "cc-name" to CardPart.Name, "cc-given-name" to CardPart.GivenName, "cc-family-name" to CardPart.FamilyName,
        "cc-exp" to CardPart.Expiry, "cc-exp-month" to CardPart.ExpMonth, "cc-exp-year" to CardPart.ExpYear, "cc-csc" to CardPart.Cvv, "cc-type" to CardPart.Type,
        // Android's autofill hints.
        "creditcardnumber" to CardPart.Number, "creditcardexpirationdate" to CardPart.Expiry, "creditcardexpirationmonth" to CardPart.ExpMonth,
        "creditcardexpirationyear" to CardPart.ExpYear, "creditcardsecuritycode" to CardPart.Cvv,
    )

    private val wordRules = listOf(
        Regex("cvv|cvc|csc|security.?code|card.?verification|cid\\b") to CardPart.Cvv,
        Regex("(card|cc).?(number|num|no\\b)|cardnumber|ccnum|credit.?card(?!.*(name|holder))|debit.?card(?!.*(name|holder))") to CardPart.Number,
        Regex("(exp|expir\\w*).?(month|mm\\b)|cc.?month|card.?month") to CardPart.ExpMonth,
        Regex("(exp|expir\\w*).?(year|yy)|cc.?year|card.?year") to CardPart.ExpYear,
        Regex("expir|exp.?date|valid.?(thru|through|until)|mm.?/?.?yy|\\bexp\\b") to CardPart.Expiry,
        Regex("(card|cc).?holder|name.?on.?(the.?)?card|card.?name|cc.?name") to CardPart.Name,
    )

    /** What a payment field asks for, from its autofill hints or autocomplete tokens, and failing those its name, id or label. */
    fun partFor(hints: List<String>, words: String): CardPart? {
        for (raw in hints) for (t in raw.lowercase().split(Regex("\\s+")).reversed()) byHint[t]?.let { return it }
        val w = words.lowercase()
        if (w.isBlank() || Regex("gift|coupon|promo|loyalty|reward").containsMatchIn(w)) return null
        return wordRules.firstOrNull { it.first.containsMatchIn(w) }?.second
    }
}

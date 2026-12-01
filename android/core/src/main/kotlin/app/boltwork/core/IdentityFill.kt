package app.boltwork.core

/** The kinds of personal details a form can ask for, filled from an Identity item. */
enum class IdentityPart { Name, GivenName, MiddleName, FamilyName, Email, Phone, Company, Street, Street2, City, State, PostalCode, Country, BirthDate }

/**
 * An Identity item's details as a form wants them. The item keeps its address as free text, so it's split
 * into street, city, state, postal code and country here ("12 Oak St\nApt 4\nSpringfield, IL 62704").
 */
object IdentityFill {
    fun values(item: Item): Map<IdentityPart, String> {
        fun f(id: String) = item.content.allFields.firstOrNull { it.id == id }?.value?.trim().orEmpty()
        val given = f("firstName")
        val middle = f("initial")
        val family = f("lastName")
        val out = linkedMapOf<IdentityPart, String>()
        out[IdentityPart.GivenName] = given
        out[IdentityPart.MiddleName] = middle
        out[IdentityPart.FamilyName] = family
        out[IdentityPart.Name] = listOf(given, middle, family).filter { it.isNotEmpty() }.joinToString(" ")
        out[IdentityPart.Email] = f("email")
        out[IdentityPart.Phone] = f("phone")
        out[IdentityPart.Company] = f("company")
        out[IdentityPart.BirthDate] = f("birthDate")
        out.putAll(address(f("address")))
        return out.filterValues { it.isNotEmpty() }
    }

    private val postal = Regex("""^(.*?)[,\s]+([A-Za-z][A-Za-z .]*?)\.?\s+(\d{5}(?:-\d{4})?|[A-Za-z]\d[A-Za-z] ?\d[A-Za-z]\d)$""")
    private val postalOnly = Regex("""^(\d{4,6}(?:-\d{3,4})?)\s+(.+)$""")

    /** Splits a free-text address. Lines it can't place stay together in the street. */
    fun address(text: String): Map<IdentityPart, String> {
        var lines = text.split('\n', ';').map { it.trim().trimEnd(',') }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyMap()
        // One line: "12 Oak St, Apt 4, Springfield, IL 62704".
        if (lines.size == 1) {
            val parts = lines[0].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 3) lines = parts.dropLast(2) + "${parts[parts.size - 2]}, ${parts.last()}"
            else if (parts.size == 2) lines = parts
        }
        val out = linkedMapOf<IdentityPart, String>()
        var rest = lines
        // A last line with no digits after a city line is the country.
        if (rest.size >= 3 && rest.last().none { it.isDigit() } && (postal.matches(rest[rest.size - 2]) || postalOnly.matches(rest[rest.size - 2]))) {
            out[IdentityPart.Country] = rest.last()
            rest = rest.dropLast(1)
        }
        val cityLine = rest.last()
        val us = postal.find(cityLine)
        val eu = postalOnly.find(cityLine)
        when {
            rest.size >= 2 && us != null -> {
                out[IdentityPart.City] = us.groupValues[1].trim().trimEnd(',')
                out[IdentityPart.State] = us.groupValues[2].trim()
                out[IdentityPart.PostalCode] = us.groupValues[3].uppercase()
                rest = rest.dropLast(1)
            }
            rest.size >= 2 && eu != null -> {
                out[IdentityPart.PostalCode] = eu.groupValues[1]
                out[IdentityPart.City] = eu.groupValues[2].trim()
                rest = rest.dropLast(1)
            }
        }
        out[IdentityPart.Street] = rest.first()
        if (rest.size > 1) out[IdentityPart.Street2] = rest.drop(1).joinToString(", ")
        return out
    }

    /**
     * What a form field asks for, from its autofill hints (Android's and the web's autocomplete tokens) and
     * failing those, its name, id or label. Null when it isn't a personal detail.
     */
    fun partFor(hints: List<String>, words: String): IdentityPart? {
        for (raw in hints) {
            val h = raw.lowercase().removePrefix("shipping ").removePrefix("billing ").trim()
            byHint[h]?.let { return it }
        }
        val w = words.lowercase()
        if (w.isBlank()) return null
        if (Regex("pass|captcha|search|coupon|promo|card|cvv|cvc|otp|code(?!.*(zip|postal))").containsMatchIn(w) && !Regex("zip|postal").containsMatchIn(w)) return null
        return wordRules.firstOrNull { it.first.containsMatchIn(w) }?.second
    }

    private val byHint = mapOf(
        "name" to IdentityPart.Name, "personname" to IdentityPart.Name,
        "given-name" to IdentityPart.GivenName, "persongivenname" to IdentityPart.GivenName,
        "additional-name" to IdentityPart.MiddleName, "personmiddlename" to IdentityPart.MiddleName, "personmiddleinitial" to IdentityPart.MiddleName,
        "family-name" to IdentityPart.FamilyName, "personfamilyname" to IdentityPart.FamilyName,
        "email" to IdentityPart.Email, "emailaddress" to IdentityPart.Email,
        "tel" to IdentityPart.Phone, "phone" to IdentityPart.Phone, "phonenumber" to IdentityPart.Phone, "phonenational" to IdentityPart.Phone,
        "organization" to IdentityPart.Company,
        "street-address" to IdentityPart.Street, "address-line1" to IdentityPart.Street, "streetaddress" to IdentityPart.Street, "postaladdress" to IdentityPart.Street,
        "address-line2" to IdentityPart.Street2, "extendedaddress" to IdentityPart.Street2, "aptnumber" to IdentityPart.Street2,
        "address-level2" to IdentityPart.City, "addresslocality" to IdentityPart.City, "addresscity" to IdentityPart.City,
        "address-level1" to IdentityPart.State, "addressregion" to IdentityPart.State, "addressstate" to IdentityPart.State,
        "postal-code" to IdentityPart.PostalCode, "postalcode" to IdentityPart.PostalCode,
        "country" to IdentityPart.Country, "country-name" to IdentityPart.Country, "addresscountry" to IdentityPart.Country,
        "bday" to IdentityPart.BirthDate, "birthdatefull" to IdentityPart.BirthDate,
    )

    private val wordRules = listOf(
        Regex("e-?mail") to IdentityPart.Email,
        Regex("phone|tel\\b|mobile|cell") to IdentityPart.Phone,
        Regex("first.?name|fname|given|forename") to IdentityPart.GivenName,
        Regex("middle.?(name|initial)|mname") to IdentityPart.MiddleName,
        Regex("last.?name|lname|surname|family.?name") to IdentityPart.FamilyName,
        Regex("company|organi[sz]ation|employer|business.?name") to IdentityPart.Company,
        Regex("full.?name|your name|^name$|\\bname\\b(?!.*(user|company|account|login))") to IdentityPart.Name,
        Regex("address.?(line)?.?2|addr2|apt|suite|unit") to IdentityPart.Street2,
        Regex("address.?(line)?.?1|addr1|street|^address$|\\baddress\\b") to IdentityPart.Street,
        Regex("city|town|locality") to IdentityPart.City,
        Regex("state|province|region|county") to IdentityPart.State,
        Regex("zip|postal|post.?code") to IdentityPart.PostalCode,
        Regex("country") to IdentityPart.Country,
        Regex("birth|bday|dob") to IdentityPart.BirthDate,
    )
}

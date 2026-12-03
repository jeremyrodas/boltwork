package app.boltwork.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdentityFillTest {
    private fun identity(vararg values: Pair<String, String>): Item {
        val blank = ItemTemplate.blankContent(ItemCategory.identity)
        val map = values.toMap()
        return Item("i", "v", blank.copy(title = "Me", fields = blank.fields.map { f -> map[f.id]?.let { f.copy(value = it) } ?: f }), createdAt = 0)
    }

    @Test fun splitsAddresses() {
        assertEquals(
            mapOf(IdentityPart.Street to "12 Oak St", IdentityPart.Street2 to "Apt 4", IdentityPart.City to "Springfield", IdentityPart.State to "IL", IdentityPart.PostalCode to "62704"),
            IdentityFill.address("12 Oak St\nApt 4\nSpringfield, IL 62704"),
        )
        assertEquals(
            mapOf(IdentityPart.Street to "12 Oak St", IdentityPart.City to "Salt Lake City", IdentityPart.State to "UT", IdentityPart.PostalCode to "84101-1234"),
            IdentityFill.address("12 Oak St, Salt Lake City, UT 84101-1234"),
        )
        assertEquals(
            mapOf(IdentityPart.Country to "Canada", IdentityPart.Street to "5 King St W", IdentityPart.City to "Toronto", IdentityPart.State to "ON", IdentityPart.PostalCode to "M5H 1A1"),
            IdentityFill.address("5 King St W\nToronto, ON M5H 1A1\nCanada"),
        )
        assertEquals(mapOf(IdentityPart.Street to "Hauptstr. 3", IdentityPart.PostalCode to "10115", IdentityPart.City to "Berlin"), IdentityFill.address("Hauptstr. 3\n10115 Berlin"))
        assertEquals(mapOf(IdentityPart.Street to "Somewhere quiet"), IdentityFill.address("Somewhere quiet"))
    }

    @Test fun valuesFromAnIdentity() {
        val v = IdentityFill.values(identity("firstName" to "Ana", "lastName" to "Ruiz", "email" to "ana@example.com", "address" to "12 Oak St\nSpringfield, IL 62704"))
        assertEquals("Ana Ruiz", v[IdentityPart.Name])
        assertEquals("Ruiz", v[IdentityPart.FamilyName])
        assertEquals("62704", v[IdentityPart.PostalCode])
        assertFalse(IdentityPart.Phone in v, "empty details aren't offered")
    }

    @Test fun recognisesFields() {
        assertEquals(IdentityPart.GivenName, IdentityFill.partFor(listOf("given-name"), ""))
        assertEquals(IdentityPart.Street, IdentityFill.partFor(listOf("shipping address-line1"), ""))
        assertEquals(IdentityPart.PostalCode, IdentityFill.partFor(listOf("postalCode"), ""))
        assertEquals(IdentityPart.FamilyName, IdentityFill.partFor(emptyList(), "lastName Last name"))
        assertEquals(IdentityPart.PostalCode, IdentityFill.partFor(emptyList(), "zip code"))
        assertEquals(IdentityPart.Street2, IdentityFill.partFor(emptyList(), "address2 Apt, suite"))
        assertEquals(IdentityPart.Name, IdentityFill.partFor(emptyList(), "Full name"))
        assertNull(IdentityFill.partFor(emptyList(), "username"))
        assertNull(IdentityFill.partFor(emptyList(), "promo code"))
        assertTrue(IdentityFill.partFor(emptyList(), "company name") == IdentityPart.Company)
    }
}

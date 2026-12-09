package app.boltwork.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardFillTest {
    private fun item(category: ItemCategory, values: Map<String, String>, id: String = "x", me: Boolean = false, updatedAt: Long = 0) = Item(
        id, "v",
        ItemTemplate.blankContent(category).let { c -> c.copy(fields = c.fields.map { f -> values[f.id]?.let { f.copy(value = it) } ?: f }) },
        createdAt = 0, updatedAt = updatedAt,
        extras = if (me) mapOf("me" to JsonPrimitive(true)) else emptyMap(),
    )

    @Test fun expiryHoweverTyped() {
        assertEquals("05" to "2027", CardFill.parseExpiry("2027-05"))
        assertEquals("05" to "2027", CardFill.parseExpiry("5/27"))
        assertEquals("05" to "2029", CardFill.parseExpiry("05 / 2029"))
        assertNull(CardFill.parseExpiry("soon"))
    }

    @Test fun recognisesPaymentFields() {
        assertEquals(CardPart.Number, CardFill.partFor(listOf("creditCardNumber"), ""))
        assertEquals(CardPart.ExpMonth, CardFill.partFor(listOf("billing cc-exp-month"), ""))
        assertEquals(CardPart.Number, CardFill.partFor(emptyList(), "cardNumber"))
        assertEquals(CardPart.Name, CardFill.partFor(emptyList(), "Name on card"))
        assertEquals(CardPart.Expiry, CardFill.partFor(emptyList(), "exp-date MM/YY"))
        assertEquals(CardPart.Cvv, CardFill.partFor(emptyList(), "Security code"))
        assertNull(CardFill.partFor(emptyList(), "gift card number"))
        assertNull(CardFill.partFor(emptyList(), "first name"))
        assertNull(IdentityFill.partFor(emptyList(), "Name on card"))
    }

    @Test fun cardTakesYourName() {
        val me = item(ItemCategory.identity, mapOf("firstName" to "Ada", "lastName" to "Lovelace"))
        val v = CardFill.values(item(ItemCategory.creditCard, mapOf("number" to "4111 1111 1111 1111", "expiry" to "2027-05", "cvv" to "123")), me)
        assertEquals("4111111111111111", v[CardPart.Number])
        assertEquals("Ada Lovelace", v[CardPart.Name])
        assertEquals("05/27", v[CardPart.Expiry])
        assertEquals("27", v.valueFor(CardPart.ExpYear, 2))
        assertEquals("05/2027", v.valueFor(CardPart.Expiry, 7))
    }

    @Test fun meIsMarkedOrOnly() {
        val a = item(ItemCategory.identity, mapOf("firstName" to "A"), "a")
        val b = item(ItemCategory.identity, mapOf("firstName" to "B"), "b")
        assertEquals("a", CardFill.me(listOf(a))?.id)
        assertNull(CardFill.me(listOf(a, b)))
        assertEquals("b", CardFill.me(listOf(a, item(ItemCategory.identity, mapOf("firstName" to "B"), "b", me = true)))?.id)
    }

    @Test fun meSurvivesSaving() {
        val json = Json { ignoreUnknownKeys = true }
        val me = item(ItemCategory.identity, mapOf("firstName" to "A"), me = true)
        val back = json.decodeFromString(Item.serializer(), json.encodeToString(Item.serializer(), me))
        assertTrue(back.isMe)
    }
}

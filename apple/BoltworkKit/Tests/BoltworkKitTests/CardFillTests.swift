import Testing
@testable import BoltworkKit

private extension ItemContent {
    mutating func setField(_ id: String, _ value: String) {
        if let i = fields.firstIndex(where: { $0.id == id }) { fields[i].value = value }
    }
}

struct CardFillTests {
    @Test func parsesExpiryFormats() {
        #expect(CardFill.parseExpiry("2027-05")! == ("05", "2027"))
        #expect(CardFill.parseExpiry("05/27")! == ("05", "2027"))
        #expect(CardFill.parseExpiry("5/2027")! == ("05", "2027"))
        #expect(CardFill.parseExpiry("soon") == nil)
    }

    @Test func cardWithoutCardholderTakesMyName() throws {
        var card = ItemTemplate.blankContent(.creditCard)
        card.setField("number", "4111 1111-1111 1111")
        card.setField("expiry", "2027-05")
        var me = ItemTemplate.blankContent(.identity)
        me.setField("firstName", "Ada")
        me.setField("lastName", "Byron King")
        let v = CardFill.values(card, me: me)
        #expect(v[.number] == "4111111111111111")
        #expect(v[.name] == "Ada Byron King")
        #expect(v[.givenName] == "Ada")
        #expect(v[.familyName] == "Byron King")
        #expect(v[.expiry] == "05/27")
        #expect(v[.expYear] == "2027")
    }

    @Test func meIsTheMarkedIdentityOrTheOnlyOne() {
        var a = Item(id: "a", vaultId: "v", content: ItemTemplate.blankContent(.identity), createdAt: 1)
        let b = Item(id: "b", vaultId: "v", content: ItemTemplate.blankContent(.identity), createdAt: 1)
        #expect(CardFill.me(in: [a])?.id == "a")
        #expect(CardFill.me(in: [a, b]) == nil)
        a.isMe = true
        #expect(CardFill.me(in: [a, b])?.id == "a")
        var c = b
        c.isMe = true
        c.updatedAt = 5
        #expect(CardFill.me(in: [a, c])?.id == "b")
    }
}

import Foundation

/// The parts of a payment form, filled from a Credit Card item. Raw values match the desktop app's (cardFill.ts).
public enum CardPart: String, CaseIterable, Sendable {
    case number, name, givenName, familyName, expiry, expMonth, expYear, cvv, type

    /// How the part is named in menus.
    public var displayName: String {
        switch self {
        case .number: "Card number"
        case .name: "Name on card"
        case .givenName: "First name on card"
        case .familyName: "Last name on card"
        case .expiry: "Expiry date"
        case .expMonth: "Expiry month"
        case .expYear: "Expiry year"
        case .cvv: "Security code"
        case .type: "Card type"
        }
    }
}

/// Payment forms and which Identity is "me", with the same rules as desktop (cardFill.ts) and Android (CardFill.kt).
public enum CardFill {
    /// The Identity that's you: the one marked "me" (the most recently changed, if a sync left two), or failing that
    /// the only Identity in the vault.
    public static func me(in items: [Item]) -> Item? {
        let ids = items.filter { $0.category == .identity && $0.state == .active }
        return ids.filter(\.isMe).max { $0.updatedAt < $1.updatedAt } ?? (ids.count == 1 ? ids[0] : nil)
    }

    nonisolated(unsafe) private static let yearFirst = /^(\d{4})[-\/.](\d{1,2})$/
    nonisolated(unsafe) private static let monthFirst = /^(\d{1,2})\s*[-\/.]\s*(\d{2}|\d{4})$/

    /// "2027-05", "05/27", "5/2027" → month "05" and year "2027".
    public static func parseExpiry(_ text: String) -> (month: String, year: String)? {
        let t = text.trimmingCharacters(in: .whitespaces)
        func pad(_ s: Substring) -> String { s.count == 1 ? "0\(s)" : String(s) }
        if let m = try? yearFirst.wholeMatch(in: t) { return (pad(m.2), String(m.1)) }
        if let m = try? monthFirst.wholeMatch(in: t) { return (pad(m.1), m.2.count == 2 ? "20\(m.2)" : String(m.2)) }
        return nil
    }

    /// A Credit Card's details as a payment form wants them. A card without a cardholder takes your name.
    public static func values(_ card: ItemContent, me: ItemContent? = nil) -> [CardPart: String] {
        func f(_ id: String) -> String { card.allFields.first { $0.id == id }?.value.trimmingCharacters(in: .whitespacesAndNewlines) ?? "" }
        var name = f("cardholder")
        if name.isEmpty, let me { name = IdentityFill.values(me)[.name] ?? "" }
        let words = name.split(whereSeparator: \.isWhitespace).map(String.init)
        var out: [CardPart: String] = [
            .number: f("number").filter { $0 != " " && $0 != "-" }, .name: name,
            .givenName: words.first ?? "", .familyName: words.dropFirst().joined(separator: " "),
            .cvv: f("cvv"), .type: f("type"),
        ]
        if let e = parseExpiry(f("expiry")) {
            out[.expiry] = "\(e.month)/\(e.year.suffix(2))"
            out[.expMonth] = e.month
            out[.expYear] = e.year
        }
        return out.filter { !$0.value.isEmpty }
    }

    /// Active cards with a number, most used first.
    public static func cards(in items: [Item]) -> [Item] {
        items.filter { $0.category == .creditCard && $0.state == .active && values($0.content)[.number] != nil }
            .sorted { $0.useCount != $1.useCount ? $0.useCount > $1.useCount : $0.title.localizedStandardCompare($1.title) == .orderedAscending }
    }

    /// What a menu shows for a card: its type and last four digits, and the expiry.
    public static func summary(_ item: Item) -> String {
        let v = values(item.content)
        return [v[.type] ?? "Card", v[.number].map { "•••• \($0.suffix(4))" }, v[.expiry]].compactMap { $0 }.joined(separator: " · ")
    }
}

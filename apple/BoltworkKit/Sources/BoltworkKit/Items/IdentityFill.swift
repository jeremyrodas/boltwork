import Foundation

/// The kinds of personal details a form asks for, filled from an Identity item. Raw values match the desktop app's.
public enum IdentityPart: String, CaseIterable, Sendable {
    case name, givenName, middleName, familyName, email, phone, company, street, street2, city, state, postalCode, country, birthDate

    /// How the part is named in menus.
    public var displayName: String {
        switch self {
        case .name: "Full name"
        case .givenName: "First name"
        case .middleName: "Middle name"
        case .familyName: "Last name"
        case .email: "Email"
        case .phone: "Phone"
        case .company: "Company"
        case .street: "Street"
        case .street2: "Apartment, suite"
        case .city: "City"
        case .state: "State"
        case .postalCode: "ZIP or postal code"
        case .country: "Country"
        case .birthDate: "Birth date"
        }
    }
}

/// Names and addresses from Identity items, with the same rules as desktop (identityFill.ts) and Android (IdentityFill.kt).
public enum IdentityFill {
    /// An Identity item's details as a form wants them, with the free-text address split into its parts.
    public static func values(_ content: ItemContent) -> [IdentityPart: String] {
        func f(_ id: String) -> String { content.allFields.first { $0.id == id }?.value.trimmingCharacters(in: .whitespacesAndNewlines) ?? "" }
        let given = f("firstName"), middle = f("initial"), family = f("lastName")
        var out: [IdentityPart: String] = [
            .givenName: given, .middleName: middle, .familyName: family,
            .name: [given, middle, family].filter { !$0.isEmpty }.joined(separator: " "),
            .email: f("email"), .phone: f("phone"), .company: f("company"), .birthDate: f("birthDate"),
        ]
        out.merge(splitAddress(f("address"))) { $1 }
        return out.filter { !$0.value.isEmpty }
    }

    nonisolated(unsafe) private static let postal = /^(.*?)[,\s]+([A-Za-z][A-Za-z .]*?)\.?\s+(\d{5}(?:-\d{4})?|[A-Za-z]\d[A-Za-z] ?\d[A-Za-z]\d)$/
    nonisolated(unsafe) private static let postalFirst = /^(\d{4,6}(?:-\d{3,4})?)\s+(.+)$/

    /// Splits a free-text address ("12 Oak St\nApt 4\nSpringfield, IL 62704"). Lines it can't place stay in the street.
    public static func splitAddress(_ text: String) -> [IdentityPart: String] {
        func clean(_ s: Substring) -> String {
            var t = s.trimmingCharacters(in: .whitespaces)
            if t.hasSuffix(",") { t.removeLast() }
            return t
        }
        var lines = text.split(whereSeparator: { $0 == "\n" || $0 == ";" }).map(clean).filter { !$0.isEmpty }
        guard !lines.isEmpty else { return [:] }
        if lines.count == 1 {
            let parts = lines[0].split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            if parts.count >= 3 { lines = parts.dropLast(2) + ["\(parts[parts.count - 2]), \(parts[parts.count - 1])"] }
            else if parts.count == 2 { lines = parts }
        }
        var out: [IdentityPart: String] = [:]
        var rest = lines
        let matchesCity = { (s: String) in (try? postal.wholeMatch(in: s)) != nil || (try? postalFirst.wholeMatch(in: s)) != nil }
        if rest.count >= 3, !rest[rest.count - 1].contains(where: \.isNumber), matchesCity(rest[rest.count - 2]) {
            out[.country] = rest.removeLast()
        }
        let cityLine = rest[rest.count - 1]
        if rest.count >= 2, let m = try? postal.wholeMatch(in: cityLine) {
            var city = String(m.1).trimmingCharacters(in: .whitespaces)
            if city.hasSuffix(",") { city.removeLast() }
            out[.city] = city
            out[.state] = String(m.2).trimmingCharacters(in: .whitespaces)
            out[.postalCode] = String(m.3).uppercased()
            rest.removeLast()
        } else if rest.count >= 2, let m = try? postalFirst.wholeMatch(in: cityLine) {
            out[.postalCode] = String(m.1)
            out[.city] = String(m.2).trimmingCharacters(in: .whitespaces)
            rest.removeLast()
        }
        out[.street] = rest[0]
        if rest.count > 1 { out[.street2] = rest.dropFirst().joined(separator: ", ") }
        return out
    }

    /// Active Identity items that have something to fill: yours first, then most used.
    public static func identities(in items: [Item]) -> [Item] {
        let me = CardFill.me(in: items)?.id
        return items.filter { $0.category == .identity && $0.state == .active && !values($0.content).isEmpty }
            .sorted {
                if ($0.id == me) != ($1.id == me) { return $0.id == me }
                return $0.useCount != $1.useCount ? $0.useCount > $1.useCount : $0.title.localizedStandardCompare($1.title) == .orderedAscending
            }
    }

    /// What the extension's menu shows for an identity: the name and city, nothing more.
    public static func summary(_ item: Item) -> String {
        let v = values(item.content)
        return [v[.name], v[.city]].compactMap { $0 }.joined(separator: " · ")
    }
}

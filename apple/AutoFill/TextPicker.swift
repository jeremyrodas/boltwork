import BoltworkKit
import SwiftUI

/// Opened from a text field's AutoFill menu: pick a detail from an Identity or Credit Card item to type into the field.
/// iPhone and iPad only let other apps insert one piece of text at a time, so each detail is its own row.
struct TextPicker: View {
    let session: AutoFillSession

    var body: some View {
        let items = session.store?.items ?? []
        let identities = IdentityFill.identities(in: items)
        let me = CardFill.me(in: items)
        let cards = CardFill.cards(in: items)
        List {
            if identities.isEmpty && cards.isEmpty {
                Section {
                    Text("Add an Identity item in Boltwork with your name, address and phone to insert them here.").foregroundStyle(.secondary)
                }
            }
            ForEach(identities) { item in
                Section(item.id == me?.id ? "\(item.title) (me)" : item.title) {
                    ForEach(rows(item), id: \.label) { row in
                        Button { session.insert(row.value, from: item) } label: {
                            VStack(alignment: .leading) {
                                Text(row.label).font(.subheadline).foregroundStyle(.secondary)
                                Text(row.value).foregroundStyle(.primary)
                            }
                        }
                    }
                }
            }
            ForEach(cards) { item in
                Section(item.title) {
                    ForEach(cardRows(item, me: me), id: \.label) { row in
                        Button { session.insert(row.value, from: item) } label: {
                            VStack(alignment: .leading) {
                                Text(row.label).font(.subheadline).foregroundStyle(.secondary)
                                Text(row.shown).foregroundStyle(.primary)
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle("Insert from Boltwork")
    }

    /// A card's details, with the number and security code hidden on screen.
    private func cardRows(_ item: Item, me: Item?) -> [(label: String, value: String, shown: String)] {
        let v = CardFill.values(item.content, me: me?.content)
        let order: [CardPart] = [.number, .name, .expiry, .expMonth, .expYear, .cvv]
        return order.compactMap { p in
            v[p].map { value in
                let shown = p == .number ? "•••• \(value.suffix(4))" : p == .cvv ? "•••" : value
                return (p.displayName, value, shown)
            }
        }
    }

    /// The details in form order, plus the whole address for a single address box.
    private func rows(_ item: Item) -> [(label: String, value: String)] {
        let v = IdentityFill.values(item.content)
        let order: [IdentityPart] = [.name, .givenName, .familyName, .email, .phone, .company, .street, .street2, .city, .state, .postalCode, .country, .birthDate]
        var out = order.compactMap { p in v[p].map { (p.displayName, $0) } }
        let address = item.content.allFields.first { $0.id == "address" }?.value.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if address.contains("\n") || address.contains(",") {
            out.insert(("Full address", address.replacingOccurrences(of: "\n", with: ", ")), at: min(out.count, out.firstIndex { $0.0 == IdentityPart.street.displayName } ?? out.count))
        }
        return out
    }
}

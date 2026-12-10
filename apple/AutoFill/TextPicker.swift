import BoltworkKit
import SwiftUI

/// Opened from a text field's AutoFill menu: pick a detail from an Identity item to type into the field.
/// iPhone and iPad only let other apps insert one piece of text at a time, so each detail is its own row.
struct TextPicker: View {
    let session: AutoFillSession

    var body: some View {
        let identities = IdentityFill.identities(in: session.store?.items ?? [])
        List {
            if identities.isEmpty {
                Section {
                    Text("Add an Identity item in Boltwork with your name, address and phone to insert them here.").foregroundStyle(.secondary)
                }
            }
            ForEach(identities) { item in
                Section(item.title) {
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
        }
        .navigationTitle("Insert from Boltwork")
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

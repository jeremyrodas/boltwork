import Testing
@testable import BoltworkKit

struct IdentityFillTests {
    @Test func splitsAddressesLikeTheOtherApps() {
        #expect(IdentityFill.splitAddress("12 Oak St\nApt 4\nSpringfield, IL 62704")
            == [.street: "12 Oak St", .street2: "Apt 4", .city: "Springfield", .state: "IL", .postalCode: "62704"])
        #expect(IdentityFill.splitAddress("12 Oak St, Salt Lake City, UT 84101-1234")
            == [.street: "12 Oak St", .city: "Salt Lake City", .state: "UT", .postalCode: "84101-1234"])
        #expect(IdentityFill.splitAddress("5 King St W\nToronto, ON M5H 1A1\nCanada")
            == [.country: "Canada", .street: "5 King St W", .city: "Toronto", .state: "ON", .postalCode: "M5H 1A1"])
        #expect(IdentityFill.splitAddress("Hauptstr. 3\n10115 Berlin") == [.street: "Hauptstr. 3", .postalCode: "10115", .city: "Berlin"])
        #expect(IdentityFill.splitAddress("Somewhere quiet") == [.street: "Somewhere quiet"])
    }

    @Test func valuesLeaveOutEmptyDetails() {
        var c = ItemTemplate.blankContent(.identity)
        for i in c.fields.indices {
            switch c.fields[i].id {
            case "firstName": c.fields[i].value = "Ana"
            case "lastName": c.fields[i].value = "Ruiz"
            case "address": c.fields[i].value = "12 Oak St\nSpringfield, IL 62704"
            default: break
            }
        }
        let v = IdentityFill.values(c)
        #expect(v[.name] == "Ana Ruiz")
        #expect(v[.postalCode] == "62704")
        #expect(v[.phone] == nil)
    }
}

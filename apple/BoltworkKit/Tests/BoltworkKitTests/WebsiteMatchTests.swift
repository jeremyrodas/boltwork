import Testing
@testable import BoltworkKit

struct WebsiteMatchTests {
    @Test func anywhereOnTheDomainByDefault() {
        let u = ItemURL(url: "https://accounts.google.com/signin")
        #expect(u.matches(pageHost: "accounts.google.com"))
        #expect(u.matches(pageHost: "mail.google.com"))
        #expect(u.matches(pageHost: "google.com"))
        #expect(!u.matches(pageHost: "google.org"))
    }

    @Test func onlyOnTheExactHost() {
        let u = ItemURL(url: "https://www.accounts.google.com", match: ItemURL.hostOnly)
        #expect(u.matches(pageHost: "accounts.google.com"))
        #expect(!u.matches(pageHost: "mail.google.com"))
        #expect(!u.matches(pageHost: "google.com"))
        #expect(!ItemURL(url: "example.com", match: "host").matches(pageHost: "shop.example.com"))
    }

    @Test func wording() {
        #expect(ItemURL.matchChoices(for: "https://accounts.google.com")! == ("Fill anywhere on google.com", "Fill only on accounts.google.com"))
        #expect(ItemURL.matchChoices(for: "example.com")!.onlyHere == "Fill only on example.com, not its subdomains")
        #expect(ItemURL.matchChoices(for: "") == nil)
    }

    @Test func browserSkipsHostOnlyLoginsOnOtherSubdomains() {
        let item = Item(id: "a", vaultId: "v", content: ItemContent(category: .login, title: "G", urls: [ItemURL(url: "accounts.google.com", match: ItemURL.hostOnly)]), createdAt: 0)
        #expect(BrowserBridge.matchLogins([item], pageURL: "https://mail.google.com/").isEmpty)
        #expect(BrowserBridge.matchLogins([item], pageURL: "https://accounts.google.com/x").count == 1)
    }
}

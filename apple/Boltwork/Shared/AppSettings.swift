/// `@AppStorage` keys and defaults for this device's preferences. Nothing secret goes here.
enum AppSettings {
    static let autolockMinutes = "autolockMinutes"
    static let defaultAutolockMinutes = 5
    static let clipboardClearSeconds = "clipboardClearSeconds"
    static let defaultClipboardClearSeconds = 90
    static let concealPasswords = "concealPasswords"
    static let itemSort = "itemSort"
    static let checkBreachedPasswords = "checkBreachedPasswords"
    static let generatorOptions = "generatorOptions"
    static let appearance = "appearance"
    static let sshAgent = "sshAgent"
    static let browserLink = "browserLink"
    /// Website logos: fetch each login's logo from its own website (off by default).
    static let downloadIcons = "downloadIcons"
    /// Sites with no readable logo, and when they were last asked, so they're left alone for a week.
    static let siteIconMisses = "siteIconMisses"
    /// Boltwork asked once to become the AutoFill provider; it doesn't ask again.
    static let autoFillOffered = "autoFillOffered"
    /// How many times, and when last, someone said "Not now" to quick unlock after a password unlock.
    static func quickUnlockDeclines(_ account: String) -> String { "quickUnlockOfferDeclines.\(account)" }
    static func quickUnlockDeclinedAt(_ account: String) -> String { "quickUnlockOfferDeclinedAt.\(account)" }
}

public struct ItemURL: Codable, Equatable, Hashable, Sendable {
    public var label: String
    public var url: String
    public var primary: Bool?
    /// Where the login fills. Nil fills anywhere on the website's registrable domain; `ItemURL.hostOnly`
    /// fills only on exactly this host (www. ignored). Shared with desktop and Android; older apps ignore it.
    public var match: String?

    public static let hostOnly = "host"

    public init(label: String = "website", url: String, primary: Bool? = nil, match: String? = nil) {
        self.label = label
        self.url = url
        self.primary = primary
        self.match = match
    }

    public var fillsOnlyOnHost: Bool { match == Self.hostOnly }

    /// Whether this website is for a page on `pageHost` (lowercased, www. stripped).
    public func matches(pageHost: String) -> Bool {
        let h = Domain.host(of: url)
        guard !h.isEmpty, !pageHost.isEmpty else { return false }
        return fillsOnlyOnHost ? h == pageHost : Domain.base(h) == Domain.base(pageHost)
    }

    /// The choice's wording: "Fill anywhere on google.com" or "Fill only on accounts.google.com".
    public static func matchChoices(for url: String) -> (anywhere: String, onlyHere: String)? {
        let h = Domain.host(of: url)
        guard !h.isEmpty else { return nil }
        let base = Domain.base(h)
        return ("Fill anywhere on \(base)", h == base ? "Fill only on \(h), not its subdomains" : "Fill only on \(h)")
    }
}

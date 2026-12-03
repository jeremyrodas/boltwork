import AuthenticationServices
import BoltworkKit

/// What the system shows in AutoFill suggestions before Boltwork is opened: each login's site and
/// username, each passkey's site and account, and which sites have a verification code. Never a password, key or code.
enum CredentialIdentities {
    static func identities(for items: [Item]) -> [any ASCredentialIdentity] {
        items.filter { $0.state == .active && $0.category == .login }.flatMap { item -> [any ASCredentialIdentity] in
            let user = item.content.field(for: .username)?.value ?? ""
            let hasPassword = !(item.content.field(for: .password)?.value ?? "").isEmpty
            let services = hasPassword ? serviceIdentifiers(item) : []
            let passwords: [any ASCredentialIdentity] = services.map {
                ASPasswordCredentialIdentity(serviceIdentifier: $0, user: user, recordIdentifier: item.id)
            }
            let passkeys: [any ASCredentialIdentity] = item.passkeys.compactMap { p in
                guard let id = WebAuthn.fromBase64URL(p.credentialId), let handle = WebAuthn.fromBase64URL(p.userHandle) else { return nil }
                return ASPasskeyCredentialIdentity(relyingPartyIdentifier: p.rpId, userName: p.userName, credentialID: Data(id), userHandle: Data(handle), recordIdentifier: item.id)
            }
            let codeServices = (try? item.content.field(for: .totp).map { try TOTP($0.value) }) != nil ? serviceIdentifiers(item) : []
            let codes: [any ASCredentialIdentity] = codeServices.map {
                ASOneTimeCodeCredentialIdentity(serviceIdentifier: $0, label: user.isEmpty ? item.title : user, recordIdentifier: item.id)
            }
            return passwords + passkeys + codes
        }
    }

    /// Each website once. A website set to fill only on its exact host is stored as a URL, which the system
    /// matches by host; the others as a domain, which it also offers on subdomains.
    private static func serviceIdentifiers(_ item: Item) -> [ASCredentialServiceIdentifier] {
        var seen = Set<String>()
        return item.content.urls.compactMap { u in
            let h = Domain.host(of: u.url)
            let key = (u.fillsOnlyOnHost ? "url:" : "domain:") + h
            guard !h.isEmpty, seen.insert(key).inserted else { return nil }
            return u.fillsOnlyOnHost ? ASCredentialServiceIdentifier(identifier: "https://\(h)", type: .URL) : ASCredentialServiceIdentifier(identifier: h, type: .domain)
        }.sorted { $0.identifier < $1.identifier }
    }

    static func replace(with items: [Item]) async {
        let store = ASCredentialIdentityStore.shared
        guard await store.state().isEnabled else { return }
        try? await store.replaceCredentialIdentities(identities(for: items))
    }

    static var isEnabled: Bool {
        get async { await ASCredentialIdentityStore.shared.state().isEnabled }
    }
}

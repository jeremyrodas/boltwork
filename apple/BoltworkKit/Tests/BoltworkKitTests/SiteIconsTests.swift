import CoreGraphics
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers
@testable import BoltworkKit

struct SiteIconsTests {
    @Test func homepage() {
        #expect(SiteIcons.home(for: "netflix.com/login")?.absoluteString == "https://netflix.com/")
        #expect(SiteIcons.home(for: "http://192.168.1.5:8080/x")?.absoluteString == "http://192.168.1.5:8080/")
        #expect(SiteIcons.home(for: "ftp://example.com") == nil)
        #expect(SiteIcons.home(for: "intranet") == nil)
    }

    @Test func iconLinksBestFirst() {
        let html = """
        <html><head><base href="/assets/">
        <link rel="icon" href="small.png" sizes="16x16">
        <link rel="mask-icon" href="mask.svg">
        <link rel='apple-touch-icon' href='touch.png'>
        <link rel="shortcut icon" href="plain.ico">
        <link rel="icon" href="big.png" sizes="192x192">
        <link rel="icon" type="image/svg+xml" href="https://cdn.example.com/logo.svg?v=1&amp;x=2">
        </head></html>
        """
        let urls = SiteIcons.candidates(html: html, pageURL: URL(string: "https://www.example.com/")!).map(\.absoluteString)
        #expect(urls == [
            "https://cdn.example.com/logo.svg?v=1&x=2",
            "https://www.example.com/assets/touch.png",
            "https://www.example.com/assets/big.png",
            "https://www.example.com/assets/plain.ico",
            "https://www.example.com/assets/small.png",
            "https://www.example.com/favicon.ico",
        ])
    }

    @Test func knownServices() {
        #expect(KnownSites.website(forName: "Netflix") == "netflix.com")
        #expect(KnownSites.website(forName: "chase (checking)") == "chase.com")
        #expect(KnownSites.website(forName: "PlayStation Network - Kid") == "playstation.com")
        #expect(KnownSites.website(forName: "Bank of America account") == "bankofamerica.com")
        #expect(KnownSites.website(forName: "Khan Academy") == "khanacademy.org")
        #expect(KnownSites.website(forName: "My Router") == nil)
    }

    @Test func drawingLogos() throws {
        // A solid square keeps its own background.
        let solid = try #require(SiteIcons.render(png(width: 32, height: 32) { _, _ in (200, 0, 0, 255) }))
        #expect(pixel(solid, 1, 1) == (200, 0, 0, 255))
        // A logo with see-through parts goes on a white tile, inset.
        let cutout = try #require(SiteIcons.render(png(width: 32, height: 32) { x, y in (x > 8 && x < 24 && y > 8 && y < 24) ? (0, 0, 0, 255) : (0, 0, 0, 0) }))
        #expect(pixel(cutout, 1, 1) == (255, 255, 255, 255))
        #expect(pixel(cutout, 32, 32) == (0, 0, 0, 255))
        // Nothing visible is no logo; neither is garbage.
        #expect(SiteIcons.render(png(width: 32, height: 32) { _, _ in (0, 0, 0, 0) }) == nil)
        #expect(SiteIcons.render(Data("<html>".utf8)) == nil)
        #expect(SiteIcons.sniff(Data("  <svg xmlns='http://www.w3.org/2000/svg'/>".utf8)) == "image/svg+xml")
    }

    @Test func savedLogosKeepTheirWebsite() async throws {
        let dir = URL(filePath: NSTemporaryDirectory()).appending(path: "bw-icons-\(UUID().uuidString)")
        let created = try await VaultStore.create(at: dir, password: "icon password", secretKey: SecretKey.generate(), cost: VaultCrypto.fastCostForTests)
        let store = try VaultStore.open(created: created, at: dir)
        var c = ItemTemplate.blankContent(.login)
        c.title = "Example"
        c.urls = [ItemURL(url: "https://www.example.com/login")]
        let item = try store.saveItem(id: nil, vaultId: store.vaults[0].id, content: c)
        let logo = try #require(SiteIcons.render(png(width: 16, height: 16) { _, _ in (0, 0, 255, 255) }))

        #expect(try store.setSiteIcon(item.id, host: "other.com", icon: logo) == false, "only the item's own website")
        #expect(try store.setSiteIcon(item.id, host: "example.com", icon: logo))
        var saved = try #require(store.items.first { $0.id == item.id })
        #expect(saved.iconHost == "example.com")
        #expect(saved.content.icon == logo)
        #expect(saved.history.isEmpty, "a fetched logo adds no history version")

        // It survives the round trip through the vault file, as sync sends it.
        let decoded = try JSONDecoder().decode(Item.self, from: JSONEncoder().encode(saved))
        #expect(decoded.iconHost == "example.com")

        // Other saves keep it.
        var edited = saved.content
        edited.notes = "changed"
        saved = try store.saveItem(id: item.id, vaultId: saved.vaultId, content: edited)
        #expect(saved.iconHost == "example.com")

        // An icon the person chose (no iconHost) is never replaced.
        saved = try store.saveItem(id: item.id, vaultId: saved.vaultId, content: saved.content, iconHost: .some(nil))
        #expect(saved.iconHost == nil)
        #expect(try store.setSiteIcon(item.id, host: "example.com", icon: logo) == false)
    }

    // MARK: - Helpers

    private func png(width: Int, height: Int, _ color: (Int, Int) -> (UInt8, UInt8, UInt8, UInt8)) -> Data {
        let ctx = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                            space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        let p = ctx.data!.assumingMemoryBound(to: UInt8.self)
        for y in 0..<height { for x in 0..<width {
            let (r, g, b, a) = color(x, y), i = (y * width + x) * 4
            p[i] = UInt8(Int(r) * Int(a) / 255); p[i + 1] = UInt8(Int(g) * Int(a) / 255); p[i + 2] = UInt8(Int(b) * Int(a) / 255); p[i + 3] = a
        } }
        let out = NSMutableData()
        let dest = CGImageDestinationCreateWithData(out, UTType.png.identifier as CFString, 1, nil)!
        CGImageDestinationAddImage(dest, ctx.makeImage()!, nil)
        CGImageDestinationFinalize(dest)
        return out as Data
    }

    private func pixel(_ dataURL: String, _ x: Int, _ y: Int) -> (UInt8, UInt8, UInt8, UInt8) {
        let image = CGImageSourceCreateImageAtIndex(CGImageSourceCreateWithData(SiteIcons.imageData(dataURL)! as CFData, nil)!, 0, nil)!
        let ctx = CGContext(data: nil, width: 64, height: 64, bitsPerComponent: 8, bytesPerRow: 256,
                            space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        ctx.draw(image, in: CGRect(x: 0, y: 0, width: 64, height: 64))
        let p = ctx.data!.assumingMemoryBound(to: UInt8.self), i = (y * 64 + x) * 4
        return (p[i], p[i + 1], p[i + 2], p[i + 3])
    }
}

/// Fetches real logos; runs only with BOLTWORK_NETWORK_TESTS=1.
struct SiteIconsNetworkTests {
    @Test(.enabled(if: ProcessInfo.processInfo.environment["BOLTWORK_NETWORK_TESTS"] == "1"),
          arguments: ["github.com", "netflix.com", "wikipedia.org", "playstation.com", "x.com"])
    func realSites(_ site: String) async {
        let logo = await SiteIcons.logo(for: site)
        print("\(site): \(logo.map { "\($0.utf8.count) bytes" } ?? "none")")
        #expect(logo != nil)
    }
}

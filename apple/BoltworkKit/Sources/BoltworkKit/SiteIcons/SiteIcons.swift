import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

/// Website logos, fetched from each website itself so no icon service learns which sites are in the vault.
/// Works like the desktop app (src/core/siteIcon.ts, src/main/siteIcon.ts, src/renderer/siteIcon.ts): read the
/// homepage's icon links, take the first that decodes, and keep it on the item as a 64 px PNG data URL, where it
/// syncs and shows offline like the rest of the item.
public enum SiteIcons {
    public static let size = 64
    /// The largest data URL saved on an item.
    public static let maxBytes = 64 * 1024
    static let pageLimit = 1024 * 1024
    static let iconLimit = 512 * 1024
    static let timeout: TimeInterval = 8

    /// The host whose logo an item shows: its first website's, without "www.".
    public static func host(of content: ItemContent) -> String {
        guard let first = content.urls.first?.url.trimmingCharacters(in: .whitespaces), !first.isEmpty else { return "" }
        return Domain.host(of: first)
    }

    /// The page to read a site's icon links from: its homepage, over https unless the address says http.
    public static func home(for url: String) -> URL? {
        let raw = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return nil }
        let full = raw.range(of: #"^[a-z][a-z0-9+.-]*://"#, options: [.regularExpression, .caseInsensitive]) != nil ? raw : "https://\(raw)"
        guard let u = URL(string: full), let scheme = u.scheme?.lowercased(), scheme == "https" || scheme == "http",
              let host = u.host(), host.contains(".") || host == "localhost" else { return nil }
        return URL(string: "/", relativeTo: u)?.absoluteURL
    }

    // MARK: - Icon links

    private static func attr(_ tag: String, _ name: String) -> String? {
        let pattern = #"\s"# + name + #"\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))"#
        guard let re = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive),
              let m = re.firstMatch(in: tag, range: NSRange(tag.startIndex..., in: tag)) else { return nil }
        for i in 1...3 { if let r = Range(m.range(at: i), in: tag) { return String(tag[r]) } }
        return ""
    }

    private static func decodeEntities(_ s: String) -> String {
        s.replacing("&amp;", with: "&").replacing("&quot;", with: "\"").replacing("&#39;", with: "'")
            .replacing("&apos;", with: "'").replacing("&lt;", with: "<").replacing("&gt;", with: ">")
    }

    /// The icons a page links to, best first: scalable icons, large touch icons, sized icons by size, any other
    /// icon, then /favicon.ico. Monochrome mask icons are skipped; they're drawn in a single color.
    public static func candidates(html: String, pageURL: URL) -> [URL] {
        let head = String(html.prefix(256 * 1024))
        let all = NSRange(head.startIndex..., in: head)
        var base = pageURL
        if let re = try? NSRegularExpression(pattern: #"<base\s[^>]*>"#, options: .caseInsensitive),
           let m = re.firstMatch(in: head, range: all), let r = Range(m.range, in: head),
           let href = attr(String(head[r]), "href"), let u = URL(string: decodeEntities(href), relativeTo: pageURL) {
            base = u.absoluteURL
        }
        var found: [(url: URL, score: Double)] = []
        let linkRE = try! NSRegularExpression(pattern: #"<link\s[^>]*>"#, options: .caseInsensitive)
        for m in linkRE.matches(in: head, range: all) {
            guard let r = Range(m.range, in: head) else { continue }
            let tag = String(head[r])
            let rel = (attr(tag, "rel") ?? "").lowercased().split(whereSeparator: \.isWhitespace).map(String.init)
            guard let href = attr(tag, "href"), !rel.contains("mask-icon") else { continue }
            let touch = rel.contains { $0.hasPrefix("apple-touch-icon") }
            guard touch || rel.contains("icon") else { continue }
            guard let url = URL(string: decodeEntities(href.trimmingCharacters(in: .whitespaces)), relativeTo: base)?.absoluteURL,
                  let scheme = url.scheme?.lowercased(), scheme == "https" || scheme == "http" || url.absoluteString.lowercased().hasPrefix("data:image/")
            else { continue }
            let sizes = (attr(tag, "sizes") ?? "").lowercased()
            let svg = sizes == "any" || (attr(tag, "type") ?? "").lowercased().contains("svg") || url.path().lowercased().hasSuffix(".svg")
            let px = sizes.matches(of: /(\d+)x\d+/).compactMap { Double($0.1) }.max() ?? 0
            // Big enough to look sharp at 64 px is what matters; past that, size adds nothing.
            let score = svg ? 900 : touch ? 800 + min(px > 0 ? px : 180, 512) / 10 : px > 0 ? min(px, 512) : 100
            found.append((url, score))
        }
        var ordered = found.enumerated().sorted { $0.element.score != $1.element.score ? $0.element.score > $1.element.score : $0.offset < $1.offset }
            .map(\.element.url)
        if let favicon = URL(string: "/favicon.ico", relativeTo: pageURL)?.absoluteURL { ordered.append(favicon) }
        var seen = Set<String>()
        return ordered.filter { seen.insert($0.absoluteString).inserted }
    }

    // MARK: - Fetching

    /// No cookies, no cache, no credentials: each website sees one plain request for its logo.
    static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieAcceptPolicy = .never
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForRequest = timeout
        config.timeoutIntervalForResource = timeout
        return URLSession(configuration: config)
    }()

    /// The body, up to `limit` bytes, or nil if the request failed. A bigger body is nil too, unless `truncate`
    /// asks for its start (a page's icon links are near the top).
    private static func get(_ url: URL, accept: String, limit: Int, truncate: Bool = false) async -> (data: Data, response: HTTPURLResponse)? {
        var request = URLRequest(url: url, timeoutInterval: timeout)
        request.setValue(accept, forHTTPHeaderField: "Accept")
        guard let (bytes, response) = try? await session.bytes(for: request),
              let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return nil }
        if http.expectedContentLength > limit, !truncate { return nil }
        var data = Data()
        do {
            for try await byte in bytes {
                data.append(byte)
                if data.count >= limit { if truncate { break } else if data.count > limit { return nil } }
            }
        } catch { return nil }
        return (data, http)
    }

    /// What the image bytes look like, so a server's wrong content type doesn't matter.
    static func sniff(_ b: Data) -> String? {
        let a = [UInt8](b.prefix(12))
        guard a.count >= 4 else { return nil }
        if a[0] == 0x89, a[1] == 0x50, a[2] == 0x4E, a[3] == 0x47 { return "image/png" }
        if a[0] == 0xFF, a[1] == 0xD8 { return "image/jpeg" }
        if a[0] == 0, a[1] == 0, a[2] == 1 || a[2] == 2, a[3] == 0 { return "image/x-icon" }
        if a[0] == 0x47, a[1] == 0x49, a[2] == 0x46, a[3] == 0x38 { return "image/gif" }
        if a.count >= 12, a[0...3] == [0x52, 0x49, 0x46, 0x46], a[8...11] == [0x57, 0x45, 0x42, 0x50] { return "image/webp" }
        if a[0] == 0x42, a[1] == 0x4D { return "image/bmp" }
        let text = String(decoding: b.prefix(512), as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if text.hasPrefix("<svg") || (text.hasPrefix("<?xml") && text.contains("<svg")) { return "image/svg+xml" }
        return nil
    }

    /// The website's logo as a 64 px PNG data URL, or nil if it has none that can be read.
    public static func logo(for url: String) async -> String? {
        guard let home = home(for: url) else { return nil }
        var list = [URL(string: "/favicon.ico", relativeTo: home)!.absoluteURL]
        if let page = await get(home, accept: "text/html,application/xhtml+xml", limit: pageLimit, truncate: true),
           (page.response.value(forHTTPHeaderField: "Content-Type") ?? "text/html").lowercased().contains("html") {
            // After redirects (example.com → www.example.com), links resolve against the page actually served.
            list = candidates(html: String(decoding: page.data, as: UTF8.self), pageURL: page.response.url ?? home)
        }
        for candidate in list.prefix(6) {
            let data: Data?
            if candidate.scheme?.lowercased() == "data" {
                data = (try? Data(contentsOf: candidate)).flatMap { $0.count <= iconLimit ? $0 : nil }
            } else {
                data = await get(candidate, accept: "image/*", limit: iconLimit)?.data
            }
            guard let data, let kind = sniff(data) else { continue }
            if kind == "image/svg+xml" {
                if let image = await SVGSnapshot.image(svg: data, size: size * 2), let png = render(image) { return png }
            } else if let png = render(data) { return png }
        }
        return nil
    }

    // MARK: - Drawing

    /// Draws an image at 64 px as a PNG data URL. A logo with see-through parts goes on a white tile, inset a little,
    /// so it doesn't vanish on a dark background; a fully transparent image is no logo.
    public static func render(_ data: Data) -> String? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil), CGImageSourceGetCount(source) > 0 else { return nil }
        // An .ico holds several sizes: use the largest.
        var best = 0, bestWidth = 0
        for i in 0..<CGImageSourceGetCount(source) {
            let props = CGImageSourceCopyPropertiesAtIndex(source, i, nil) as? [CFString: Any]
            let w = props?[kCGImagePropertyPixelWidth] as? Int ?? 0
            if w > bestWidth { best = i; bestWidth = w }
        }
        guard let image = CGImageSourceCreateImageAtIndex(source, best, nil) else { return nil }
        return render(image)
    }

    static func render(_ image: CGImage) -> String? {
        guard image.width >= 8, image.height >= 8 else { return nil }
        let n = size
        guard let ctx = CGContext(data: nil, width: n, height: n, bitsPerComponent: 8, bytesPerRow: n * 4,
                                  space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        else { return nil }
        ctx.interpolationQuality = .high
        func draw(_ box: Double) {
            let scale = box / Double(max(image.width, image.height))
            let w = Double(image.width) * scale, h = Double(image.height) * scale
            ctx.draw(image, in: CGRect(x: (Double(n) - w) / 2, y: (Double(n) - h) / 2, width: w, height: h))
        }
        draw(Double(n))
        guard let pixels = ctx.data?.assumingMemoryBound(to: UInt8.self) else { return nil }
        var opaque = 0
        for i in stride(from: 3, to: n * n * 4, by: 4) where pixels[i] > 16 { opaque += 1 }
        if opaque == 0 { return nil }
        if Double(opaque) < Double(n * n) * 0.9 {
            ctx.clear(CGRect(x: 0, y: 0, width: n, height: n))
            ctx.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
            ctx.fill(CGRect(x: 0, y: 0, width: n, height: n))
            draw(Double(n) * 0.72)
        }
        guard let out = ctx.makeImage() else { return nil }
        let png = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(png, UTType.png.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(dest, out, nil)
        guard CGImageDestinationFinalize(dest) else { return nil }
        let url = "data:image/png;base64," + (png as Data).base64EncodedString()
        return url.utf8.count <= maxBytes ? url : nil
    }

    nonisolated(unsafe) private static let decoded = NSCache<NSString, CGImage>()

    /// The logo saved on an item, ready to draw; decoded once and kept while there's memory for it.
    public static func image(_ icon: String?) -> CGImage? {
        guard let icon else { return nil }
        if let hit = decoded.object(forKey: icon as NSString) { return hit }
        guard let data = imageData(icon), let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else { return nil }
        decoded.setObject(image, forKey: icon as NSString)
        return image
    }

    /// The image in a PNG data URL saved on an item.
    public static func imageData(_ icon: String?) -> Data? {
        guard let icon, let comma = icon.firstIndex(of: ","), icon.hasPrefix("data:image/") else { return nil }
        return Data(base64Encoded: String(icon[icon.index(after: comma)...]))
    }
}

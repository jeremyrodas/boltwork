import CoreGraphics
import Foundation
import WebKit

/// Draws an SVG logo the way a browser does, as an image with JavaScript off, so a script inside it never runs.
/// ImageIO can't decode SVG, and many sites only offer an SVG icon.
@MainActor
enum SVGSnapshot {
    static func image(svg: Data, size: Int) async -> CGImage? {
        let config = WKWebViewConfiguration()
        config.defaultWebpagePreferences.allowsContentJavaScript = false
        config.websiteDataStore = .nonPersistent()
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: size, height: size), configuration: config)
        #if os(macOS)
        web.setValue(false, forKey: "drawsBackground")
        #else
        web.isOpaque = false
        web.backgroundColor = .clear
        web.scrollView.backgroundColor = .clear
        #endif
        let html = """
        <!doctype html><html><head><meta name="viewport" content="width=\(size)">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:">
        <style>html,body{margin:0;background:transparent}img{width:\(size)px;height:\(size)px;object-fit:contain;display:block}</style>
        </head><body><img src="data:image/svg+xml;base64,\(svg.base64EncodedString())"></body></html>
        """
        let loader = Loader()
        web.navigationDelegate = loader
        let loaded = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
            loader.done = done
            web.loadHTMLString(html, baseURL: nil)
            Task { try? await Task.sleep(for: .seconds(4)); loader.finish(false) }
        }
        guard loaded else { return nil }
        let snapshot = WKSnapshotConfiguration()
        snapshot.rect = CGRect(x: 0, y: 0, width: size, height: size)
        snapshot.snapshotWidth = NSNumber(value: size)
        guard let picture = try? await web.takeSnapshot(configuration: snapshot) else { return nil }
        #if os(macOS)
        return picture.cgImage(forProposedRect: nil, context: nil, hints: nil)
        #else
        return picture.cgImage
        #endif
    }

    private final class Loader: NSObject, WKNavigationDelegate {
        var done: CheckedContinuation<Bool, Never>?
        func finish(_ ok: Bool) { done?.resume(returning: ok); done = nil }
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { finish(true) }
        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { finish(false) }
        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) { finish(false) }
    }
}

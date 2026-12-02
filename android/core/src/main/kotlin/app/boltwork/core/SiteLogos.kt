package app.boltwork.core

/**
 * Logos that ship with Boltwork for the most visited websites (site-logos/site-logos.json at the top of the repo,
 * made by scripts/site-logos.mjs). A login on one of these sites gets its logo without Boltwork contacting the site,
 * so they're used whether or not Website logos is on. Same matching as the desktop app (src/core/siteLogos.ts).
 */
object SiteLogos {
    /** Hosting services where each subdomain is someone else's site, so only an exact match counts. */
    private val HOSTED = listOf(
        "github.io", "gitlab.io", "blogspot.com", "wordpress.com", "tumblr.com", "substack.com", "herokuapp.com", "appspot.com",
        "azurewebsites.net", "cloudfront.net", "amazonaws.com", "netlify.app", "vercel.app", "pages.dev", "workers.dev",
        "web.app", "firebaseapp.com", "wixsite.com", "myshopify.com", "weebly.com", "squarespace.com", "notion.site",
        "glitch.me", "repl.co", "fly.dev", "onrender.com", "ngrok.io", "ngrok-free.app", "duckdns.org", "no-ip.org",
        "ddns.net", "myfritz.net", "synology.me", "ts.net", "zendesk.com", "freshdesk.com",
    )

    /**
     * The bundled logo for a host: its own, or its parent domain's (accounts.google.com → google.com), except under
     * hosting services where subdomains belong to other people.
     */
    fun logoFor(bundle: Map<String, String>, host: String): String? {
        val h0 = host.lowercase().removePrefix("www.")
        bundle[h0]?.let { return it }
        if (HOSTED.any { h0.endsWith(".$it") }) return null
        var h = h0.substringAfter('.', "")
        while (h.contains('.')) {
            bundle[h]?.let { return it }
            h = h.substringAfter('.')
        }
        return null
    }
}

package app.boltwork.core

/**
 * Which logins belong to the website or app asking to fill. Websites match by registrable domain, as on iPhone.
 * Android apps match a saved `androidapp://<package>` address, or a website whose domain is the package name
 * reversed (com.example.app → example.com).
 */
class LoginMatch(webDomain: String?, val packageName: String?, val appName: String? = null) {
    val domain: String? = webDomain?.trim()?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
    private val base: String? = domain?.let { Domain.base(it) }

    /** A guess from the package name. Any app can choose its package name, so this only suggests, never fills directly. */
    private val guessedBase: String? = if (domain != null || packageName == null) null else
        packageName.lowercase().split('.').filter { it.isNotEmpty() }.takeIf { it.size >= 2 }?.let { Domain.base(it.reversed().joinToString(".")) }

    /**
     * The app's own words, for matching a website by name: its package name's parts and its label, letters and
     * digits only ("com.chickfila.cfaflagship", "Chick-fil-A" → chickfila, cfaflagship). Also only a guess.
     */
    private val appWords: Set<String> = if (domain != null || packageName == null) emptySet() else
        (packageName.split('.').drop(1) + listOfNotNull(appName)).map(::squash)
            .filter { it.length >= 4 && it !in genericWords }.toSet()

    /** Whether a website's name is the app's: chick-fil-a.com for the Chick-fil-A app. */
    private fun sameName(base: String): Boolean {
        if (appWords.isEmpty()) return false
        // The package's own domain under another ending (example.org for com.example) isn't a match.
        if (base.substringBefore('.') == guessedBase?.substringBefore('.')) return false
        val name = squash(base.substringBefore('.'))
        return name.length >= 4 && name !in genericWords && (name in appWords || appWords.any { it.startsWith(name) })
    }

    /** The address to save on a new login for this site or app. */
    val saveAddress: String? get() = domain?.let { "https://$it" } ?: packageName?.let { "$APP_SCHEME$it" }

    /** What to call the site or app when asking the user. */
    val label: String get() = domain ?: appName?.takeIf { it.isNotBlank() } ?: packageName ?: "this app"

    /** Whether the login is for this site or app. With [guesses], also logins whose website matches the reversed package name. */
    fun matches(item: Item, guesses: Boolean = false): Boolean = item.content.urls.any { u ->
        val url = u.url.trim()
        if (url.lowercase().startsWith(APP_SCHEME)) packageName != null && domain == null && url.substring(APP_SCHEME.length).trimEnd('/') == packageName
        else Domain.host(url).takeIf { it.isNotEmpty() }?.let { h ->
            // A website set to fill only on exactly its own site doesn't match the rest of its domain, or an app.
            if (u.match == MATCH_HOST) h == domain
            else Domain.base(h).let { it == base || (guesses && (it == guessedBase || sameName(it))) }
        } == true
    }

    /** Active logins with a password that match, most used first. */
    fun logins(items: List<Item>, guesses: Boolean = false): List<Item> = items
        .filter { it.state == ItemState.active && it.category == ItemCategory.login && it.content.field(FieldPurpose.password) != null && matches(it, guesses) }
        .sortedWith(compareByDescending<Item> { it.useCount }.thenBy { it.title.lowercase() })

    /** Logins that only match by a guess from the app's package or name, so filling them asks first. */
    fun guessedLogins(items: List<Item>): List<Item> {
        val sure = logins(items).map { it.id }.toSet()
        return logins(items, guesses = true).filter { it.id !in sure }
    }

    /** Whether this is an app rather than a website. */
    val isApp: Boolean get() = domain == null && packageName != null

    companion object {
        const val APP_SCHEME = "androidapp://"
        /** [ItemUrl.match] for a website that fills only on exactly its own site. */
        const val MATCH_HOST = "host"

        /**
         * The two choices for where a website's login fills, worded for it: "Anywhere on example.com" and
         * "Only on accounts.example.com". Null for an address that isn't a website.
         */
        fun choices(url: String): Pair<String, String>? {
            if (url.trim().lowercase().startsWith(APP_SCHEME)) return null
            val host = Domain.host(url).takeIf { it.contains('.') } ?: return null
            val base = Domain.base(host)
            return "Anywhere on $base" to (if (host == base) "Only on $host, not its subdomains" else "Only on $host")
        }

        private fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        private val genericWords = setOf("android", "mobile", "app", "apps", "client", "flagship", "official", "google", "login", "account", "accounts", "online", "wallet", "member", "members")
    }
}

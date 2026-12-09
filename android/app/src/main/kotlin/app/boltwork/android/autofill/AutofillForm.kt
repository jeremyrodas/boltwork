package app.boltwork.android.autofill

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import app.boltwork.core.CardFill
import app.boltwork.core.CardPart
import app.boltwork.core.IdentityFill
import app.boltwork.core.IdentityPart
import app.boltwork.core.LoginMatch

/** The sign-in fields on the screen asking to fill, and the site or app they belong to. */
class AutofillForm(
    val usernames: List<AutofillId>,
    val passwords: List<AutofillId>,
    val codes: List<AutofillId>,
    val match: LoginMatch,
    /** What was typed, for saving. */
    val typedUsername: String?,
    val typedPassword: String?,
    /** Name, address, email and phone fields, filled from an Identity item. */
    val identity: Map<IdentityPart, List<AutofillId>> = emptyMap(),
    /** Card number, name on card, expiry and security code fields, filled from a Credit Card item. */
    val cards: Map<CardPart, List<AutofillId>> = emptyMap(),
    /** The most characters each card field takes, where the app says (a two-digit year, "MM/YY" or "MM/YYYY"). */
    val maxLengths: Map<AutofillId, Int> = emptyMap(),
) {
    val allIds get() = usernames + passwords + codes

    /** Whether the form asks for personal details beyond a sign-in email: a name, an address, a phone number. */
    val wantsIdentity get() = identity.keys.any { it != IdentityPart.Email } && passwords.isEmpty()

    /** Whether the form asks for a payment card. */
    val wantsCard get() = cards.containsKey(CardPart.Number) || cards.containsKey(CardPart.Cvv) || cards.containsKey(CardPart.Expiry) || cards.containsKey(CardPart.ExpMonth)

    companion object {
        /** Browsers that report the website's domain honestly. Any other app's claimed domain is ignored. */
        private val browsers = setOf(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "com.google.android.apps.chrome",
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus",
            "com.brave.browser", "com.microsoft.emmx", "com.opera.browser", "com.sec.android.app.sbrowser",
            "com.duckduckgo.mobile.android", "com.vivaldi.browser", "com.kiwibrowser.browser", "org.chromium.chrome",
        )

        fun parse(structure: AssistStructure, appName: (String) -> String? = { null }): AutofillForm? {
            val pkg = structure.activityComponent?.packageName
            if (pkg == null || pkg.startsWith("app.boltwork.")) return null
            val usernames = mutableListOf<AutofillId>()
            val passwords = mutableListOf<AutofillId>()
            val codes = mutableListOf<AutofillId>()
            val textFields = mutableListOf<AssistStructure.ViewNode>()
            var webDomain: String? = null
            var typedUsername: String? = null
            var typedPassword: String? = null
            val identity = linkedMapOf<IdentityPart, MutableList<AutofillId>>()
            val cards = linkedMapOf<CardPart, MutableList<AutofillId>>()
            val maxLengths = mutableMapOf<AutofillId, Int>()
            // Apps often put a field's name in a separate text just above it ("Username", "Login ID"): the latest one seen.
            var label: String? = null

            fun visit(node: AssistStructure.ViewNode) {
                node.webDomain?.takeIf { it.isNotBlank() }?.let { if (webDomain == null) webDomain = it }
                val id = node.autofillId
                val editable = node.autofillType == View.AUTOFILL_TYPE_TEXT
                if (!editable && node.visibility == View.VISIBLE && node.childCount == 0) {
                    node.text?.toString()?.trim()?.takeIf { it.length in 2..40 }?.let { label = it }
                }
                if (id != null && editable && node.visibility == View.VISIBLE) {
                    val value = node.autofillValue?.takeIf { it.isText }?.textValue?.toString()?.takeIf { it.isNotEmpty() }
                    val near = label
                    label = null
                    val card = cardPart(node, near)
                    if (card != null) {
                        cards.getOrPut(card) { mutableListOf() } += id
                        if (android.os.Build.VERSION.SDK_INT >= 28 && node.maxTextLength > 0) maxLengths[id] = node.maxTextLength
                        for (i in 0 until node.childCount) visit(node.getChildAt(i))
                        return
                    }
                    val kind = kind(node, near)
                    if (kind != Kind.Password && kind != Kind.Code) identityPart(node, near)?.let { identity.getOrPut(it) { mutableListOf() } += id }
                    when (kind) {
                        Kind.Username -> { usernames += id; if (typedUsername == null) typedUsername = value }
                        Kind.Password -> { passwords += id; if (typedPassword == null) typedPassword = value }
                        Kind.Code -> codes += id
                        Kind.Text -> textFields += node
                        Kind.Other -> {}
                    }
                    if (kind == Kind.Password && usernames.isEmpty()) {
                        // No marked username field: the text field just before the password usually is one.
                        textFields.lastOrNull()?.let { usernames += it.autofillId!!; typedUsername = it.autofillValue?.takeIf { v -> v.isText }?.textValue?.toString()?.takeIf { v -> v.isNotEmpty() } }
                    }
                }
                for (i in 0 until node.childCount) visit(node.getChildAt(i))
            }
            for (i in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(i).rootViewNode)

            if (passwords.isEmpty() && codes.isEmpty() && usernames.isEmpty() && identity.isEmpty() && cards.isEmpty()) return null
            val domain = if (pkg in browsers) webDomain else null
            // A browser page with no domain can't be matched safely.
            if (pkg in browsers && domain == null) return null
            return AutofillForm(usernames.distinct(), passwords.distinct(), codes.distinct(), LoginMatch(domain, if (domain == null) pkg else null, if (domain == null) appName(pkg) else null), typedUsername, typedPassword, identity, cards, maxLengths)
        }

        private enum class Kind { Username, Password, Code, Text, Other }

        /** Everything that names a field: its HTML attributes, view id, hint, description and the label just above it. */
        private fun wordsOf(node: AssistStructure.ViewNode, label: String?): String {
            val attrs = node.htmlInfo?.attributes.orEmpty().associate { it.first.lowercase() to (it.second ?: "") }
            return listOfNotNull(attrs["name"], attrs["id"], attrs["placeholder"], attrs["aria-label"], attrs["label"], attrs["title"],
                node.idEntry, node.hint, node.contentDescription?.toString(), label).joinToString(" ")
        }

        private fun hintsOf(node: AssistStructure.ViewNode): List<String> {
            val auto = node.htmlInfo?.attributes.orEmpty().firstOrNull { it.first.equals("autocomplete", true) }?.second
            return node.autofillHints.orEmpty().toList() + listOfNotNull(auto?.takeIf { it.isNotBlank() && it != "on" && it != "off" })
        }

        /** Which personal detail a field asks for, from its hints, autocomplete attribute, name, id and label. */
        private fun identityPart(node: AssistStructure.ViewNode, label: String?): IdentityPart? {
            val html = node.htmlInfo
            if (html != null && !html.tag.equals("input", true) && !html.tag.equals("select", true) && !html.tag.equals("textarea", true)) return null
            return IdentityFill.partFor(hintsOf(node), wordsOf(node, label))
        }

        /** Which part of a payment card a field asks for. */
        private fun cardPart(node: AssistStructure.ViewNode, label: String?): CardPart? {
            val html = node.htmlInfo
            if (html != null && !html.tag.equals("input", true)) return null
            return CardFill.partFor(hintsOf(node), wordsOf(node, label))
        }

        private fun kind(node: AssistStructure.ViewNode, label: String? = null): Kind {
            val hints = node.autofillHints.orEmpty().map { it.lowercase() }
            if (hints.any { "otp" in it || "one-time" in it || "2fa" in it || "sms" in it }) return Kind.Code
            if (hints.any { "password" in it }) return Kind.Password
            if (hints.any { it == View.AUTOFILL_HINT_USERNAME.lowercase() || it == View.AUTOFILL_HINT_EMAIL_ADDRESS.lowercase() || "username" in it || "email" in it }) return Kind.Username

            val html = node.htmlInfo
            if (html != null) {
                if (!html.tag.equals("input", true)) return Kind.Other
                val attrs = html.attributes.orEmpty().associate { it.first.lowercase() to (it.second ?: "").lowercase() }
                val type = attrs["type"] ?: "text"
                val auto = attrs["autocomplete"].orEmpty()
                val name = "${attrs["name"]} ${attrs["id"]}"
                // The name a person reads: placeholder, aria-label, title and the label above it. "Login" and "username" there make it a sign-in field.
                val shown = wordsOf(node, label).lowercase()
                return when {
                    "one-time-code" in auto || Regex("otp|totp|2fa|mfa|one.?time|verification.?code").containsMatchIn(name) -> Kind.Code
                    type == "password" || "password" in auto -> Kind.Password
                    type in setOf("search", "hidden", "checkbox", "radio", "submit", "button") -> Kind.Other
                    "username" in auto || type == "email" || "email" in auto || Regex("user|login|email|account").containsMatchIn(name) -> Kind.Username
                    Regex("user.?name|user.?id|log.?in|sign.?in|e-?mail|account").containsMatchIn(shown) && !Regex("search|coupon|promo").containsMatchIn(shown) -> Kind.Username
                    type in setOf("text", "tel") -> Kind.Text
                    else -> Kind.Other
                }
            }

            val input = node.inputType
            if (input and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT) {
                val variation = input and InputType.TYPE_MASK_VARIATION
                if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) return Kind.Password
                if (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) return Kind.Username
            }
            if (input and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER && input and InputType.TYPE_NUMBER_VARIATION_PASSWORD != 0) return Kind.Password
            val words = listOfNotNull(node.idEntry, node.hint, node.text?.toString(), node.contentDescription?.toString(), label).joinToString(" ").lowercase()
            return when {
                Regex("otp|2fa|one.?time|verification code|authenticator").containsMatchIn(words) -> Kind.Code
                Regex("pass(word|code)?|pwd|\\bpin\\b").containsMatchIn(words) && node.className?.contains("EditText") == true -> Kind.Password
                Regex("user|login|e-?mail|account|phone").containsMatchIn(words) -> Kind.Username
                node.className?.contains("EditText") == true || input and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT -> Kind.Text
                else -> Kind.Other
            }
        }
    }
}

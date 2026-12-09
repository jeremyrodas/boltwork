package app.boltwork.android.autofill

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import app.boltwork.android.AppModel
import app.boltwork.android.BoltworkApplication
import app.boltwork.android.Phase
import app.boltwork.android.R
import app.boltwork.android.SiteIconFetcher
import app.boltwork.core.CardFill
import app.boltwork.core.CardPart
import app.boltwork.core.FieldPurpose
import app.boltwork.core.IdentityFill
import app.boltwork.core.ItemCategory
import app.boltwork.core.ItemState
import app.boltwork.core.Item
import app.boltwork.core.Totp
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offers logins from the vault on other apps' and websites' sign-in screens, and offers to save new ones.
 * Logins only fill where their website or app matches; anything else goes through the picker, where the person chooses.
 */
class BoltworkAutofillService : AutofillService() {
    private val model get() = (application as BoltworkApplication).model

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val form = request.fillContexts.lastOrNull()?.structure?.let { AutofillForm.parse(it, ::appName) }
        if (form == null || model.phase == Phase.SignedOut) return callback.onSuccess(null)
        model.lockIfIdle()
        callback.onSuccess(suggestions(this, model, form, InlineChips.from(this, request)))
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val form = request.fillContexts.lastOrNull()?.structure?.let { AutofillForm.parse(it, ::appName) }
        val password = form?.typedPassword
        if (form == null || password.isNullOrEmpty()) return callback.onSuccess()
        AutofillActivity.pendingSave = AutofillActivity.PendingSave(form.match, form.typedUsername.orEmpty(), password)
        callback.onSuccess(AutofillActivity.saveIntent(this).intentSender)
    }

    private fun appName(pkg: String): String? =
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull()

    companion object {
        private val requestCodes = AtomicInteger(1)
        fun nextRequestCode() = requestCodes.incrementAndGet()

        /** One suggestion: the login's logo (or Boltwork's icon), its title and a subtitle. */
        fun presentation(context: Context, title: String, subtitle: String, icon: String? = null) = RemoteViews(context.packageName, R.layout.autofill_item).apply {
            icon?.let(SiteIconFetcher::decode)?.let { setImageViewBitmap(R.id.autofill_icon, it) }
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_subtitle, subtitle)
        }

        /** The values for one login, filled into this form. */
        /**
         * What to offer on a form. While Boltwork is locked, one "Unlock Boltwork" suggestion: it asks for a fingerprint
         * or face over the app being filled, then shows these suggestions there, without opening Boltwork.
         */
        fun suggestions(context: Context, model: AppModel, form: AutofillForm, chips: InlineChips?): FillResponse? {
            if (model.phase != Phase.Unlocked) {
                if (form.allIds.isEmpty() && !form.wantsIdentity && !form.wantsCard) return null
                val ids = (form.allIds + form.identity.values.flatten() + form.cards.values.flatten()).distinct()
                val subtitle = when {
                    form.wantsCard -> "Fill your card"
                    form.allIds.isEmpty() -> "Fill your name and address"
                    else -> form.match.label
                }
                val sender = AutofillActivity.unlockIntent(context, form).intentSender
                val inline = chips?.chip(0, "Unlock Boltwork", "", null)
                val locked = FillResponse.Builder()
                if (inline != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) locked.setAuthentication(ids.toTypedArray(), sender, presentation(context, "Unlock Boltwork", subtitle), inline)
                else locked.setAuthentication(ids.toTypedArray(), sender, presentation(context, "Unlock Boltwork", subtitle))
                saveInfo(form)?.let { locked.setSaveInfo(it) }
                return locked.build()
            }
            val response = FillResponse.Builder()
            // Keyboard chips run out first: keep room for the Boltwork and New login chips after the matches.
            val matchChips = chips?.let { (it.max - 2).coerceAtLeast(0) } ?: 0
            var next = 0
            var count = 0
            var matches = emptyList<Item>()
            fun addIdentities() = identityDatasets(context, model.items, form.identity).onEach { response.addDataset(it) }.size
            if (form.wantsCard) count += cardDatasets(context, model.items, form).onEach { response.addDataset(it) }.size
            if (form.wantsIdentity) count += addIdentities()
            if (form.allIds.isNotEmpty()) {
                matches = form.match.logins(model.items).take(5)
                for (item in matches) {
                    val username = item.content.field(FieldPurpose.username)?.value.orEmpty()
                    val subtitle = username.ifEmpty { "Login" }
                    val inline = if (next < matchChips) chips?.chip(next, item.title, subtitle, item.content.icon?.let(SiteIconFetcher::decode)) else null
                    if (inline != null) next++
                    response.addDataset(dataset(context, form, item, presentation(context, item.title, subtitle, item.content.icon), inline))
                    count++
                }
                // Same website by the app's package or name: offered too, and confirmed once before filling.
                for (item in form.match.guessedLogins(model.items).take(3)) {
                    val username = item.content.field(FieldPurpose.username)?.value.orEmpty()
                    val guess = Dataset.Builder(presentation(context, item.title, listOf(username, "for ${form.match.label}?").filter { it.isNotEmpty() }.joinToString(" · "), item.content.icon))
                    form.allIds.forEach { guess.setValue(it, null) }
                    guess.setAuthentication(AutofillActivity.confirmIntent(context, form, item.id).intentSender)
                    response.addDataset(guess.build())
                    count++
                }
            }
            if (!form.wantsIdentity && form.passwords.isEmpty() && form.identity.size >= 2) count += addIdentities()
            // A form with only personal or card details: no logins to pick from.
            if (form.allIds.isEmpty()) return if (count > 0) response.build() else null

            val picker = Dataset.Builder(presentation(context, "Choose from Boltwork…", form.match.label))
            chips?.chip(next++, "Boltwork", "Search", null)?.let { picker.setInlinePresentationCompat(it) }
            form.allIds.forEach { picker.setValue(it, null) }
            picker.setAuthentication(AutofillActivity.pickIntent(context, form).intentSender)
            response.addDataset(picker.build())

            // A quick way to save a login for a site or app with none yet.
            if (form.passwords.isNotEmpty() && matches.isEmpty()) {
                val create = Dataset.Builder(presentation(context, "New login", "Save one for ${form.match.label}"))
                chips?.chip(next, "New login", "", null)?.let { create.setInlinePresentationCompat(it) }
                form.allIds.forEach { create.setValue(it, null) }
                create.setAuthentication(AutofillActivity.newLoginIntent(context, form).intentSender)
                response.addDataset(create.build())
            }
            saveInfo(form)?.let { response.setSaveInfo(it) }
            return response.build()
        }

        private fun saveInfo(form: AutofillForm): SaveInfo? = if (form.passwords.isEmpty()) null else
            SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD or (if (form.usernames.isNotEmpty()) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0), form.passwords.toTypedArray())
                .apply { if (form.usernames.isNotEmpty()) setOptionalIds(form.usernames.toTypedArray()) }
                .build()

        /** One suggestion per Identity item, yours first, filling the name, address, email and phone fields the form has. */
        fun identityDatasets(context: Context, items: List<Item>, fields: Map<app.boltwork.core.IdentityPart, List<AutofillId>>): List<Dataset> {
            val out = mutableListOf<Dataset>()
            val me = CardFill.me(items)?.id
            val identities = items.filter { it.state == ItemState.active && it.category == ItemCategory.identity }
                .sortedWith(compareByDescending<Item> { it.id == me }.thenByDescending { it.useCount }.thenBy { it.title.lowercase() })
            for (item in identities) {
                if (out.size >= 5) break
                val values = IdentityFill.values(item)
                val name = values[app.boltwork.core.IdentityPart.Name] ?: item.title
                val builder = Dataset.Builder(presentation(context, if (item.id == me) "$name (me)" else name,
                    listOfNotNull(values[app.boltwork.core.IdentityPart.Street], values[app.boltwork.core.IdentityPart.Email]).firstOrNull() ?: item.title))
                var any = false
                for ((part, ids) in fields) {
                    val value = values[part] ?: continue
                    ids.forEach { builder.setValue(it, AutofillValue.forText(value)) }
                    any = true
                }
                if (any) out += builder.build()
            }
            return out
        }

        /** One suggestion per Credit Card item, filling the number, name on card, expiry and security code fields the form has. */
        fun cardDatasets(context: Context, items: List<Item>, form: AutofillForm): List<Dataset> {
            val me = CardFill.me(items)
            val out = mutableListOf<Dataset>()
            val cards = items.filter { it.state == ItemState.active && it.category == ItemCategory.creditCard }
                .sortedWith(compareByDescending<Item> { it.useCount }.thenBy { it.title.lowercase() })
            for (item in cards) {
                if (out.size >= 5) break
                val values = CardFill.values(item, me)
                val number = values[CardPart.Number] ?: continue
                val subtitle = listOfNotNull(values[CardPart.Type] ?: "Card", "•••• ${number.takeLast(4)}", values[CardPart.Expiry]).joinToString(" · ")
                val builder = Dataset.Builder(presentation(context, item.title, subtitle, item.content.icon))
                var any = false
                for ((part, ids) in form.cards) for (id in ids) {
                    val value = values.valueFor(part, form.maxLengths[id] ?: 0) ?: continue
                    builder.setValue(id, AutofillValue.forText(value))
                    any = true
                }
                // Name and address boxes on the same checkout form get your details too.
                if (me != null) {
                    val mine = IdentityFill.values(me)
                    for ((part, ids) in form.identity) { val v = mine[part] ?: continue; ids.forEach { builder.setValue(it, AutofillValue.forText(v)) }; any = true }
                }
                if (any) out += builder.build()
            }
            return out
        }

        fun dataset(context: Context, form: AutofillForm, item: Item, presentation: RemoteViews, inline: InlinePresentation? = null): Dataset {
            val builder = Dataset.Builder(presentation)
            inline?.let { builder.setInlinePresentationCompat(it) }
            val username = item.content.field(FieldPurpose.username)?.value.orEmpty()
            val password = item.content.field(FieldPurpose.password)?.value.orEmpty()
            val code = item.content.field(FieldPurpose.totp)?.value?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Totp(it).code(System.currentTimeMillis()) }.getOrNull() }
            fun set(ids: List<AutofillId>, value: String) = ids.forEach { builder.setValue(it, AutofillValue.forText(value)) }
            set(form.usernames, username)
            set(form.passwords, password)
            if (code != null) set(form.codes, code)
            // A dataset needs one value; a code-only screen with no code still offers the login's username.
            if (form.usernames.isEmpty() && form.passwords.isEmpty() && code == null) set(form.codes, "")
            return builder.build()
        }

        /** Lets the system open Boltwork's screen when the person taps, even though Boltwork isn't in the foreground. */
        @Suppress("DEPRECATION")
        fun pending(context: Context, intent: Intent): PendingIntent {
            val options = when {
                Build.VERSION.SDK_INT >= 36 -> ActivityOptions.makeBasic().setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS).toBundle()
                Build.VERSION.SDK_INT >= 34 -> ActivityOptions.makeBasic().setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
                else -> null
            }
            return PendingIntent.getActivity(context, nextRequestCode(), intent, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE, options)
        }
    }
}

@Suppress("DEPRECATION")
private fun Dataset.Builder.setInlinePresentationCompat(inline: InlinePresentation) {
    if (Build.VERSION.SDK_INT >= 30) setInlinePresentation(inline)
}

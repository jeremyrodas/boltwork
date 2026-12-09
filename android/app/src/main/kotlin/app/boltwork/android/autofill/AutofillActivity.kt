package app.boltwork.android.autofill

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import app.boltwork.android.AppModel
import app.boltwork.android.BoltworkApplication
import app.boltwork.android.BuildConfig
import app.boltwork.android.Phase
import app.boltwork.android.ui.BoltworkTheme
import app.boltwork.android.ui.ItemRow
import app.boltwork.android.ui.LockScreen
import app.boltwork.android.ui.PasswordField
import app.boltwork.core.FieldPurpose
import app.boltwork.core.Item
import app.boltwork.core.ItemCategory
import app.boltwork.core.ItemState
import app.boltwork.core.LoginMatch
import app.boltwork.core.PasswordGenerator
import kotlinx.coroutines.launch

/** Unlocks the vault for AutoFill, lets the person pick a login, and saves logins AutoFill offered to keep. */
class AutofillActivity : FragmentActivity() {
    class PendingSave(val match: LoginMatch, val username: String, val password: String)

    private val model get() = (application as BoltworkApplication).model

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.DEBUG) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val save = intent.getBooleanExtra(EXTRA_SAVE, false)
        val pendingSave = if (save) pendingSave.also { pendingSave = null } else null
        if (save && pendingSave == null) return finish()
        val newLogin = intent.getBooleanExtra(EXTRA_NEW, false)
        val unlockOnly = intent.getBooleanExtra(EXTRA_UNLOCK, false)
        val identityFields = intent.getBundleExtra(EXTRA_IDENTITY)?.let { b ->
            b.keySet().mapNotNull { k -> runCatching { app.boltwork.core.IdentityPart.valueOf(k) }.getOrNull()?.let { it to androidx.core.os.BundleCompat.getParcelableArrayList(b, k, AutofillId::class.java).orEmpty() } }.toMap()
        }.orEmpty()
        val cardFields = intent.getBundleExtra(EXTRA_CARDS)?.let { b ->
            b.keySet().mapNotNull { k -> runCatching { app.boltwork.core.CardPart.valueOf(k) }.getOrNull()?.let { it to androidx.core.os.BundleCompat.getParcelableArrayList(b, k, AutofillId::class.java).orEmpty() } }.toMap()
        }.orEmpty()
        val maxLengths = intent.getBundleExtra(EXTRA_MAX_LENGTHS)?.let { b ->
            val ids = androidx.core.os.BundleCompat.getParcelableArrayList(b, "ids", AutofillId::class.java).orEmpty()
            ids.zip(b.getIntArray("lengths")?.toList().orEmpty()).toMap()
        }.orEmpty()
        val form = if (save) null else PickForm(
            ids(EXTRA_USERNAMES), ids(EXTRA_PASSWORDS), ids(EXTRA_CODES),
            LoginMatch(intent.getStringExtra(EXTRA_DOMAIN), intent.getStringExtra(EXTRA_PACKAGE), intent.getStringExtra(EXTRA_APP_NAME)),
        )
        setContent {
            BoltworkTheme {
                // The window is see-through: while locked, only the fingerprint or face prompt shows, over the app being filled.
                when (model.phase) {
                    Phase.SignedOut -> Opaque { SignedOutScreen { finish() } }
                    Phase.Locked -> QuickUnlockGate(model, onCancel = { finish() })
                    Phase.Unlocked ->
                        if (unlockOnly) androidx.compose.runtime.LaunchedEffect(Unit) { returnSuggestions(form!!, identityFields, cardFields, maxLengths) }
                        else Opaque { if (pendingSave != null) SaveScreen(model, pendingSave, onDone = { finish() })
                        else {
                            val confirm = intent.getStringExtra(EXTRA_CONFIRM)?.let { id -> model.items.firstOrNull { it.id == id } }
                            var creating by remember { mutableStateOf(newLogin) }
                            if (confirm != null) ConfirmScreen(confirm, form!!.match, onFill = { always -> fill(form, confirm, link = always) }, onCancel = { finish() })
                            else if (creating) NewLoginScreen(
                                model, form!!.match, intent.getStringExtra(EXTRA_USERNAME).orEmpty(),
                                onSaved = { fill(form, it, link = false) },
                                onCancel = { if (newLogin) finish() else creating = false },
                            )
                            else PickerScreen(model, form!!.match, onPick = { fill(form, it, link = true) }, onNew = { creating = true }, onCancel = { finish() })
                        } }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); model.cameBack() }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) model.leftApp() }

    private fun ids(key: String): List<AutofillId> = IntentCompat.getParcelableArrayListExtra(intent, key, AutofillId::class.java).orEmpty()

    private class PickForm(val usernames: List<AutofillId>, val passwords: List<AutofillId>, val codes: List<AutofillId>, val match: LoginMatch)

    /** Fills the login; with [link], an app it didn't match yet is saved on the login, so next time it's suggested directly. */
    private fun fill(form: PickForm, item: Item, link: Boolean) {
        val pkg = form.match.packageName
        if (link && form.match.isApp && pkg != null && !form.match.matches(item)) model.linkApp(item.id, pkg)
        val asForm = AutofillForm(form.usernames, form.passwords, form.codes, form.match, null, null)
        val dataset = BoltworkAutofillService.dataset(this, asForm, item, BoltworkAutofillService.presentation(this, item.title, "", item.content.icon))
        model.markUsed(item.id)
        setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset))
        finish()
    }

    /** Unlocked from the "Unlock Boltwork" suggestion: hand the form's suggestions back to the app being filled. */
    private fun returnSuggestions(
        form: PickForm, identity: Map<app.boltwork.core.IdentityPart, List<AutofillId>>,
        cards: Map<app.boltwork.core.CardPart, List<AutofillId>>, maxLengths: Map<AutofillId, Int>,
    ) {
        val asForm = AutofillForm(form.usernames, form.passwords, form.codes, form.match, null, null, identity = identity, cards = cards, maxLengths = maxLengths)
        val response = BoltworkAutofillService.suggestions(this, model, asForm, null)
        setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response))
        finish()
    }

    companion object {
        /** Handed from the service to this screen in memory, so typed passwords never travel in an intent. */
        @Volatile var pendingSave: PendingSave? = null

        private const val EXTRA_SAVE = "save"
        private const val EXTRA_USERNAMES = "usernames"
        private const val EXTRA_PASSWORDS = "passwords"
        private const val EXTRA_CODES = "codes"
        private const val EXTRA_DOMAIN = "domain"
        private const val EXTRA_PACKAGE = "package"
        private const val EXTRA_APP_NAME = "appName"
        private const val EXTRA_CONFIRM = "confirm"
        private const val EXTRA_NEW = "new"
        private const val EXTRA_USERNAME = "username"
        private const val EXTRA_IDENTITY = "identity"
        private const val EXTRA_UNLOCK = "unlock"
        private const val EXTRA_CARDS = "cards"
        private const val EXTRA_MAX_LENGTHS = "maxLengths"

        /** Unlocks (a fingerprint or face over the app), then hands back the form's suggestions to pick from there. */
        fun unlockIntent(context: Context, form: AutofillForm) = BoltworkAutofillService.pending(
            context,
            pickIntentFor(context, form).putExtra(EXTRA_UNLOCK, true).putExtra(EXTRA_IDENTITY, Bundle().apply {
                for ((part, ids) in form.identity) putParcelableArrayList(part.name, ArrayList(ids))
            }).putExtra(EXTRA_CARDS, Bundle().apply {
                for ((part, ids) in form.cards) putParcelableArrayList(part.name, ArrayList(ids))
            }).putExtra(EXTRA_MAX_LENGTHS, Bundle().apply {
                putParcelableArrayList("ids", ArrayList(form.maxLengths.keys))
                putIntArray("lengths", form.maxLengths.values.toIntArray())
            }),
        )

        /** Asks once before filling a login that only matches the app by a guess. */
        fun confirmIntent(context: Context, form: AutofillForm, itemId: String) = BoltworkAutofillService.pending(
            context, pickIntentFor(context, form).putExtra(EXTRA_CONFIRM, itemId),
        )

        fun pickIntent(context: Context, form: AutofillForm) = BoltworkAutofillService.pending(context, pickIntentFor(context, form))

        private fun pickIntentFor(context: Context, form: AutofillForm) =
            Intent(context, AutofillActivity::class.java)
                .putParcelableArrayListExtra(EXTRA_USERNAMES, ArrayList(form.usernames))
                .putParcelableArrayListExtra(EXTRA_PASSWORDS, ArrayList(form.passwords))
                .putParcelableArrayListExtra(EXTRA_CODES, ArrayList(form.codes))
                .putExtra(EXTRA_DOMAIN, form.match.domain)
                .putExtra(EXTRA_PACKAGE, form.match.packageName)
                .putExtra(EXTRA_APP_NAME, form.match.appName)

        /** Straight to the New Login form, with the website (and any username already typed) filled in. */
        fun newLoginIntent(context: Context, form: AutofillForm) = BoltworkAutofillService.pending(
            context,
            Intent(context, AutofillActivity::class.java)
                .putParcelableArrayListExtra(EXTRA_USERNAMES, ArrayList(form.usernames))
                .putParcelableArrayListExtra(EXTRA_PASSWORDS, ArrayList(form.passwords))
                .putParcelableArrayListExtra(EXTRA_CODES, ArrayList(form.codes))
                .putExtra(EXTRA_DOMAIN, form.match.domain)
                .putExtra(EXTRA_PACKAGE, form.match.packageName)
                .putExtra(EXTRA_APP_NAME, form.match.appName)
                .putExtra(EXTRA_USERNAME, form.typedUsername)
                .putExtra(EXTRA_NEW, true),
        )

        fun saveIntent(context: Context) = BoltworkAutofillService.pending(
            context, Intent(context, AutofillActivity::class.java).putExtra(EXTRA_SAVE, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

@Composable
private fun SignedOutScreen(onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically)) {
        Text("Boltwork isn’t set up", style = MaterialTheme.typography.headlineSmall)
        Text("Open Boltwork and sign in or create a vault, then try again.")
        Button(onClick = onClose) { Text("Close") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerScreen(model: AppModel, match: LoginMatch, onPick: (Item) -> Unit, onNew: () -> Unit, onCancel: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val logins = model.items.filter { it.state == ItemState.active && it.category == ItemCategory.login && it.content.field(FieldPurpose.password) != null }
    val suggested = match.logins(logins, guesses = true)
    val q = query.trim().lowercase()
    // Only this site's logins until the person searches: the rest of the vault isn't laid out on another site's screen.
    val others = if (q.isEmpty()) emptyList() else logins
        .filter { q in it.title.lowercase() || q in it.content.field(FieldPurpose.username)?.value.orEmpty().lowercase() || it.content.urls.any { u -> q in u.url.lowercase() } }
        .sortedBy { it.title.lowercase() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Fill for ${match.label}") },
            navigationIcon = { IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, "Cancel") } },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp),
                    placeholder = { Text("Search logins") }, leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true,
                )
            }
            item {
                TextButton(onClick = onNew, modifier = Modifier.padding(8.dp, 0.dp)) {
                    Icon(Icons.Filled.Add, null); Text("  New login for ${match.label}")
                }
            }
            if (suggested.isNotEmpty() && q.isEmpty()) {
                item { Header("Suggested") }
                items(suggested, key = { "s" + it.id }) { login -> ItemRow(login) { onPick(login) } }
            }
            if (q.isEmpty()) {
                if (suggested.isEmpty()) item { Text("No saved logins for ${match.label}. Search above to find one.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                item { Header("Results") }
                items(others, key = { it.id }) { login -> ItemRow(login) { onPick(login) } }
                if (others.isEmpty()) item { Text("No logins match “${query.trim()}”.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

/** "Fill your chick-fil-a.com login in Chick-fil-A?", for a login that matches the app only by name. */
@Composable
private fun ConfirmScreen(item: Item, match: LoginMatch, onFill: (Boolean) -> Unit, onCancel: () -> Unit) {
    var always by remember { mutableStateOf(true) }
    val site = item.content.urls.firstOrNull()?.url?.let { app.boltwork.core.Domain.host(it) }?.takeIf { it.isNotEmpty() } ?: item.title
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically)) {
        Text("Fill your $site login in ${match.label}?", style = MaterialTheme.typography.headlineSmall)
        Text("${match.label} looks like the app for $site, but it hasn’t been linked to this login. Only fill it if this is the app you expect.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        ItemRow(item) {}
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(always, { always = it })
            Text("Always fill this login in ${match.label}")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Button(onClick = { onFill(always) }) { Text("Fill") }
        }
    }
}

@Composable
private fun Header(text: String) =
    Text(text, Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun SaveScreen(model: AppModel, save: AutofillActivity.PendingSave, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf(save.username) }
    var password by remember { mutableStateOf(save.password) }
    val existing = save.match.logins(model.items).firstOrNull { (it.content.field(FieldPurpose.username)?.value ?: "") == username.trim() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) {
        Text(if (existing != null) "Update password?" else "Save login?", style = MaterialTheme.typography.headlineSmall)
        Text(
            if (existing != null) "Boltwork will update the password on “${existing.title}”. The old one stays in its history."
            else "Boltwork will save a new login for ${save.match.label}. Check the details first.",
        )
        OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("Username") }, singleLine = true)
        PasswordField(password, { password = it }, "Password", Modifier.fillMaxWidth())
        Button(onClick = {
            busy = true
            scope.launch { model.saveLogin(save.match, username.trim(), password); onDone() }
        }, enabled = !busy && password.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(if (existing != null) "Update" else "Save") }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Not Now") }
    }
}

/** A new login for this site or app: website filled in, a strong password ready. Saving fills it into the form. */
@Composable
private fun NewLoginScreen(model: AppModel, match: LoginMatch, typedUsername: String, onSaved: (Item) -> Unit, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf(typedUsername) }
    var password by remember { mutableStateOf(PasswordGenerator.generate()) }
    val existing = match.logins(model.items).firstOrNull { (it.content.field(FieldPurpose.username)?.value ?: "") == username.trim() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) {
        Text("New login", style = MaterialTheme.typography.headlineSmall)
        Text(
            if (existing != null) "You already have “${existing.title}” with this username. Saving replaces its password; the old one stays in its history."
            else "For ${match.label}. Boltwork saves it and fills it in.",
        )
        OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("Username or email") }, singleLine = true)
        PasswordField(password, { password = it }, "Password", Modifier.fillMaxWidth()) {
            IconButton(onClick = { password = PasswordGenerator.generate() }) { Icon(Icons.Filled.Refresh, "New password") }
        }
        Button(onClick = {
            busy = true
            scope.launch {
                val item = model.saveLogin(match, username.trim(), password)
                if (item != null) onSaved(item) else busy = false
            }
        }, enabled = !busy && password.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(if (existing != null) "Replace Password & Fill" else "Save & Fill") }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}

@Composable
private fun Opaque(content: @Composable () -> Unit) {
    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
}

/**
 * While locked: the fingerprint or face prompt straight away, over the app being filled. Boltwork's own lock screen
 * appears only for the account password (chosen in the prompt, or when biometric unlock isn't set up or stopped working).
 */
@Composable
private fun QuickUnlockGate(model: app.boltwork.android.AppModel, onCancel: () -> Unit) {
    val activity = androidx.compose.ui.platform.LocalContext.current as FragmentActivity
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var usePassword by remember { mutableStateOf(!model.quickUnlock) }
    if (usePassword) return Opaque { LockScreen(model, title = "Unlock to fill", allowSignOut = false, promptBiometrics = false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val cipher = model.secrets.cipherForOpening()
        model.quickUnlockChanged()
        if (cipher == null) { model.quickUnlockLost(); usePassword = true; return@LaunchedEffect }
        app.boltwork.android.Biometrics.unlock(activity, "Unlock Boltwork", cipher, failed = { code ->
            if (code == androidx.biometric.BiometricPrompt.ERROR_NEGATIVE_BUTTON) usePassword = true else onCancel()
        }) { unlocked ->
            if (unlocked == null) { usePassword = true; return@unlock }
            scope.launch {
                val error = runCatching { model.secrets.openQuickUnlock(unlocked) }.fold({ model.unlock(it) }, { "failed" })
                if (error != null) usePassword = true
            }
        }
    }
}

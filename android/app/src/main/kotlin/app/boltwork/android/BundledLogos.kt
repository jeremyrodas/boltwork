package app.boltwork.android

import android.content.Context
import app.boltwork.core.SiteLogos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The logos that ship with Boltwork (assets/site-logos.json), read the first time one is wanted. See core/SiteLogos.kt. */
object BundledLogos {
    private val lock = Mutex()
    @Volatile private var bundle: Map<String, String>? = null

    private suspend fun load(context: Context): Map<String, String> = bundle ?: lock.withLock {
        bundle ?: withContext(Dispatchers.IO) {
            runCatching {
                val json = JSONObject(context.assets.open("site-logos.json").bufferedReader().use { it.readText() })
                json.keys().asSequence().associateWith { json.getString(it) }
            }.getOrDefault(emptyMap())
        }.also { bundle = it }
    }

    /** The bundled logo for a host, or null if Boltwork has none for it. */
    suspend fun logoFor(context: Context, host: String): String? = SiteLogos.logoFor(load(context), host)
}

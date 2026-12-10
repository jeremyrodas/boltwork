package app.boltwork.android.autofill

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.drawable.Icon
import android.os.Build
import android.service.autofill.FillRequest
import android.service.autofill.InlinePresentation
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import app.boltwork.android.MainActivity
import app.boltwork.android.R

/**
 * Suggestions shown in the keyboard's strip (Gboard and other keyboards that support it), instead of a list under the field.
 * Null when the keyboard doesn't ask for them; then the list under the field is used.
 */
@SuppressLint("NewApi")
class InlineChips private constructor(private val context: Context, private val specs: List<InlinePresentationSpec>, val max: Int) {
    /** Long-pressing a chip opens Boltwork. */
    private val attribution: PendingIntent by lazy {
        PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    }

    /** Boltwork's logo at chip size; the full-size image would be scaled on every keystroke. */
    private val boltworkLogo: Bitmap by lazy {
        val full = BitmapFactory.decodeResource(context.resources, R.drawable.logo)
        Bitmap.createScaledBitmap(full, 72, 72, true)
    }

    /** The chip at this position, or null past the keyboard's limit. */
    @SuppressLint("RestrictedApi")
    fun chip(index: Int, title: String, subtitle: String, logo: Bitmap?): InlinePresentation? {
        if (index >= max) return null
        val spec = specs[minOf(index, specs.size - 1)]
        if (!UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1)) return null
        // Keyboards tint chip icons one color, which turns a full-color logo into a solid square; DST keeps its own colors.
        val icon = Icon.createWithBitmap(logo ?: boltworkLogo).setTintBlendMode(BlendMode.DST)
        val content = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(title)
            .setStartIcon(icon)
            .setContentDescription(if (subtitle.isEmpty()) title else "$title, $subtitle")
            .apply { if (subtitle.isNotEmpty()) setSubtitle(subtitle) }
            .build()
        return InlinePresentation(content.slice, spec, false)
    }

    companion object {
        fun from(context: Context, request: FillRequest): InlineChips? {
            if (Build.VERSION.SDK_INT < 30) return null
            val inline = request.inlineSuggestionsRequest ?: return null
            val specs = inline.inlinePresentationSpecs
            if (specs.isEmpty() || inline.maxSuggestionCount <= 0) return null
            return InlineChips(context, specs, inline.maxSuggestionCount)
        }
    }
}

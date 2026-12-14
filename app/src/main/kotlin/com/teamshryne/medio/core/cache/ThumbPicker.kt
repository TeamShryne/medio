package com.teamshryne.medio.core.cache

import com.teamshryne.medio.core.db.*
import com.teamshryne.medio.core.model.Thumb
import com.teamshryne.medio.core.prefs.ImageQualityMode
import com.teamshryne.medio.core.prefs.ImageSettings

/**
 * Chooses which artwork quality to fetch for a UI slot.
 *
 * Modes:
 *  - DATA_SAVER: smallest thumb >= slot, hard cap 320w (player cap 544),
 *    metered-friendly; never fetches originals for small slots.
 *  - BALANCED: smallest >= slot*2 (retina-crisp, sane bytes).
 *  - BEST_EXPERIENCE: widest available everywhere.
 *
 * Per-surface slot widths come from ImageSettings (user-tunable in
 * Settings → Images). The full ladder stays in the model — this only
 * picks the URL handed to Coil.
 */
object ThumbPicker {

    fun pick(thumbs: List<Thumb>, slotDp: Int, settings: ImageSettings): String? {
        if (thumbs.isEmpty()) return null
        val sorted = thumbs.filter { it.URL.isNotBlank() }.sortedBy { it.Width }
        if (sorted.isEmpty()) return null
        return when (settings.mode) {
            ImageQualityMode.BEST_EXPERIENCE -> sorted.last().URL
            ImageQualityMode.DATA_SAVER -> {
                val cap = if (slotDp >= 300) 544 else 320
                val capped = sorted.filter { it.Width <= cap }.ifEmpty { sorted }
                capped.firstOrNull { it.Width >= slotDp }?.URL ?: capped.last().URL
            }
            ImageQualityMode.BALANCED -> {
                val target = slotDp * 2
                sorted.firstOrNull { it.Width >= target }?.URL ?: sorted.last().URL
            }
        }
    }

    fun list(thumbs: List<Thumb>, s: ImageSettings) = pick(thumbs, s.listWidth, s)
    fun queue(thumbs: List<Thumb>, s: ImageSettings) = pick(thumbs, s.queueWidth, s)
    fun card(thumbs: List<Thumb>, s: ImageSettings) = pick(thumbs, s.cardWidth, s)
    fun hero(thumbs: List<Thumb>, s: ImageSettings) = pick(thumbs, s.heroWidth, s)
    fun player(thumbs: List<Thumb>, s: ImageSettings) = pick(thumbs, s.playerWidth, s)
    fun banner(thumbs: List<Thumb>, s: ImageSettings) = pick(thumbs, s.heroWidth * 2, s)
}

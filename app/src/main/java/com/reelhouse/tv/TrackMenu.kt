package com.reelhouse.tv

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import java.util.Locale

/** Audio language and subtitle choice the person made for a show (or overall). */
data class TrackPref(val audio: String?, val subtitles: String?) {
    companion object {
        const val OFF = "off"
    }
}

/** Builds track selections from a saved choice and shows the remote-friendly audio/subtitle menu. */
@OptIn(UnstableApi::class)
object TrackMenu {

    /** Applies a saved choice before (or while) a video loads: by language, so it carries across episodes. */
    fun applyPref(player: Player, pref: TrackPref?) {
        val b = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        b.setPreferredAudioLanguage(pref?.audio?.takeIf { it.isNotBlank() } ?: Locale.getDefault().language)
        when (val s = pref?.subtitles) {
            null -> b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(null)
            TrackPref.OFF -> b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            else -> b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(s)
        }
        player.trackSelectionParameters = b.build()
    }

    private class Choice(val label: String, val selected: Boolean, val enabled: Boolean, val apply: () -> Unit)

    /**
     * Shows the menu. [onChosen] gets the language picked for audio or subtitles
     * (subtitles may be [TrackPref.OFF]); null leaves that one unchanged.
     */
    fun show(ctx: Context, player: Player, onChosen: (audio: String?, subtitles: String?) -> Unit) {
        val tracks = player.currentTracks
        val audio = ArrayList<Choice>()
        val subs = ArrayList<Choice>()
        val dialog = Dialog(ctx)

        var audioN = 0
        var textN = 0
        for (g in tracks.groups) {
            val type = g.type
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                val supported = g.isTrackSupported(i)
                if (type == C.TRACK_TYPE_AUDIO) {
                    audioN++
                    val label = audioLabel(f, audioN) + if (supported) "" else "  (can't play on this device)"
                    audio += Choice(label, g.isTrackSelected(i), supported) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                            .build()
                        onChosen(f.language ?: "", null)
                        dialog.dismiss()
                    }
                } else {
                    textN++
                    subs += Choice(textLabel(f, textN), g.isTrackSelected(i) && !textDisabled(player), supported) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                            .build()
                        onChosen(null, f.language ?: "und")
                        dialog.dismiss()
                    }
                }
            }
        }
        val anyText = subs.any { it.selected }
        subs.add(0, Choice("Off", !anyText, true) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            onChosen(null, TrackPref.OFF)
            dialog.dismiss()
        })

        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt() }
        val list = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        var first: View? = null
        fun header(s: String) = list.addView(TextView(ctx).apply {
            text = s
            setTextColor(0xFFFF4D5A.toInt())
            textSize = 13f
            letterSpacing = 0.1f
            setPadding(dp(8), dp(12), dp(8), dp(6))
        })
        fun rows(items: List<Choice>, empty: String) {
            if (items.isEmpty()) {
                list.addView(TextView(ctx).apply {
                    text = empty
                    setTextColor(0xFF9C9CAB.toInt())
                    textSize = 16f
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                })
            }
            items.forEach { c ->
                val row = TextView(ctx).apply {
                    text = (if (c.selected) "✓   " else "      ") + c.label
                    textSize = 18f
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    isFocusable = c.enabled
                    isClickable = c.enabled
                    setTextColor(
                        android.content.res.ColorStateList(
                            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                            intArrayOf(Color.BLACK, 0xFF6C6C7A.toInt(), Color.WHITE),
                        )
                    )
                    isEnabled = c.enabled
                    background = StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_focused), rounded(Color.WHITE, dp(8)))
                        addState(intArrayOf(android.R.attr.state_pressed), rounded(0x33FFFFFF, dp(8)))
                        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
                    }
                    setOnClickListener { c.apply() }
                }
                list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                if (c.selected && c.enabled && first == null) first = row
            }
        }
        header("AUDIO")
        rows(audio, "Only one audio track")
        header("SUBTITLES")
        rows(subs, "")

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(ScrollView(ctx).apply {
            addView(list)
            background = rounded(0xF21B1B24.toInt(), dp(14))
        })
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(dp(460).coerceAtMost(ctx.resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
        dialog.show()
        first?.requestFocus()
    }

    private fun textDisabled(player: Player) = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)

    private fun rounded(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = r.toFloat() }

    private fun language(f: Format): String? {
        val tag = f.language?.takeIf { it.isNotBlank() && it != "und" } ?: return null
        val name = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault())
        return if (name.isNullOrBlank() || name == tag) tag.uppercase() else name
    }

    private fun audioLabel(f: Format, n: Int): String {
        val lang = language(f)
        val codec = when (f.sampleMimeType) {
            MimeTypes.AUDIO_AC3 -> "Dolby Digital"
            MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital+"
            MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
            MimeTypes.AUDIO_AAC -> "AAC"
            else -> null
        }
        val ch = when (f.channelCount) {
            1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null
        }
        val desc = if (f.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0) "Audio description" else null
        val name = f.label?.takeIf { it.isNotBlank() && it != lang }
        return listOfNotNull(lang ?: "Track $n", name, desc, listOfNotNull(codec, ch).joinToString(" ").ifBlank { null })
            .joinToString(" · ")
    }

    private fun textLabel(f: Format, n: Int): String {
        val lang = language(f)
        val forced = if (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" else null
        val sdh = if (f.roleFlags and (C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND or C.ROLE_FLAG_TRANSCRIBES_DIALOG) != 0) "SDH" else null
        val name = f.label?.takeIf { it.isNotBlank() && it != lang }
        return listOfNotNull(lang ?: "Subtitles $n", name, forced, sdh).joinToString(" · ")
    }

    /** True if the current video has a choice worth offering (several audio tracks or any subtitles). */
    fun hasChoices(tracks: Tracks): Boolean {
        var audio = 0
        var text = 0
        for (g in tracks.groups) {
            if (g.type == C.TRACK_TYPE_AUDIO) audio += g.length
            if (g.type == C.TRACK_TYPE_TEXT) text += g.length
        }
        return audio > 1 || text > 0
    }
}

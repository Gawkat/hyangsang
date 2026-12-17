package dev.kettu.hyangsang.playback.supertonic

import androidx.annotation.StringRes
import dev.kettu.hyangsang.R

/**
 * A Supertonic voice the app offers: the voice style [id] in the model's files, with a [name] and
 * a [description] for readers.
 */
enum class SupertonicVoice(val id: String, @param:StringRes val nameRes: Int, @param:StringRes val description: Int) {
    // Chosen by listening to all ten of the model's voices, so that each sounds clearly unlike the
    // others. The rest stay in the model's files, but aren't offered.
    F1("F1", R.string.supertonic_voice_f1, R.string.supertonic_voice_f1_description),
    F2("F2", R.string.supertonic_voice_f2, R.string.supertonic_voice_f2_description),
    F5("F5", R.string.supertonic_voice_f5, R.string.supertonic_voice_f5_description),
    M1("M1", R.string.supertonic_voice_m1, R.string.supertonic_voice_m1_description),
    M2("M2", R.string.supertonic_voice_m2, R.string.supertonic_voice_m2_description),
    M5("M5", R.string.supertonic_voice_m5, R.string.supertonic_voice_m5_description);

    companion object {
        /** The voice with the style [id], if the app offers it. */
        fun of(id: String): SupertonicVoice? = entries.firstOrNull { it.id == id }
    }
}

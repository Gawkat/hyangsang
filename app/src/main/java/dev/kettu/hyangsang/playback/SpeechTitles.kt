package dev.kettu.hyangsang.playback

// About as much Korean as fits on one line of the lock screen's media controls. A longer title
// scrolls sideways there, slower than it's read
private const val MAX_PHRASE_CHARS = 16

// Punctuation after which a phrase may end early, as in a list or between clauses
private const val PHRASE_ENDS = ",;:·"

/**
 * [sentence] in phrases short enough to show on one line, as ranges of it. Phrases break between
 * words, preferably after a comma once a phrase is half full, and a word longer than a phrase
 * is a phrase of its own.
 */
internal fun titlePhrases(sentence: String, maxChars: Int = MAX_PHRASE_CHARS): List<IntRange> {
    val phrases = ArrayList<IntRange>()
    var phraseStart = -1
    var phraseEnd = -1
    var i = 0
    while (i < sentence.length) {
        if (sentence[i].isWhitespace()) {
            i++
            continue
        }
        val wordStart = i
        while (i < sentence.length && !sentence[i].isWhitespace()) i++
        val wordEnd = i

        if (phraseStart >= 0 && wordEnd - phraseStart > maxChars) {
            phrases += phraseStart until phraseEnd
            phraseStart = -1
        }
        if (phraseStart < 0) phraseStart = wordStart
        phraseEnd = wordEnd

        if (sentence[wordEnd - 1] in PHRASE_ENDS && phraseEnd - phraseStart >= maxChars / 2) {
            phrases += phraseStart until phraseEnd
            phraseStart = -1
        }
    }
    if (phraseStart >= 0) phrases += phraseStart until phraseEnd
    return phrases
}

/**
 * What the media controls show as the title: the phrase being read, once the engine has shown
 * it reports words, and otherwise the whole sentence.
 */
internal fun spokenTitle(state: SpeechState): String? {
    val sentence = state.current ?: return null
    if (!state.reportsWords || !state.isPlaying) return sentence.text
    val phrases = titlePhrases(sentence.text)
    val wordStart = state.currentWord?.let { it.start - sentence.range.start } ?: 0
    val phrase = phrases.firstOrNull { wordStart <= it.last } ?: return sentence.text
    return sentence.text.substring(phrase.first, phrase.last + 1)
}

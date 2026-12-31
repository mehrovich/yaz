package com.vox.stt.engine

/**
 * Smart Persian & English speech post-processor:
 * 1. Spoken formatting commands (new line, new paragraph, question mark, comma, period).
 * 2. Automatic Persian (؟) & English (?) question detection when missing punctuation.
 * 3. Clean Persian half-space (ZWNJ) normalization for common prefixes (می‌ / نمی‌).
 */
object SmartTextFormatter {

    private val persianMiRegex = Regex("""(?<!\S)(ن?می)\s+(?=[آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی])""")

    private val persianQuestionCues = listOf(
        "آیا", "چرا", "چطور", "چطوری", "چجور", "چجوری", "چگونه",
        "کجا", "کجایی", "کجاست", "کیه", "چند", "چنده", "چقدر",
        "کدوم", "کدام", "مگه", "مگر", "چیه", "چی شد", "چی کار",
        "چیکار", "میشه", "می‌شه", "میتونی", "می‌تونی", "میدونی", "می‌دونی",
        "داری", "دارید", "هستید", "هستی", "نیست"
    )

    private val englishQuestionStarters = listOf(
        "who ", "what ", "where ", "when ", "why ", "how ",
        "is ", "are ", "was ", "were ", "do ", "does ", "did ",
        "can ", "could ", "would ", "will ", "should ", "have ", "has "
    )

    fun formatSegment(raw: String, langCode: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""

        // 1. Spoken voice commands (Persian & English)
        text = text
            .replace(Regex("""\s*(پاراگراف جدید|پاراگراف بعدی|new paragraph)\s*""", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("""\s*(برو خط بعد|خط بعدی|خط بعد|سر خط|اینتر|new line|next line)\s*""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""\s*(علامت سوال|علامت سؤال)\s*"""), "؟ ")
            .replace(Regex("""\s*(question mark)\s*""", RegexOption.IGNORE_CASE), "? ")
            .replace(Regex("""\s*(علامت تعجب|exclamation mark)\s*""", RegexOption.IGNORE_CASE), "! ")
            .replace(Regex("""\s*(ویرگول|کاما)\s*"""), "، ")
            .replace(Regex("""\s*(comma)\s*""", RegexOption.IGNORE_CASE), ", ")
            .replace(Regex("""\s*(نقطه سر خط)\s*"""), ".\n")
            .replace(Regex("""\s*(period|full stop)\s*""", RegexOption.IGNORE_CASE), ". ")

        // Clean extra spaces around newlines & punctuation
        text = text
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n[ \t]+"""), "\n")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .trim()

        if (text.isEmpty() || text == "\n" || text == "\n\n") return text

        val isPersian = langCode == "fa" || containsPersian(text)

        // 2. Persian half-space (ZWNJ) normalization: "می خوام" -> "می‌خوام"
        if (isPersian) {
            text = persianMiRegex.replace(text, "$1\u200C")
        }

        // 3. Smart auto-question mark if sentence has no ending punctuation
        val lastChar = text.last()
        val hasEndPunct = lastChar in listOf('.', '!', '?', '؟', '،', ',', ':', ';', '\n')
        if (!hasEndPunct && text.length >= 6) {
            if (isPersian) {
                val padded = " $text "
                val looksLikeQuestion = persianQuestionCues.any { cue ->
                    text.startsWith(cue) || padded.contains(" $cue ") || text.endsWith(" $cue")
                }
                if (looksLikeQuestion) {
                    text += "؟"
                }
            } else {
                val lower = text.lowercase()
                if (englishQuestionStarters.any { lower.startsWith(it) }) {
                    text += "?"
                }
                // Capitalize first letter for English
                text = text.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
        } else if (!isPersian && text.isNotEmpty()) {
            text = text.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }

        return text
    }

    private fun containsPersian(s: String): Boolean {
        for (c in s) {
            if (c in '\u0600'..'\u06FF') return true
        }
        return false
    }
}

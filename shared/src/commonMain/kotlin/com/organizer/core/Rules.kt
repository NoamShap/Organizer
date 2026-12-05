package com.organizer.core

/** Keyword and time rules used to find action items in free text (English and Hebrew). */
object Rules {
    val requestPhrases = listOf(
        // English
        "can you", "could you", "would you", "will you", "please", "pls", "need you", "need your",
        "let me know", "waiting for", "waiting on", "action required", "your approval", "approve",
        "please review", "review and", "signature", "reply", "respond", "confirm",
        "deadline", "asap", "urgent", "reminder", "follow up", "follow-up",
        // Hebrew
        "תוכל", "תוכלי", "אפשר ל", "בבקשה", "נא ", "צריך ש", "צריכה ש", "מחכה", "ממתין", "ממתינה",
        "אישור", "לאשר", "תאשר", "תאשרי", "דחוף", "להחזיר", "תחזור", "תחזרי", "לחתום", "תזכורת",
        "בהקדם", "תעדכן", "תעדכני",
    )

    val urgentWords = listOf("urgent", "asap", "immediately", "דחוף", "מיידי", "בהקדם")

    val todayWords = listOf("today", "eod", "end of day", "tonight", "this evening", "היום", "הערב", "סוף היום")

    /** Subjects of meeting summaries / minutes (including Google Meet "Notes by Gemini"). */
    val meetingSummaryWords = listOf(
        "meeting notes", "meeting summary", "meeting recap", "meeting minutes", "minutes of", "notes from",
        "notes:", "summary of", "summary:", "recap", "action items", "next steps", "follow-up from", "follow up from",
        "סיכום פגישה", "סיכום ישיבה", "סיכום שיחה", "סיכום הדיון", "סיכום:", "פרוטוקול", "משימות להמשך", "צעדים הבאים",
    )

    /** Subjects of status / progress reports. */
    val statusWords = listOf(
        "status update", "status report", "weekly update", "weekly report", "progress report", "project update",
        "status:", "sitrep", "סטטוס", "עדכון שבועי", "דוח התקדמות", "דו\"ח התקדמות", "עדכון מצב", "תמונת מצב",
    )

    private val actionHeadings = Regex(
        "^\\W*(action items?|next steps?|to-?dos?|follow-?ups?|tasks|decisions and actions|suggested next steps|" +
            "משימות( להמשך)?|צעדים הבאים|לביצוע|המשך טיפול|פעולות)\\W*$",
        RegexOption.IGNORE_CASE,
    )
    private val actionLinePrefix = Regex("^\\s*(\\[ ?\\]|ai:|action:|todo:|☐|משימה:)\\s*", RegexOption.IGNORE_CASE)

    fun isMeetingSummary(subject: String, text: String): Boolean =
        containsAny(subject, meetingSummaryWords) ||
            containsAny(text.take(400), listOf("notes by gemini", "meeting notes", "סיכום פגישה", "סיכום ישיבה"))

    fun isStatusUpdate(subject: String): Boolean = containsAny(subject, statusWords)

    /**
     * Action-item lines in a meeting summary or status email: the lines under an "Action items" /
     * "Next steps" heading, plus lines written as "[ ] ...", "AI: ...", "Action: ...".
     */
    fun actionLines(body: String, max: Int = 12): List<String> {
        val out = mutableListOf<String>()
        var inSection = false
        var inSectionCount = 0
        for (raw in body.lines()) {
            val line = raw.trim()
            // A blank line after the section's items closes it.
            if (line.isEmpty()) { if (inSectionCount > 0) inSection = false; continue }
            if (line.length < 60 && actionHeadings.matches(line)) { inSection = true; inSectionCount = 0; continue }
            val unbulleted = line.trimStart('-', '*', '•', '·', '–', ' ', '\t')
            val prefixed = actionLinePrefix.containsMatchIn(unbulleted)
            if (inSection && line.length < 60 && line.endsWith(":")) { inSection = false }
            if (inSection || prefixed) {
                val clean = unbulleted.replace(actionLinePrefix, "")
                    .replace(Regex("^\\d+[.)]\\s*"), "").trim()
                if (clean.length >= 4) { out += clean.take(160); if (inSection) inSectionCount++ }
            }
            if (out.size >= max) break
        }
        return out
    }

    private val ignoredSenders = listOf(
        "noreply", "no-reply", "donotreply", "do-not-reply", "notifications@", "notification@",
        "mailer-daemon", "newsletter", "marketing@", "promo@",
    )

    private val deadlinePrefix = Regex(
        """(by|before|until|till|no later than|עד|לפני)\s*(השעה\s*)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""",
        RegexOption.IGNORE_CASE,
    )
    private val afterPrefix = Regex(
        """(after|not before|אחרי|החל מ|מהשעה)\s*(השעה\s*)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""",
        RegexOption.IGNORE_CASE,
    )

    fun normalize(s: String) = s.lowercase()

    fun containsAny(text: String, words: List<String>): Boolean {
        val t = normalize(text)
        return words.any { it.isNotBlank() && t.contains(normalize(it).trim()) }
    }

    fun isIgnoredSender(from: String): Boolean = containsAny(from, ignoredSenders)

    fun looksLikeRequest(text: String): Boolean =
        containsAny(text, requestPhrases) || text.contains('?')

    /** Minutes from midnight of a "by 14:00" style deadline, if any. */
    fun deadline(text: String): Int? = parseTime(deadlinePrefix.find(text))

    /** Minutes from midnight of an "after 13:00" style lower bound, if any. */
    fun notBefore(text: String): Int? = parseTime(afterPrefix.find(text))

    private fun parseTime(m: MatchResult?): Int? {
        if (m == null) return null
        var h = m.groupValues[3].toIntOrNull() ?: return null
        val min = m.groupValues[4].toIntOrNull() ?: 0
        val ampm = m.groupValues[5].lowercase()
        // A bare number without minutes or am/pm (e.g. "until 5 people") is not a time.
        if (m.groupValues[4].isEmpty() && ampm.isEmpty()) return null
        if (ampm == "pm" && h < 12) h += 12
        if (ampm == "am" && h == 12) h = 0
        if (h !in 0..23 || min !in 0..59) return null
        return h * 60 + min
    }

    /** Strips "Re:", "Fwd:" and similar prefixes so emails in one conversation group together. */
    /** Title with reply prefixes, numbers, dates and punctuation removed, so recurring items compare equal. */
    fun matchKey(title: String): String =
        subjectKey(title).replace(Regex("[0-9]+"), " ").replace(Regex("[^\\p{L}\\s]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    /** Email address from a From header: "Dana <dana@x.com>" -> "dana@x.com". */
    fun address(from: String): String =
        (Regex("<([^>]+)>").find(from)?.groupValues?.get(1) ?: from).trim().lowercase()

    /** True if [a] is hidden by one of the user's "Not relevant" marks. */
    fun isNotRelevant(rules: List<NotRelevant>, id: String, source: SourceType, from: String, key: String): Boolean =
        rules.any { r ->
            when (r.scope) {
                "ITEM" -> r.itemId == id
                "SENDER" -> r.itemId == id || (r.sender.isNotBlank() && address(from) == r.sender)
                else -> r.itemId == id || (r.matchKey.isNotBlank() && r.source == source && key == r.matchKey)
            }
        }

    /** The first sentence of [text] that asks for something, shortened to [max] characters. */
    fun requestSentence(text: String, max: Int = 90): String? {
        val sentences = text.replace("\r", "").split(Regex("(?<=[.!?])\\s+|\\n+"))
            .map { it.trim().trimStart('-', '*', '•', '>', ' ') }
            .filter { it.length in 6..400 && !it.startsWith("On ") && !it.contains("wrote:") }
        val hit = sentences.firstOrNull { looksLikeRequest(it) } ?: return null
        val clean = hit.replace(Regex("^(hi|hello|hey|dear|שלום|היי)[^,]*,\\s*", RegexOption.IGNORE_CASE), "")
        return if (clean.length <= max) clean else clean.take(max - 1).trimEnd() + "…"
    }

    fun subjectKey(subject: String): String =
        subject.replace(Regex("""^\s*((re|fw|fwd|השב|הועבר)\s*:\s*)+""", RegexOption.IGNORE_CASE), "").trim().lowercase()

    /** Display name from a From header: "Dana Levi <dana@x.com>" -> "Dana Levi". */
    fun displayName(from: String): String {
        val name = from.substringBefore('<').trim().trim('"')
        return name.ifBlank { from.substringAfter('<').substringBefore('>').trim() }
    }
}

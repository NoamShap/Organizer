package com.organizer.core

import kotlinx.serialization.Serializable

/** A long-term project: high-level context that links related items across all sources. */
@Serializable
data class ProjectDef(
    val id: String,
    val name: String,
    val keywords: List<String>,
    val people: List<String> = emptyList(),
    val level: Level? = null,
    /** true = detected by the rules; false = created or edited by the user (never auto-removed). */
    val auto: Boolean = true,
    val hidden: Boolean = false,
    val firstSeen: String,
    val lastSeen: String,
    /** Number of related items seen across all syncs. */
    val mentions: Int = 0,
    val sources: Set<SourceType> = emptySet(),
)

/** Rule-based detection of long-term projects from recurring subjects across sources. */
object Projects {
    private val stopwords = setOf(
        // English
        "the", "and", "for", "with", "from", "this", "that", "your", "have", "will", "about", "need", "please",
        "thanks", "thank", "hello", "regarding", "today", "tomorrow", "week", "weekly", "daily", "monday",
        "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "meeting", "call", "sync", "update",
        "updates", "updated", "reminder", "invitation", "invite", "accepted", "declined", "new", "re", "fw", "fwd",
        "note", "notes", "task", "tasks", "todo", "email", "mail", "info", "information", "question", "questions",
        "re:", "fwd:", "via", "just", "some", "more", "what", "when", "where", "which", "there", "their", "they",
        "them", "then", "than", "into", "over", "next", "last", "time", "date", "send", "sent", "review", "check",
        "follow", "draft", "final", "file", "files", "document", "doc", "docs", "link", "zoom", "teams", "google",
        "calendar", "event", "lunch", "dinner", "home", "work", "office", "team", "list", "items", "item", "my",
        "january", "february", "march", "april", "june", "july", "august", "september", "october", "november", "december",
        // Hebrew
        "של", "את", "על", "עם", "לגבי", "בנושא", "פגישה", "פגישת", "תזכורת", "עדכון", "היום", "מחר", "שלום",
        "תודה", "בבקשה", "הזמנה", "בוקר", "ערב", "שבוע", "שבועי", "משימה", "משימות", "פתק", "יום", "ראשון",
        "שני", "שלישי", "רביעי", "חמישי", "שישי", "שבת", "זה", "זאת", "גם", "אבל", "כמו", "מה", "מי", "איך",
        "למה", "כל", "לא", "כן", "אני", "אתה", "את", "הוא", "היא", "אנחנו", "שלי", "שלך", "בית", "עבודה", "צוות",
    )

    private fun isHebrew(c: Char) = c in '֐'..'׿'

    /** Significant words of a short text (titles, list names). */
    fun tokens(text: String): Set<String> =
        text.lowercase()
            .splitBy { !it.isLetterOrDigit() }
            .filter { w ->
                w.isNotEmpty() && w !in stopwords && !w.all { it.isDigit() } &&
                    (if (w.any(::isHebrew)) w.length >= 3 else w.length >= 4)
            }.toSet()

    private fun String.splitBy(isSep: (Char) -> Boolean): List<String> {
        val out = mutableListOf<String>(); val sb = StringBuilder()
        for (c in this) if (isSep(c)) { if (sb.isNotEmpty()) { out += sb.toString(); sb.clear() } } else sb.append(c)
        if (sb.isNotEmpty()) out += sb.toString()
        return out
    }

    /**
     * Case-insensitive whole-word (or whole-phrase) match. Short names and acronyms such as "OCS" match too;
     * Hebrew words may carry a one-letter prefix (ו, ש, ה, כ, ל, ב, מ).
     */
    private val wordCache = mutableMapOf<String, Regex>()
    fun wholeWord(term: String): Regex = wordCache.getOrPut(term) {
        val prefix = if (term.firstOrNull()?.let(::isHebrew) == true) "[ושהכלבמ]?" else ""
        Regex("(?<![\\p{L}\\p{N}])" + prefix + Regex.escape(term.lowercase()) + "(?![\\p{L}\\p{N}])")
    }

    private fun terms(s: SourceItem): Set<String> = tokens(s.title) +
        (if (s.listName.isNotBlank()) tokens(s.listName) else emptySet())

    /** Does [text] mention [p] (any keyword as a whole word or phrase, or one of its people in [from])? */
    fun score(p: ProjectDef, text: String, from: String = ""): Int {
        val low = text.lowercase()
        // The project's name counts as a keyword too, so a project called "OCS" matches "ocs", "Ocs" and "OCS".
        val terms = (p.keywords + p.name).map { it.lowercase().trim() }.filter { it.length >= 2 }.distinct()
        var hits = terms.count { kk -> wholeWord(kk).containsMatchIn(low) }
        if (from.isNotBlank()) hits += p.people.count { it.isNotBlank() && from.lowercase().contains(it.lowercase().trim()) }
        return hits
    }

    /** Best visible project for an item; user-defined projects win ties. */
    fun match(projects: List<ProjectDef>, text: String, from: String = ""): ProjectDef? =
        projects.filter { !it.hidden }
            .map { it to score(it, text, from) }
            .filter { it.second > 0 }
            .maxWithOrNull(compareBy<Pair<ProjectDef, Int>>({ it.second }, { if (it.first.auto) 0 else 1 }, { it.first.mentions }))
            ?.first

    fun matchItem(projects: List<ProjectDef>, s: SourceItem): ProjectDef? =
        match(projects, "${s.title}\n${s.listName}\n${s.text}", s.from)

    /**
     * Updates the long-term project list from today's synced items:
     * 1. task lists and Keep note titles become projects;
     * 2. words that recur in 2+ items from 2+ sources (or 3+ items overall) become projects;
     * 3. existing projects get their activity updated; detected projects unseen for 30 days are dropped.
     */
    fun detect(
        sources: List<SourceItem>,
        existing: List<ProjectDef>,
        today: String,
        todayEpochDay: Int,
        maxNew: Int = 5,
        maxAuto: Int = 15,
    ): List<ProjectDef> {
        val items = sources.filter { it.source != SourceType.LOCAL_NOTES || it.title.isNotBlank() }
        val projects = existing.toMutableList()
        fun covered(term: String) = projects.any { p -> p.keywords.any { it.equals(term, ignoreCase = true) } || p.name.equals(term, true) }

        // 1. Named groupings the user already made in their apps.
        val phrases = items.filter { (it.source == SourceType.TASKS || it.source == SourceType.KEEP) && it.listName.isNotBlank() }
            .map { it.listName.trim() }
            .filter { !it.equals("My Tasks", true) && it != "המשימות שלי" }
            .distinct()
        for (ph in phrases) if (!covered(ph)) {
            projects += ProjectDef(id = "p-" + ph.lowercase().hashCode().toUInt().toString(16), name = ph,
                keywords = listOf(ph.lowercase()), firstSeen = today, lastSeen = today)
        }

        // 2. Recurring words across items and sources.
        val byTerm = mutableMapOf<String, MutableList<SourceItem>>()
        items.forEach { s -> terms(s).forEach { t -> byTerm.getOrPut(t) { mutableListOf() } += s } }
        val candidates = byTerm.filter { (t, list) ->
            val srcs = list.map { it.source }.toSet()
            !covered(t) && ((list.size >= 2 && srcs.size >= 2) || list.size >= 3)
        }.toList().sortedWith(compareBy({ -it.second.map { s -> s.source }.toSet().size }, { -it.second.size }, { it.first }))

        val chosen = mutableListOf<Pair<MutableList<String>, Set<String>>>() // keywords, item ids
        for ((term, list) in candidates) {
            val ids = list.map { it.id }.toSet()
            val near = chosen.firstOrNull { (_, other) -> (ids intersect other).size * 10 >= minOf(ids.size, other.size) * 6 }
            if (near != null) { if (near.first.size < 4) near.first += term; continue }
            if (chosen.size >= maxNew) continue
            chosen += mutableListOf(term) to ids
        }
        val autoCount = projects.count { it.auto }
        chosen.take(maxOf(0, maxAuto - autoCount)).forEach { (kw, _) ->
            val name = kw.first().replaceFirstChar { it.uppercase() }
            projects += ProjectDef(id = "p-" + kw.first().hashCode().toUInt().toString(16), name = name,
                keywords = kw.toList(), firstSeen = today, lastSeen = today)
        }

        // 3. Activity and clean-up.
        return projects.map { p ->
            val related = items.filter { matchItem(listOf(p), it) != null }
            if (related.isEmpty()) p
            else p.copy(lastSeen = today, mentions = if (p.lastSeen == today && p.mentions > 0) maxOf(p.mentions, related.size) else p.mentions + related.size, sources = p.sources + related.map { it.source })
        }.filter { p ->
            !p.auto || runCatching {
                todayEpochDay - kotlinx.datetime.LocalDate.parse(p.lastSeen).toEpochDays() <= 30
            }.getOrDefault(true)
        }
    }
}

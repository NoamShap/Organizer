package com.organizer.core

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Pure, deterministic rule-based planner. No platform, network or AI code.
 *
 * Step 1 [extract]: source items -> action items (runs right after a sync; the free text of emails
 * and notes is used here and then dropped).
 * Step 2 [plan]: action items + user state -> daily brief (runs on every change, also offline).
 */
object Planner {

    // ---------- Step 1: extract, classify, assign importance, group projects ----------

    fun extract(
        sources: List<SourceItem>,
        categories: List<ImportanceCategory>,
        settings: PlannerSettings,
        today: LocalDate,
        projects: List<ProjectDef> = emptyList(),
    ): List<ActionItem> {
        val out = mutableListOf<ActionItem>()
        var undatedTasks = 0

        // Events already in the plan: their invitation emails would only repeat them.
        val eventTitles = sources.filter { it.source == SourceType.CALENDAR }
            .map { it.title.trim().lowercase() }.filter { it.length >= 3 }.toSet()

        for (s in sources) {
            if (s.source == SourceType.GMAIL && Rules.isCalendarEmail(s.title, s.from, s.text)) {
                // Answers and cancellations are information only.
                if (Rules.isInviteResponse(s.title)) continue
                val t = Rules.inviteTitle(s.title)
                if (t.isNotBlank() && eventTitles.any { e -> e == t || (minOf(e.length, t.length) >= 4 && (e.contains(t) || t.contains(e))) }) continue
            }
            val key = Rules.matchKey(s.title)
            if (Rules.isNotRelevant(settings.notRelevant, s.id, s.source, s.from, key)) continue
            val all = "${s.title}\n${s.text}"
            val vip = s.from.isNotBlank() && settings.vipPeople.any { it.isNotBlank() && Rules.containsAny(s.from, listOf(it)) }
            var level = Level.NORMAL
            val reasons = mutableListOf<String>()
            var restriction = Restriction()
            var kind = Kind.FLEXIBLE
            var minutes: Int
            var ask = ""
            var action = EmailAction.NONE
            val who = Rules.displayName(s.from)
            // One of the user's "always a task" topics (e.g. a client or project name), any letter case.
            val topic = settings.taskTopics.firstOrNull { Rules.mentionsTaskTopic(all, listOf(it)) }?.trim()

            when (s.source) {
                SourceType.CALENDAR -> {
                    kind = Kind.TIMED
                    minutes = if (s.start != null && s.end != null) ((s.end - s.start) / 60_000).toInt() else 0
                    reasons += if (s.allDay) "All-day event in ${s.calendarName}" else "Calendar: ${s.calendarName}"
                    ask = when {
                        s.response == "needsAction" -> (if (who.isNotBlank()) "$who invited you; " else "Invitation; ") + "reply yes or no"
                        who.isNotBlank() -> "Meeting set by $who"
                        else -> "Be at the meeting"
                    }
                    when (s.response) {
                        "needsAction" -> reasons += "you haven't replied to the invitation"
                        "tentative" -> reasons += "you replied maybe"
                    }
                }
                SourceType.GMAIL -> {
                    val summary = !s.isNewsletter && Rules.isMeetingSummary(s.title, s.text)
                    val status = !summary && !s.isNewsletter && Rules.isStatusUpdate(s.title)
                    minutes = settings.minutesEmail
                    if (summary || status) {
                        // Meeting summaries and status reports: look for the action items, and for yours.
                        val lines = Rules.actionLines(s.text)
                        val names = settings.myNames.filter { it.trim().length >= 2 }
                        val mine = lines.filter { l -> names.any { Rules.containsAny(l, listOf(it.trim())) } }
                        val kindWord = if (summary) "Meeting summary" else "Status update"
                        reasons += "$kindWord from ${Rules.displayName(s.from)}" + when {
                            mine.isNotEmpty() -> ", ${mine.size} action item${if (mine.size > 1) "s" else ""} for you: " +
                                mine.take(2).joinToString("; ")
                            lines.isNotEmpty() -> ", ${lines.size} action item${if (lines.size > 1) "s" else ""}: " +
                                lines.take(2).joinToString("; ")
                            summary -> ", check for your action items"
                            else -> ", read for progress"
                        }
                        level = if (mine.isNotEmpty()) Level.HIGH else Level.NORMAL
                        action = if (mine.isNotEmpty()) EmailAction.DO else EmailAction.NONE
                        ask = when {
                            mine.isNotEmpty() -> "$kindWord ($who): you " + mine.first().let { l ->
                                names.fold(l) { acc, n -> acc.replace(Regex("^\\s*" + Regex.escape(n.trim()) + "\\s*(will|to|should|:|-)?\\s*", RegexOption.IGNORE_CASE), "") }
                            }.take(80)
                            lines.isNotEmpty() -> "$kindWord ($who): check ${lines.size} action item${if (lines.size > 1) "s" else ""}"
                            summary -> "$who sent meeting notes; check for your part"
                            else -> "$who reports progress; read for status"
                        }
                        val focus = (mine.ifEmpty { lines }).joinToString("\n")
                        Rules.deadline(focus)?.let { restriction = restriction.copy(notAfter = it); level = Level.HIGH }
                        if (restriction.notAfter == null) restriction = restriction.copy(anyTime = true)
                    } else {
                        // Mail about a task topic counts even from a system sender (e.g. no-reply notifications).
                        if ((Rules.isIgnoredSender(s.from) || s.isNewsletter) && topic == null) continue
                        val request = Rules.looksLikeRequest(all)
                        val dl = Rules.deadline(all)
                        val needToday = Rules.containsAny(all, Rules.todayWords)
                        if (!request && !vip && dl == null && !needToday && topic == null) continue
                        action = Rules.emailAction(all).let { if (it == EmailAction.NONE) EmailAction.DO else it }
                        reasons += "Email from ${Rules.displayName(s.from)}" + when {
                            dl != null -> ", asks by ${fmt(dl)}"
                            needToday -> ", needed today"
                            request -> ", asks for an action"
                            else -> ""
                        } + (topic?.let { ", about $it" } ?: "") + ", " + actionWords(action)
                        val wants = Rules.requestSentence(s.text) ?: Rules.requestSentence(s.title)
                        val verb = when (action) {
                            EmailAction.REPLY -> "a reply"
                            EmailAction.DO_AND_REPLY -> "action and a reply"
                            else -> "action"
                        }
                        ask = (if (who.isNotBlank()) "$who: " else "") + (wants ?: when {
                            dl != null -> "needs $verb by ${fmt(dl)}"
                            needToday -> "needs $verb today"
                            action == EmailAction.REPLY -> "waiting for your reply"
                            else -> "asks you to handle it"
                        })
                        if (dl != null) {
                            restriction = restriction.copy(notAfter = dl); level = Level.HIGH
                        } else if (needToday) level = Level.HIGH
                        Rules.notBefore(all)?.let { restriction = restriction.copy(notBefore = it) }
                    }
                }
                SourceType.TASKS -> {
                    minutes = settings.minutesTask
                    val due = s.dueDate?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
                    when {
                        due == null -> {
                            // Tasks about a task topic are never cut by the undated-task limit.
                            if (topic == null) {
                                if (undatedTasks >= settings.maxUndatedTasks) continue
                                undatedTasks++
                            }
                            level = if (topic != null) Level.NORMAL else Level.LOW
                            restriction = restriction.copy(anyTime = true)
                            reasons += "Open task in ${s.listName} (no due date)"
                        }
                        due > today -> continue
                        due < today -> {
                            level = Level.HIGH
                            restriction = restriction.copy(overdue = true)
                            reasons += "Task overdue since $due in ${s.listName}"
                        }
                        else -> reasons += "Task due today in ${s.listName}"
                    }
                    val fromEmail = s.text.contains("created from an email")
                    if (fromEmail) {
                        // A to-do made from an email: is it "answer the email" or "do what it asks"?
                        action = Rules.emailAction(all.replace("(created from an email in Gmail)", ""))
                            .let { if (it == EmailAction.NONE) EmailAction.DO else it }
                        reasons += actionWords(action)
                    }
                    ask = when {
                        fromEmail -> "Your to-do from an email: " + actionWords(action)
                        restriction.overdue -> "Your task, overdue"
                        due == today -> "Your task, due today"
                        else -> "Your open task"
                    } + if (s.listName.isNotBlank()) " (${s.listName})" else ""
                }
                SourceType.KEEP -> {
                    minutes = settings.minutesNote
                    reasons += "Keep note" + if (s.listName.isNotBlank()) ": ${s.listName}" else ""
                    ask = "Your Keep note"
                    Rules.deadline(all)?.let { restriction = restriction.copy(notAfter = it) }
                    Rules.notBefore(all)?.let { restriction = restriction.copy(notBefore = it) }
                    if (restriction.notAfter == null && restriction.notBefore == null) restriction = restriction.copy(anyTime = true)
                }
                SourceType.LOCAL_NOTES -> {
                    minutes = settings.minutesNote
                    reasons += "Your note"
                    ask = "Your own note"
                    if (s.start != null && s.end != null) {
                        kind = Kind.TIMED
                        minutes = ((s.end - s.start) / 60_000).toInt()
                    }
                    restriction = restriction.copy(
                        notBefore = s.notBefore, notAfter = s.notAfter,
                        anyTime = s.notBefore == null && s.notAfter == null,
                    )
                }
            }

            if (Rules.containsAny(all, Rules.urgentWords)) {
                level = Level.mostImportant(level, Level.HIGH); reasons += "marked urgent"
            }
            if (vip) {
                level = Level.mostImportant(level, Level.HIGH); reasons += "VIP sender"
            }

            val category = categories.filter { matches(it, s) }.minByOrNull { it.level.ordinal }
            if (category != null) level = Level.mostImportant(level, category.level)
            val project = Projects.matchItem(projects, s)
            project?.level?.let { level = Level.mostImportant(level, it) }
            if (s.userLevel != null) level = s.userLevel

            out += ActionItem(
                id = s.id,
                source = s.source,
                title = s.title.ifBlank { "(no title)" },
                reason = reasons.joinToString(", ") + (category?.let { " · ${it.name}" } ?: ""),
                kind = kind,
                start = s.start,
                end = s.end,
                allDay = s.allDay,
                restriction = restriction,
                minutes = minutes.coerceAtLeast(0),
                level = level,
                category = category?.name,
                project = project?.id,
                link = s.link,
                from = s.from,
                matchKey = key,
                ask = ask,
                externalRef = s.externalRef,
                action = action,
            )
        }
        return out
    }

    /** Short words for what an email asks, used in reasons and summaries. */
    fun actionWords(a: EmailAction): String = when (a) {
        EmailAction.REPLY -> "reply to the email"
        EmailAction.DO -> "do what the email asks"
        EmailAction.DO_AND_REPLY -> "do what it asks, then reply"
        EmailAction.NONE -> ""
    }

    fun matches(c: ImportanceCategory, s: SourceItem): Boolean {
        val text = "${s.title}\n${s.text}"
        return (c.keywords.isNotEmpty() && Rules.containsAny(text, c.keywords)) ||
            (c.calendars.isNotEmpty() && s.calendarName.isNotBlank() && Rules.containsAny(s.calendarName, c.calendars)) ||
            (c.people.isNotEmpty() && s.from.isNotBlank() && Rules.containsAny(s.from, c.people)) ||
            (c.taskLists.isNotEmpty() && s.listName.isNotBlank() && Rules.containsAny(s.listName, c.taskLists))
    }

    // ---------- Step 2: completion, ranking, scheduling, brief ----------

    /**
     * @param statuses user-set statuses by item id (DONE, or OPEN to reopen an auto-done meeting).
     * @param levelOverrides user long-press overrides by item id.
     */
    fun plan(
        items: List<ActionItem>,
        statuses: Map<String, Status>,
        levelOverrides: Map<String, Level>,
        settings: PlannerSettings,
        now: Long,
        zone: TimeZone,
        projects: List<ProjectDef> = emptyList(),
    ): DailyBrief {
        val nowDt = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone)
        val today = nowDt.date
        val nowMin = nowDt.hour * 60 + nowDt.minute
        fun minOfDay(ms: Long): Int {
            val z = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone)
            return when {
                z.date < today -> 0
                z.date > today -> 24 * 60
                else -> z.hour * 60 + z.minute
            }
        }

        val timed = items.filter { it.kind == Kind.TIMED }.map { a ->
            val lv = levelOverrides[a.id] ?: a.level
            val user = statuses[a.id]
            val ended = !a.allDay && a.end != null && a.end <= now
            val status = when {
                user == Status.DONE -> Status.DONE
                user == Status.OPEN -> Status.OPEN
                ended -> Status.AUTO_DONE
                else -> Status.OPEN
            }
            PlannedItem(a, status, lv)
        }.sortedWith(compareBy<PlannedItem>({ !it.item.allDay }, { it.item.start ?: 0L }))

        val busy = mutableListOf<IntRange>()
        timed.filter { !it.item.allDay && it.item.start != null && it.item.end != null && it.status == Status.OPEN }
            .forEach { busy += minOfDay(it.item.start!!) until (minOfDay(it.item.end!!) + settings.bufferAfterMeeting) }
        val dayStart = maxOf(roundUp(nowMin, 5), if (settings.quietEnd < settings.quietStart) settings.quietEnd else 0)
        val dayEnd = if (settings.quietStart > settings.quietEnd) settings.quietStart else 24 * 60

        val flexibleAll = items.filter { it.kind == Kind.FLEXIBLE }
        val open = flexibleAll.filter { statuses[it.id] != Status.DONE }
            .sortedWith(
                compareBy<ActionItem>(
                    { (levelOverrides[it.id] ?: it.level).ordinal },
                    { if (it.restriction.overdue) 0 else 1 },
                    { it.restriction.notAfter ?: Int.MAX_VALUE },
                    { if (it.restriction.anyTime) 1 else 0 },
                    { it.title },
                )
            )

        val planned = mutableListOf<PlannedItem>()
        val notToday = mutableListOf<NotToday>()
        val conflicts = mutableListOf<String>()
        for (a in open) {
            val lv = levelOverrides[a.id] ?: a.level
            val deadline = a.restriction.notAfter
            val late = deadline != null && deadline < nowMin
            if (dayStart >= dayEnd) {
                planned += PlannedItem(a, Status.OPEN, lv, late = late) // day is over: list without slots
                continue
            }
            val from = maxOf(dayStart, a.restriction.notBefore ?: 0)
            val latest = if (late || deadline == null) dayEnd else minOf(dayEnd, deadline)
            val slot = findSlot(busy, from, latest, a.minutes)
            if (slot != null) {
                busy += slot.first until slot.last
                planned += PlannedItem(a, Status.OPEN, lv, slot.first, slot.last, late)
            } else if (lv == Level.CRITICAL) {
                planned += PlannedItem(a, Status.OPEN, lv, late = late)
                conflicts += "No free time for \"${a.title}\" (Critical) within its time limits."
            } else {
                val reason = if (deadline != null && !late) "no free ${a.minutes} min before ${fmt(deadline)}"
                else "no free ${a.minutes} min left today"
                notToday += NotToday(a, lv, reason)
            }
        }
        if (notToday.isNotEmpty()) conflicts.add(0, "${notToday.size} item(s) did not fit and moved to Not today.")

        val doneFlexible = flexibleAll.filter { statuses[it.id] == Status.DONE }
            .map { PlannedItem(it, Status.DONE, levelOverrides[it.id] ?: it.level) }
        val flexible = planned.sortedWith(compareBy<PlannedItem>({ it.slotStart ?: Int.MAX_VALUE }, { it.level.ordinal })) + doneFlexible

        return DailyBrief(
            date = today.toString(),
            generatedAt = now,
            timed = timed,
            flexible = flexible,
            projects = projectSummaries(items, statuses, levelOverrides, now, projects, zone),
            notToday = notToday,
            conflicts = conflicts,
        )
    }

    private fun projectSummaries(
        items: List<ActionItem>, statuses: Map<String, Status>, overrides: Map<String, Level>, now: Long,
        defs: List<ProjectDef>, zone: TimeZone = TimeZone.currentSystemDefault(),
    ): List<ProjectSummary> {
        val byId = defs.filter { !it.hidden }.associateBy { it.id }
        return items.filter { it.project != null && it.project in byId }
            .groupBy { it.project!! }
            .map { (id, list) ->
                val def = byId.getValue(id)
                val open = list.filter {
                    statuses[it.id] != Status.DONE && !(it.kind == Kind.TIMED && (it.end ?: Long.MAX_VALUE) <= now)
                }.sortedBy { (overrides[it.id] ?: it.level).ordinal }
                val top = open.firstOrNull()
                val level = def.level ?: top?.let { overrides[it.id] ?: it.level } ?: Level.LOW
                val sources = list.map { it.source }.toSet()
                val status = buildString {
                    append("${open.size} open today")
                    if (sources.size > 1) append(" · ${sources.size} sources")
                    if (def.mentions > list.size) append(" · ${def.mentions} related items since ${def.firstSeen}")
                }
                ProjectSummary(
                    name = def.name, status = status, level = level, openCount = open.size, id = id,
                    openItems = open.take(6).map { it.id },
                    recap = recapLinks(def, list, open, statuses, now, zone).map { it.first },
                    recapItems = recapLinks(def, list, open, statuses, now, zone).map { it.second },
                )
            }
            .sortedWith(compareBy<ProjectSummary>({ it.level.ordinal }, { -it.openCount }))
            .take(7)
    }

    private val sourceNames = mapOf(
        SourceType.GMAIL to "Gmail", SourceType.CALENDAR to "Calendar", SourceType.TASKS to "Tasks",
        SourceType.KEEP to "Keep", SourceType.LOCAL_NOTES to "Notes",
    )

    /** Up to 5 short lines about a project, built from today's items and the project's history. */
    fun recap(
        def: ProjectDef, all: List<ActionItem>, open: List<ActionItem>, statuses: Map<String, Status>,
        now: Long, zone: TimeZone,
    ): List<String> = recapLinks(def, all, open, statuses, now, zone).map { it.first }

    /** Recap lines paired with the id of the item each line is about ("" for none). */
    fun recapLinks(
        def: ProjectDef, all: List<ActionItem>, open: List<ActionItem>, statuses: Map<String, Status>,
        now: Long, zone: TimeZone,
    ): List<Pair<String, String>> {
        fun clockOf(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).let { fmt(it.hour * 60 + it.minute) }
        fun short(s: String, n: Int = 60) = if (s.length <= n) s else s.take(n - 1).trimEnd() + "…"
        val out = mutableListOf<Pair<String, String>>()

        open.filter { it.kind == Kind.TIMED && !it.allDay && it.start != null && (it.end ?: it.start) > now }
            .minByOrNull { it.start!! }
            ?.let { out += "Next at ${clockOf(it.start!!)}: ${short(it.ask.ifBlank { "meeting" })}" to it.id }

        val overdue = open.filter { it.restriction.overdue }
        if (overdue.isNotEmpty()) out += "${overdue.size} overdue task${if (overdue.size > 1) "s" else ""} waiting on you" to overdue.first().id

        val updates = all.filter { it.reason.startsWith("Meeting summary") || it.reason.startsWith("Status update") }
        updates.firstOrNull()?.let { u ->
            val detail = u.reason.substringAfter(": ", "").takeIf { it.isNotBlank() && u.reason.contains("action item") }
            out += "Latest update: ${short(u.ask.ifBlank { detail ?: "new summary" }, 90)}" to u.id
        }

        val emails = open.filter { it.source == SourceType.GMAIL && it !in updates }
        if (emails.isNotEmpty()) {
            val who = emails.map { it.from.substringBefore('<').trim().trim('"').ifBlank { it.from } }
                .filter { it.isNotBlank() }.distinct().take(3)
            out += ("${emails.size} email${if (emails.size > 1) "s" else ""} waiting on you" +
                if (who.isNotEmpty()) " (${who.joinToString(", ")})" else "") to emails.first().id
        }

        val done = all.count { statuses[it.id] == Status.DONE || (it.kind == Kind.TIMED && !it.allDay && (it.end ?: Long.MAX_VALUE) <= now) }
        if (done > 0) out += "Done today: $done of ${all.size}" to ""

        val srcs = def.sources.ifEmpty { all.map { it.source }.toSet() }
        out += ("Active since ${def.firstSeen}" + (if (def.mentions > 0) " · ${def.mentions} related items" else "") +
            if (srcs.isNotEmpty()) " · " + srcs.mapNotNull { sourceNames[it] }.joinToString(", ") else "") to ""
        return out.take(5)
    }

    /** Earliest gap of [len] minutes in [from, latest) that avoids [busy]. Returns start..endExclusive. */
    fun findSlot(busy: List<IntRange>, from: Int, latest: Int, len: Int): IntRange? {
        if (len <= 0) return from..from
        var t = from
        val sorted = busy.sortedBy { it.first }
        while (t + len <= latest) {
            val clash = sorted.firstOrNull { it.first < t + len && it.last + 1 > t }
            if (clash == null) return t..(t + len)
            t = clash.last + 1
        }
        return null
    }

    private fun roundUp(m: Int, step: Int) = ((m + step - 1) / step) * step

    // ---------- Spoken summary (read aloud) ----------

    /** Short summary (well under a minute) for text-to-speech. Skips done items. */
    fun spokenSummary(brief: DailyBrief, hebrew: Boolean, zone: TimeZone): String {
        val meetings = brief.timed.filter { it.status == Status.OPEN && !it.item.allDay }
        val flex = brief.flexible.filter { it.status == Status.OPEN }
        if (meetings.isEmpty() && flex.isEmpty()) {
            return if (hebrew) "אין לך משימות פתוחות להיום." else "You have nothing open for today."
        }
        val important = (meetings + flex).filter { it.level == Level.CRITICAL || it.level == Level.HIGH }.take(5)
        val next = meetings.firstOrNull { it.item.start != null }
        fun timeOf(p: PlannedItem): String {
            val s = p.item.start
            val dl = p.item.restriction.notAfter
            return when {
                s != null -> Instant.fromEpochMilliseconds(s).toLocalDateTime(zone).let { (if (hebrew) "ב-" else "at ") + fmt(it.hour * 60 + it.minute) }
                dl != null -> (if (hebrew) "עד " else "by ") + fmt(dl)
                else -> ""
            }
        }
        val sb = StringBuilder()
        if (hebrew) {
            sb.append("יש לך היום ${meetings.size} פגישות ו-${flex.size} משימות פתוחות. ")
            next?.let { sb.append("הבא בתור: ${it.item.title} ${timeOf(it)}. ") }
            if (important.isNotEmpty()) {
                sb.append("חשוב במיוחד: ")
                sb.append(important.joinToString("; ") { "${it.item.title} ${timeOf(it)}".trim() })
                sb.append(". ")
            }
            if (brief.notToday.isNotEmpty()) sb.append("${brief.notToday.size} פריטים לא נכנסו להיום. ")
        } else {
            val m = meetings.size
            val f = flex.size
            sb.append("Today you have $m meeting${if (m == 1) "" else "s"} and $f open action item${if (f == 1) "" else "s"}. ")
            next?.let { sb.append("Next up: ${it.item.title} ${timeOf(it)}. ") }
            if (important.isNotEmpty()) {
                sb.append("Most important: ")
                sb.append(important.joinToString("; ") { "${it.item.title} ${timeOf(it)}".trim() })
                sb.append(". ")
            }
            val n = brief.notToday.size
            if (n > 0) sb.append("$n item${if (n == 1) "" else "s"} did not fit today. ")
        }
        return sb.toString().trim()
    }
}

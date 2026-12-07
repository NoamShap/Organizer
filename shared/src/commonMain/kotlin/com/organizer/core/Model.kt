package com.organizer.core

import kotlinx.serialization.Serializable

/** Importance levels; lower ordinal = more important. Shown as a symbol and a colour. */
@Serializable
enum class Level(val symbol: String) {
    CRITICAL("!!"), HIGH("!"), NORMAL("•"), LOW("◦");

    fun next(): Level = entries[(ordinal + 1) % entries.size]

    companion object {
        fun mostImportant(a: Level, b: Level): Level = if (a.ordinal <= b.ordinal) a else b
    }
}

@Serializable
enum class Kind { TIMED, FLEXIBLE }

@Serializable
enum class SourceType { GMAIL, CALENDAR, TASKS, KEEP, LOCAL_NOTES }

@Serializable
enum class Status { OPEN, DONE, AUTO_DONE }

/** What an email-based item asks you to do: answer the email, do what it asks, or both. */
@Serializable
enum class EmailAction { NONE, REPLY, DO, DO_AND_REPLY }

/**
 * Raw item from a connector, normalized. [text] (email snippet, note body) is used only in memory
 * by the planner and is never persisted.
 */
data class SourceItem(
    val id: String,
    val source: SourceType,
    val title: String,
    val text: String = "",
    val from: String = "",
    /** Epoch millis; set for calendar events and fixed-time notes. */
    val start: Long? = null,
    val end: Long? = null,
    val allDay: Boolean = false,
    /** ISO date (yyyy-MM-dd...) for tasks with a due date. */
    val dueDate: String? = null,
    val link: String? = null,
    val calendarName: String = "",
    val listName: String = "",
    val threadKey: String = "",
    val isNewsletter: Boolean = false,
    val isUnread: Boolean = false,
    /** Local notes: user-set restriction, minutes from midnight. */
    val notBefore: Int? = null,
    val notAfter: Int? = null,
    val userLevel: Level? = null,
    val receivedAt: Long? = null,
    /** Provider reference for write-back (Google Tasks: "listId/taskId"). */
    val externalRef: String = "",
    /** Calendar: your answer to the invitation (accepted, tentative, needsAction), if any. */
    val response: String = "",
)

/** A time restriction for flexible items, in minutes from local midnight. */
@Serializable
data class Restriction(
    val notBefore: Int? = null,
    val notAfter: Int? = null,
    val overdue: Boolean = false,
    val anyTime: Boolean = false,
)

@Serializable
data class ActionItem(
    val id: String,
    val source: SourceType,
    val title: String,
    val reason: String,
    val kind: Kind,
    val start: Long? = null,
    val end: Long? = null,
    val allDay: Boolean = false,
    val restriction: Restriction = Restriction(),
    val minutes: Int,
    val level: Level,
    val category: String? = null,
    val project: String? = null,
    val link: String? = null,
    /** Email sender (From header), used for "not relevant" rules. */
    val from: String = "",
    /** Normalized subject/title, used to recognise similar items. */
    val matchKey: String = "",
    /** One short line: who wants what (for summaries), e.g. "Dana asks you to send the budget by 15:00". */
    val ask: String = "",
    /** Provider reference for write-back (Google Tasks: "listId/taskId"). */
    val externalRef: String = "",
    /** Emails and to-dos made from emails: reply to it, do what it asks, or both. */
    val action: EmailAction = EmailAction.NONE,
)

/**
 * An item the user marked "Not relevant". [scope] says what else it hides:
 * ITEM = only this item, SIMILAR = items with the same normalized title/subject, SENDER = all email from [sender].
 */
@Serializable
data class NotRelevant(
    val itemId: String,
    val title: String,
    val source: SourceType,
    val scope: String = "SIMILAR",
    val matchKey: String = "",
    val sender: String = "",
    val date: String = "",
)

@Serializable
data class ImportanceCategory(
    val name: String,
    val level: Level,
    val keywords: List<String> = emptyList(),
    val calendars: List<String> = emptyList(),
    val people: List<String> = emptyList(),
    val taskLists: List<String> = emptyList(),
)

@Serializable
data class PlannedItem(
    val item: ActionItem,
    val status: Status,
    val level: Level,
    /** Suggested slot for flexible items, minutes from local midnight (end exclusive). */
    val slotStart: Int? = null,
    val slotEnd: Int? = null,
    val late: Boolean = false,
)

@Serializable
data class ProjectSummary(
    val name: String,
    val status: String,
    val level: Level,
    val openCount: Int,
    val id: String = "",
    /** Ids of today's open items linked to this project, most important first. */
    val openItems: List<String> = emptyList(),
    /** Short rule-based recap: what's next, what waits on you, latest updates, history. */
    val recap: List<String> = emptyList(),
    /** For each recap line, the id of the item it is about ("" if none), so it can link to the source. */
    val recapItems: List<String> = emptyList(),
)

@Serializable
data class NotToday(val item: ActionItem, val level: Level, val reason: String)

@Serializable
data class DailyBrief(
    val date: String,
    val generatedAt: Long,
    val timed: List<PlannedItem>,
    val flexible: List<PlannedItem>,
    val projects: List<ProjectSummary>,
    val notToday: List<NotToday>,
    val conflicts: List<String>,
)

@Serializable
data class PlannerSettings(
    /** Quiet hours, minutes from midnight. Nothing is suggested inside them. */
    val quietStart: Int = 22 * 60,
    val quietEnd: Int = 7 * 60,
    val bufferAfterMeeting: Int = 5,
    val minutesEmail: Int = 15,
    val minutesTask: Int = 30,
    val minutesNote: Int = 15,
    val vipPeople: List<String> = emptyList(),
    val maxUndatedTasks: Int = 8,
    /** How many days back to review email. */
    val emailDays: Int = 2,
    /** Names you are called by in meeting notes, to spot action items assigned to you. */
    val myNames: List<String> = emptyList(),
    /** Items marked "Not relevant" and the rules they imply (the hidden list). */
    val notRelevant: List<NotRelevant> = emptyList(),
    /** Ticking a Google Tasks item also completes it in Google Tasks (needs the Tasks write permission). */
    val tasksWriteBack: Boolean = true,
    /**
     * Topics (client, project or system names) whose emails and tasks are always action items, even without
     * a "please", from a no-reply sender, or past the undated-task limit.
     */
    val taskTopics: List<String> = listOf("OCS"),
)

val DEFAULT_CATEGORIES = listOf(
    ImportanceCategory(
        name = "Family",
        level = Level.CRITICAL,
        keywords = listOf(
            "kids", "school", "pickup", "pick up", "pediatrician", "family", "daycare",
            "ילדים", "בית ספר", "גן ילדים", "איסוף", "לאסוף", "משפחה", "רופא ילדים", "אסיפת הורים",
        ),
        calendars = listOf("Family", "משפחה"),
    ),
    ImportanceCategory(
        name = "Health",
        level = Level.HIGH,
        keywords = listOf("doctor", "dentist", "clinic", "appointment", "רופא", "רופאה", "תור ל", "מרפאה", "שיניים"),
    ),
    ImportanceCategory(name = "Work", level = Level.NORMAL),
)

fun fmt(minutes: Int): String {
    val h = (minutes / 60) % 24
    val m = minutes % 60
    return "${if (h < 10) "0" else ""}$h:${if (m < 10) "0" else ""}$m"
}

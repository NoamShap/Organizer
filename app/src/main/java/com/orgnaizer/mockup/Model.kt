package com.orgnaizer.mockup

import androidx.compose.ui.graphics.Color

/** Importance levels: every item shows both a symbol and a colour (readable without colour). */
enum class Level(val label: String, val labelHe: String, val symbol: String, val color: Color) {
    CRITICAL("Critical", "קריטי", "!!", Color(0xFFD32F2F)),
    HIGH("High", "גבוה", "!", Color(0xFFF57C00)),
    NORMAL("Normal", "רגיל", "•", Color(0xFF1976D2)),
    LOW("Low", "נמוך", "◦", Color(0xFF757575));

    fun next(): Level = entries[(ordinal + 1) % entries.size]
}

enum class Kind { TIMED, FLEXIBLE }

enum class Source(val label: String) {
    GMAIL("Gmail"),
    CALENDAR("Google Calendar"),
    TASKS("Google Tasks"),
    KEEP("Google Keep"),
    NOTES("In-app notes"),
}

enum class Status { OPEN, DONE, AUTO_DONE }

data class Item(
    val id: Int,
    val title: String,
    val reason: String,
    val source: Source,
    val kind: Kind,
    /** Minutes from midnight; for timed items the fixed start, for flexible items a suggested slot. */
    val start: Int?,
    val end: Int?,
    /** Human-readable time restriction for flexible items, e.g. "by 14:00". */
    val restriction: String?,
    val minutes: Int,
    val level: Level,
    val category: String,
    val project: String?,
    val status: Status = Status.OPEN,
)

data class Project(val name: String, val status: String, val level: Level)

data class ImportanceCategory(val name: String, val level: Level, val rules: String)

fun hm(h: Int, m: Int = 0) = h * 60 + m

fun fmt(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)

/** Demo clock so the mock-up always shows the same day state. */
val DEMO_NOW = hm(11, 30)

object SampleData {
    fun items(): List<Item> {
        val list = listOf(
            Item(1, "Daily stand-up", "Work calendar, recurring", Source.CALENDAR, Kind.TIMED,
                hm(8, 30), hm(9), null, 30, Level.HIGH, "Work", "Orgnaizer app"),
            Item(2, "Call with supplier", "Calendar invite from Avi", Source.CALENDAR, Kind.TIMED,
                hm(10), hm(10, 30), null, 30, Level.NORMAL, "Work", "Supplier contract"),
            Item(3, "Design review: Orgnaizer", "Calendar, you are the organizer", Source.CALENDAR, Kind.TIMED,
                hm(13), hm(14), null, 60, Level.HIGH, "Work", "Orgnaizer app"),
            Item(4, "Pick up Yael from school", "Family calendar matches Family (Critical)", Source.CALENDAR, Kind.TIMED,
                hm(16), hm(16, 30), null, 30, Level.CRITICAL, "Family", "School year"),
            Item(5, "Parent-teacher meeting", "Family calendar, keyword \"school\"", Source.CALENDAR, Kind.TIMED,
                hm(19), hm(20), null, 60, Level.CRITICAL, "Family", "School year"),
            Item(6, "Reply to Dana about the budget", "Email asks \"can you send it by 14:00?\"", Source.GMAIL, Kind.FLEXIBLE,
                hm(11, 30), hm(11, 45), "by 14:00", 15, Level.HIGH, "Work", "Budget review"),
            Item(7, "Book pediatrician appointment", "Task due today in list \"Family\"", Source.TASKS, Kind.FLEXIBLE,
                hm(12), hm(12, 15), "by 17:00", 15, Level.CRITICAL, "Family", null),
            Item(8, "Approve vacation request", "Email from HR, waiting 2 days", Source.GMAIL, Kind.FLEXIBLE,
                hm(12, 15), hm(12, 30), "today", 15, Level.NORMAL, "Work", null),
            Item(9, "Prepare slides for Monday", "Task in list \"Orgnaizer\"", Source.TASKS, Kind.FLEXIBLE,
                hm(14, 15), hm(15, 45), "any time", 90, Level.NORMAL, "Work", "Orgnaizer app"),
            Item(10, "Buy birthday gift for Mom", "Keep note tagged #family", Source.KEEP, Kind.FLEXIBLE,
                hm(18), hm(18, 45), "after 17:00", 45, Level.HIGH, "Family", null),
            Item(11, "Read industry newsletter", "Newsletter sender rule (Low)", Source.GMAIL, Kind.FLEXIBLE,
                hm(20, 30), hm(21), "any time", 30, Level.LOW, "Reading", null),
        )
        // Auto-complete: timed calendar items whose end time has passed.
        return list.map {
            if (it.kind == Kind.TIMED && it.end != null && it.end <= DEMO_NOW) it.copy(status = Status.AUTO_DONE) else it
        }
    }

    val notToday = listOf(
        Item(20, "Clean up shared drive", "No free slot left inside quiet-hours limits", Source.TASKS, Kind.FLEXIBLE,
            null, null, "any time", 60, Level.LOW, "Work", null),
    )

    val projects = listOf(
        Project("School year", "Parent-teacher meeting tonight at 19:00", Level.CRITICAL),
        Project("Budget review", "Waiting on your reply to Dana, due Thursday", Level.HIGH),
        Project("Orgnaizer app", "Requirements done; design review today 13:00", Level.HIGH),
        Project("Supplier contract", "Call done this morning; draft due next week", Level.NORMAL),
    )

    val categories = listOf(
        ImportanceCategory("Family", Level.CRITICAL, "Family calendar · kids' school · keywords: pickup, pediatrician"),
        ImportanceCategory("Work", Level.HIGH, "Work calendar · task list \"Orgnaizer\" · VIP: Dana"),
        ImportanceCategory("Health", Level.HIGH, "Keywords: doctor, dentist, gym"),
        ImportanceCategory("Reading", Level.LOW, "Newsletter senders"),
    )
}

package com.organizer.core

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlannerTest {
    private val zone = TimeZone.of("Asia/Jerusalem")
    private val day = LocalDate(2026, 12, 4)
    private fun at(h: Int, m: Int = 0) = LocalDateTime(2026, 12, 4, h, m).toInstant(zone).toEpochMilliseconds()
    private val settings = PlannerSettings(vipPeople = listOf("dana@"))

    private fun extract(vararg s: SourceItem) = Planner.extract(s.toList(), DEFAULT_CATEGORIES, settings, day)

    @Test fun meetingIsTimedAndAutoDoneAfterItEnds() {
        val items = extract(SourceItem("c1", SourceType.CALENDAR, "Stand-up", start = at(9), end = at(9, 30), calendarName = "Work"))
        val brief = Planner.plan(items, emptyMap(), emptyMap(), settings, at(11), zone)
        assertEquals(Status.AUTO_DONE, brief.timed.single().status)
        val reopened = Planner.plan(items, mapOf("c1" to Status.OPEN), emptyMap(), settings, at(11), zone)
        assertEquals(Status.OPEN, reopened.timed.single().status)
    }

    @Test fun familyEventIsCritical() {
        val items = extract(SourceItem("c2", SourceType.CALENDAR, "Pick up Yael from school", start = at(16), end = at(16, 30), calendarName = "Personal"))
        assertEquals(Level.CRITICAL, items.single().level)
        assertEquals("Family", items.single().category)
    }

    @Test fun emailRequestWithDeadlineBecomesHighFlexibleItem() {
        val items = extract(SourceItem("g1", SourceType.GMAIL, "Budget", text = "Hi, can you send the numbers by 14:00?", from = "Ron <ron@x.com>"))
        val a = items.single()
        assertEquals(Kind.FLEXIBLE, a.kind)
        assertEquals(14 * 60, a.restriction.notAfter)
        assertEquals(Level.HIGH, a.level)
    }

    @Test fun hebrewRequestIsDetected() {
        val items = extract(SourceItem("g2", SourceType.GMAIL, "דוח", text = "תוכל לשלוח לי את הדוח עד 15:30", from = "דנה <d@x.co.il>"))
        assertEquals(15 * 60 + 30, items.single().restriction.notAfter)
    }

    @Test fun newslettersAndNoReplyAreIgnored() {
        val items = extract(
            SourceItem("g3", SourceType.GMAIL, "Weekly digest", text = "Can you believe it?", from = "news@x.com", isNewsletter = true),
            SourceItem("g4", SourceType.GMAIL, "Your receipt", text = "please keep", from = "noreply@shop.com"),
        )
        assertTrue(items.isEmpty())
    }

    @Test fun plainFyiEmailIsNotAnActionItem() {
        assertTrue(extract(SourceItem("g5", SourceType.GMAIL, "FYI", text = "Sharing the slides from yesterday.", from = "a@b.com")).isEmpty())
    }

    @Test fun overdueTaskIsHighAndFutureTaskSkipped() {
        val items = extract(
            SourceItem("t1", SourceType.TASKS, "Renew insurance", dueDate = "2026-12-01", listName = "My Tasks"),
            SourceItem("t2", SourceType.TASKS, "Plan trip", dueDate = "2026-12-20", listName = "My Tasks"),
        )
        assertEquals(1, items.size)
        assertEquals(Level.HIGH, items.single().level)
        assertTrue(items.single().restriction.overdue)
    }

    @Test fun flexibleItemsAvoidMeetingsAndRespectDeadline() {
        val items = extract(
            SourceItem("c3", SourceType.CALENDAR, "Review", start = at(11), end = at(12), calendarName = "Work"),
            SourceItem("g6", SourceType.GMAIL, "Numbers", text = "please send by 13:00", from = "x@y.com"),
        )
        val brief = Planner.plan(items, emptyMap(), emptyMap(), settings, at(10, 50), zone)
        val p = brief.flexible.single()
        assertNotNull(p.slotStart)
        assertTrue(p.slotStart!! >= 12 * 60 + 5, "slot after meeting + buffer")
        assertTrue(p.slotEnd!! <= 13 * 60)
    }

    @Test fun itemThatCannotFitGoesToNotToday() {
        val items = extract(
            SourceItem("c4", SourceType.CALENDAR, "Workshop", start = at(10), end = at(21, 55), calendarName = "Work"),
            SourceItem("t3", SourceType.TASKS, "Write report", dueDate = "2026-12-04", listName = "Work"),
        )
        val brief = Planner.plan(items, emptyMap(), emptyMap(), settings, at(10), zone)
        assertEquals(1, brief.notToday.size)
        assertTrue(brief.conflicts.isNotEmpty())
    }

    @Test fun doneItemsMoveToBottomAndUserOverrideWins() {
        val items = extract(SourceItem("t4", SourceType.TASKS, "Call bank", dueDate = "2026-12-04", listName = "My Tasks"))
        val brief = Planner.plan(items, mapOf("t4" to Status.DONE), mapOf("t4" to Level.LOW), settings, at(9), zone)
        assertEquals(Status.DONE, brief.flexible.single().status)
        assertEquals(Level.LOW, brief.flexible.single().level)
        assertNull(brief.flexible.single().slotStart)
    }

    @Test fun findSlotSkipsBusyRanges() {
        val slot = Planner.findSlot(listOf(600 until 660), 590, 800, 30)
        assertEquals(660, slot!!.first)
    }

    @Test fun spokenSummaryMentionsCounts() {
        val items = extract(
            SourceItem("c5", SourceType.CALENDAR, "Parent meeting", start = at(19), end = at(20), calendarName = "Family"),
            SourceItem("t5", SourceType.TASKS, "Pay bill", dueDate = "2026-12-04", listName = "My Tasks"),
        )
        val brief = Planner.plan(items, emptyMap(), emptyMap(), settings, at(9), zone)
        val en = Planner.spokenSummary(brief, false, zone)
        assertTrue(en.contains("1 meeting") && en.contains("Parent meeting"), en)
        val he = Planner.spokenSummary(brief, true, zone)
        assertTrue(he.contains("פגישות"), he)
    }
}

class RulesTest {
    @Test fun bareNumberIsNotATime() = assertNull(Rules.deadline("until 5 people arrive"))
    @Test fun pmTimeParses() = assertEquals(15 * 60, Rules.deadline("please send before 3pm"))
    @Test fun subjectKeyStripsPrefixes() = assertEquals("budget", Rules.subjectKey("Re: Fwd: Budget"))
    @Test fun displayName() = assertEquals("Dana Levi", Rules.displayName("\"Dana Levi\" <dana@x.com>"))
}

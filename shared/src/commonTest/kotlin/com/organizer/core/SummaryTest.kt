package com.organizer.core

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SummaryTest {
    private val today = LocalDate(2026, 12, 5)

    private val gemini = """
        Summary
        The team reviewed the Q1 launch plan.

        Suggested next steps
        - [ ] Noam will send the budget to finance by 15:00
        - [ ] Dana will update the launch deck
        - [ ] Group to review the risk list

        You should review Gemini's notes to make sure they're accurate.
    """.trimIndent()

    @Test fun findsActionLines() {
        val lines = Rules.actionLines(gemini)
        assertEquals(3, lines.size)
        assertEquals("Noam will send the budget to finance by 15:00", lines[0])
    }

    @Test fun hebrewActionSection() {
        val lines = Rules.actionLines("סיכום פגישה\nדנו בתקציב\n\nמשימות להמשך:\n1. נועם ישלח הצעה\n2. רוני תבדוק חוזה")
        assertEquals(listOf("נועם ישלח הצעה", "רוני תבדוק חוזה"), lines)
    }

    @Test fun summaryWithMyActionIsHighWithDeadline() {
        val item = SourceItem(
            id = "gmail:1", source = SourceType.GMAIL, title = "Notes: \"Q1 launch\" Dec 4, 2026",
            text = gemini, from = "Gemini <gemini-notes@google.com>",
        )
        val out = Planner.extract(listOf(item), emptyList(), PlannerSettings(myNames = listOf("Noam")), today)
        assertEquals(1, out.size)
        assertEquals(Level.HIGH, out[0].level)
        assertEquals(15 * 60, out[0].restriction.notAfter)
        assertTrue(out[0].reason.contains("1 action item for you"))
    }

    @Test fun statusUpdateIsKeptWithoutRequest() {
        val item = SourceItem(
            id = "gmail:2", source = SourceType.GMAIL, title = "Weekly status update - Project Atlas",
            text = "All green this week.", from = "Ron <ron@example.com>",
        )
        val out = Planner.extract(listOf(item), emptyList(), PlannerSettings(), today)
        assertEquals(1, out.size)
        assertTrue(out[0].reason.startsWith("Status update from Ron"))
    }

    @Test fun calendarInvitationNotAnswered() {
        val item = SourceItem(
            id = "cal:1", source = SourceType.CALENDAR, title = "Design review", calendarName = "Work",
            start = 0, end = 1_800_000, response = "needsAction",
        )
        val out = Planner.extract(listOf(item), emptyList(), PlannerSettings(), today)
        assertTrue(out[0].reason.contains("haven't replied"))
    }

    @Test fun emailAskSaysWhoWantsWhat() {
        val item = SourceItem(
            id = "gmail:9", source = SourceType.GMAIL, title = "Contract",
            text = "Hi Noam, thanks for yesterday. Could you sign the contract by 16:00? Thanks", from = "Dana Levi <dana@x.com>",
        )
        val out = Planner.extract(listOf(item), emptyList(), PlannerSettings(), today)
        assertEquals("Dana Levi: Could you sign the contract by 16:00?", out[0].ask)
    }

    @Test fun summaryAskNamesYourPart() {
        val item = SourceItem(
            id = "gmail:1", source = SourceType.GMAIL, title = "Notes: \"Q1 launch\"",
            text = gemini, from = "Gemini <gemini-notes@google.com>",
        )
        val out = Planner.extract(listOf(item), emptyList(), PlannerSettings(myNames = listOf("Noam")), today)
        assertEquals("Meeting summary (Gemini): you send the budget to finance by 15:00", out[0].ask)
    }
}

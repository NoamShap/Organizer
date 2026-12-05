package com.organizer.core

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectsTest {
    private val day = LocalDate(2026, 12, 4)
    private val items = listOf(
        SourceItem("g1", SourceType.GMAIL, "Re: Budget numbers for Q1", text = "can you send them?", from = "dana@x.com"),
        SourceItem("g2", SourceType.GMAIL, "Budget approval", text = "please approve", from = "ron@x.com"),
        SourceItem("t1", SourceType.TASKS, "Prepare budget slides", dueDate = "2026-12-04", listName = "My Tasks"),
        SourceItem("c1", SourceType.CALENDAR, "Budget review", start = 1, end = 2, calendarName = "Work"),
        SourceItem("t2", SourceType.TASKS, "Write spec", dueDate = "2026-12-04", listName = "Organizer"),
        SourceItem("g3", SourceType.GMAIL, "Lunch on Friday?", text = "can you join?", from = "x@y.com"),
    )

    private fun detect(existing: List<ProjectDef> = emptyList()) =
        Projects.detect(items, existing, day.toString(), day.toEpochDays())

    @Test fun recurringWordAcrossSourcesBecomesProject() {
        val p = detect().firstOrNull { "budget" in it.keywords }
        assertNotNull(p)
        assertEquals("Budget", p.name)
        assertTrue(p.sources.containsAll(setOf(SourceType.GMAIL, SourceType.TASKS, SourceType.CALENDAR)))
    }

    @Test fun taskListBecomesProject() {
        assertTrue(detect().any { it.name == "Organizer" })
    }

    @Test fun oneOffSubjectIsNotAProject() {
        assertNull(detect().firstOrNull { "lunch" in it.keywords })
    }

    @Test fun emailsTasksAndMeetingsAreJoinedUnderTheProject() {
        val projects = detect()
        val actions = Planner.extract(items, DEFAULT_CATEGORIES, PlannerSettings(), day, projects)
        val budget = projects.first { "budget" in it.keywords }
        val linked = actions.filter { it.project == budget.id }.map { it.id }.toSet()
        assertEquals(setOf("g1", "g2", "t1", "c1"), linked)
        val brief = Planner.plan(actions, emptyMap(), emptyMap(), PlannerSettings(), 0, kotlinx.datetime.TimeZone.UTC, projects)
        val summary = brief.projects.first { it.id == budget.id }
        assertTrue(summary.openItems.containsAll(listOf("g1", "g2", "t1")))
    }

    @Test fun userProjectWinsAndHiddenProjectIsIgnored() {
        val mine = ProjectDef("u1", "Finance", keywords = listOf("budget"), auto = false, firstSeen = "2026-11-01", lastSeen = "2026-11-01")
        val projects = detect(listOf(mine))
        assertNull(projects.firstOrNull { it.auto && "budget" in it.keywords }, "no duplicate auto project")
        val hidden = projects.map { if (it.id == "u1") it.copy(hidden = true) else it }
        assertNull(Projects.match(hidden.filter { it.id == "u1" }, "Budget approval"))
    }

    @Test fun staleAutoProjectsAreDropped() {
        val old = ProjectDef("a1", "Oldthing", keywords = listOf("oldthing"), firstSeen = "2026-09-01", lastSeen = "2026-10-01")
        assertTrue(detect(listOf(old)).none { it.id == "a1" })
    }
}

class ProjectRecapTest {
    @kotlin.test.Test fun recapListsNextOverdueAndHistory() {
        val zone = kotlinx.datetime.TimeZone.UTC
        val def = ProjectDef("p1", "Atlas", listOf("atlas"), firstSeen = "2026-11-20", lastSeen = "2026-12-05", mentions = 9,
            sources = setOf(SourceType.GMAIL, SourceType.CALENDAR))
        val now = 10L * 3_600_000
        val meeting = ActionItem("c1", SourceType.CALENDAR, "Atlas sync", "", Kind.TIMED, start = 14L * 3_600_000,
            end = 15L * 3_600_000, minutes = 60, level = Level.NORMAL, project = "p1", ask = "Meeting set by Ron")
        val task = ActionItem("t1", SourceType.TASKS, "Atlas budget", "", Kind.FLEXIBLE,
            restriction = Restriction(overdue = true), minutes = 30, level = Level.HIGH, project = "p1")
        val mail = ActionItem("g1", SourceType.GMAIL, "Atlas specs", "Email from Dana", Kind.FLEXIBLE, minutes = 15,
            level = Level.NORMAL, project = "p1", from = "Dana Levi <dana@x.com>")
        val all = listOf(meeting, task, mail)
        val r = Planner.recap(def, all, all, emptyMap(), now, zone)
        kotlin.test.assertEquals("Next at 14:00: Meeting set by Ron", r[0])
        kotlin.test.assertEquals("1 overdue task waiting on you", r[1])
        kotlin.test.assertEquals("1 email waiting on you (Dana Levi)", r[2])
        kotlin.test.assertTrue(r.last().startsWith("Active since 2026-11-20 · 9 related items"))
    }
}

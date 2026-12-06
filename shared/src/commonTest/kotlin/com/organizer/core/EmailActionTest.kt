package com.organizer.core

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EmailActionTest {
    private val day = LocalDate(2026, 12, 4)
    private val settings = PlannerSettings()
    private fun extract(vararg s: SourceItem, st: PlannerSettings = settings, projects: List<ProjectDef> = emptyList()) =
        Planner.extract(s.toList(), DEFAULT_CATEGORIES, st, day, projects)

    @Test fun questionOnlyIsReply() {
        assertEquals(EmailAction.REPLY, Rules.emailAction("Are you available on Tuesday for a call?"))
        assertEquals(EmailAction.REPLY, Rules.emailAction("Please let me know what you think"))
        assertEquals(EmailAction.REPLY, Rules.emailAction("מה דעתך על ההצעה?"))
    }

    @Test fun workRequestIsDo() {
        assertEquals(EmailAction.DO, Rules.emailAction("Can you fix the login page bug?"))
        assertEquals(EmailAction.DO, Rules.emailAction("Please prepare the quarterly report"))
        assertEquals(EmailAction.DO, Rules.emailAction("נא לתקן את הבאג בדף הכניסה"))
    }

    @Test fun sendMeIsDoThenReply() {
        assertEquals(EmailAction.DO_AND_REPLY, Rules.emailAction("Could you send me the signed contract?"))
        assertEquals(EmailAction.DO_AND_REPLY, Rules.emailAction("תוכל לשלוח לי את הדוח עד 15:30"))
        assertEquals(EmailAction.DO_AND_REPLY, Rules.emailAction("Please review the deck and let me know"))
    }

    @Test fun lookingForwardIsNotForward() {
        assertEquals(EmailAction.REPLY, Rules.emailAction("Looking forward to your reply"))
    }

    @Test fun emailItemCarriesItsAction() {
        val a = extract(SourceItem("g1", SourceType.GMAIL, "Contract", text = "Hi, can you confirm the meeting time?", from = "Ron <ron@x.com>")).single()
        assertEquals(EmailAction.REPLY, a.action)
        assertTrue(a.reason.contains("reply to the email"))
        val b = extract(SourceItem("g2", SourceType.GMAIL, "Server", text = "Please install the update on the server", from = "Ron <ron@x.com>")).single()
        assertEquals(EmailAction.DO, b.action)
    }

    @Test fun toDoFromEmailIsClassified() {
        val a = extract(SourceItem("t1", SourceType.TASKS, "Re: can you send me the invoice?", text = "\n(created from an email in Gmail)", listName = "My Tasks")).single()
        assertEquals(EmailAction.DO_AND_REPLY, a.action)
        assertTrue(a.ask.contains("then reply"))
        val b = extract(SourceItem("t2", SourceType.TASKS, "Budget question?", text = "\n(created from an email in Gmail)")).single()
        assertEquals(EmailAction.REPLY, b.action)
        val plain = extract(SourceItem("t3", SourceType.TASKS, "Buy milk")).single()
        assertEquals(EmailAction.NONE, plain.action)
    }

    @Test fun topicMailIsATaskInAnyCase() {
        val items = extract(
            SourceItem("g3", SourceType.GMAIL, "ocs weekly numbers", text = "Attached are the numbers.", from = "a@b.com"),
            SourceItem("g4", SourceType.GMAIL, "Ticket 1234 updated", text = "OCS: new comment on your ticket", from = "noreply@ocs-system.com"),
            SourceItem("g5", SourceType.GMAIL, "Lunch", text = "Sharing the photos", from = "a@b.com"),
        )
        assertEquals(setOf("g3", "g4"), items.map { it.id }.toSet())
        assertTrue(items.first().reason.contains("about OCS"))
    }

    @Test fun topicIsWholeWord() {
        assertTrue(Rules.mentionsTaskTopic("Re: Ocs migration", listOf("OCS")))
        assertTrue(!Rules.mentionsTaskTopic("documents attached", listOf("OCS")))
    }

    @Test fun topicTasksAreNotCutByUndatedLimit() {
        val tasks = (1..10).map { SourceItem("t$it", SourceType.TASKS, "Task $it") } +
            SourceItem("t-ocs", SourceType.TASKS, "OCS: renew certificate")
        val items = extract(*tasks.toTypedArray(), st = settings.copy(maxUndatedTasks = 3))
        assertNotNull(items.firstOrNull { it.id == "t-ocs" })
        assertEquals(Level.NORMAL, items.first { it.id == "t-ocs" }.level)
    }

    @Test fun shortProjectNameMatchesInAnyCase() {
        val p = ProjectDef("p1", "OCS", keywords = listOf("ocs"), auto = false, firstSeen = "2026-12-01", lastSeen = "2026-12-01")
        assertEquals("p1", Projects.match(listOf(p), "Re: Ocs rollout plan")?.id)
        assertEquals("p1", Projects.match(listOf(p), "OCS")?.id)
        // A project whose name is its only keyword (e.g. created from an item) matches too.
        val q = p.copy(keywords = emptyList())
        assertEquals("p1", Projects.match(listOf(q), "update on ocs")?.id)
        assertEquals(null, Projects.match(listOf(q), "documents"))
    }
}

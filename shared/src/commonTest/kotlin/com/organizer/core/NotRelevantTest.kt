package com.organizer.core

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class NotRelevantTest {
    private val today = LocalDate(2026, 12, 5)
    private fun mail(id: String, subject: String, from: String) = SourceItem(
        id = id, source = SourceType.GMAIL, title = subject, text = "Please confirm", from = from,
    )

    @Test fun similarHidesSameSubjectWithOtherNumbers() {
        val rule = NotRelevant("gmail:1", "Invoice 1234 ready", SourceType.GMAIL, "SIMILAR", Rules.matchKey("Invoice 1234 ready"))
        val out = Planner.extract(
            listOf(mail("gmail:2", "Re: Invoice 5678 ready", "a@x.com"), mail("gmail:3", "Budget review", "a@x.com")),
            emptyList(), PlannerSettings(notRelevant = listOf(rule)), today,
        )
        assertEquals(listOf("gmail:3"), out.map { it.id })
    }

    @Test fun senderHidesAllFromThatAddress() {
        val rule = NotRelevant("gmail:1", "x", SourceType.GMAIL, "SENDER", sender = "news@shop.com")
        val out = Planner.extract(
            listOf(mail("gmail:2", "Please confirm order", "Shop <News@Shop.com>"), mail("gmail:3", "Please confirm", "Dana <dana@x.com>")),
            emptyList(), PlannerSettings(notRelevant = listOf(rule)), today,
        )
        assertEquals(listOf("gmail:3"), out.map { it.id })
    }

    @Test fun itemOnlyHidesJustThatOne() {
        val rule = NotRelevant("gmail:2", "Please confirm", SourceType.GMAIL, "ITEM", Rules.matchKey("Please confirm"))
        val out = Planner.extract(
            listOf(mail("gmail:2", "Please confirm", "a@x.com"), mail("gmail:3", "Please confirm", "a@x.com")),
            emptyList(), PlannerSettings(notRelevant = listOf(rule)), today,
        )
        assertEquals(listOf("gmail:3"), out.map { it.id })
    }
}

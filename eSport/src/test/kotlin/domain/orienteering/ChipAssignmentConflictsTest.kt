package com.competra.domain.orienteering

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Инварианты привязок чипов после синхронизации (docs/specs/chip-reuse.md, «Инварианты»). */
class ChipAssignmentConflictsTest {

    private fun a(id: String, chip: Long, participant: String, issuedAt: Long, run: String? = null, releasedAt: Long? = null) =
        ChipAssignmentState(id, chip, participant, run, issuedAt, releasedAt, null)

    @Test
    fun `один чип у двоих - остаётся поздняя привязка, ранняя закрыта REASSIGNED`() {
        val changed = resolveChipAssignmentConflicts(listOf(a("1", 17, "ivan", 1_000), a("2", 17, "petr", 2_000)))
        val closed = changed.single()
        assertEquals("1", closed.id)
        assertEquals(2_000L, closed.releasedAt)
        assertEquals("REASSIGNED", closed.releaseReason)
    }

    @Test
    fun `у участника два чипа в одном заходе - ранний освобождается MANUAL`() {
        val changed = resolveChipAssignmentConflicts(
            listOf(a("1", 17, "ivan", 1_000, run = "r1"), a("2", 18, "ivan", 2_000, run = "r1"))
        )
        assertEquals(listOf("1" to "MANUAL"), changed.map { it.id to it.releaseReason })
    }

    @Test
    fun `разные заходы и закрытые привязки конфликтом не считаются`() {
        val changed = resolveChipAssignmentConflicts(
            listOf(
                a("1", 17, "ivan", 1_000, run = "r1"),
                a("2", 18, "ivan", 2_000, run = "r2"),
                a("3", 17, "petr", 500, releasedAt = 900)
            )
        )
        assertTrue(changed.isEmpty())
    }
}

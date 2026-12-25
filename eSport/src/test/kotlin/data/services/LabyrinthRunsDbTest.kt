package com.competra.data.services

import com.competra.UserService
import com.competra.data.database.entity.ChipAssignments
import com.competra.data.database.entity.CompetitionRuns
import com.competra.data.database.entity.Competitions
import com.competra.data.database.entity.Distances
import com.competra.data.database.entity.OrienteeringCompetitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.ParticipantGroups
import com.competra.data.database.entity.RunGroupDistances
import com.competra.data.database.entity.SplitTimes
import com.competra.data.requests.orienteering.ChipAssignmentRequest
import com.competra.data.requests.orienteering.CompetitionRunRequest
import com.competra.data.requests.orienteering.OrienteeringResultRequest
import com.competra.data.requests.orienteering.RunGroupDistanceRequest
import com.competra.data.requests.orienteering.SaveCompetitionRunsRequest
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Лабиринт и переиспользование чипов на H2 (PostgreSQL-режим): места внутри (группа, заход), замена
 * результата того же захода, итог по зачётным заходам, классика без заходов — как раньше, привязки чипов.
 */
class LabyrinthRunsDbTest {

    private lateinit var database: Database
    private val owner = "organizer"
    private val competitionId = UUID.randomUUID().toString()
    private var groupId = 0L
    private var distance1 = 0L
    private var distance2 = 0L
    private val runService = CompetitionRunService()
    private val resultService = OrienteeringResultService()
    private val chipService = ChipAssignmentService()

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            url = "jdbc:h2:mem:labyrinth-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(
                UserService.Users, Competitions, OrienteeringCompetitions, Distances, ParticipantGroups,
                OrienteeringParticipants, OrienteeringResults, SplitTimes, CompetitionRuns, RunGroupDistances,
                ChipAssignments
            )
            Competitions.insert {
                it[id] = competitionId
                it[title] = "Лабиринт"
                it[startDate] = 0L
                it[kindOfSport] = "ORIENTEERING"
                it[ownerId] = owner
            }
            OrienteeringCompetitions.insert {
                it[id] = competitionId
                it[direction] = "FORWARD"
                it[punchingSystem] = "SPORTIDUINO"
                it[startTimeMode] = "BY_START_STATION"
                it[discipline] = "LABYRINTH"
                it[mispunchPolicy] = "PENALTY"
                it[mispunchPenaltySeconds] = 30
                it[chipReuse] = true
            }
            distance1 = Distances.insert { it[Distances.competitionId] = this@LabyrinthRunsDbTest.competitionId; it[lengthMeters] = 200; it[climbMeters] = 0; it[controlsCount] = 10 } get Distances.id
            distance2 = Distances.insert { it[Distances.competitionId] = this@LabyrinthRunsDbTest.competitionId; it[lengthMeters] = 250; it[climbMeters] = 0; it[controlsCount] = 12 } get Distances.id
            groupId = ParticipantGroups.insert {
                it[ParticipantGroups.competitionId] = this@LabyrinthRunsDbTest.competitionId
                it[title] = "М10"
            } get ParticipantGroups.id
            listOf("a", "b", "oc").forEach { id ->
                OrienteeringParticipants.insert {
                    it[OrienteeringParticipants.id] = id
                    it[firstName] = id
                    it[lastName] = "Тестов"
                    it[groupId] = this@LabyrinthRunsDbTest.groupId
                    it[groupName] = "М10"
                    it[OrienteeringParticipants.competitionId] = this@LabyrinthRunsDbTest.competitionId
                    it[startNumber] = 0
                    it[startTime] = 0
                    it[chipNumber] = 0
                    it[isChipGiven] = false
                    it[isOutOfCompetition] = id == "oc"
                }
            }
        }
        runBlocking {
            runService.save(
                SaveCompetitionRunsRequest(
                    competitionId = competitionId,
                    runs = listOf(
                        CompetitionRunRequest("run1", 1, "Заход 1"),
                        CompetitionRunRequest("run2", 2, "Заход 2"),
                        CompetitionRunRequest("warmup", 3, "Показательный", counted = false)
                    ),
                    groupDistances = listOf(
                        RunGroupDistanceRequest("run1", groupId, distance1),
                        RunGroupDistanceRequest("run2", groupId, distance2),
                        RunGroupDistanceRequest("warmup", groupId, distance1)
                    )
                ),
                owner
            )
        }
    }

    private fun result(participant: String, run: String?, time: Long, penalty: Long = 0, id: String = "$participant-$run") =
        OrienteeringResultRequest(
            id = id, competitionId = competitionId, groupId = groupId, participantId = participant,
            startTime = 0, finishTime = time * 1000, totalTime = time, rank = null, status = "FINISHED",
            penaltyTime = penalty, splits = null, isEditable = true, isEdited = false, runId = run, chipNumber = 17
        )

    private fun rankOf(id: String): Int? = transaction(database) {
        OrienteeringResults.selectAll().where { OrienteeringResults.id eq id }.single()[OrienteeringResults.rank]
    }

    @Test
    fun `места считаются внутри захода, итог - по сумме зачётных заходов`() = runBlocking {
        resultService.upsertAll(
            listOf(
                result("a", "run1", 100, penalty = 30), result("a", "run2", 120), result("a", "warmup", 10),
                result("b", "run1", 110), result("b", "run2", 100),
                result("oc", "run1", 50), result("oc", "run2", 50)
            ),
            owner
        )
        assertEquals(1, rankOf("b-run1"))
        assertEquals(2, rankOf("a-run1"))
        assertEquals(1, rankOf("b-run2"))
        assertEquals(1, rankOf("a-warmup"))
        assertNull(rankOf("oc-run1"))

        val standings = assertNotNull(runService.getStandings(competitionId))
        val rows = standings.groups.single().rows
        assertEquals(listOf("b" to 1, "a" to 2, "oc" to null), rows.map { it.participantId to it.rank })
        assertEquals(250L, rows.single { it.participantId == "a" }.totalSeconds)
        assertEquals(listOf("run1", "run2", "warmup"), standings.groups.single().runIds)
    }

    @Test
    fun `новый результат того же захода заменяет прежний`() = runBlocking {
        resultService.upsert(result("a", "run1", 100, id = "first"), owner)
        resultService.upsert(result("a", "run1", 90, id = "second"), owner)
        val ids = transaction(database) {
            OrienteeringResults.selectAll().where { OrienteeringResults.participantId eq "a" }.map { it[OrienteeringResults.id] }
        }
        assertEquals(listOf("second"), ids)
    }

    @Test
    fun `организатор другого соревнования не удаляет чужой результат захода`() {
        val foreignId = UUID.randomUUID().toString()
        transaction(database) {
            Competitions.insert {
                it[id] = foreignId
                it[title] = "Чужое"
                it[startDate] = 0L
                it[kindOfSport] = "ORIENTEERING"
                it[ownerId] = "stranger"
            }
        }
        runBlocking {
            resultService.upsert(result("a", "run1", 100, id = "mine"), owner)
            runCatching {
                resultService.upsert(result("a", "run1", 1, id = "evil").copy(competitionId = foreignId), "stranger")
            }
        }
        val kept = transaction(database) {
            OrienteeringResults.selectAll().where { OrienteeringResults.id eq "mine" }.count()
        }
        assertEquals(1L, kept)
    }

    @Test
    fun `удалённый заход пропадает из ответа и итога`() = runBlocking {
        runService.save(
            SaveCompetitionRunsRequest(competitionId, listOf(CompetitionRunRequest("run1", 1, "Заход 1")),
                listOf(RunGroupDistanceRequest("run1", groupId, distance1))),
            owner
        )
        val runs = runService.getByCompetition(competitionId)
        assertEquals(listOf("run1"), runs.runs.map { it.id })
        assertEquals(1, runs.groupDistances.size)
    }

    @Test
    fun `без заходов итога нет, места как раньше`() = runBlocking {
        runService.save(SaveCompetitionRunsRequest(competitionId, emptyList(), emptyList()), owner)
        resultService.upsertAll(listOf(result("a", null, 100), result("b", null, 90)), owner)
        assertNull(runService.getStandings(competitionId))
        assertEquals(1, rankOf("b-null"))
        assertEquals(2, rankOf("a-null"))
    }

    @Test
    fun `чип у двоих после синхронизации - ранняя привязка закрыта, закрытие необратимо`() = runBlocking {
        fun assignment(id: String, participant: String, issuedAt: Long, releasedAt: Long? = null) = ChipAssignmentRequest(
            id = id, competitionId = competitionId, chipNumber = 17, participantId = participant, runId = "run1",
            issuedAt = issuedAt, issuedWhere = "START", releasedAt = releasedAt
        )
        chipService.upsertAll(listOf(assignment("x", "a", 1_000)), owner)
        val all = chipService.upsertAll(listOf(assignment("y", "b", 2_000)), owner)
        val x = all.single { it.id == "x" }
        assertEquals(2_000L, x.releasedAt)
        assertEquals("REASSIGNED", x.releaseReason)
        assertNull(all.single { it.id == "y" }.releasedAt)

        // Старый снимок «x активна» не открывает привязку заново.
        val again = chipService.upsertAll(listOf(assignment("x", "a", 1_000)), owner)
        assertEquals(2_000L, again.single { it.id == "x" }.releasedAt)
    }
}

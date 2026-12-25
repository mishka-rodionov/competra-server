package com.competra.data.services

import com.competra.UserService
import com.competra.data.database.entity.CompetitionRuns
import com.competra.data.database.entity.Competitions
import com.competra.data.database.entity.RunGroupDistances
import com.competra.data.database.entity.Distances
import com.competra.data.database.entity.OrienteeringCompetitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.ParticipantGroups
import com.competra.data.database.entity.SplitTimes
import com.competra.data.database.entity.diary.AzimuthLegResults
import com.competra.data.database.entity.diary.WorkoutLaps
import com.competra.data.database.entity.diary.WorkoutSourceLinks
import com.competra.data.database.entity.diary.BikeDetails
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.RunDetails
import com.competra.data.database.entity.diary.SkiDetails
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.requests.diary.PlannedSessionRequest
import com.competra.data.requests.diary.WorkoutRequest
import com.competra.data.requests.diary.WorkoutSourceLinkDto
import com.competra.data.requests.orienteering.RegisterParticipantRequest
import com.competra.tracking.TrackCodec
import com.competra.tracking.TrackPoint
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Старты в плане и тренировки-старты (training-plan-stages-3-4.md, этап 3в) на H2 в режиме PostgreSQL:
 * плановые RACE при регистрации, отмене, повторной регистрации, переносе дат и переводе при старте;
 * тренировки из результатов — без дублей, без восстановления удалённых, DNS без тренировки.
 */
class RaceDiaryDbTest {

    private lateinit var database: Database
    private val user = "athlete"
    private val zone = ZoneId.of("Asia/Irkutsk")
    private val raceDay: LocalDate = LocalDate.now(zone).plusDays(30)
    private val raceStartMs = raceDay.atTime(11, 0).atZone(zone).toInstant().toEpochMilli()
    private val competitionId = UUID.randomUUID().toString()
    private var groupId = 0L

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            url = "jdbc:h2:mem:race-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(
                UserService.Users, Competitions, OrienteeringCompetitions, Distances, ParticipantGroups,
                OrienteeringParticipants, OrienteeringResults, SplitTimes, TrainingCourses, PlannedSessions, Workouts,
                AzimuthLegResults, WorkoutLaps, WorkoutSourceLinks, RunDetails, BikeDetails, SkiDetails,
                CompetitionRuns, RunGroupDistances
            )
            insertCompetition(competitionId, raceStartMs, null)
            val distanceId = Distances.insert {
                it[Distances.competitionId] = this@RaceDiaryDbTest.competitionId
                it[lengthMeters] = 5200
                it[climbMeters] = 140
                it[controlsCount] = 12
            } get Distances.id
            groupId = ParticipantGroups.insert {
                it[ParticipantGroups.competitionId] = this@RaceDiaryDbTest.competitionId
                it[title] = "М21"
                it[ParticipantGroups.distanceId] = distanceId
            } get ParticipantGroups.id
        }
    }

    private fun insertCompetition(id: String, start: Long, end: Long?, title: String = "Иркутская весна") {
        Competitions.insert {
            it[Competitions.id] = id
            it[Competitions.title] = title
            it[startDate] = start
            it[endDate] = end
            it[kindOfSport] = "ORIENTEERING"
            it[status] = "REGISTRATION_OPEN"
            it[timeZoneId] = zone.id
        }
        OrienteeringCompetitions.insert {
            it[OrienteeringCompetitions.id] = id
            it[direction] = "FORWARD"
            it[punchingSystem] = "SPORTIDUINO"
            it[startTimeMode] = "BY_PROTOCOL"
        }
    }

    private fun addParticipant(userId: String?, name: String = "Иван", id: String = UUID.randomUUID().toString()): String {
        transaction(database) {
            OrienteeringParticipants.insert {
                it[OrienteeringParticipants.id] = id
                it[OrienteeringParticipants.userId] = userId
                it[firstName] = name
                it[lastName] = "Петров"
                it[groupId] = this@RaceDiaryDbTest.groupId
                it[groupName] = "М21"
                it[competitionId] = this@RaceDiaryDbTest.competitionId
                it[startNumber] = 1
                it[startTime] = raceStartMs
                it[chipNumber] = 1
                it[isChipGiven] = true
            }
        }
        return id
    }

    private fun setResult(participantId: String, status: String, total: Long?, rank: Int?) = transaction(database) {
        val existing = OrienteeringResults.selectAll().where { OrienteeringResults.participantId eq participantId }.singleOrNull()
        if (existing == null) {
            OrienteeringResults.insert {
                it[id] = "r-$participantId"
                it[competitionId] = this@RaceDiaryDbTest.competitionId
                it[groupId] = this@RaceDiaryDbTest.groupId
                it[OrienteeringResults.participantId] = participantId
                it[startTime] = raceStartMs
                it[totalTime] = total
                it[OrienteeringResults.rank] = rank
                it[OrienteeringResults.status] = status
                it[penaltyTime] = 0
                it[isEditable] = true
                it[isEdited] = false
                it[updatedAt] = 1
            }
        } else {
            OrienteeringResults.update({ OrienteeringResults.participantId eq participantId }) {
                it[totalTime] = total
                it[OrienteeringResults.rank] = rank
                it[OrienteeringResults.status] = status
            }
        }
    }

    private fun publish(): List<Long> = transaction(database) {
        Competitions.update({ Competitions.id eq competitionId }) { it[resultsStatus] = "OFFICIAL" }
        DiaryRaceWorkouts.enable(competitionId, 10L)
        DiaryRaceWorkouts.syncCompetition(competitionId, 10L)
    }

    private fun plans(userId: String = user) = transaction(database) {
        PlannedSessions.selectAll().where { PlannedSessions.userId eq userId }.orderBy(PlannedSessions.sourceDay).toList()
    }

    private fun raceWorkouts(userId: String = user) = transaction(database) {
        Workouts.selectAll().where { (Workouts.userId eq userId) and (Workouts.externalId.isNotNull()) }.toList()
    }

    private fun register() = runBlocking {
        OrienteeringParticipantService().register(RegisterParticipantRequest(competitionId, groupId, "Иван", "Петров"), user)
    }

    @Test
    fun `registration creates a race plan, cancel deletes it, registering again restores the same plan`() {
        register()
        val plan = plans().single()
        assertEquals(raceDay.toString(), plan[PlannedSessions.plannedDate])
        assertEquals("RACE", plan[PlannedSessions.workoutType])
        assertEquals("ORIENTEERING", plan[PlannedSessions.sportType])
        assertEquals("B", plan[PlannedSessions.racePriority])
        assertEquals("Иркутская весна", plan[PlannedSessions.title])
        assertEquals(competitionId, plan[PlannedSessions.sourceCompetitionId])

        runBlocking { OrienteeringParticipantService().cancelRegistration(competitionId, user) }
        assertTrue(plans().single()[PlannedSessions.isDeleted])

        register()
        val restored = plans().single()
        assertEquals(plan[PlannedSessions.id], restored[PlannedSessions.id])
        assertFalse(restored[PlannedSessions.isDeleted])
    }

    @Test
    fun `multi-day competition gets a plan per day, date change moves them, shortening removes extra days`() {
        transaction(database) {
            Competitions.update({ Competitions.id eq competitionId }) { it[endDate] = raceStartMs + 2 * 86_400_000L }
        }
        register()
        assertEquals(listOf(0, 1, 2), plans().map { it[PlannedSessions.sourceDay] })
        assertEquals("Иркутская весна · день 2", plans()[1][PlannedSessions.title])

        transaction(database) {
            Competitions.update({ Competitions.id eq competitionId }) {
                it[startDate] = raceStartMs + 7 * 86_400_000L
                it[endDate] = raceStartMs + 8 * 86_400_000L
            }
            RacePlans.syncCompetition(competitionId, 20L)
        }
        val moved = plans()
        assertEquals(raceDay.plusDays(7).toString(), moved[0][PlannedSessions.plannedDate])
        assertEquals(raceDay.plusDays(8).toString(), moved[1][PlannedSessions.plannedDate])
        assertTrue(moved[2][PlannedSessions.isDeleted])
    }

    @Test
    fun `startup conversion is idempotent, skips past competitions and keeps plans the athlete deleted`() {
        addParticipant(user)
        val pastId = UUID.randomUUID().toString()
        transaction(database) {
            insertCompetition(pastId, raceStartMs - 60 * 86_400_000L, null, title = "Прошлый старт")
            OrienteeringParticipants.insert {
                it[id] = "past"
                it[userId] = user
                it[firstName] = "Иван"
                it[lastName] = "Петров"
                it[groupId] = this@RaceDiaryDbTest.groupId
                it[groupName] = "М21"
                it[competitionId] = pastId
                it[startNumber] = 1
                it[startTime] = 0
                it[chipNumber] = 1
                it[isChipGiven] = true
            }
        }
        assertEquals(1, transaction(database) { RacePlans.migrateExisting(now = 1L) })
        assertEquals(0, transaction(database) { RacePlans.migrateExisting(now = 2L) })
        runBlocking { PlannedSessionService().markDeleted(plans().single()[PlannedSessions.id], user) }
        assertEquals(0, transaction(database) { RacePlans.migrateExisting(now = 3L) })
        assertTrue(plans().single()[PlannedSessions.isDeleted])
    }

    @Test
    fun `athlete edits priority, but date and sport of a competition plan stay`() = runBlocking {
        register()
        val plan = plans().single()
        val saved = PlannedSessionService().upsertAll(
            user,
            listOf(
                PlannedSessionRequest(
                    plannedSessionId = plan[PlannedSessions.id], plannedDate = "2030-01-01", sportType = "RUNNING",
                    workoutType = "EASY", racePriority = "A", description = "Подводка"
                )
            )
        ).single()
        assertEquals(raceDay.toString(), saved.plannedDate)
        assertEquals("ORIENTEERING", saved.sportType)
        assertEquals("RACE", saved.workoutType)
        assertEquals("A", saved.racePriority)
        assertEquals("Подводка", saved.description)
    }

    @Test
    fun `publication creates a linked race workout, corrections update it without duplicates or touching RPE`() {
        register()
        val participantId = transaction(database) {
            OrienteeringParticipants.selectAll().where { OrienteeringParticipants.userId eq user }.single()[OrienteeringParticipants.id]
        }
        val winner = addParticipant(null, name = "Пётр")
        setResult(winner, "FINISHED", 2315, 1)
        setResult(participantId, "FINISHED", 2535, 2)

        val needTrack = publish()
        val workout = raceWorkouts().single()
        assertEquals(listOf(workout[Workouts.id]), needTrack)
        assertEquals("COMPETITION", workout[Workouts.workoutSource])
        assertEquals(participantId, workout[Workouts.externalId])
        assertEquals("RACE", workout[Workouts.workoutType])
        assertEquals("ORIENTEERING", workout[Workouts.sportType])
        assertEquals(2535, workout[Workouts.durationSeconds])
        assertEquals(5200, workout[Workouts.distanceMeters])
        assertEquals(140, workout[Workouts.elevationGainMeters])
        assertEquals(raceStartMs, workout[Workouts.startedAt])
        assertEquals("2 место из 2 · 42:15 · +3:40 · М21", workout[Workouts.notes])
        assertEquals(plans().single()[PlannedSessions.id], workout[Workouts.plannedSessionId])

        // Спортсмен поставил RPE и дописал заметку; организатор исправил результат.
        runBlocking {
            DiaryWorkoutService().upsertAll(
                user,
                listOf(
                    WorkoutRequest(
                        workoutId = workout[Workouts.id], sportType = "ORIENTEERING", status = "COMPLETED", scheduledDate = null,
                        startedAt = raceStartMs, durationSeconds = 2535, distanceMeters = 5200, elevationGainMeters = 140,
                        notes = "Ошибка на 5 КП", rpe = 8, workoutType = "RACE", source = "APP",
                        plannedSessionId = workout[Workouts.plannedSessionId]
                    )
                )
            )
        }
        assertEquals("2 место из 2 · 42:15 · +3:40 · М21\nОшибка на 5 КП", raceWorkouts().single()[Workouts.notes])
        assertEquals("COMPETITION", raceWorkouts().single()[Workouts.workoutSource])

        setResult(participantId, "FINISHED", 2300, 1)
        setResult(winner, "FINISHED", 2315, 2)
        transaction(database) { DiaryRaceWorkouts.syncGroups(competitionId, listOf(groupId), 30L) }
        publish()

        val updated = raceWorkouts().single()
        assertEquals(2300, updated[Workouts.durationSeconds])
        assertEquals(8, updated[Workouts.rpe])
        assertEquals("1 место из 2 · 38:20 · М21\nОшибка на 5 КП", updated[Workouts.notes])
    }

    @Test
    fun `a phone workout overlapping the race gets the result instead of a new workout`() {
        val participantId = addParticipant(user)
        val phoneTrack = TrackCodec.encode(raceStartMs, listOf(TrackPoint(raceStartMs, 52.3, 104.3)))
        val phoneId = transaction(database) {
            Workouts.insert {
                it[userId] = user
                it[sportType] = "ORIENTEERING"
                it[status] = "COMPLETED"
                it[startedAt] = raceStartMs - 10 * 60_000L
                it[durationSeconds] = 3000
                it[notes] = "Записал телефоном"
                it[track] = phoneTrack
                it[workoutSource] = "APP"
            } get Workouts.id
        }
        setResult(participantId, "FINISHED", 2535, 1)

        assertTrue(publish().isEmpty(), "свой трек есть — онлайн-трек не нужен")
        val workout = raceWorkouts().single()
        assertEquals(phoneId, workout[Workouts.id])
        assertEquals("COMPETITION", workout[Workouts.workoutSource])
        assertEquals(3000, workout[Workouts.durationSeconds])
        assertEquals(phoneTrack, workout[Workouts.track])
        assertEquals("1 место из 1 · 42:15 · М21\nЗаписал телефоном", workout[Workouts.notes])
        assertEquals(1, transaction(database) { Workouts.selectAll().count() })
    }

    @Test
    fun `a watch workout from Health Connect becomes the race workout and keeps its link`() {
        val participantId = addParticipant(user)
        val service = DiaryWorkoutService()
        val watchTrack = TrackCodec.encode(raceStartMs, listOf(TrackPoint(raceStartMs, 52.3, 104.3)))
        fun watchRequest(id: Long?) = WorkoutRequest(
            workoutId = id, sportType = "ORIENTEERING", status = "COMPLETED", scheduledDate = null,
            startedAt = raceStartMs - 5 * 60_000L, durationSeconds = 2900, distanceMeters = 6100, elevationGainMeters = null,
            notes = null, trackEncoded = watchTrack, source = "HEALTH_CONNECT", sourceApp = "Polar Flow",
            sourceLinks = listOf(WorkoutSourceLinkDto("HEALTH_CONNECT", "hc-1"))
        )
        val watch = runBlocking { service.upsertAll(user, listOf(watchRequest(null))).single() }
        setResult(participantId, "FINISHED", 2535, 1)

        assertTrue(publish().isEmpty(), "трек с часов есть — онлайн-трек не нужен")
        val race = runBlocking { service.getByUser(user).single() }
        assertEquals(watch.id, race.id)
        assertEquals("COMPETITION", race.source)
        assertEquals(participantId, race.externalId)
        assertEquals("Polar Flow", race.sourceApp)
        assertEquals(
            listOf("COMPETITION" to participantId, "HEALTH_CONNECT" to "hc-1"),
            race.sourceLinks.map { it.source to it.externalId }
        )

        // Телефон прислал ту же запись Health Connect ещё раз без id (переустановка) — та же тренировка, старт остаётся.
        val again = runBlocking { service.upsertAll(user, listOf(watchRequest(null))).single() }
        assertEquals(watch.id, again.id)
        assertEquals("COMPETITION", again.source)
        assertEquals(1, runBlocking { service.getByUser(user).size })
        // Повторная публикация находит старт по связи, а не создаёт новый.
        publish()
        assertEquals(1, runBlocking { service.getByUser(user).size })
    }

    @Test
    fun `deleted race workout is not restored, DNS and unpublished competitions get none`() {
        val participantId = addParticipant(user)
        val dns = addParticipant("other")
        setResult(participantId, "FINISHED", 2535, 1)
        setResult(dns, "DNS", null, null)

        // До публикации и без метки фичи — ничего.
        assertTrue(transaction(database) { DiaryRaceWorkouts.syncGroups(competitionId, listOf(groupId), 1L) }.isEmpty())
        publish()
        assertTrue(raceWorkouts("other").isEmpty())
        val workout = raceWorkouts().single()

        runBlocking { DiaryWorkoutService().deleteById(workout[Workouts.id], user) }
        publish()
        val tombstone = raceWorkouts().single()
        assertTrue(tombstone[Workouts.isDeleted])
    }

    @Test
    fun `competition published before the feature gets no race workouts`() {
        val participantId = addParticipant(user)
        setResult(participantId, "FINISHED", 2535, 1)
        transaction(database) {
            Competitions.update({ Competitions.id eq competitionId }) { it[resultsStatus] = "OFFICIAL" }
            DiaryRaceWorkouts.syncCompetition(competitionId, 1L)
        }
        assertTrue(raceWorkouts().isEmpty())
    }

    @Test
    fun `race results are only the user's own and only published`() = runBlocking {
        val mine = addParticipant(user)
        val other = addParticipant("other")
        setResult(mine, "FINISHED", 2535, 1)
        setResult(other, "FINISHED", 2600, 2)
        assertTrue(RaceResultService().getByUser(user, null, null).isEmpty())
        publish()
        val results = RaceResultService().getByUser(user, raceDay.toString(), raceDay.toString())
        val result = results.single()
        assertEquals(mine, result.participantId)
        assertEquals(1, result.rank)
        assertEquals(2, result.rankedCount)
        assertEquals("1 место из 2 · 42:15 · М21", result.resultLine)
        assertTrue(RaceResultService().getByUser(user, raceDay.plusDays(1).toString(), null).isEmpty())
    }

    @Test
    fun `online track sessions are merged from the race start`() = runBlocking {
        val participantId = addParticipant(user)
        setResult(participantId, "FINISHED", 2535, 1)
        val workoutId = publish().single()
        val first = TrackCodec.encode(raceStartMs, listOf(TrackPoint(raceStartMs + 1000, 52.3, 104.3)))
        val second = TrackCodec.encode(raceStartMs + 600_000, listOf(TrackPoint(raceStartMs + 601_000, 52.31, 104.31)))
        val attacher = RaceTrackAttacher(
            source = {
                listOf(
                    RaceTrackSession(participantId, raceStartMs + 600_000, second),
                    RaceTrackSession(participantId, raceStartMs, first),
                    RaceTrackSession("someone-else", raceStartMs, first)
                )
            }
        )
        assertEquals(1, attacher.attach(listOf(workoutId)))
        val track = transaction(database) { Workouts.selectAll().where { Workouts.id eq workoutId }.single()[Workouts.track] }
        assertNotNull(track)
        assertEquals(listOf(raceStartMs + 1000, raceStartMs + 601_000), TrackCodec.decode(raceStartMs, track).map { it.t })
        assertEquals(0, attacher.attach(listOf(workoutId)), "трек уже есть — не перезаписываем")
        assertNull(RaceTrackAttacher.mergedTrack(emptyList(), raceStartMs))
    }
}

package com.competra.data.services

import com.competra.data.database.entity.CompetitionNotificationType
import com.competra.data.database.entity.Competitions
import com.competra.data.database.entity.Distances
import com.competra.data.database.entity.OrienteeringCompetitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.ParticipantGroups
import com.competra.data.database.entity.SplitTimes
import com.competra.data.database.entity.clubs.ClubMembers
import com.competra.data.exception.ConflictException
import com.competra.data.exception.ForbiddenException
import com.competra.data.exception.UnprocessableEntityException
import com.competra.data.requests.orienteering.OrienteeringCompetitionRequest
import com.competra.data.response.base.PagedResponse
import com.competra.data.response.orienteering.CompetitionDetailResponse
import com.competra.data.response.orienteering.CompetitionResponse
import com.competra.data.response.orienteering.CoordinatesResponse
import com.competra.data.response.orienteering.OrienteeringCompetitionResponse
import com.competra.data.response.orienteering.ParticipantGroupDetailResponse
import com.competra.UserService
import com.competra.domain.orienteering.ByChoiceMode
import com.competra.domain.orienteering.CompetitionDiscipline
import com.competra.domain.orienteering.MispunchPolicy
import com.competra.domain.orienteering.RunsAggregation
import com.competra.domain.orienteering.DrawMode
import com.competra.domain.orienteering.OvertimePolicy
import com.competra.domain.orienteering.OvertimePolicies
import com.competra.domain.orienteering.effectiveCourseFormat
import com.competra.domain.orienteering.ranksByScore
import org.jetbrains.exposed.v1.core.Case
import org.jetbrains.exposed.v1.core.ExpressionWithColumnType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.core.stringLiteral
import com.competra.data.database.ioTransaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.notInList

/**
 * `true`, если переход resultsStatus означает первую публикацию результатов
 * (заслуживает push-уведомления участникам). Чистая функция — покрыта unit-тестом.
 */
internal fun shouldNotifyResultsPublished(oldStatus: String?, newStatus: String): Boolean =
    oldStatus == "NOT_PUBLISHED" && newStatus in PUBLISHED_RESULTS_STATUSES

private val PUBLISHED_RESULTS_STATUSES = listOf("PRELIMINARY", "OFFICIAL")

/**
 * `true`, если переход resultsStatus публикует результаты (в т.ч. PRELIMINARY → OFFICIAL) — перед ним
 * проверяем, что у групп с прочитанными чипами назначена дистанция. Чистая функция — покрыта unit-тестом.
 */
internal fun isResultsPublication(oldStatus: String?, newStatus: String): Boolean =
    newStatus in PUBLISHED_RESULTS_STATUSES && oldStatus != newStatus

/**
 * Порядок групп на экране результатов: мужские → женские → остальные (смешанные/не определено).
 * Пол берётся из явного флага группы ("M"/"F"); если он не задан — из первой буквы названия
 * (стандартная нотация категорий в ориентировании: "М21", "Ж35"). Чистая функция — покрыта unit-тестом.
 */
internal fun participantGroupSortPriority(title: String, gender: String?): Int {
    val normalizedGender = gender ?: when {
        title.startsWith("М", ignoreCase = true) -> "M"
        title.startsWith("Ж", ignoreCase = true) -> "F"
        else -> null
    }
    return when (normalizedGender) {
        "M" -> 0
        "F" -> 1
        else -> 2
    }
}

/**
 * Возраст, извлечённый из первого числа в названии группы (например "М21" → 21, "M60+" → 60).
 * Вторичный ключ сортировки внутри одного гендерного блока (см. [participantGroupSortPriority]).
 * Если числа в названии нет — null; такие группы остаются в исходном относительном порядке
 * в конце своего блока (после пронумерованных). Чистая функция — покрыта unit-тестом.
 */
internal fun extractAgeFromTitle(title: String): Int? = Regex("\\d+").find(title)?.value?.toIntOrNull()

class OrienteeringCompetitionService(
    private val fcmService: FcmService,
    private val notificationLogService: CompetitionNotificationLogService,
    private val raceTrackAttacher: RaceTrackAttacher? = null,
) {

    private companion object {
        /** Статусы, которые НЕ должны переопределяться автоматическим пересчётом. */
        val MANUAL_STATUSES = listOf("IN_PROGRESS", "FINISHED", "DRAFT", "ARCHIVED")

        /** Терминальные статусы, которые [computeEffectiveStatus] возвращает как есть, без пересчёта по датам. */
        val TERMINAL_STATUSES = listOf("IN_PROGRESS", "FINISHED")
    }

    /** Маппинг строки ядра в [CompetitionResponse]. startTime берётся из расширения (если есть). */
    private fun compToResponse(comp: ResultRow, startTime: Long?): CompetitionResponse = CompetitionResponse(
        id = comp[Competitions.id],
        legacyId = comp[Competitions.legacyId],
        title = comp[Competitions.title],
        startDate = comp[Competitions.startDate],
        endDate = comp[Competitions.endDate],
        kindOfSport = comp[Competitions.kindOfSport],
        description = comp[Competitions.description],
        address = comp[Competitions.address],
        mainOrganizerId = comp[Competitions.mainOrganizerId],
        coordinates = if (comp[Competitions.latitude] != null && comp[Competitions.longitude] != null)
            CoordinatesResponse(comp[Competitions.latitude]!!, comp[Competitions.longitude]!!)
        else null,
        status = computeEffectiveStatus(
            storedStatus = comp[Competitions.status],
            registrationStart = comp[Competitions.registrationStart],
            registrationEnd = comp[Competitions.registrationEnd],
            startTime = startTime
        ),
        registrationStart = comp[Competitions.registrationStart],
        registrationEnd = comp[Competitions.registrationEnd],
        maxParticipants = comp[Competitions.maxParticipants],
        feeAmount = comp[Competitions.feeAmount],
        feeCurrency = comp[Competitions.feeCurrency],
        imageUrl = comp[Competitions.imageUrl],
        coverCropX = comp[Competitions.coverCropX],
        coverCropY = comp[Competitions.coverCropY],
        coverCropWidth = comp[Competitions.coverCropWidth],
        coverCropHeight = comp[Competitions.coverCropHeight],
        regulationUrl = comp[Competitions.regulationUrl],
        mapUrl = comp[Competitions.mapUrl],
        resultsUrl = comp[Competitions.resultsUrl],
        contactPhone = comp[Competitions.contactPhone],
        contactEmail = comp[Competitions.contactEmail],
        website = comp[Competitions.website],
        resultsStatus = comp[Competitions.resultsStatus],
        timeZoneId = comp[Competitions.timeZoneId],
        isTest = comp[Competitions.isTest],
        updatedAt = comp[Competitions.updatedAt],
        organizingClubId = comp[Competitions.organizingClubId],
        organizerName = comp[Competitions.organizerName]
    )

    /** Маппинг пары (ядро, расширение) в [OrienteeringCompetitionResponse]. */
    private fun buildOrienteeringResponse(
        comp: ResultRow,
        orient: ResultRow
    ): OrienteeringCompetitionResponse = OrienteeringCompetitionResponse(
        competitionId = comp[Competitions.id],
        competition = compToResponse(comp, orient[OrienteeringCompetitions.startTime]),
        direction = orient[OrienteeringCompetitions.direction],
        punchingSystem = orient[OrienteeringCompetitions.punchingSystem],
        startTimeMode = orient[OrienteeringCompetitions.startTimeMode],
        countdownTimer = orient[OrienteeringCompetitions.countdownTimer],
        startTime = orient[OrienteeringCompetitions.startTime],
        startIntervalSeconds = orient[OrienteeringCompetitions.startIntervalSeconds],
        controlTimeMinutes = orient[OrienteeringCompetitions.controlTimeMinutes],
        overtimePolicy = orient[OrienteeringCompetitions.overtimePolicy],
        timeOvertimePolicy = storedOvertimePolicies(orient).time.name,
        scoreOvertimePolicy = storedOvertimePolicies(orient).score.name,
        byChoiceMode = orient[OrienteeringCompetitions.byChoiceMode],
        teamScoring = TeamScoringJson.toResponse(orient[OrienteeringCompetitions.teamScoring]),
        isFinishRegistration = orient[OrienteeringCompetitions.isFinishRegistration],
        drawMode = orient[OrienteeringCompetitions.drawMode],
        drawCorridors = orient[OrienteeringCompetitions.drawCorridors],
        drawGap = orient[OrienteeringCompetitions.drawGap],
        discipline = orient[OrienteeringCompetitions.discipline],
        runsAggregation = orient[OrienteeringCompetitions.runsAggregation],
        mispunchPolicy = orient[OrienteeringCompetitions.mispunchPolicy],
        mispunchPenaltySeconds = orient[OrienteeringCompetitions.mispunchPenaltySeconds],
        chipReuse = orient[OrienteeringCompetitions.chipReuse],
        updatedAt = orient[OrienteeringCompetitions.updatedAt]
    )

    /** Политики КВ соревнования по виду дистанции — с разбором соревнований, созданных до их появления. */
    private fun storedOvertimePolicies(orient: ResultRow): OvertimePolicies = OvertimePolicies.resolve(
        legacy = orient[OrienteeringCompetitions.overtimePolicy],
        time = orient[OrienteeringCompetitions.timeOvertimePolicy],
        score = orient[OrienteeringCompetitions.scoreOvertimePolicy],
        competitionRanksByScore = ranksByScore(
            orient[OrienteeringCompetitions.direction],
            orient[OrienteeringCompetitions.byChoiceMode]
        )
    )

    /**
     * Точечно обновляет [Competitions.status] для соревнований, у которых наступило
     * новое временное состояние. Не трогает ручные/терминальные статусы
     * (`IN_PROGRESS`, `FINISHED`, `DRAFT`, `ARCHIVED`).
     *
     * Используется фоновым шедулером раз в 5 минут.
     *
     * @return суммарное число обновлённых строк за этот тик.
     */
    suspend fun recalculateAllStatuses(): Int = dbQuery {
        val now = System.currentTimeMillis()
        var total = 0

        // 1) → IN_PROGRESS: наступил OrienteeringCompetitions.startTime.
        // Связь 1:1 по общему UUID: Competitions.id == OrienteeringCompetitions.id.
        val toInProgressIds: List<String> = Competitions
            .join(
                otherTable = OrienteeringCompetitions,
                joinType = JoinType.INNER,
                onColumn = Competitions.id,
                otherColumn = OrienteeringCompetitions.id
            )
            .selectAll()
            .where {
                (Competitions.status notInList MANUAL_STATUSES) and
                OrienteeringCompetitions.startTime.isNotNull() and
                (OrienteeringCompetitions.startTime lessEq now)
            }
            .map { it[Competitions.id] }
        if (toInProgressIds.isNotEmpty()) {
            total += Competitions.update({ Competitions.id inList toInProgressIds }) {
                it[status] = "IN_PROGRESS"
                it[updatedAt] = now
            }
        }

        // 2) → REGISTRATION_CLOSED: окно регистрации закрылось
        total += Competitions.update({
            (Competitions.status inList listOf("CREATED", "REGISTRATION_OPEN")) and
                Competitions.registrationEnd.isNotNull() and
                (Competitions.registrationEnd lessEq now)
        }) {
            it[status] = "REGISTRATION_CLOSED"
            it[updatedAt] = now
        }

        // 3) → REGISTRATION_OPEN: окно регистрации открыто, ещё не закрыто
        total += Competitions.update({
            (Competitions.status eq "CREATED") and
                (Competitions.registrationStart.isNull() or (Competitions.registrationStart lessEq now)) and
                (Competitions.registrationEnd.isNull() or (Competitions.registrationEnd greater now))
        }) {
            it[status] = "REGISTRATION_OPEN"
            it[updatedAt] = now
        }

        total
    }

    suspend fun upsert(req: OrienteeringCompetitionRequest, userId: String): OrienteeringCompetitionResponse {
        val (response, resultsJustPublished, raceWorkouts) = upsertInTransaction(req, userId)
        raceTrackAttacher?.attachLater(raceWorkouts)
        if (resultsJustPublished) {
            notifyResultsPublished(req.competitionId, req.competition.title)
        }
        return response
    }

    /** Уведомляет зарегистрированных участников о публикации результатов. Сеть — вне DB-транзакции upsert(). */
    private suspend fun notifyResultsPublished(competitionId: String, competitionTitle: String) {
        if (notificationLogService.hasSent(competitionId, CompetitionNotificationType.RESULTS_PUBLISHED)) return
        val userIds = ioTransaction {
            OrienteeringParticipants.selectAll()
                .where { OrienteeringParticipants.competitionId eq competitionId }
                .mapNotNull { it[OrienteeringParticipants.userId] }
                .distinct()
        }
        userIds.forEach { userId ->
            fcmService.sendToUser(
                userId = userId,
                title = "Результаты опубликованы",
                body = "Результаты соревнования «$competitionTitle» опубликованы",
                data = mapOf("competition_id" to competitionId, "kind" to "results_published"),
                includeNotificationBlock = false,
            )
        }
        notificationLogService.markSent(competitionId, CompetitionNotificationType.RESULTS_PUBLISHED)
    }

    /**
     * Группы без дистанции (не назначена или удалена), у которых уже есть результаты с отметками чипа:
     * такие результаты посчитаны по пустому списку КП и публиковать их нельзя. Группы без отметок
     * (импорт прошедших результатов, ручной ввод времени) дистанция не нужна — их не трогаем.
     */
    private fun groupsWithPunchesWithoutDistance(competitionId: String): List<String> {
        val distanceIds = Distances.select(Distances.id)
            .where { Distances.competitionId eq competitionId }
            .map { it[Distances.id] }
            .toSet()
        val groupsWithRunDistances = RunTotals.groupsWithRunDistances(competitionId, distanceIds)
        return ParticipantGroups.selectAll()
            .where { ParticipantGroups.competitionId eq competitionId }
            .filter { row -> row[ParticipantGroups.distanceId].let { it == null || it !in distanceIds } }
            // У соревнования с заходами дистанция группы — в сетке «группа × заход».
            .filter { row -> row[ParticipantGroups.id] !in groupsWithRunDistances }
            .filter { row ->
                val resultIds = OrienteeringResults.select(OrienteeringResults.id)
                    .where { OrienteeringResults.groupId eq row[ParticipantGroups.id] }
                    .map { it[OrienteeringResults.id] }
                resultIds.isNotEmpty() && !SplitTimes.select(SplitTimes.id)
                    .where { SplitTimes.resultId inList resultIds }
                    .limit(1)
                    .empty()
            }
            .map { it[ParticipantGroups.title] }
    }

    /**
     * @return построенный [OrienteeringCompetitionResponse], флаг «resultsStatus только что перешёл в опубликованный»
     *   и id тренировок-стартов дневника без трека (им [RaceTrackAttacher] подтянет онлайн-трек).
     */
    private suspend fun upsertInTransaction(
        req: OrienteeringCompetitionRequest,
        userId: String
    ): Triple<OrienteeringCompetitionResponse, Boolean, List<Long>> = dbQuery {
        val now = System.currentTimeMillis()
        val competitionId = req.competitionId

        // Server-wins: если клиент знает запись старее серверной — бросаем 409 с текущими данными сервера.
        // Сравниваем с OrienteeringCompetitions.updatedAt (расширение), а НЕ с Competitions.updatedAt:
        // CompetitionStatusScheduler автоматически обновляет comp.updatedAt при смене статуса, не трогая
        // orient.updatedAt. Иначе любое плановое обновление статуса порождало бы ложные 409.
        val existingOrient = OrienteeringCompetitions.selectAll()
            .where { OrienteeringCompetitions.id eq competitionId }
            .singleOrNull()
        val serverTs = existingOrient?.get(OrienteeringCompetitions.updatedAt) ?: 0L
        if (existingOrient != null && req.serverUpdatedAt != null && req.serverUpdatedAt > 0L &&
            req.serverUpdatedAt < serverTs
        ) {
            val existingComp = Competitions.selectAll()
                .where { Competitions.id eq competitionId }
                .single()
            throw ConflictException(buildOrienteeringResponse(existingComp, existingOrient), req.serverUpdatedAt, serverTs)
        }

        val existingComp = Competitions.selectAll()
            .where { Competitions.id eq competitionId }
            .singleOrNull()

        if (existingComp != null) {
            requireCompetitionEditAccess(competitionId, userId)
        }

        val resultsJustPublished = shouldNotifyResultsPublished(
            oldStatus = existingComp?.get(Competitions.resultsStatus),
            newStatus = req.competition.resultsStatus,
        )

        if (isResultsPublication(existingComp?.get(Competitions.resultsStatus), req.competition.resultsStatus)) {
            val groupsWithoutDistance = groupsWithPunchesWithoutDistance(competitionId)
            if (groupsWithoutDistance.isNotEmpty()) {
                throw UnprocessableEntityException(
                    "Нельзя опубликовать результаты: у групп ${groupsWithoutDistance.joinToString()} не назначена дистанция"
                )
            }
        }

        // Задать/сменить клуба-организатора может только FOUNDER/ADMIN этого клуба.
        val newClubId = req.competition.organizingClubId
        if (newClubId != null && newClubId != existingComp?.get(Competitions.organizingClubId)) {
            requireClubAdmin(newClubId, userId)
        }

        if (existingComp != null) {
            Competitions.update({ Competitions.id eq competitionId }) {
                it[title] = req.competition.title
                it[startDate] = req.competition.startDate
                it[endDate] = req.competition.endDate
                it[kindOfSport] = req.competition.kindOfSport
                it[description] = req.competition.description
                it[address] = req.competition.address
                it[mainOrganizerId] = req.competition.mainOrganizerId
                it[organizerName] = req.competition.organizerName
                it[latitude] = req.competition.coordinates?.latitude
                it[longitude] = req.competition.coordinates?.longitude
                it[status] = req.competition.status
                it[registrationStart] = req.competition.registrationStart
                it[registrationEnd] = req.competition.registrationEnd
                it[maxParticipants] = req.competition.maxParticipants
                it[feeAmount] = req.competition.feeAmount
                it[feeCurrency] = req.competition.feeCurrency
                it[imageUrl] = req.competition.imageUrl
                it[coverCropX] = req.competition.coverCropX
                it[coverCropY] = req.competition.coverCropY
                it[coverCropWidth] = req.competition.coverCropWidth
                it[coverCropHeight] = req.competition.coverCropHeight
                it[regulationUrl] = req.competition.regulationUrl
                it[mapUrl] = req.competition.mapUrl
                it[resultsUrl] = req.competition.resultsUrl
                it[contactPhone] = req.competition.contactPhone
                it[contactEmail] = req.competition.contactEmail
                it[website] = req.competition.website
                it[resultsStatus] = req.competition.resultsStatus
                it[timeZoneId] = req.competition.timeZoneId
                it[organizingClubId] = req.competition.organizingClubId
                it[updatedAt] = now
            }
        } else {
            Competitions.insert {
                it[id] = competitionId
                it[ownerId] = userId
                it[title] = req.competition.title
                it[startDate] = req.competition.startDate
                it[endDate] = req.competition.endDate
                it[kindOfSport] = req.competition.kindOfSport
                it[description] = req.competition.description
                it[address] = req.competition.address
                it[mainOrganizerId] = req.competition.mainOrganizerId
                it[organizerName] = req.competition.organizerName
                it[latitude] = req.competition.coordinates?.latitude
                it[longitude] = req.competition.coordinates?.longitude
                it[isTest] = req.competition.isTest
                // "FINISHED" пропускаем как есть — единственный статус, который клиент может задать
                // напрямую при создании (мастер "Добавить прошедшее соревнование"); остальные значения
                // здесь недостоверны (реальный статус вычисляется по датам регистрации), поэтому
                // игнорируются в пользу вычисленного умолчания.
                it[status] = if (req.competition.status == "FINISHED") "FINISHED"
                    else if (req.competition.registrationStart == null) "REGISTRATION_OPEN" else "CREATED"
                it[registrationStart] = req.competition.registrationStart
                it[registrationEnd] = req.competition.registrationEnd
                it[maxParticipants] = req.competition.maxParticipants
                it[feeAmount] = req.competition.feeAmount
                it[feeCurrency] = req.competition.feeCurrency
                it[imageUrl] = req.competition.imageUrl
                it[coverCropX] = req.competition.coverCropX
                it[coverCropY] = req.competition.coverCropY
                it[coverCropWidth] = req.competition.coverCropWidth
                it[coverCropHeight] = req.competition.coverCropHeight
                it[regulationUrl] = req.competition.regulationUrl
                it[mapUrl] = req.competition.mapUrl
                it[resultsUrl] = req.competition.resultsUrl
                it[contactPhone] = req.competition.contactPhone
                it[contactEmail] = req.competition.contactEmail
                it[website] = req.competition.website
                it[resultsStatus] = req.competition.resultsStatus
                it[timeZoneId] = req.competition.timeZoneId
                it[organizingClubId] = req.competition.organizingClubId
                it[updatedAt] = now
            }
        }

        // Режим «по выбору» старые клиенты не присылают (null) — сохраняем уже выбранный.
        val newByChoiceMode = req.byChoiceMode?.let { ByChoiceMode.fromString(it).name }
            ?: existingOrient?.get(OrienteeringCompetitions.byChoiceMode)
            ?: ByChoiceMode.DEFAULT.name

        // Командный зачёт старые клиенты не присылают (null) — сохраняем текущий.
        val newTeamScoring = TeamScoringJson.fromRequest(
            req.teamScoring,
            existingOrient?.get(OrienteeringCompetitions.teamScoring)
        )

        // «Регистрацию на финише» старые клиенты не присылают (null) — сохраняем текущую.
        val newIsFinishRegistration = req.isFinishRegistration
            ?: existingOrient?.get(OrienteeringCompetitions.isFinishRegistration)
            ?: false

        // Режим жеребьёвки присылает только клиент, который её провёл; null — сохраняем текущий.
        val requestedDrawMode = DrawMode.fromStringOrNull(req.drawMode)
        val newDrawMode = requestedDrawMode?.name ?: existingOrient?.get(OrienteeringCompetitions.drawMode)
        val newDrawCorridors = if (requestedDrawMode != null) req.drawCorridors
            else existingOrient?.get(OrienteeringCompetitions.drawCorridors)
        val newDrawGap = if (requestedDrawMode != null) req.drawGap
            else existingOrient?.get(OrienteeringCompetitions.drawGap)

        // Лабиринт и переиспользование чипов: null — клиент поле не знает (веб до фичи), сохраняем текущее.
        val newDiscipline = CompetitionDiscipline.fromStringOrNull(req.discipline)?.name
            ?: existingOrient?.get(OrienteeringCompetitions.discipline)
            ?: CompetitionDiscipline.DEFAULT.name
        val newRunsAggregation = RunsAggregation.fromStringOrNull(req.runsAggregation)?.name
            ?: existingOrient?.get(OrienteeringCompetitions.runsAggregation)
            ?: RunsAggregation.DEFAULT.name
        val requestedMispunchPolicy = MispunchPolicy.fromStringOrNull(req.mispunchPolicy)
        val newMispunchPolicy = requestedMispunchPolicy?.name
            ?: existingOrient?.get(OrienteeringCompetitions.mispunchPolicy)
            ?: MispunchPolicy.DEFAULT.name
        val newMispunchPenaltySeconds = if (requestedMispunchPolicy != null) {
            req.mispunchPenaltySeconds?.takeIf { it > 0 }
        } else {
            existingOrient?.get(OrienteeringCompetitions.mispunchPenaltySeconds)
        }
        val newChipReuse = req.chipReuse
            ?: existingOrient?.get(OrienteeringCompetitions.chipReuse)
            ?: false

        // Политики КВ по виду дистанции (по времени / по баллам). Клиент, не знающий о формате на
        // дистанции, присылает только legacy overtimePolicy — она относится к виду формата по
        // умолчанию, политика другого вида сохраняется. Ничего не прислано — сохраняем выбранные,
        // для нового соревнования умолчания: справочное КВ по времени, штраф очками по баллам.
        val newRanksByScore = ranksByScore(req.direction, newByChoiceMode)
        val existingPolicies = existingOrient?.let(::storedOvertimePolicies)
        val requestedLegacyPolicy = req.overtimePolicy?.let { OvertimePolicy.fromString(it) }
        val newPolicies = OvertimePolicies.resolve(
            legacy = null,
            time = (req.timeOvertimePolicy?.let { OvertimePolicy.fromString(it) }
                ?: requestedLegacyPolicy.takeIf { !newRanksByScore }
                ?: existingPolicies?.time)?.name,
            score = (req.scoreOvertimePolicy?.let { OvertimePolicy.fromString(it) }
                ?: requestedLegacyPolicy.takeIf { newRanksByScore }
                ?: existingPolicies?.score)?.name,
            competitionRanksByScore = newRanksByScore
        )
        val newOvertimePolicy = newPolicies.legacy(newRanksByScore).name

        // Время старта нужно клиенту, чтобы секундомер старта пережил переустановку приложения.
        // Старые клиенты и веб его не присылают — у идущего/завершённого соревнования сохраняем
        // текущее; у нестартовавшего null означает сброс (отмена предстартового таймера), иначе
        // computeEffectiveStatus по прошедшему startTime вернул бы IN_PROGRESS.
        val newStartTime = req.startTime
            ?: existingOrient?.get(OrienteeringCompetitions.startTime)
                ?.takeIf { req.competition.status in TERMINAL_STATUSES }

        if (existingOrient == null) {
            OrienteeringCompetitions.insert {
                it[id] = competitionId
                it[direction] = req.direction
                it[punchingSystem] = req.punchingSystem
                it[startTimeMode] = req.startTimeMode
                it[countdownTimer] = req.countdownTimer
                it[startTime] = newStartTime
                it[startIntervalSeconds] = req.startIntervalSeconds
                it[controlTimeMinutes] = req.controlTimeMinutes
                it[overtimePolicy] = newOvertimePolicy
                it[timeOvertimePolicy] = newPolicies.time.name
                it[scoreOvertimePolicy] = newPolicies.score.name
                it[byChoiceMode] = newByChoiceMode
                it[teamScoring] = newTeamScoring
                it[isFinishRegistration] = newIsFinishRegistration
                it[drawMode] = newDrawMode
                it[drawCorridors] = newDrawCorridors
                it[drawGap] = newDrawGap
                it[discipline] = newDiscipline
                it[runsAggregation] = newRunsAggregation
                it[mispunchPolicy] = newMispunchPolicy
                it[mispunchPenaltySeconds] = newMispunchPenaltySeconds
                it[chipReuse] = newChipReuse
                it[updatedAt] = now
            }
        } else {
            OrienteeringCompetitions.update({ OrienteeringCompetitions.id eq competitionId }) {
                it[direction] = req.direction
                it[punchingSystem] = req.punchingSystem
                it[startTimeMode] = req.startTimeMode
                it[countdownTimer] = req.countdownTimer
                it[startTime] = newStartTime
                it[startIntervalSeconds] = req.startIntervalSeconds
                it[controlTimeMinutes] = req.controlTimeMinutes
                it[overtimePolicy] = newOvertimePolicy
                it[timeOvertimePolicy] = newPolicies.time.name
                it[scoreOvertimePolicy] = newPolicies.score.name
                it[byChoiceMode] = newByChoiceMode
                it[teamScoring] = newTeamScoring
                it[isFinishRegistration] = newIsFinishRegistration
                it[drawMode] = newDrawMode
                it[drawCorridors] = newDrawCorridors
                it[drawGap] = newDrawGap
                it[discipline] = newDiscipline
                it[runsAggregation] = newRunsAggregation
                it[mispunchPolicy] = newMispunchPolicy
                it[mispunchPenaltySeconds] = newMispunchPenaltySeconds
                it[chipReuse] = newChipReuse
                it[updatedAt] = now
            }
        }

        // Изменение КВ, политики, направления или режима «по выбору» меняет статусы и места уже
        // сохранённых результатов — пересчитываем все группы соревнования (см. ResultRanking).
        val rankingInputsChanged = existingOrient != null && (
            existingOrient[OrienteeringCompetitions.controlTimeMinutes] != req.controlTimeMinutes ||
            existingOrient[OrienteeringCompetitions.overtimePolicy] != newOvertimePolicy ||
            existingPolicies != newPolicies ||
            existingOrient[OrienteeringCompetitions.direction] != req.direction ||
            existingOrient[OrienteeringCompetitions.byChoiceMode] != newByChoiceMode
        )
        if (rankingInputsChanged) {
            ResultRanking.recalculateCompetition(competitionId)
        }

        // Дневник (training-plan-stages-3-4.md, этап 3в): смена дат или названия переносит плановые RACE.
        if (existingComp != null && (
                existingComp[Competitions.startDate] != req.competition.startDate ||
                    existingComp[Competitions.endDate] != req.competition.endDate ||
                    existingComp[Competitions.timeZoneId] != req.competition.timeZoneId ||
                    existingComp[Competitions.title] != req.competition.title
                )
        ) {
            RacePlans.syncCompetition(competitionId, now)
        }
        // Первая публикация результатов включает тренировки-старты (задним числом их нет), каждая
        // публикация синхронизирует их у всех участников с аккаунтом.
        val oldResultsStatus = existingComp?.get(Competitions.resultsStatus)
        if (shouldNotifyResultsPublished(oldResultsStatus ?: "NOT_PUBLISHED", req.competition.resultsStatus)) {
            DiaryRaceWorkouts.enable(competitionId, now)
        }
        val raceWorkouts = if (isResultsPublication(oldResultsStatus, req.competition.resultsStatus)) {
            DiaryRaceWorkouts.syncCompetition(competitionId, now)
        } else {
            emptyList()
        }

        val comp = Competitions.selectAll().where { Competitions.id eq competitionId }.single()
        val orient = OrienteeringCompetitions.selectAll().where { OrienteeringCompetitions.id eq competitionId }.single()
        Triple(buildOrienteeringResponse(comp, orient), resultsJustPublished, raceWorkouts)
    }

    /** Бросает [ForbiddenException], если userId не FOUNDER/ADMIN клуба [clubId]. */
    private fun requireClubAdmin(clubId: String, userId: String) {
        val membership = ClubMembers.selectAll()
            .where { (ClubMembers.clubId eq clubId) and (ClubMembers.userId eq userId) }
            .singleOrNull() ?: throw ForbiddenException("Вы не состоите в клубе-организаторе")
        if (membership[ClubMembers.role] !in listOf("FOUNDER", "ADMIN")) {
            throw ForbiddenException("Только FOUNDER/ADMIN клуба может создавать соревнования от его имени")
        }
    }

    /**
     * Публичное получение одного соревнования (с ориентировочно-специфичными полями,
     * включая [OrienteeringCompetitions.direction]) по id — без ограничения по владельцу/участию,
     * в отличие от [getByUserId]/[getRegisteredByUserId].
     */
    suspend fun getOrienteeringCompetitionById(competitionId: String): OrienteeringCompetitionResponse? = dbQuery {
        val comp = Competitions.selectAll().where { Competitions.id eq competitionId }.singleOrNull()
            ?: return@dbQuery null
        val orient = OrienteeringCompetitions.selectAll().where { OrienteeringCompetitions.id eq competitionId }
            .singleOrNull() ?: return@dbQuery null
        buildOrienteeringResponse(comp, orient)
    }

    suspend fun getByUserId(userId: String): List<OrienteeringCompetitionResponse> = dbQuery {
        Competitions.selectAll()
            .where { Competitions.ownerId eq userId }
            .mapNotNull { comp ->
                val orient = OrienteeringCompetitions.selectAll()
                    .where { OrienteeringCompetitions.id eq comp[Competitions.id] }
                    .singleOrNull() ?: return@mapNotNull null
                buildOrienteeringResponse(comp, orient)
            }
    }

    /**
     * Возвращает список соревнований, на которые пользователь зарегистрирован как участник
     * (через таблицу OrienteeringParticipants).
     */
    suspend fun getRegisteredByUserId(userId: String): List<OrienteeringCompetitionResponse> = dbQuery {
        OrienteeringParticipants.selectAll()
            .where { OrienteeringParticipants.userId eq userId }
            .mapNotNull { participant ->
                val competitionId = participant[OrienteeringParticipants.competitionId]
                val orient = OrienteeringCompetitions.selectAll()
                    .where { OrienteeringCompetitions.id eq competitionId }
                    .singleOrNull() ?: return@mapNotNull null
                val comp = Competitions.selectAll()
                    .where { Competitions.id eq competitionId }
                    .singleOrNull() ?: return@mapNotNull null
                buildOrienteeringResponse(comp, orient)
            }
            .distinctBy { it.competitionId }
    }

    /**
     * SQL-версия [computeEffectiveStatus] для публичного списка, где startTime всегда
     * недоступен (нет джойна на OrienteeringCompetitions) — поэтому ветка IN_PROGRESS-по-startTime
     * здесь не нужна. Должна давать тот же результат, что и Kotlin-версия при startTime == null,
     * иначе фильтр по статусу и отображаемые карточки разъедутся.
     */
    private fun effectiveStatusExpr(now: Long): ExpressionWithColumnType<String> =
        Case()
            .When(Competitions.status inList TERMINAL_STATUSES, Competitions.status)
            .When(
                Competitions.registrationEnd.isNotNull() and (Competitions.registrationEnd lessEq now),
                stringLiteral("REGISTRATION_CLOSED")
            )
            .When(
                Competitions.registrationStart.isNull() or (Competitions.registrationStart lessEq now),
                stringLiteral("REGISTRATION_OPEN")
            )
            .Else(stringLiteral("CREATED"))

    /**
     * Возвращает страницу публичных соревнований с применением фильтров.
     *
     * Все фильтры, включая статус, применяются на уровне БД (статус — через SQL CASE,
     * см. [effectiveStatusExpr]), поэтому LIMIT/OFFSET корректно режут уже отфильтрованный
     * и отсортированный по дате старта набор. hasMore вычисляется без отдельного COUNT-запроса:
     * запрашивается на 1 запись больше limit.
     */
    suspend fun getPublicCompetitions(
        kindOfSports: List<String>,
        statuses: List<String>,
        dateFrom: Long?,
        dateTo: Long?,
        includeTest: Boolean = false,
        page: Int = 0,
        limit: Int = 20,
        searchQuery: String? = null
    ): PagedResponse<CompetitionResponse> = dbQuery {
        val now = System.currentTimeMillis()
        val query = Competitions.selectAll()
        // Тестовые соревнования скрыты из публичной ленты; includeTest=true — debug-предпросмотр.
        if (!includeTest) {
            query.andWhere { Competitions.isTest eq false }
        }
        if (!searchQuery.isNullOrBlank()) {
            query.andWhere { Competitions.title like "%$searchQuery%" }
        }
        if (kindOfSports.isNotEmpty()) {
            query.andWhere { Competitions.kindOfSport inList kindOfSports }
        }
        if (dateFrom != null) {
            query.andWhere { Competitions.startDate greaterEq dateFrom }
        }
        if (dateTo != null) {
            query.andWhere { Competitions.startDate lessEq dateTo }
        }
        if (statuses.isNotEmpty()) {
            query.andWhere { effectiveStatusExpr(now) inList statuses }
        }
        query.orderBy(Competitions.startDate, SortOrder.DESC)
        query.limit(limit + 1).offset(page.toLong() * limit)

        // Для публичного списка startTime недоступен без джойна — используем даты регистрации.
        val rows = query.map { comp -> compToResponse(comp, startTime = null) }
        PagedResponse(items = rows.take(limit), hasMore = rows.size > limit)
    }

    /**
     * @param userId из query-параметра — только для [CompetitionDetailResponse.isUserRegistered].
     * @param viewerUserId из проверенного токена — для [CompetitionDetailResponse.viewerIsOrganizer]:
     *   query-параметру доверять нельзя.
     */
    suspend fun getById(
        competitionId: String,
        userId: String? = null,
        viewerUserId: String? = null
    ): CompetitionDetailResponse? = dbQuery {
        val comp = Competitions
            .join(UserService.Users, JoinType.LEFT, Competitions.mainOrganizerId, UserService.Users.id)
            .selectAll()
            .where { Competitions.id eq competitionId }
            .singleOrNull() ?: return@dbQuery null

        val orient = OrienteeringCompetitions.selectAll()
            .where { OrienteeringCompetitions.id eq competitionId }
            .singleOrNull()

        val competitionControlTime = orient?.get(OrienteeringCompetitions.controlTimeMinutes)
        val competitionFormat = effectiveCourseFormat(
            distanceDirection = null,
            distanceByChoiceMode = null,
            competitionDirection = orient?.get(OrienteeringCompetitions.direction),
            competitionByChoiceMode = orient?.get(OrienteeringCompetitions.byChoiceMode)
        )
        fun formatOf(distanceDirection: String?, distanceByChoiceMode: String?) = effectiveCourseFormat(
            distanceDirection = distanceDirection,
            distanceByChoiceMode = distanceByChoiceMode,
            competitionDirection = competitionFormat.direction,
            competitionByChoiceMode = competitionFormat.byChoiceMode
        )
        val isMixedFormat = Distances.selectAll()
            .where { Distances.competitionId eq competitionId }
            .any { row ->
                !formatOf(row[Distances.direction], row[Distances.byChoiceMode]).sameAs(competitionFormat)
            }

        val groups = ParticipantGroups
            .join(Distances, JoinType.LEFT, ParticipantGroups.distanceId, Distances.id)
            .selectAll()
            .where { ParticipantGroups.competitionId eq competitionId }
            .map { row ->
                val registeredCount = OrienteeringParticipants.selectAll()
                    .where { OrienteeringParticipants.groupId eq row[ParticipantGroups.id] }
                    .count().toInt()
                val groupControlTime = row[ParticipantGroups.timeLimitMinutes]
                ParticipantGroupDetailResponse(
                    groupId = row[ParticipantGroups.id],
                    title = row[ParticipantGroups.title],
                    gender = row[ParticipantGroups.gender],
                    maxParticipants = row[ParticipantGroups.maxParticipants],
                    registeredCount = registeredCount,
                    distanceId = row[ParticipantGroups.distanceId],
                    distanceName = row[Distances.name],
                    distanceLengthMeters = row[Distances.lengthMeters],
                    distanceClimbMeters = row[Distances.climbMeters],
                    distanceControlsCount = row[Distances.controlsCount],
                    distanceDescription = row[Distances.description],
                    distanceMinControlsCount = row[Distances.minControlsCount],
                    direction = formatOf(row.getOrNull(Distances.direction), row.getOrNull(Distances.byChoiceMode)).direction,
                    byChoiceMode = formatOf(row.getOrNull(Distances.direction), row.getOrNull(Distances.byChoiceMode)).byChoiceMode,
                    timeLimitMinutes = groupControlTime,
                    controlTimeMinutes = ResultRanking.effectiveControlTimeMinutes(
                        groupLimitMinutes = groupControlTime,
                        competitionLimitMinutes = competitionControlTime
                    ),
                    controlTimeInherited = groupControlTime == null && competitionControlTime != null,
                    scorePenaltyPerMinute = row[ParticipantGroups.scorePenaltyPerMinute],
                    maxLatenessMinutes = row[ParticipantGroups.maxLatenessMinutes],
                    teamCountedResults = row[ParticipantGroups.teamCountedResults]
                )
            }
            .sortedWith(
                compareBy<ParticipantGroupDetailResponse> { participantGroupSortPriority(it.title, it.gender) }
                    .thenBy(nullsLast()) { extractAgeFromTitle(it.title) }
            )

        val isUserRegistered = if (userId != null) {
            OrienteeringParticipants.selectAll()
                .where {
                    (OrienteeringParticipants.userId eq userId) and
                    (OrienteeringParticipants.competitionId eq competitionId)
                }
                .singleOrNull() != null
        } else false

        CompetitionDetailResponse(
            id = comp[Competitions.id],
            legacyId = comp[Competitions.legacyId],
            title = comp[Competitions.title],
            startDate = comp[Competitions.startDate],
            endDate = comp[Competitions.endDate],
            kindOfSport = comp[Competitions.kindOfSport],
            description = comp[Competitions.description],
            address = comp[Competitions.address],
            mainOrganizerId = comp[Competitions.mainOrganizerId],
            organizingClubId = comp[Competitions.organizingClubId],
            organizerName = comp[Competitions.organizerName],
            organizerFirstName = comp.getOrNull(UserService.Users.firstName),
            organizerLastName = comp.getOrNull(UserService.Users.lastName),
            organizerMiddleName = comp.getOrNull(UserService.Users.middleName),
            startTime = orient?.get(OrienteeringCompetitions.startTime),
            direction = orient?.get(OrienteeringCompetitions.direction) ?: "FORWARD",
            controlTimeMinutes = competitionControlTime,
            overtimePolicy = orient?.get(OrienteeringCompetitions.overtimePolicy)
                ?: OvertimePolicy.DEFAULT.name,
            timeOvertimePolicy = orient?.let { storedOvertimePolicies(it).time.name } ?: OvertimePolicy.IGNORE.name,
            scoreOvertimePolicy = orient?.let { storedOvertimePolicies(it).score.name }
                ?: OvertimePolicy.SCORE_PENALTY.name,
            byChoiceMode = orient?.get(OrienteeringCompetitions.byChoiceMode)
                ?: ByChoiceMode.DEFAULT.name,
            teamScoring = TeamScoringJson.toResponse(orient?.get(OrienteeringCompetitions.teamScoring)),
            isFinishRegistration = orient?.get(OrienteeringCompetitions.isFinishRegistration) ?: false,
            discipline = orient?.get(OrienteeringCompetitions.discipline) ?: CompetitionDiscipline.DEFAULT.name,
            hasRuns = RunTotals.hasRuns(competitionId),
            mispunchPolicy = orient?.get(OrienteeringCompetitions.mispunchPolicy) ?: MispunchPolicy.DEFAULT.name,
            mispunchPenaltySeconds = orient?.get(OrienteeringCompetitions.mispunchPenaltySeconds),
            chipReuse = orient?.get(OrienteeringCompetitions.chipReuse) ?: false,
            isMixedFormat = isMixedFormat,
            coordinates = if (comp[Competitions.latitude] != null && comp[Competitions.longitude] != null)
                CoordinatesResponse(comp[Competitions.latitude]!!, comp[Competitions.longitude]!!)
            else null,
            status = computeEffectiveStatus(
                storedStatus = comp[Competitions.status],
                registrationStart = comp[Competitions.registrationStart],
                registrationEnd = comp[Competitions.registrationEnd],
                startTime = orient?.get(OrienteeringCompetitions.startTime)
            ),
            registrationStart = comp[Competitions.registrationStart],
            registrationEnd = comp[Competitions.registrationEnd],
            maxParticipants = comp[Competitions.maxParticipants],
            feeAmount = comp[Competitions.feeAmount],
            feeCurrency = comp[Competitions.feeCurrency],
            imageUrl = comp[Competitions.imageUrl],
            coverCropX = comp[Competitions.coverCropX],
            coverCropY = comp[Competitions.coverCropY],
            coverCropWidth = comp[Competitions.coverCropWidth],
            coverCropHeight = comp[Competitions.coverCropHeight],
            regulationUrl = comp[Competitions.regulationUrl],
            mapUrl = comp[Competitions.mapUrl],
            resultsUrl = comp[Competitions.resultsUrl],
            contactPhone = comp[Competitions.contactPhone],
            contactEmail = comp[Competitions.contactEmail],
            website = comp[Competitions.website],
            resultsStatus = comp[Competitions.resultsStatus],
            timeZoneId = comp[Competitions.timeZoneId],
            participantGroups = groups,
            isUserRegistered = isUserRegistered,
            viewerIsOrganizer = viewerUserId != null && isCompetitionOrganizer(competitionId, viewerUserId),
            isTest = comp[Competitions.isTest],
            updatedAt = orient?.get(OrienteeringCompetitions.updatedAt) ?: comp[Competitions.updatedAt]
        )
    }

    /**
     * Переходный helper: ищет соревнование по новому UUID, а если параметр числовой —
     * по [Competitions.legacyId]. Позволяет старым клиентам, ещё знающим прежний BIGINT,
     * читать соревнование во время миграции на UUID.
     */
    suspend fun getByIdOrLegacy(
        rawId: String,
        userId: String? = null,
        viewerUserId: String? = null
    ): CompetitionDetailResponse? {
        getById(rawId, userId, viewerUserId)?.let { return it }
        val legacy = rawId.toLongOrNull() ?: return null
        val resolvedId = dbQuery {
            Competitions.selectAll()
                .where { Competitions.legacyId eq legacy }
                .singleOrNull()
                ?.get(Competitions.id)
        } ?: return null
        return getById(resolvedId, userId, viewerUserId)
    }

    /**
     * Удаляет соревнование. Связанные сущности удаляются каскадом через FK
     * (orienteering_competitions, participant_groups, orienteering_participants,
     * orienteering_results, distances).
     */
    suspend fun deleteById(competitionId: String, userId: String): Boolean = dbQuery {
        requireCompetitionEditAccess(competitionId, userId)
        @Suppress("DEPRECATION")
        Competitions.deleteWhere { Competitions.id eq competitionId } > 0
    }

    private suspend fun <T> dbQuery(block: suspend () -> T): T =
        ioTransaction { block() }
}

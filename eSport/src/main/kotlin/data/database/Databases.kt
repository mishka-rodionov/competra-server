package com.competra.data.database

import com.rodionov.remote.request.user.UserRequest
import com.competra.UserEntity
import com.competra.UserService
import com.competra.data.requests.UserProfileRequest
import com.competra.domain.diary.HeartRateProfile
import com.competra.data.services.OrienteeringParticipantService
import com.competra.data.util.requireEnv
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import com.competra.data.database.entity.ChipAssignments
import com.competra.data.database.entity.CompetitionNotifications
import com.competra.data.database.entity.CompetitionRuns
import com.competra.data.database.entity.RunGroupDistances
import com.competra.data.database.entity.CompetitionOrganizers
import com.competra.data.database.entity.Competitions
import com.competra.data.database.entity.DeviceTokens
import com.competra.data.database.entity.Distances
import com.competra.data.database.entity.OrienteeringCompetitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.ParticipantGroups
import com.competra.data.database.entity.ParticipantLinkRequests
import com.competra.data.database.entity.RefreshTokens
import com.competra.data.database.entity.SplitTimes
import com.competra.data.database.entity.VerificationCodes
import com.competra.data.database.entity.clubs.ClubJoinRequests
import com.competra.data.database.entity.clubs.ClubMembers
import com.competra.data.database.entity.clubs.Clubs
import com.competra.data.database.entity.clubs.TeamMembers
import com.competra.data.database.entity.clubs.Teams
import com.competra.data.database.entity.rating.RatingCompetitions
import com.competra.data.database.entity.rating.RatingGroupMappings
import com.competra.data.database.entity.rating.RatingGroups
import com.competra.data.database.entity.rating.RatingSeries
import com.competra.data.database.entity.diary.AzimuthLegResults
import com.competra.data.database.entity.diary.WorkoutLaps
import com.competra.data.database.entity.diary.WorkoutSourceLinks
import com.competra.data.database.entity.diary.DeviceConnections
import com.competra.data.database.entity.diary.BikeDetails
import com.competra.data.database.entity.diary.RunDetails
import com.competra.data.database.entity.diary.SkiDetails
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.Seasons
import com.competra.data.database.entity.diary.TrainingBlocks
import com.competra.data.database.entity.diary.PlanTemplates
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.requests.CodeVerificationRequest
import com.competra.data.requests.EmailRequest
import com.competra.data.requests.RefreshRequest
import com.competra.data.response.AuthResponse
import com.competra.data.response.TokenResponse
import com.competra.data.response.base.BaseError
import com.competra.data.response.base.CommonModel
import com.competra.data.response.user.UserResponse
import com.competra.data.services.smtp.sendVerificationCode
import com.competra.data.services.smtp.tokens.generateAccessToken
import com.competra.data.services.smtp.tokens.generateRefreshToken
import com.competra.data.services.smtp.tokens.jwtAudience
import com.competra.data.services.smtp.tokens.jwtIssuer
import com.competra.data.services.smtp.tokens.jwtSecret
import com.competra.domain.user.Gender
import com.auth0.jwt.JWT
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.async
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.LocalDateTime
import java.util.UUID
import kotlin.time.Duration.Companion.days

val tempUsers = mutableListOf<UserRequest>()

/** Размер пула по умолчанию: с запасом для пиков, но далеко от `max_connections` Postgres (100). */
private const val DEFAULT_DB_POOL_SIZE = 10

/** Сколько ждать свободного соединения из пула, прежде чем упасть с ошибкой, а не висеть. */
private const val DB_CONNECTION_TIMEOUT_MS = 5_000L

/**
 * Пул соединений к основной БД. Ограничивает число одновременных соединений сверху
 * (`DB_POOL_SIZE`, по умолчанию [DEFAULT_DB_POOL_SIZE]): всплеск запросов ставится в очередь пула,
 * а не исчерпывает `max_connections` Postgres, из-за чего падали бы все запросы подряд, включая
 * сохранение результатов. При исчерпании пула запрос через [DB_CONNECTION_TIMEOUT_MS] получает
 * ошибку, а не висит бесконечно.
 */
private fun createMainDataSource(): HikariDataSource = HikariDataSource(
    HikariConfig().apply {
        poolName = "competra-main"
        jdbcUrl = System.getenv("DB_URL") ?: "jdbc:postgresql://localhost:5432/postgres"
        driverClassName = "org.postgresql.Driver"
        username = System.getenv("DB_USER") ?: "rodionov"
        password = requireEnv("DB_PASSWORD")
        maximumPoolSize = System.getenv("DB_POOL_SIZE")?.toIntOrNull() ?: DEFAULT_DB_POOL_SIZE
        minimumIdle = 2
        connectionTimeout = DB_CONNECTION_TIMEOUT_MS
        // Exposed сам управляет коммитами внутри transaction {} — рекомендация из документации Exposed.
        isAutoCommit = false
    }
)

fun Application.configureDatabases() {
//    val database = Database.connect(
//        url = "jdbc:h2:mem:test;DB_CLOSE_DELAY=-1",
//        user = "root",
//        driver = "org.h2.Driver",
//        password = "",
//    )

    val database = Database.connect(createMainDataSource())
    val userService = UserService(database)
    val participantService = OrienteeringParticipantService()
    transaction(database) {
        SchemaUtils.create(
            Competitions,
            OrienteeringCompetitions,
            Distances,
            ParticipantGroups,
            OrienteeringParticipants,
            OrienteeringResults,
            SplitTimes,
            RefreshTokens,
            DeviceTokens,
            TrainingCourses,
            PlannedSessions,
            Seasons,
            TrainingBlocks,
            PlanTemplates,
            Workouts,
            AzimuthLegResults,
            WorkoutLaps,
            WorkoutSourceLinks,
            DeviceConnections,
            RunDetails,
            BikeDetails,
            SkiDetails,
            Clubs,
            ClubMembers,
            ClubJoinRequests,
            Teams,
            TeamMembers,
            RatingSeries,
            RatingGroups,
            RatingCompetitions,
            RatingGroupMappings,
            CompetitionNotifications,
            CompetitionOrganizers,
            ParticipantLinkRequests,
            CompetitionRuns,
            RunGroupDistances,
            ChipAssignments
        )
        // Добавляем колонки, которых может не быть в уже существующей таблице
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS track TEXT")
        // Пульс тренировки (BLE-пульсометр в дневнике): строка HeartRateCodec + агрегаты. У старых тренировок — NULL.
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS hr_track TEXT")
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS avg_heart_rate INTEGER")
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS max_heart_rate INTEGER")
        // Тренировка азимута: вид тренировки, тренировочная дистанция, режим, коридор, медиана точности GPS.
        // Таблицы training_courses / azimuth_leg_results создаёт SchemaUtils.create выше.
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS training_kind VARCHAR(20) NOT NULL DEFAULT 'REGULAR'")
        exec(
            "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS training_course_id BIGINT " +
                "REFERENCES training_courses(id) ON DELETE SET NULL"
        )
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS azimuth_mode VARCHAR(20)")
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS corridor_half_width_m INTEGER")
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS median_gps_accuracy_m DOUBLE PRECISION")
        // Вид спорта «Спортивное ориентирование»: азимутные тренировки первых версий записывались бегом или
        // лыжами — переводим их в ORIENTEERING. Идемпотентно: повторный запуск ничего не меняет.
        exec("UPDATE workouts SET sport_type = 'ORIENTEERING' WHERE training_kind = 'AZIMUTH' AND sport_type <> 'ORIENTEERING'")
        // План и факт (training-plan.md, этап 2): таблицу planned_sessions создаёт SchemaUtils.create выше.
        exec(
            "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS planned_session_id BIGINT " +
                "REFERENCES planned_sessions(id) ON DELETE SET NULL"
        )
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS workout_type VARCHAR(20)")
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS rpe INTEGER CONSTRAINT chk_workouts_rpe CHECK (rpe BETWEEN 1 AND 10)")
        exec("ALTER TABLE workouts ADD COLUMN IF NOT EXISTS is_deleted BOOLEAN NOT NULL DEFAULT FALSE")
        // Колонки этапа 3 дневника — ДО любых selectAll по workouts / planned_sessions / competitions: Exposed
        // перечисляет все колонки таблицы, и запрос к таблице без них падает (так 30.11.2026 не стартовал прод).
        DiaryStage3Schema.addColumns(this)
        // Синхронизация с часов (watch-sync.md, И1): source_app, согласие, перенос внешних id в workout_source_links.
        DeviceSyncSchema.apply(this)
        // Этап 4 дневника: ручные зоны тренировки (4е).
        DiaryStage4Schema.apply(this)
        // Старые PLANNED-тренировки → плановые; идемпотентно (переведённые мягко удаляются).
        PlannedWorkoutsMigration.migrate()
        exec("ALTER TABLE participant_groups ALTER COLUMN distance_id TYPE BIGINT USING distance_id::BIGINT")
        // Группа может быть без дистанции (регистрация открыта до планирования дистанций). Раньше
        // «без дистанции» хранилось как 0 — Gson клал JSON null в Kotlin `Long` нулём.
        exec("ALTER TABLE participant_groups ALTER COLUMN distance_id DROP NOT NULL")
        exec("UPDATE participant_groups SET distance_id = NULL WHERE distance_id = 0")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS status VARCHAR(100) NOT NULL DEFAULT 'CREATED'")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS results_status VARCHAR(100) NOT NULL DEFAULT 'NOT_PUBLISHED'")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS registration_start BIGINT")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS registration_end BIGINT")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS max_participants INTEGER")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS fee_amount DOUBLE PRECISION")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS fee_currency VARCHAR(10)")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS image_url VARCHAR(500)")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS regulation_url VARCHAR(500)")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS map_url VARCHAR(500)")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS results_url VARCHAR(1000)")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS contact_phone VARCHAR(50)")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS contact_email VARCHAR(200)")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS website VARCHAR(500)")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS control_points TEXT")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS finish_control_point INTEGER")
        // Стартовый КП (отдельная физическая старт-станция) — для StartTimeMode.BY_START_STATION.
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS start_control_point INTEGER")
        // Координаты старта и финиша — для длины первого/последнего перегона (темп в сплитах).
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS start_latitude DOUBLE PRECISION")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS start_longitude DOUBLE PRECISION")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS finish_latitude DOUBLE PRECISION")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS finish_longitude DOUBLE PRECISION")
        // Карта дистанции (растр из mapper) + гео-привязка углов (WGS84) для наложения на OSM.
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS map_url VARCHAR(500)")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS map_top_left_lat DOUBLE PRECISION")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS map_top_left_lng DOUBLE PRECISION")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS map_bottom_right_lat DOUBLE PRECISION")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS map_bottom_right_lng DOUBLE PRECISION")
        // Верхний правый угол — привязка по трём точкам для повёрнутых карт (см. Distances.mapTopRightLat).
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS map_top_right_lat DOUBLE PRECISION")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS map_top_right_lng DOUBLE PRECISION")
        // Формат "по выбору" (score-О): лимит времени и штраф на уровне группы, баллы результата.
        exec("ALTER TABLE participant_groups ADD COLUMN IF NOT EXISTS time_limit_minutes INTEGER")
        exec("ALTER TABLE participant_groups ADD COLUMN IF NOT EXISTS score_penalty_per_minute INTEGER")
        exec("ALTER TABLE participant_groups ADD COLUMN IF NOT EXISTS max_lateness_minutes INTEGER")
        // Контрольное время: значение по умолчанию на уровне соревнования + политика применения
        // (IGNORE / DISQUALIFY / SCORE_PENALTY). Переопределение КВ для группы — в уже существующей
        // participant_groups.time_limit_minutes.
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS control_time_minutes INTEGER")
        // Колонка создаётся и бэкфиллится одним DO-блоком: для уже существующих BY_CHOICE-стартов
        // политикой должна стать SCORE_PENALTY (их лимит времени со штрафом очками работал и раньше),
        // но перезатирать её при каждом старте приложения нельзя — организатор вправе выбрать другую.
        exec(
            """
            DO ${'$'}${'$'}
            BEGIN
                IF NOT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_name = 'orienteering_competitions' AND column_name = 'overtime_policy'
                ) THEN
                    ALTER TABLE orienteering_competitions
                        ADD COLUMN overtime_policy VARCHAR(20) NOT NULL DEFAULT 'IGNORE';

                    UPDATE orienteering_competitions
                    SET overtime_policy = 'SCORE_PENALTY'
                    WHERE direction = 'BY_CHOICE';
                END IF;
            END
            ${'$'}${'$'};
            """.trimIndent()
        )
        // Формат «по выбору» с минимумом КП: режим итога у соревнования и минимум КП у дистанции.
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS by_choice_mode VARCHAR(20) NOT NULL DEFAULT 'SCORE'")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS min_controls_count INTEGER")
        // Формат на дистанции (null — как у соревнования) и политики КВ по виду дистанции.
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS direction VARCHAR(20)")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS by_choice_mode VARCHAR(20)")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS time_overtime_policy VARCHAR(20)")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS score_overtime_policy VARCHAR(20)")
        // Настройки командного зачёта соревнования (JSON, см. TeamScoringJson); сам зачёт вычисляется.
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS team_scoring TEXT")
        // Режим проведённой жеребьёвки — по нему клиенты подбирают свободную минуту для дозаявки.
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS draw_mode VARCHAR(20)")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS draw_corridors INTEGER")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS draw_gap INTEGER")
        // «Регистрация на финише»: флаг соревнования, ручной статус и время считывания чипа у результата.
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS is_finish_registration BOOLEAN NOT NULL DEFAULT FALSE")
        exec("ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS is_status_manual BOOLEAN NOT NULL DEFAULT FALSE")
        exec("ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS read_at BIGINT")
        exec("ALTER TABLE participant_groups ADD COLUMN IF NOT EXISTS team_counted_results INTEGER")
        exec("ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS total_score INTEGER")
        exec("ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS score_penalty INTEGER NOT NULL DEFAULT 0")
        // Спортивный лабиринт и переиспользование чипов (docs/specs/labyrinth.md, chip-reuse.md в competra-android).
        // Таблицы competition_runs, run_group_distances, chip_assignments создаёт SchemaUtils.create выше.
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS discipline VARCHAR(20) NOT NULL DEFAULT 'CLASSIC'")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS runs_aggregation VARCHAR(20) NOT NULL DEFAULT 'SUM'")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS mispunch_policy VARCHAR(20) NOT NULL DEFAULT 'DISQUALIFY'")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS mispunch_penalty_seconds INTEGER")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS chip_reuse BOOLEAN NOT NULL DEFAULT FALSE")
        exec("ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS run_id VARCHAR(36)")
        exec("ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS chip_number BIGINT")
        exec("ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS chip_clear_time BIGINT")
        // NULL в run_id (соревнование без заходов) уникальностью не ограничивается — классика как раньше.
        exec("CREATE UNIQUE INDEX IF NOT EXISTS ux_orienteering_results_participant_run ON orienteering_results (participant_id, run_id)")
        exec("CREATE INDEX IF NOT EXISTS ix_chip_assignments_participant ON chip_assignments (competition_id, participant_id)")
        // updated_at — серверная сторона serverUpdatedAt в Android-клиенте.
        // Колонка объявлена в Exposed Table-объектах (default(0L)), но в существующих
        // PostgreSQL-таблицах её нет — нужны идемпотентные ALTER'ы для каждой таблицы.
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS updated_at BIGINT NOT NULL DEFAULT 0")
        exec("ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS updated_at BIGINT NOT NULL DEFAULT 0")
        exec("ALTER TABLE distances ADD COLUMN IF NOT EXISTS updated_at BIGINT NOT NULL DEFAULT 0")
        exec("ALTER TABLE participant_groups ADD COLUMN IF NOT EXISTS updated_at BIGINT NOT NULL DEFAULT 0")
        exec("ALTER TABLE orienteering_participants ADD COLUMN IF NOT EXISTS updated_at BIGINT NOT NULL DEFAULT 0")
        exec("ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS updated_at BIGINT NOT NULL DEFAULT 0")
        exec("ALTER TABLE split_times ADD COLUMN IF NOT EXISTS updated_at BIGINT NOT NULL DEFAULT 0")
        // Перенос start_notification_sent в единую лог-таблицу competition_notifications (см. CompetitionNotifications.kt):
        // бэкфиллим строку (id, START_REMINDER) для уже уведомлённых соревнований и дропаем колонку.
        // Guard на существование колонки — exec() здесь гоняется при каждом старте, а после первого
        // успешного прогона колонки уже не будет.
        exec(
            """
            DO ${'$'}${'$'}
            BEGIN
                IF EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_name = 'competitions' AND column_name = 'start_notification_sent'
                ) THEN
                    INSERT INTO competition_notifications (competition_id, notification_type, sent_at)
                    SELECT id, 'START_REMINDER', ${System.currentTimeMillis()}
                    FROM competitions
                    WHERE start_notification_sent = true
                    ON CONFLICT (competition_id, notification_type) DO NOTHING;

                    ALTER TABLE competitions DROP COLUMN start_notification_sent;
                END IF;
            END
            ${'$'}${'$'};
            """.trimIndent()
        )
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS time_zone_id VARCHAR(64) NOT NULL DEFAULT 'UTC'")
        // is_test — тестовые соревнования исключаются из публичной ленты, видны только владельцу.
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS is_test BOOLEAN NOT NULL DEFAULT FALSE")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS cover_crop_x DOUBLE PRECISION")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS cover_crop_y DOUBLE PRECISION")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS cover_crop_width DOUBLE PRECISION")
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS cover_crop_height DOUBLE PRECISION")
        exec("ALTER TABLE users ADD COLUMN IF NOT EXISTS avatar_crop_x DOUBLE PRECISION")
        exec("ALTER TABLE users ADD COLUMN IF NOT EXISTS avatar_crop_y DOUBLE PRECISION")
        exec("ALTER TABLE users ADD COLUMN IF NOT EXISTS avatar_crop_width DOUBLE PRECISION")
        exec("ALTER TABLE users ADD COLUMN IF NOT EXISTS avatar_crop_height DOUBLE PRECISION")
        // Фиксация согласия на обработку персональных данных при регистрации (152-ФЗ ст.9).
        exec("ALTER TABLE users ADD COLUMN IF NOT EXISTS privacy_accepted_at BIGINT")
        // Пол пользователя, указывается при регистрации (MALE / FEMALE); у старых пользователей — NULL.
        exec("ALTER TABLE users ADD COLUMN IF NOT EXISTS gender VARCHAR(10)")
        // ЧСС макс и покоя — для пульсовых зон в дневнике; только в собственном профиле, в публичные ответы не попадают.
        exec("ALTER TABLE users ADD COLUMN IF NOT EXISTS max_heart_rate INTEGER")
        exec("ALTER TABLE users ADD COLUMN IF NOT EXISTS resting_heart_rate INTEGER")
        // Организатор произвольным текстом — для соревнований, чей организатор не зарегистрирован
        // в системе (например, оцифровка прошедших соревнований).
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS organizer_name VARCHAR(200)")

        // Клубы: опциональный владелец-клуб соревнования. FK добавляется отдельно (идемпотентно
        // через DO-блок ниже), т.к. ADD CONSTRAINT IF NOT EXISTS не поддерживается в PostgreSQL.
        exec("ALTER TABLE competitions ADD COLUMN IF NOT EXISTS organizing_club_id VARCHAR(36)")
        exec(
            """
            DO ${'$'}${'$'}
            BEGIN
                ALTER TABLE competitions
                    ADD CONSTRAINT fk_competitions_organizing_club
                    FOREIGN KEY (organizing_club_id) REFERENCES clubs(id) ON DELETE SET NULL;
            EXCEPTION WHEN duplicate_object THEN NULL;
            END
            ${'$'}${'$'};
            """.trimIndent()
        )

        // Команда участника соревнования: ссылка на клубную команду рядом с текстовым command_name.
        // При удалении команды ссылка обнуляется, текст в протоколе остаётся.
        exec("ALTER TABLE orienteering_participants ADD COLUMN IF NOT EXISTS team_id VARCHAR(36)")
        // Участник вне конкурса (ВК): результат без места, не идёт в командный зачёт и рейтинг.
        exec("ALTER TABLE orienteering_participants ADD COLUMN IF NOT EXISTS is_out_of_competition BOOLEAN NOT NULL DEFAULT false")
        exec(
            """
            DO ${'$'}${'$'}
            BEGIN
                ALTER TABLE orienteering_participants
                    ADD CONSTRAINT fk_orienteering_participants_team
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE SET NULL;
            EXCEPTION WHEN duplicate_object THEN NULL;
            END
            ${'$'}${'$'};
            """.trimIndent()
        )

        // ── Миграция идентичности соревнований на единый клиентский UUID ──────────────
        // competitions.id: BIGINT → VARCHAR(36) (UUID). orienteering_competitions и все
        // дочерние таблицы переводят competition_id на тот же UUID. Прежний BIGINT
        // сохраняется в competitions.legacy_id для перехода клиентов. Восстанавливаются
        // строки orienteering_competitions для осиротевших соревнований (баг VIP-Android).
        //
        // Блок идемпотентен: выполняется один раз, пока competitions.id ещё BIGINT.
        // Внутренние SQL планируются PL/pgSQL лениво, поэтому ссылки на удаляемые позже
        // колонки (orienteering_competitions.user_id/competition_id) безопасны при early-return.
        exec(
            """
            DO ${'$'}${'$'}
            BEGIN
                IF NOT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_name = 'competitions' AND column_name = 'id' AND data_type = 'bigint'
                ) THEN
                    RETURN;
                END IF;

                -- 1) Новые колонки ядра + генерация UUID (без зависимости от расширений).
                ALTER TABLE competitions ADD COLUMN IF NOT EXISTS id_uuid VARCHAR(36);
                ALTER TABLE competitions ADD COLUMN IF NOT EXISTS legacy_id BIGINT;
                ALTER TABLE competitions ADD COLUMN IF NOT EXISTS owner_id VARCHAR(200);

                UPDATE competitions SET
                    legacy_id = id,
                    id_uuid = (
                        SELECT substr(m,1,8)||'-'||substr(m,9,4)||'-'||substr(m,13,4)||'-'||substr(m,17,4)||'-'||substr(m,21,12)
                        FROM (SELECT md5(random()::text || clock_timestamp()::text || competitions.id::text) AS m) s
                    )
                WHERE id_uuid IS NULL;

                -- Владелец из существующего orienteering_competitions.user_id (колонка ещё есть).
                UPDATE competitions c SET owner_id = o.user_id
                    FROM orienteering_competitions o
                    WHERE o.competition_id = c.id AND c.owner_id IS NULL;

                -- 2) Перемапить competition_id дочерних таблиц на новый UUID (через временную колонку).
                ALTER TABLE distances ADD COLUMN IF NOT EXISTS competition_uuid VARCHAR(36);
                UPDATE distances ch SET competition_uuid = c.id_uuid FROM competitions c WHERE ch.competition_id = c.id;
                DELETE FROM distances WHERE competition_uuid IS NULL;

                ALTER TABLE participant_groups ADD COLUMN IF NOT EXISTS competition_uuid VARCHAR(36);
                UPDATE participant_groups ch SET competition_uuid = c.id_uuid FROM competitions c WHERE ch.competition_id = c.id;
                DELETE FROM participant_groups WHERE competition_uuid IS NULL;

                ALTER TABLE orienteering_participants ADD COLUMN IF NOT EXISTS competition_uuid VARCHAR(36);
                UPDATE orienteering_participants ch SET competition_uuid = c.id_uuid FROM competitions c WHERE ch.competition_id = c.id;
                DELETE FROM orienteering_participants WHERE competition_uuid IS NULL;

                ALTER TABLE orienteering_results ADD COLUMN IF NOT EXISTS competition_uuid VARCHAR(36);
                UPDATE orienteering_results ch SET competition_uuid = c.id_uuid FROM competitions c WHERE ch.competition_id = c.id;
                DELETE FROM orienteering_results WHERE competition_uuid IS NULL;

                -- orienteering_competitions: новый id = uuid связанного соревнования.
                ALTER TABLE orienteering_competitions ADD COLUMN IF NOT EXISTS id_uuid VARCHAR(36);
                UPDATE orienteering_competitions o SET id_uuid = c.id_uuid FROM competitions c WHERE o.competition_id = c.id;
                DELETE FROM orienteering_competitions WHERE id_uuid IS NULL;

                -- 3) Свап первичного ключа competitions: BIGINT id → VARCHAR id_uuid.
                ALTER TABLE competitions DROP CONSTRAINT IF EXISTS competitions_pkey;
                ALTER TABLE competitions DROP COLUMN id;
                ALTER TABLE competitions RENAME COLUMN id_uuid TO id;
                ALTER TABLE competitions ALTER COLUMN id SET NOT NULL;
                ALTER TABLE competitions ADD PRIMARY KEY (id);

                -- 4) Свап PK orienteering_competitions + удаление устаревших колонок.
                ALTER TABLE orienteering_competitions DROP CONSTRAINT IF EXISTS orienteering_competitions_pkey;
                ALTER TABLE orienteering_competitions DROP COLUMN id;
                ALTER TABLE orienteering_competitions RENAME COLUMN id_uuid TO id;
                ALTER TABLE orienteering_competitions ALTER COLUMN id SET NOT NULL;
                ALTER TABLE orienteering_competitions ADD PRIMARY KEY (id);
                ALTER TABLE orienteering_competitions DROP COLUMN IF EXISTS competition_id;
                ALTER TABLE orienteering_competitions DROP COLUMN IF EXISTS user_id;

                -- 5) Свап competition_id дочерних таблиц.
                ALTER TABLE distances DROP COLUMN competition_id;
                ALTER TABLE distances RENAME COLUMN competition_uuid TO competition_id;
                ALTER TABLE distances ALTER COLUMN competition_id SET NOT NULL;

                ALTER TABLE participant_groups DROP COLUMN competition_id;
                ALTER TABLE participant_groups RENAME COLUMN competition_uuid TO competition_id;
                ALTER TABLE participant_groups ALTER COLUMN competition_id SET NOT NULL;

                ALTER TABLE orienteering_participants DROP COLUMN competition_id;
                ALTER TABLE orienteering_participants RENAME COLUMN competition_uuid TO competition_id;
                ALTER TABLE orienteering_participants ALTER COLUMN competition_id SET NOT NULL;

                ALTER TABLE orienteering_results DROP COLUMN competition_id;
                ALTER TABLE orienteering_results RENAME COLUMN competition_uuid TO competition_id;
                ALTER TABLE orienteering_results ALTER COLUMN competition_id SET NOT NULL;

                -- 6) Восстановить orienteering_competitions для осиротевших соревнований (баг VIP-Android).
                INSERT INTO orienteering_competitions (id, direction, punching_system, start_time_mode, start_interval_seconds, updated_at)
                SELECT c.id, 'FORWARD', 'SPORTIDENT', 'USER_SET', NULL, 0
                FROM competitions c
                WHERE NOT EXISTS (SELECT 1 FROM orienteering_competitions o WHERE o.id = c.id);

                -- 7) Внешние ключи: 1:1 ядро↔расширение и дочерние, все ON DELETE CASCADE.
                ALTER TABLE orienteering_competitions
                    ADD CONSTRAINT fk_orient_competition FOREIGN KEY (id) REFERENCES competitions(id) ON DELETE CASCADE;
                ALTER TABLE distances
                    ADD CONSTRAINT fk_distances_competition FOREIGN KEY (competition_id) REFERENCES competitions(id) ON DELETE CASCADE;
                ALTER TABLE participant_groups
                    ADD CONSTRAINT fk_groups_competition FOREIGN KEY (competition_id) REFERENCES competitions(id) ON DELETE CASCADE;
                ALTER TABLE orienteering_participants
                    ADD CONSTRAINT fk_participants_competition FOREIGN KEY (competition_id) REFERENCES competitions(id) ON DELETE CASCADE;
                ALTER TABLE orienteering_results
                    ADD CONSTRAINT fk_results_competition FOREIGN KEY (competition_id) REFERENCES competitions(id) ON DELETE CASCADE;
            END
            ${'$'}${'$'};
            """.trimIndent()
        )
        // Плановые RACE для уже существующих регистраций на будущие соревнования (этап 3в дневника).
        // Идемпотентно: существующие строки, в том числе удалённые спортсменом, не трогаются.
        com.competra.data.services.RacePlans.migrateExisting()
    }
    routing {
        route("/api") {
        post("/user/login") {
            val request = call.receive<EmailRequest>()

            // Без этой проверки verify_code создавал бы пустого пользователя для любого email,
            // введённого на экране «Войти» вместо регистрации.
            val userExists = transaction {
                UserService.Users.selectAll().where { UserService.Users.email eq request.email }.singleOrNull() != null
            }
            if (!userExists) {
                call.respond(
                    CommonModel<Any>().also { model ->
                        model.status = 0
                        model.errors = listOf(BaseError(code = 1004, message = "Пользователь с такой электронной почтой не найден. Пожалуйста, зарегистрируйтесь."))
                    }
                )
                return@post
            }

            createAndSendVerificationCode(request.email)
            call.respond(CommonModel<Any>().also { model -> model.status = 1 })
        }

        post("/user/register") {
            val userRequest = call.receive<UserRequest>()

            val emailAlreadyUsed = transaction {
                UserService.Users.selectAll().where { UserService.Users.email eq userRequest.email }.singleOrNull() != null
            }
            if (emailAlreadyUsed) {
                call.respond(
                    CommonModel<Any>().also { model ->
                        model.status = 0
                        model.errors = listOf(BaseError(code = 1001, message = "Данная электронная почта уже используется. Введите новую."))
                    }
                )
                return@post
            }

            if (!userRequest.privacyAccepted) {
                call.respond(
                    CommonModel<Any>().also { model ->
                        model.status = 0
                        model.errors = listOf(BaseError(code = 1002, message = "Необходимо согласие на обработку персональных данных."))
                    }
                )
                return@post
            }

            createAndSendVerificationCode(userRequest.email)
            tempUsers.add(userRequest)
            call.respond(CommonModel<Any>().also { model -> model.status = 1 })
        }

        // 2. Проверка кода
        post("/user/verify_code") {
            val request = call.receive<CodeVerificationRequest>()
            val storedCode = transaction {
                VerificationCodes.selectAll().where { VerificationCodes.email eq request.email }
                    .singleOrNull()?.get(VerificationCodes.code)
            }

            // Ответ в формате CommonModel, как и остальные ветки: раньше здесь был голый
            // {"error": "..."}, клиенты не находили errors[0] и показывали «Unknown error».
            if (storedCode == null || storedCode != request.code) {
                call.respond(
                    CommonModel<Any>().also { model ->
                        model.status = 0
                        model.errors = listOf(BaseError(code = 1005, message = "Неверный или устаревший код. Запросите новый код и введите его из последнего письма."))
                    }
                )
                return@post
            }

            val tempUser = tempUsers.firstOrNull { it.email == request.email }

            val newUserId = UUID.randomUUID().toString()

            val userId = transaction {
                val existing =
                    UserService.Users.selectAll().where { UserService.Users.email eq request.email }.singleOrNull()
                if (existing != null) async { existing[UserService.Users.id] }
                else {
                    async {
                        userService.create(
                            UserEntity(
                                id = newUserId,
                                firstName = tempUser?.firstName ?: "",
                                lastName = tempUser?.lastName ?: "",
                                middleName = "",
                                birthDate = tempUser?.birthDate ?: "",
                                photo = "",
                                phoneNumber = "",
                                email = request.email,
                                privacyAcceptedAt = if (tempUser?.privacyAccepted == true) System.currentTimeMillis() else null,
                                gender = tempUser?.gender,
                            )
                        )
                    }
                }
            }.await()

            // Удаляем использованный код
            transaction { VerificationCodes.deleteWhere { VerificationCodes.email eq request.email } }

            val accessToken = generateAccessToken(userId)
            val refreshToken = generateRefreshToken()

            // Store refresh token in DB
            transaction {
                RefreshTokens.insert {
                    it[token] = refreshToken
                    it[RefreshTokens.userId] = userId
                    it[expiresAt] = System.currentTimeMillis() + 30.days.inWholeMilliseconds
                }
            }

            tempUsers.removeIf { it.email == request.email }

            val user = userService.read(userId)

            val response: CommonModel<AuthResponse> = CommonModel<AuthResponse>().also { model -> model.status = if (user != null) 1 else 0 }
            if (user != null) {
                response.result = AuthResponse(
                    user = UserResponse(
                        id = user.id,
                        firstName = user.firstName,
                        lastName = user.lastName,
                        middleName = user.middleName,
                        birthDate = user.birthDate,
                        gender = user.gender ?: Gender.MALE,
                        avatarUrl = user.photo,
                        avatarCropX = user.avatarCropX,
                        avatarCropY = user.avatarCropY,
                        avatarCropWidth = user.avatarCropWidth,
                        avatarCropHeight = user.avatarCropHeight,
                        phoneNumber = user.phoneNumber,
                        email = user.email,
                        qualification = emptyList(),
                        maxHeartRate = user.maxHeartRate,
                        restingHeartRate = user.restingHeartRate
                    ),
                    token = TokenResponse(accessToken, refreshToken)
                )
            } else {
                response.errors = listOf(BaseError(code = 500, message = "Internal Server Error: User is Null"))
            }


            call.respond(response)
        }

        authenticate("auth-jwt") {
            get("/user/profile") {
                val userId = call.principal<JWTPrincipal>()!!.payload.getClaim("userId").asString()
                val user = userService.read(userId)
                if (user != null) {
                    call.respond(CommonModel<UserResponse>().also {
                        it.status = 1
                        it.result = UserResponse(
                            id = user.id,
                            firstName = user.firstName,
                            lastName = user.lastName,
                            middleName = user.middleName,
                            birthDate = user.birthDate,
                            gender = user.gender ?: Gender.MALE,
                            avatarUrl = user.photo,
                            avatarCropX = user.avatarCropX,
                            avatarCropY = user.avatarCropY,
                            avatarCropWidth = user.avatarCropWidth,
                            avatarCropHeight = user.avatarCropHeight,
                            phoneNumber = user.phoneNumber,
                            email = user.email,
                            qualification = emptyList(),
                            maxHeartRate = user.maxHeartRate,
                            restingHeartRate = user.restingHeartRate
                        )
                    })
                } else {
                    call.respond(CommonModel<Any>().also {
                        it.status = 0
                        it.errors = listOf(BaseError(404, "User not found"))
                    })
                }
            }

            patch("/user/profile") {
                val userId = call.principal<JWTPrincipal>()!!.payload.getClaim("userId").asString()
                val request = call.receive<UserProfileRequest>()
                val current = userService.read(userId)
                if (current == null) {
                    call.respond(CommonModel<Any>().also {
                        it.status = 0
                        it.errors = listOf(BaseError(404, "User not found"))
                    })
                    return@patch
                }
                val updateHeartRate = request.updateHeartRate == true
                val maxHeartRate = if (updateHeartRate) request.maxHeartRate else current.maxHeartRate
                val restingHeartRate = if (updateHeartRate) request.restingHeartRate else current.restingHeartRate
                if (updateHeartRate) {
                    HeartRateProfile.validate(maxHeartRate, restingHeartRate)?.let { message ->
                        call.respond(HttpStatusCode.BadRequest, CommonModel<Any>().also {
                            it.status = 0
                            it.errors = listOf(BaseError(400, message))
                        })
                        return@patch
                    }
                }
                userService.update(userId, UserEntity(
                    id = userId,
                    firstName = request.firstName ?: current.firstName,
                    lastName = request.lastName ?: current.lastName,
                    middleName = request.middleName ?: current.middleName,
                    birthDate = request.birthDate ?: current.birthDate,
                    photo = request.avatarUrl ?: current.photo,
                    phoneNumber = request.phoneNumber ?: current.phoneNumber,
                    email = current.email,
                    avatarCropX = request.avatarCropX ?: current.avatarCropX,
                    avatarCropY = request.avatarCropY ?: current.avatarCropY,
                    avatarCropWidth = request.avatarCropWidth ?: current.avatarCropWidth,
                    avatarCropHeight = request.avatarCropHeight ?: current.avatarCropHeight,
                    privacyAcceptedAt = current.privacyAcceptedAt,
                    gender = request.gender ?: current.gender,
                    maxHeartRate = maxHeartRate,
                    restingHeartRate = restingHeartRate,
                ))
                val updated = userService.read(userId)!!
                participantService.syncRegistrationNames(
                    userId = userId,
                    oldFirstName = current.firstName,
                    oldLastName = current.lastName,
                    newFirstName = updated.firstName,
                    newLastName = updated.lastName,
                )
                call.respond(CommonModel<UserResponse>().also {
                    it.status = 1
                    it.result = UserResponse(
                        id = updated.id,
                        firstName = updated.firstName,
                        lastName = updated.lastName,
                        middleName = updated.middleName,
                        birthDate = updated.birthDate,
                        gender = updated.gender ?: Gender.MALE,
                        avatarUrl = updated.photo,
                        avatarCropX = updated.avatarCropX,
                        avatarCropY = updated.avatarCropY,
                        avatarCropWidth = updated.avatarCropWidth,
                        avatarCropHeight = updated.avatarCropHeight,
                        phoneNumber = updated.phoneNumber,
                        email = updated.email,
                        qualification = emptyList(),
                        maxHeartRate = updated.maxHeartRate,
                        restingHeartRate = updated.restingHeartRate
                    )
                })
            }

            delete("/user/me") {
                val userId = call.principal<JWTPrincipal>()!!.payload.getClaim("userId").asString()
                val user = userService.read(userId)
                if (user == null) {
                    call.respond(CommonModel<Any>().also {
                        it.status = 0
                        it.errors = listOf(BaseError(404, "User not found"))
                    })
                    return@delete
                }

                val ownsCompetitions = transaction {
                    Competitions.selectAll().where { Competitions.ownerId eq userId }.any()
                }
                if (ownsCompetitions) {
                    call.respond(CommonModel<Any>().also {
                        it.status = 0
                        it.errors = listOf(BaseError(
                            code = 1003,
                            message = "Нельзя удалить аккаунт: вы являетесь организатором соревнований. " +
                                "Передайте организацию другому пользователю или удалите свои соревнования."
                        ))
                    })
                    return@delete
                }

                transaction {
                    RefreshTokens.deleteWhere { RefreshTokens.userId eq userId }
                    DeviceTokens.deleteWhere { DeviceTokens.userId eq userId }
                    // RunDetails/BikeDetails/SkiDetails и workout_source_links удаляются каскадно на уровне БД (FK ON DELETE CASCADE).
                    Workouts.deleteWhere { Workouts.userId eq userId }
                    // Подключения часов и сервисов (watch-sync.md, разделы 7.3 и 8) — вместе с аккаунтом.
                    DeviceConnections.deleteWhere { DeviceConnections.userId eq userId }
                    // TeamMembers удаляются каскадно на уровне БД (FK на club_member_id ON DELETE CASCADE).
                    ClubMembers.deleteWhere { ClubMembers.userId eq userId }
                    ClubJoinRequests.deleteWhere { ClubJoinRequests.userId eq userId }
                    // Результаты соревнований — не персональные данные аккаунта, а часть протокола
                    // соревнования: обезличиваем связь с аккаунтом, но не удаляем сам результат.
                    OrienteeringParticipants.update({ OrienteeringParticipants.userId eq userId }) {
                        it[OrienteeringParticipants.userId] = null
                    }
                    VerificationCodes.deleteWhere { VerificationCodes.email eq user.email }
                    UserService.Users.deleteWhere { UserService.Users.id eq userId }
                }

                call.respond(CommonModel<Any>().also { it.status = 1 })
            }
        }

        post("/refresh_token") {
            val request = call.receive<RefreshRequest>()

            val tokenRow = transaction {
                RefreshTokens.selectAll()
                    .where { RefreshTokens.token eq request.refreshToken }
                    .singleOrNull()
            }

            if (tokenRow == null) {
                call.respond(
                    CommonModel<Any>().also { model ->
                        model.status = 0
                        model.errors = listOf(BaseError(401, "Invalid refresh token"))
                    }
                )
                return@post
            }

            if (tokenRow[RefreshTokens.expiresAt] < System.currentTimeMillis()) {
                transaction { RefreshTokens.deleteWhere { RefreshTokens.token eq request.refreshToken } }
                call.respond(
                    CommonModel<Any>().also { model ->
                        model.status = 0
                        model.errors = listOf(BaseError(401, "Refresh token expired"))
                    }
                )
                return@post
            }

            val userId = tokenRow[RefreshTokens.userId]
            val user = userService.read(userId)

            // Rotate refresh token
            transaction { RefreshTokens.deleteWhere { RefreshTokens.token eq request.refreshToken } }
            val newAccessToken = generateAccessToken(userId)
            val newRefreshToken = generateRefreshToken()
            transaction {
                RefreshTokens.insert {
                    it[token] = newRefreshToken
                    it[RefreshTokens.userId] = userId
                    it[expiresAt] = System.currentTimeMillis() + 30.days.inWholeMilliseconds
                }
            }

            val response = CommonModel<AuthResponse>().also { model -> model.status = if (user != null) 1 else 0 }
            if (user != null) {
                response.result = AuthResponse(
                    user = UserResponse(
                        id = user.id,
                        firstName = user.firstName,
                        lastName = user.lastName,
                        middleName = user.middleName,
                        birthDate = user.birthDate,
                        gender = user.gender ?: Gender.MALE,
                        avatarUrl = user.photo,
                        avatarCropX = user.avatarCropX,
                        avatarCropY = user.avatarCropY,
                        avatarCropWidth = user.avatarCropWidth,
                        avatarCropHeight = user.avatarCropHeight,
                        phoneNumber = user.phoneNumber,
                        email = user.email,
                        qualification = emptyList(),
                        maxHeartRate = user.maxHeartRate,
                        restingHeartRate = user.restingHeartRate
                    ),
                    token = TokenResponse(newAccessToken, newRefreshToken)
                )
            } else {
                response.errors = listOf(BaseError(code = 500, message = "Internal Server Error: User is Null"))
            }
            call.respond(response)
        }
        }
    }
}

private fun createAndSendVerificationCode(email: String) {
    val code = (100000..999999).random().toString()

    transaction {
        VerificationCodes.upsert(
            VerificationCodes.email,
            body = {
                it[VerificationCodes.email] = email
                it[VerificationCodes.code] = code
                it[VerificationCodes.createdAt] = LocalDateTime.now()
            },
            /*where = {
                        VerificationCodes.email eq request.email
                    }*/
        )
    }

    sendVerificationCode(email, code)
//            call.respond(mapOf("message" to "Verification code sent"))
}

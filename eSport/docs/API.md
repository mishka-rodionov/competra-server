# API — список эндпоинтов

Полный перечень HTTP/WebSocket-эндпоинтов сервера. **Обновляется при каждом добавлении, изменении
или удалении эндпоинта** (см. правило в `CLAUDE.md`).

## Общее

- Базовый префикс API — `/api` (прод: `https://api.competra.ru/api/...`).
- Все ответы обёрнуты в `CommonModel<T>`: `{"status": 1|0, "result": ..., "errors": [{code, message}]}`.
- 🔒 — требуется JWT (`Authorization: Bearer <accessToken>`, блок `authenticate("auth-jwt")`),
  `userId` берётся из claim токена. Без пометки — публичный эндпоинт.
- Конфликт версий при upsert (server-wins) → HTTP 409 с текущей серверной записью в `result`
  (обрабатывается глобально в `StatusPages.kt`).
- Rate-limit задаётся в `nginx/conf.d/competra.conf` (auth — 5/мин, `save/*` и live-экраны — свои зоны,
  остальное `/api/` — 60/мин).

## Служебные (вне `/api`)

| Метод | Путь | Описание | Где |
|---|---|---|---|
| GET | `/health` | Liveness: процесс жив | `HealthCheck.kt` |
| GET | `/health/ready` | Readiness: БД отвечает (503, если нет) | `HealthCheck.kt` |
| GET | `/openapi` | OpenAPI / Swagger UI | `HTTP.kt` |
| WS | `/ws` | Тестовый echo-сокет (в проде nginx не проксирует) | `Sockets.kt` |
| GET | `/rabbitmq` | Тестовая публикация в `test-exchange` (в проде nginx не проксирует) | `Frameworks.kt` |

## Пользователь и авторизация — `data/database/Databases.kt`

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| POST | `/api/user/login` | `EmailRequest` | Отправить код подтверждения на email |
| POST | `/api/user/register` | `UserRequest` | Регистрация, отправка кода на email |
| POST | `/api/user/verify_code` | `CodeVerificationRequest` | Проверка кода → access + refresh токены |
| POST | `/api/refresh_token` | `RefreshRequest` | Обновление access-токена по refresh-токену |
| GET 🔒 | `/api/user/profile` | — | Профиль текущего пользователя |
| PATCH 🔒 | `/api/user/profile` | `UserProfileRequest` | Обновить профиль. Смена имени/фамилии переносится в регистрации пользователя на ещё не стартовавшие соревнования, если ФИО участника совпадает со старым ФИО профиля |
| DELETE 🔒 | `/api/user/me` | — | Удалить аккаунт (участники обезличиваются, результаты сохраняются; тренировки и подключения часов удаляются) |
| POST 🔒 | `/api/user/device-sync-consent` | — | Согласие на получение данных с часов и сервисов (`users.device_sync_consent_at`, `watch-sync.md`, раздел 8). Ответ — `{consentAt}`; повторный вызов время первого согласия не меняет. `data/routing/DeviceConnectionRouting.kt` |
| DELETE 🔒 | `/api/user/device-sync-consent` | — | Отозвать согласие: все подключения часов и сервисов удаляются, полученные тренировки остаются |

Профиль (`UserResponse`, snake_case) — только в ответах владельцу аккаунта (`verify_code`, `refresh_token`,
`GET`/`PATCH /user/profile`). Поля пульса: `max_heart_rate`, `resting_heart_rate` (`Int?`, уд/мин) — для
пульсовых зон дневника. В публичные ответы (участники, результаты, клубы) не попадают.

`PATCH /user/profile` меняет ЧСС, только если передано `"update_heart_rate": true`: тогда `max_heart_rate` и
`resting_heart_rate` заменяются переданными значениями (`null` сбрасывает). Без флага ЧСС не меняются. Проверка:
каждое значение 30–250, покоя < макс; иначе HTTP 400 и `errors[0].message` с текстом для пользователя.

## Загрузка файлов — `Routing.kt`

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| POST 🔒 | `/api/upload/file` | multipart: файл + `type` (по умолчанию `avatar`) | Загрузка файла → `UploadResponse(url)` |

## Ориентирование — `data/routing/OrienteeringRouting.kt`

### Публичные

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| GET | `/api/event/orienteering/competitions/public` | query: `kind_of_sports[]`, `statuses[]`, `date_from`, `date_to`, `includeTest`, `query`, `page`, `limit` | Публичный список соревнований с фильтрами и пагинацией |
| GET | `/api/event/orienteering/competitions/public/{id}` | query: `userId` (опц.); необязательный Bearer-токен | Детали соревнования (`CompetitionDetailResponse`); `id` — UUID или legacy-число. `viewerIsOrganizer` — пользователь из токена организатор соревнования (любая роль), иначе `false` |
| GET | `/api/event/orienteering/competitions/{id}/team-standings` | — | Командный зачёт (`TeamStandingsResponse`): зачёт в каждой группе и общие (MEN/WOMEN/ALL), вычисляется из результатов; `result = null`, если зачёт не включён (`teamScoring` соревнования) |
| GET | `/api/event/orienteering/competitions/{id}/standings` | — | Итог соревнования с заходами (`RunStandingsResponse`): `runs` и по группам `runIds` (заходы группы по сетке) и `rows` — участник, `status` (FINISHED — все зачётные заходы финишированы, иначе «худший»: DSQ > OVERTIME > DNF > DNS), `totalSeconds` (сумма время + штраф финишированных зачётных заходов), `rank` (только FINISHED и не вне конкурса; равные суммы делят место), `runs[]` — статус, время, штраф и место в каждом заходе. `result = null`, если заходов нет. Лабиринт, docs/specs/labyrinth.md |
| GET | `/api/event/orienteering/runs` | query: `competitionId` | Заходы соревнования (без удалённых, по `orderIndex`) и сетка «группа × заход → дистанция» (`CompetitionRunsResponse`: `runs[]` — `id`, `orderIndex`, `title`, `counted`; `groupDistances[]` — `runId`, `groupId`, `distanceId`). Пустые списки — соревнование без заходов |
| GET | `/api/event/orienteering/competitions/{id}` | — | Orienteering-часть соревнования по UUID |
| GET | `/api/event/orienteering/participants` | query: `groupId` | Участники группы |
| GET | `/api/event/orienteering/participants/competition` | query: `competitionId` | Участники соревнования |
| GET | `/api/event/orienteering/participantGroups` | query: `competitionId` | Группы соревнования |
| GET | `/api/event/orienteering/results/competition` | query: `competitionId` | Результаты соревнования |
| GET | `/api/event/orienteering/organizers` | query: `competitionId` | Организаторы соревнования (с ролями) |
| GET | `/api/event/orienteering/distances` | query: `competitionId`; необязательный Bearer-токен | Дистанции соревнования (КП, очки, координаты). До старта не-организатору `mapUrl`, углы карты и координаты КП/старта/финиша приходят `null`; `hasMap` — прикреплена ли карта |

### Под JWT 🔒

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| POST | `/api/event/orienteering/save/competitions` | `OrienteeringCompetitionRequest` | Upsert соревнования (conflict-check по `orient.updatedAt` → 409); `teamScoring`: `null` — не менять, `{enabled:false}` — выключить. `isFinishRegistration` (режим «Регистрация на финише», в ответах соревнования и деталях события): `null` — не менять, у нового — `false`. Политики КВ по виду дистанции: `timeOvertimePolicy` (места по времени: `IGNORE`/`DISQUALIFY`) и `scoreOvertimePolicy` (по баллам: + `SCORE_PENALTY`); `null` — не менять, тогда legacy `overtimePolicy` обновляет политику вида формата по умолчанию. В ответах (и в деталях события) приходят все три: `overtimePolicy` = политика для формата соревнования по умолчанию. Лабиринт и переиспользование чипов: `discipline` (`CLASSIC`/`LABYRINTH`), `runsAggregation` (`SUM`), `mispunchPolicy` (`DISQUALIFY`/`PENALTY`) + `mispunchPenaltySeconds` (сохраняется только вместе с `mispunchPolicy`), `chipReuse` (bool); `null` — не менять, у нового — `CLASSIC`/`SUM`/`DISQUALIFY`/`false`; в ответах приходят всегда. В деталях события (`competitions/public/{id}`) те же поля плюс `hasRuns` — есть ли заходы. Публикация результатов (`resultsStatus` → `PRELIMINARY`/`OFFICIAL`) отклоняется с 422, если у групп с отметками чипа (`split_times`) не назначена дистанция — в `errors` список групп |
| GET | `/api/event/orienteering/competitions` | — | Соревнования, созданные пользователем. В `competition` (как и во всех ответах с `CompetitionResponse`) есть `organizerName` — организатор (ФИО); клиент обязан возвращать его в `save/competitions`, иначе upsert его затрёт |
| GET | `/api/event/orienteering/competitions/registered` | — | Соревнования, на которые пользователь зарегистрирован |
| DELETE | `/api/event/orienteering/competitions/{id}` | — | Удалить соревнование |
| POST | `/api/event/orienteering/save/participantGroup` | `List<ParticipantGroupRequest>` | Upsert групп. `distanceId` необязателен: `null` (или `0` от старых клиентов) — дистанция ещё не назначена, в ответах приходит `null` |
| DELETE | `/api/event/orienteering/participantGroups/{id}` | — | Удалить группу |
| POST | `/api/event/orienteering/save/organizers` | `List<OrganizerRequest>` | Upsert организаторов |
| DELETE | `/api/event/orienteering/organizers/{id}` | — | Удалить организатора |
| POST | `/api/event/orienteering/save/participant` | `OrienteeringParticipantRequest` | Upsert одного участника. `isOutOfCompetition` (опц.) — участник вне конкурса (ВК): результат без места (`rank = null`), не идёт в командный зачёт и рейтинг; `null` — не менять (у нового участника — `false`). Смена флага или группы пересчитывает места в группах участника. В ответах участника поле есть всегда |
| POST | `/api/event/orienteering/save/participants` | `List<OrienteeringParticipantRequest>` | Upsert участников пачкой (правила `isOutOfCompetition` — как у `save/participant`) |
| DELETE | `/api/event/orienteering/participants/{id}` | — | Удалить участника. После старта соревнования — 422 («отметьте как «Не стартовал»»), кроме режима «Регистрация на финише» (`isFinishRegistration`): там участник удаляется вместе со своими результатами, места в группах пересчитываются |
| GET | `/api/event/orienteering/participants/history` | query: `excludeCompetitionId` (опц.) | История участников организатора (`List<ParticipantHistoryResponse>`: `id`, `userId`, `firstName`, `lastName`, `groupName`, `commandName`, `competitionId`, `competitionDate`) — все участия в соревнованиях, где пользователь `ownerId`, без тестовых и без `excludeCompetitionId`. Подсказки при ручном добавлении участника; склейку людей и поиск делает клиент |
| POST | `/api/event/orienteering/save/result` | `OrienteeringResultRequest` | Upsert одного результата. `isStatusManual` (статус выставлен организатором вручную — пересчёт КВ его не перетирает) и `readAt` (время считывания чипа на финише, Unix ms): `null` — не менять; в ответах приходят всегда (`false` / `null`). `rank` из запроса сервер пересчитывает по группе (у соревнования с заходами — внутри группы и захода): равные результаты делят место (1, 1, 3), участники вне конкурса места не получают. `runId` — заход (`null` — соревнование без заходов); у одного участника один результат на заход: новый результат того же захода с другим `id` заменяет прежний. `chipNumber` (каким чипом бежали) и `chipClearTime` (время очистки чипа, Unix ms): `null` — не менять; в ответах (и в `results/competition`) приходят всегда |
| POST | `/api/event/orienteering/save/results` | `List<OrienteeringResultRequest>` | Upsert результатов пачкой |
| DELETE | `/api/event/orienteering/results/{id}` | — | Удалить результат |
| POST | `/api/event/orienteering/save/runs` | `SaveCompetitionRunsRequest` `{competitionId, runs: [{id, orderIndex, title, counted}], groupDistances: [{runId, groupId, distanceId}]}` | Заходы и сетка соревнования целиком (право `MANAGE_GROUPS`): заходы из запроса — upsert (`id` — клиентский UUID), отсутствующие помечаются удалёнными (их результаты в итог не идут), сетка заменяется; места пересчитываются. 422 — в сетке группа/дистанция другого соревнования или заход не из запроса. Ответ — `CompetitionRunsResponse` |
| GET | `/api/event/orienteering/chip-assignments` | query: `competitionId` | Привязки чипов соревнования (`ChipAssignmentResponse[]`, без удалённых, по `issuedAt`): `id`, `chipNumber`, `participantId`, `runId`, `issuedAt`, `issuedWhere` (`START`/`FINISH`/`MANUAL`), `releasedAt` (`null` — чип у участника), `releaseReason` (`READ`/`MANUAL`/`REASSIGNED`), `resultId`. Право `MANAGE_RESULTS`. Переиспользование чипов, docs/specs/chip-reuse.md |
| POST | `/api/event/orienteering/save/chip-assignments` | `List<ChipAssignmentRequest>` | Upsert привязок пачкой (`MANAGE_RESULTS`). Закрытие необратимо: закрытую на сервере привязку старый снимок не открывает. После сохранения сервер восстанавливает инварианты: у чипа одна активная привязка (остаётся поздняя по `issuedAt`, остальные закрываются `REASSIGNED` временем её выдачи), у участника одна активная на заход (`MANUAL`). Ответ — все привязки затронутых соревнований |
| POST | `/api/event/orienteering/save/distances` | `List<DistanceRequest>` | Upsert дистанций. Поля карты, координаты старта/финиша и КП без координат = «не трогать» (у КП координаты берутся из сохранённого КП с тем же номером). Формат дистанции `direction` (`FORWARD`/`BY_CHOICE`/`MARKING`) и `byChoiceMode` (`SCORE`/`MIN_CONTROLS`): `"INHERIT"` — как у соревнования, `null` — не менять; в ответах `null` = как у соревнования. Смена формата пересчитывает места в группах дистанции. Новый `mapUrl` вместо старого — старый файл удаляется из хранилища, если на него не ссылается другая дистанция |
| DELETE | `/api/event/orienteering/distances/{id}` | — | Удалить дистанцию |
| POST | `/api/event/orienteering/import/courses` | multipart: IOF XML-файл + `competitionId` | Импорт дистанций из IOF XML (Mapper) через `IOFXmlParser`; из `<Extensions>` берутся обязательные КП (`Required`) и минимум КП (`FreeOrder minControls`) |
| POST | `/api/event/orienteering/register` | `RegisterParticipantRequest` | Самостоятельная регистрация пользователя на соревнование (`commandName` ≤ 200 символов, необязательный `teamId` своей клубной команды) |
| DELETE | `/api/event/orienteering/register/{competitionId}` | — | Отмена своей регистрации |

Права на save/delete проверяются по ролям организаторов (MAIN/JUDGE/SECRETARY/COURSE_SETTER/OTHER).

Формат дистанции: эффективный формат группы = формат её дистанции ?: формат соревнования (группа без дистанции — соревнования). Места и политика КВ считаются по нему. В деталях события у групп — эффективные `direction`/`byChoiceMode`, у события — `isMixedFormat` (есть дистанция с форматом, отличным от соревнования). Спека — `competra-android/docs/specs/per-distance-format.md`.

### Команда при регистрации — `data/routing/RegistrationTeamRouting.kt` 🔒

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| GET | `/api/event/orienteering/competitions/{id}/registration-team-options` | — | Мои клубные команды по виду спорта соревнования (подпись «Клуб (Команда)»), подписи команд из протокола и `suggestedCommandName` для автоподстановки |
| GET | `/api/clubs/match` | query: `name` | Клубы, чьё название совпадает с введённой подписью команды (без учёта регистра), где пользователь не состоит — для подсказки «вступить в клуб» |

У участника хранится текст `commandName` (подпись в протоколе) и nullable `team_id` (ссылка на `teams`, `ON DELETE SET NULL`). `team_id` ставится только при самостоятельной регистрации; при сохранении участника организатором ссылка сохраняется, пока не изменилась подпись (без учёта регистра и пробелов).

## Привязка участников к аккаунтам — `data/routing/ParticipantLinkRouting.kt` 🔒

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| GET | `/api/event/orienteering/link-requests/suggestions` | — | Непривязанные участники, похожие на текущего пользователя |
| POST | `/api/event/orienteering/link-requests` | `CreateParticipantLinkRequest` | Создать заявку на привязку (пуш организаторам) |
| GET | `/api/event/orienteering/link-requests/mine` | — | Мои заявки |
| GET | `/api/event/orienteering/link-requests/competition` | query: `competitionId` | Заявки по соревнованию (для организатора) |
| GET | `/api/event/orienteering/link-requests/pending-counts` | — | `competitionId → число PENDING-заявок` по соревнованиям, где пользователь управляет участниками |
| PUT | `/api/event/orienteering/link-requests/{id}` | `ReviewParticipantLinkRequest` | Одобрить/отклонить заявку |
| DELETE | `/api/event/orienteering/link-requests/{id}` | — | Отозвать свою заявку |
| POST | `/api/event/orienteering/participants/{id}/unlink` | — | Отвязать участника от аккаунта |
| GET | `/api/event/orienteering/participants/{id}/link-candidates` | query: `query` (по умолчанию — фамилия участника, ≥2 символов) | Аккаунты, к которым организатор может привязать участника (`LinkCandidateResponse[]`, до 20; без email/телефона; `nameMatches`, `eligibilityWarning`, `alreadyInCompetition`). Нужно право `MANAGE_PARTICIPANTS` |
| POST | `/api/event/orienteering/participants/link` | `OrganizerLinkParticipantsRequest` `{userId, participantIds}` | Организатор сам привязывает участников к аккаунту, без заявки. Всё или ничего: `MANAGE_PARTICIPANTS` на каждое соревнование, 422 — участник привязан к другому / у аккаунта уже есть участник в соревновании. PENDING-заявки на участника закрываются (своя — APPROVED, чужие — REJECTED), пользователю пуш `participant_link_reviewed`. Ответ `{updatedCount}` |
| POST | `/api/event/orienteering/participants/rename` | `RenameParticipantsRequest` `{participantIds, firstName, lastName}` | Привести непривязанных участников к одному ФИО (422 для привязанных). `MANAGE_PARTICIPANTS` на каждое соревнование. Ответ `{updatedCount}` |

## Клубы — `data/routing/ClubsRouting.kt`

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| GET | `/api/clubs` | query: `query`, `page`, `limit` | Поиск клубов |
| GET | `/api/clubs/{id}` | — | Клуб по id |
| GET | `/api/clubs/{id}/members` | — | Члены клуба |
| POST 🔒 | `/api/clubs` | `CreateClubRequest` | Создать клуб |
| GET 🔒 | `/api/clubs/mine` | — | Мои клубы |
| PUT 🔒 | `/api/clubs/{id}` | `UpdateClubRequest` | Обновить клуб |
| DELETE 🔒 | `/api/clubs/{id}` | — | Удалить клуб |
| DELETE 🔒 | `/api/clubs/{id}/members/{userId}` | — | Исключить члена клуба / выйти |
| PUT 🔒 | `/api/clubs/{id}/members/{userId}/role` | `ChangeRoleRequest` | Сменить роль члена клуба |
| POST 🔒 | `/api/clubs/{id}/join-requests` | — | Подать заявку на вступление |
| GET 🔒 | `/api/clubs/{id}/join-requests` | — | Заявки на вступление в клуб |
| GET 🔒 | `/api/clubs/join-requests/mine` | — | Мои заявки на вступление |
| PUT 🔒 | `/api/clubs/{id}/join-requests/{requestId}` | `ReviewJoinRequestRequest` | Рассмотреть заявку |

## Команды — `data/routing/TeamsRouting.kt`

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| GET | `/api/clubs/{clubId}/teams` | — | Команды клуба |
| GET | `/api/teams/{id}` | — | Команда по id |
| GET | `/api/teams/{id}/members` | — | Состав команды |
| POST 🔒 | `/api/clubs/{clubId}/teams` | `CreateTeamRequest` | Создать команду |
| PUT 🔒 | `/api/teams/{id}` | `UpdateTeamRequest` | Обновить команду |
| DELETE 🔒 | `/api/teams/{id}` | — | Удалить команду |
| POST 🔒 | `/api/teams/{id}/members` | `AddTeamMemberRequest` | Добавить члена клуба в команду |
| DELETE 🔒 | `/api/teams/{id}/members/{clubMemberId}` | — | Убрать из команды |
| PUT 🔒 | `/api/teams/{id}/members/{clubMemberId}/role` | `ChangeTeamMemberRoleRequest` | Сменить роль в команде |

## Рейтинги — `data/routing/RatingRouting.kt`

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| GET | `/api/ratings` | query: `query`, `page`, `limit` | Поиск рейтингов |
| GET | `/api/clubs/{clubId}/ratings` | — | Рейтинги клуба |
| GET | `/api/ratings/{id}` | — | Рейтинг по id |
| GET | `/api/ratings/{id}/competitions` | — | Соревнования, входящие в рейтинг |
| GET | `/api/ratings/{id}/competitions/{competitionId}/mapping-suggestions` | — | Подсказки маппинга групп соревнования на группы рейтинга |
| GET | `/api/ratings/{id}/standings` | query: `groupId` | Таблица рейтинга по группе. Строка склеивается по `user:<userId>`, иначе `guest:<фамилия>:<имя>` (регистр, ё/е и пробелы нормализуются); в строке `userId`, `firstName`, `lastName`, в `breakdown[]` — `participantId`; `possibleDuplicates` — группы `participantKey`, похожих на одного человека (та же фамилия, имя «М.» ~ «Михаил») |
| POST 🔒 | `/api/clubs/{clubId}/ratings` | `CreateRatingRequest` | Создать рейтинг |
| PUT 🔒 | `/api/ratings/{id}` | `UpdateRatingRequest` | Обновить рейтинг |
| DELETE 🔒 | `/api/ratings/{id}` | — | Удалить рейтинг |
| POST 🔒 | `/api/ratings/{id}/competitions` | `AddCompetitionToRatingRequest` | Добавить соревнование в рейтинг |
| DELETE 🔒 | `/api/ratings/{id}/competitions/{competitionId}` | — | Убрать соревнование из рейтинга |
| PUT 🔒 | `/api/ratings/{id}/competitions/{competitionId}/mapping` | `SetGroupMappingRequest` | Сохранить маппинг групп |
| POST 🔒 | `/api/ratings/{id}/standings/merge` | `MergeStandingsRequest` `{ratingGroupId, targetKey, sourceKeys}` | Объединить дубли: основная строка — аккаунт → участники остальных строк привязываются к нему (как `participants/link`); обе без аккаунта → переименовываются в ФИО основной (как `participants/rename`). 422: два аккаунта / основная без аккаунта при источнике-аккаунте. Права — `MANAGE_PARTICIPANTS` на каждое затронутое соревнование. Ответ `{updatedCount}` |

## Тренировочный дневник — `data/routing/DiaryRouting.kt` 🔒

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| POST | `/api/diary/workouts` | `List<WorkoutRequest>` | Upsert тренировок (без server-wins/409) |
| GET | `/api/diary/workouts` | `includeDeleted` (опц., `true`) | Тренировки пользователя. С `includeDeleted=true` — ещё надгробия удалённых (`isDeleted: true`) для синка телефона; без параметра — только живые (веб, старые версии приложения) |
| DELETE | `/api/diary/workouts/{id}` | — | Мягкое удаление (`isDeleted`): строка остаётся надгробием, трек, пульс, заметка и привязка к плану стираются. Upsert удалённой тренировки её не восстанавливает — в ответе надгробие |
| POST | `/api/diary/training-courses` | `List<TrainingCourseRequest>` | Upsert тренировочных дистанций (без server-wins/409), ответ — в том же порядке |
| GET | `/api/diary/training-courses` | — | Тренировочные дистанции пользователя, **включая удалённые** (`isDeleted: true`) — для синка |
| GET | `/api/diary/training-courses/{id}` | — | Одна своя дистанция (и удалённая — для разбора старой тренировки); чужая — 404 |
| DELETE | `/api/diary/training-courses/{id}` | — | Мягкое удаление (`isDeleted`), тренировки по дистанции и их разборы остаются |
| POST | `/api/diary/planned-sessions` | `List<PlannedSessionRequest>` | Upsert плановых тренировок (без server-wins/409), ответ — в том же порядке. Неверная `plannedDate` — 400. Удалённая плановая правкой не восстанавливается — в ответе надгробие |
| GET | `/api/diary/planned-sessions` | `from`, `to` (`YYYY-MM-DD`, опц., включительно) | Плановые пользователя, **включая удалённые** (`isDeleted: true`) — для синка. Неверный формат — 400 |
| DELETE | `/api/diary/planned-sessions/{id}` | — | Мягкое удаление; привязанные тренировки остаются, ссылка `plannedSessionId` у них обнуляется |
| POST | `/api/diary/seasons` | `List<SeasonRequest>` | Upsert сезонов (без 409), ответ — в том же порядке. Пустое `title`, неверные даты (`YYYY-MM-DD`, начало ≤ конца, не длиннее двух лет) — 400. Удалённый правкой не восстанавливается |
| GET | `/api/diary/seasons` | — | Сезоны пользователя, **включая удалённые** — для синка |
| DELETE | `/api/diary/seasons/{id}` | — | Мягкое удаление; блоки сезона остаются вне сезона (`seasonId = null`) |
| POST | `/api/diary/training-blocks` | `List<TrainingBlockRequest>` | Upsert блоков плана (без 409). Даты приводятся к целым неделям (пн–вс); больше 8 недель или незнакомая `phase` — 400. Пересечения не проверяются |
| GET | `/api/diary/training-blocks` | `from`, `to` (`YYYY-MM-DD`, опц.) | Блоки, пересекающие отрезок, **включая удалённые** |
| DELETE | `/api/diary/training-blocks/{id}` | — | Мягкое удаление |
| POST | `/api/diary/plan-templates` | `List<PlanTemplateRequest>` | Upsert шаблонов недели (без 409). Пустое `title` — 400; плановые с днём недели вне 1–7 или без вида спорта отбрасываются, не больше 50. Удалённый правкой не восстанавливается |
| GET | `/api/diary/plan-templates` | — | Шаблоны пользователя, **включая удалённые** |
| DELETE | `/api/diary/plan-templates/{id}` | — | Мягкое удаление |
| GET | `/api/diary/race-results` | `from`, `to` (`YYYY-MM-DD`, опц.) | Результаты пользователя на соревнованиях Competra с опубликованными результатами (`RaceResultResponse`: `competitionId`, `competitionTitle`, `date`, `participantId`, `groupName`, `status`, `rank`, `rankedCount`, `timeSeconds`, `gapSeconds`, `totalScore`, `resultLine`, `resultUrl`). Только свои. Неверный формат — 400 |
| GET | `/api/diary/connections` | — | «Часы и сервисы» (`watch-sync.md` в competra-android, этап И1): `DeviceConnectionsResponse { consentAt, connections }` — время согласия на данные с часов (`null` — нет) и подключения `{provider, status, lastSyncAt, lastError, deviceLabel, skippedCount, connectedAt, updatedAt}`. Без токенов |
| PUT | `/api/diary/connections/health-connect` | `HealthConnectStateRequest` | Телефон сообщает состояние Health Connect — для показа в вебе: `status` (`ACTIVE` / `ERROR`, иное — `ACTIVE`), `lastSyncAt` (Unix ms; будущее — обрезается до «сейчас», `null` — прошлое значение остаётся), `lastError` (код `NO_PERMISSION` / `ROUTE_CONSENT` / `NETWORK` / `PARSE_ERROR`, текст не сохраняется), `deviceLabel` (модель телефона, до 100 символов), `skippedCount`. Первое сообщение создаёт подключение. Без согласия — 403 `CONSENT_REQUIRED` |
| DELETE | `/api/diary/connections/{provider}` | `health-connect` / `polar` | Отключить канал; полученные тренировки остаются. Незнакомый провайдер — 404 |
| POST | `/api/diary/import` | multipart, поле `file` (до 20 МБ) | Разбор файла тренировки FIT / GPX / TCX → `WorkoutImportResponse` (черновики), **ничего не сохраняет** — веб показывает экран проверки и сохраняет обычным `POST /diary/workouts`. Ошибка разбора — 422, код в `errors[0].message`: `UNSUPPORTED_FORMAT` / `CORRUPTED` / `NO_TIME` (маршрут без времени) / `NO_ACTIVITY`; больше 20 МБ — 413 `FILE_TOO_LARGE`; без файла — 400 |

`WorkoutRequest` / `WorkoutResponse` (camelCase): `workoutId`/`id`, `sportType` (`RUNNING` / `CYCLING` / `SKIING` /
`ORIENTEERING` / `STRENGTH` — «Сила / ОФП», без трека и дистанции / `WALKING_HIKING` — «Ходьба / поход» / `OTHER` —
«Другое»: плавание, йога и прочее с часов; сервер значение не проверяет, клиенты незнакомые виды пропускают), `status` (`COMPLETED` / `IN_PROGRESS`; `PLANNED` — устаревший, такие тренировки
сервер при старте переводит в плановые, см. ниже), `scheduledDate`, `startedAt`,
`durationSeconds`, `distanceMeters`, `elevationGainMeters`, `notes`, `trackEncoded`, `runDetails`/`bikeDetails`/`skiDetails`,
в ответе — `updatedAt`. Пульс (BLE-пульсометр, только владелец):

- `heartRateEncoded: String?` — отсчёты `tOffsetSec:bpm` через `;`, смещение в секундах от `startedAt`
  (`domain/diary/HeartRateCodec.kt`, копии в Android и web);
- `avgHeartRate: Int?`, `maxHeartRate: Int?` — средний и максимальный пульс. Если передана строка пульса,
  сервер пересчитывает их по ней; без строки сохраняет присланные значения в диапазоне 25–240.

Тренировка азимута (`docs/specs/azimuth-training.md` в competra-android):

- `trainingKind: "REGULAR" | "AZIMUTH"` — у обычной тренировки поля ниже не сохраняются. Азимутная тренировка —
  вид спорта `ORIENTEERING` (записанные раньше бегом/лыжами переведены при старте сервера); Запрос **без**
  `trainingKind` (веб-редактор, версии приложения до тренировки азимута) поля азимута и итоги перегонов не
  меняет — правка заметки не сотрёт разбор; новая тренировка без поля — `REGULAR`;
- `trainingCourseId: Long?` — серверный id тренировочной дистанции **того же** пользователя (чужая или
  несуществующая — сохраняется `null`; при удалении строки дистанции — `ON DELETE SET NULL`);
- `azimuthMode: "BLIND" | "CORRIDOR" | "COACH"`, `corridorHalfWidthMeters: Int?` (10–50, вне диапазона — обрезается),
  `medianGpsAccuracyMeters: Double?` — медиана точности GPS за тренировку;
- `azimuthLegs: List<AzimuthLegResult>` — итоги перегонов, посчитанные телефоном во время бега; в запросе
  заменяют сохранённые целиком (`null` / нет поля — не трогать). Поля: `legIndex` (перегон от точки `legIndex` к `legIndex + 1`), `fromLabel`,
  `toLabel`, `lengthMeters`, `durationSeconds`, `maxDeviationMeters` / `meanDeviationMeters` (со знаком:
  `+` справа от линии, `−` слева), `rmsDeviationMeters`, `finishMissMeters` (`null` — КП пропущен),
  `angularErrorDeg`, `outOfCorridorSeconds`, `searchSeconds`, `isSkipped`, `hasPoorGps`,
  `startOffsetSeconds` / `endOffsetSeconds` — начало и конец перегона в секундах от `startedAt`.

План и факт (`docs/specs/training-plan.md` в competra-android, этап 2):

- `plannedSessionId: Long?` — серверный id плановой тренировки **того же** пользователя, не удалённой (иначе
  сохраняется `null`). Одна плановая — не больше одной тренировки: привязка переносит ссылку, у других
  тренировок с этой плановой она обнуляется;
- `workoutType: String?` — тип тренировки (`EASY` / `LONG` / `TEMPO` / `INTERVALS` / `TECHNIQUE` / `STRENGTH` /
  `RECOVERY` / `RACE` / `OTHER`), неизвестное значение — `null`;
- `rpe: Int?` — субъективная тяжесть 1–10 (вне шкалы — `null`). Нагрузку (sRPE, TRIMP) считают клиенты;
- в ответе — `isDeleted` (надгробие, см. `GET ?includeDeleted=true`).

Клиент, не знающий этих полей (версии приложения до плана тренировок), при правке тренировки сбросит их в `null`.

Старты в плане (`docs/specs/training-plan-stages-3-4.md` в competra-android, этап 3в):

- `source: String?` — откуда тренировка: `APP` (записана телефоном) / `MANUAL` / `FILE` / `COMPETITION`; `null` в запросе —
  не менять. `COMPETITION`, `externalId` (id участника) и `sourceCompetitionId` ставит только сервер — у тренировки-старта
  правка с клиента их не снимает, а первая строка заметки (строка результата «3 место из 27 · 42:15 · +3:40 · М21»)
  возвращается, если клиент её убрал;
- **тренировки-старты** сервер создаёт сам: при первой публикации результатов (`resultsStatus` NOT_PUBLISHED →
  PRELIMINARY/OFFICIAL, задним числом — нет), при каждой публикации, при сохранении и удалении результатов групп и при
  привязке участника к аккаунту. Тренировка `ORIENTEERING` / `RACE`: старт, время, длина и набор дистанции группы,
  заметка с результатом, привязка к плановой RACE дня старта. Выполненная тренировка ориентирования, пересекающаяся со
  стартом (± 30 мин), дополняется результатом вместо новой. Удалённая спортсменом не восстанавливается, DNS тренировки не
  получает. Повторная синхронизация меняет только время, дистанцию и строку результата (у дополненной тренировки —
  только строку), RPE, тип и привязку не трогает. Онлайн-трек участника (склеенные сессии) подтягивается в фоне у
  процесса трекинга по `TRACKING_INTERNAL_URL`, если своего трека нет.

Импорт файлов и круги (`docs/specs/training-plan-stages-3-4.md` в competra-android, этап 4а):

- `laps: List<WorkoutLap>?` — круги тренировки (таблица `workout_laps`); в запросе заменяют сохранённые целиком
  (`null` / нет поля — не трогать: веб-редактор и старые версии приложения), в ответе — всегда, по порядку. Поля:
  `lapIndex` (с 0, уникален), `stepIndex` (шаг структуры плановой, этап 4б; `null`), `startOffsetSeconds` /
  `endOffsetSeconds` — секунды от `startedAt` (у тренировки-старта начало бывает < 0: часы включили до старта по
  чипу), `distanceMeters`, `avgHeartRate`, `avgPaceSecPerKm` (по времени в движении круга), `targetShare` (0–100, этап
  4б), `isManual` (круг кнопкой). Отрицательный `lapIndex`, конец раньше начала и повтор номера отбрасываются, не
  больше 2000 кругов. У удалённой тренировки круги стираются вместе с треком и пульсом;
- импортированная тренировка — `source = FILE` (у тренировки-старта при замене трека из файла остаётся `COMPETITION`).

Синхронизация с часов (`docs/specs/watch-sync.md` в competra-android, этап И1 — Health Connect):

- `source` — ещё `HEALTH_CONNECT` (тренировка с часов, прочитанная телефоном из Health Connect) и `POLAR` (облако Polar,
  этап И2; ставит только сервер, как `COMPETITION`);
- `sourceApp: String?` — кто записал тренировку у источника: «Garmin Connect», «Polar Flow», «Samsung Health» (до 100
  символов); `null` в запросе — не менять;
- `sourceLinks: [{source, externalId}]` — все внешние id тренировки (таблица `workout_source_links`, ключ
  `(user_id, source, external_id)` — одна тренировка на внешний id). В ответе — все связи, в том числе `COMPETITION` → id
  участника у тренировки-старта. В запросе клиент шлёт только `HEALTH_CONNECT` (id записи Health Connect,
  `metadata.id`): список заменяет связи Health Connect тренировки целиком, связи других источников из запроса
  игнорируются, `null` / нет поля — не трогать. Id, уже связанный с другой тренировкой, переходит к этой (объединение на
  телефоне). Запрос **без** `workoutId` с уже известным id обновляет найденную тренировку, а удалённую не восстанавливает
  — в ответе надгробие (так удалённая спортсменом тренировка с часов не появляется снова);
- `externalId` в ответе — копия связи основного источника (`COMPETITION` — id участника, `HEALTH_CONNECT` — id записи).
  Поиск и уникальность внешних id — только по `workout_source_links`; при старте сервера существующие `external_id`
  переносятся туда (идемпотентно), прежний уникальный индекс `uq_workouts_external` удаляется;
- тренировка ориентирования с часов, пересекающаяся со стартом, становится тренировкой-стартом, как тренировка телефона:
  источник — `COMPETITION`, связь Health Connect остаётся.

Интенсивность без пульсометра (`docs/specs/training-plan-stages-3-4.md` в competra-android, этап 4е):

- `manualZoneSeconds: List<Int>?` — время по зонам, введённое вручную у тренировки без пульса: пять целых секунд Z1..Z5,
  `[0, 1800, 600, 0, 0]` (колонка `workouts.manual_zone_seconds`, JSON). Сервер проверяет только форму: не пять значений
  или есть отрицательное — сохраняется `null`. `null` / нет поля в запросе — `null` (поле заменяется, как остальные поля
  тренировки; старые клиенты при правке его сбросят). Сумму против длительности, приоритет пульса (есть
  `heartRateEncoded` — ручные зоны хранятся, но не учитываются) и полосы «лёгкая / средняя / тяжёлая» считают клиенты.

`WorkoutImportResponse` (`POST /api/diary/import`): `format` (`FIT` / `GPX` / `TCX`) и `workouts` — черновики по сессиям
файла (мультиспорт FIT — по тренировке на сессию, переходы T1/T2 пропускаются), по времени начала. Черновик
`WorkoutDraftResponse` — поля как у тренировки, плюс сведения о разборе (`null`-поля в JSON не пишутся):

- `format`, `sourceApp` (`garmin` / `polar` / `suunto` / `coros` / `wahoo` / `strava` / `other`; нет — не указан в файле);
- `sportType` (`RUNNING` / `CYCLING` / `SKIING` / `ORIENTEERING` / `STRENGTH`; нет — сопоставить не удалось, выбирает
  пользователь) и `sportName` — вид спорта, как в файле (`running`, `swimming`). Сопоставление: running / trail_running →
  бег, cycling → велосипед, cross_country_skiing → лыжи, orienteering (и профиль спорта FIT «Orienteering») →
  ориентирование, training / strength_training → «Сила / ОФП»;
- `startedAt`, `durationSeconds` (без пауз: таймер часов; в GPX разрыв точек > 30 с — пауза), `elapsedSeconds`,
  `distanceMeters`, `elevationGainMeters` (из файла или по высотам с порогом шума 3 м);
- `trackEncoded` + `trackPointsCount`, `heartRateEncoded` + `avgHeartRate` / `maxHeartRate` — те же кодеки, что у
  тренировки; `avgCadence` — как в файле, циклов в минуту (у бега — шаги одной ноги, в `runDetails.cadenceSpm` × 2),
  `avgPowerWatts`;
- `laps` (меньше двух кругов — пусто), `isThinned` — файл больше 20 МБ или больше 200 000 точек прорежен до одной точки в секунду.

Разбор — `domain/diary/fileimport/`, порт телефонного парсера (`domain/diary/fileimport/` в competra-android): общие
эталонные файлы и ожидания — `src/test/resources/import/` в обоих репо (генератор `generate.py` там же), меняешь один
парсер — поменяй второй.

`PlannedSessionRequest` / `PlannedSessionResponse`: `plannedSessionId`/`id`, `plannedDate` — день строкой
`YYYY-MM-DD` (не Unix ms: план — это день, а не момент), `sportType` (обязателен), `workoutType` (неизвестное — `OTHER`),
`trainingKind` (`REGULAR` / `AZIMUTH`), `title` (до 200 символов), `description` (задание целиком, до 2000),
`targetDurationSeconds` (1 с – 24 ч), `targetDistanceMeters` (1 м – 1000 км), целевая интенсивность —
`targetIntensityType` (`HEART_RATE_ZONE` со значением 1–5 или `RPE` со значением 1–10) и `targetIntensityValue`
(вне диапазона — интенсивность не задана), `trainingCourseId` (своя тренировочная дистанция азимута, иначе `null`),
`sortOrder` (порядок в дне), `racePriority` (`A` / `B` / `C`, только у `RACE`). В ответе — ещё `isDeleted`, `updatedAt`,
`sourceCompetitionId` и `sourceDay` (день многодневки, 0 — первый) у плановой, созданной из регистрации.
Пропуск с причиной (этап 3г): `skipReason` (`ILLNESS` / `INJURY` / `FATIGUE` / `WEATHER` / `WORK` / `FAMILY` / `OTHER`;
незнакомая — `OTHER`, `null` — пропуска нет) и `skipNote` (до 500, только вместе с причиной). Статус «Пропущена:
болезнь» выводят клиенты (есть причина и нет привязанной тренировки).

`PlanTemplateRequest` / `PlanTemplateResponse` (этап 3д): `planTemplateId`/`id`, `title`, `sessions` — список
`TemplateSessionDto`: `dayOfWeek` (1 — пн … 7 — вс), `sortOrder`, `sportType`, `workoutType`, `title`, `description`,
`targetDurationSeconds`, `targetDistanceMeters`, `targetIntensityType` / `targetIntensityValue` (правила — как у плановой).
Хранится JSON-ом в `plan_templates.sessions`. «Заполнить неделю из шаблона» и «Копировать неделю» — клиентские операции,
обычные upsert'ы плановых. Статус плановой («Выполнена» /
«Пропущена» / «Сегодня» / «Впереди») не хранится — его выводят клиенты по привязанной тренировке и дате.
В базе у плановой есть `author_user_id` (задел под тренера, пока равен владельцу).

**Старты из Competra в плане** (этап 3в): регистрация (своя, организатором участника с аккаунтом, привязка участника)
создаёт плановую `RACE` / `ORIENTEERING` с приоритетом `B` на каждый день соревнования (до 7) в его поясе — только для
соревнований, которые ещё не закончились. Отмена регистрации, удаление участника и отвязка мягко удаляют плановые без
привязанной тренировки; повторная регистрация восстанавливает их. Смена дат или названия соревнования переносит
плановые. У такой плановой дата, вид спорта и тип от соревнования — правка клиента их не меняет. При старте сервера
плановые создаются для уже существующих регистраций (идемпотентно, удалённые спортсменом не возвращаются).

`SeasonRequest` / `SeasonResponse` (этап 3а): `seasonId`/`id`, `title` (до 200), `startDate`, `endDate` (`YYYY-MM-DD`;
по умолчанию клиенты предлагают 1 ноября — 31 октября), `goal` (до 500). `TrainingBlockRequest` / `TrainingBlockResponse`:
`trainingBlockId`/`id`, `seasonId` (свой неудалённый сезон, иначе `null` — блок вне сезона), `startDate` (понедельник),
`endDate` (воскресенье), `phase` (`BASE` / `BUILD` / `PEAK` / `RACE` / `RECOVERY` / `TRANSITION`), `title`,
`targetWeeklyDurationSeconds` (до 7 суток), `targetZoneShare` (пять долей Z1..Z5 с суммой 100, иначе `null`), `notes`.
В ответах — ещё `isDeleted`, `updatedAt`. В базе у обеих таблиц есть `author_user_id` (задел под тренера).

При старте сервера тренировки со статусом `PLANNED` переводятся в плановые (день — по `scheduledDate` в поясе
Europe/Moscow, задание — из заметки, цели — из длительности и дистанции), а сами тренировки мягко удаляются.
Идемпотентно: повторный старт дублей не создаёт.

`TrainingCourseRequest` / `TrainingCourseResponse`: `trainingCourseId`/`id`, `name`, `points`
(`[{label, latitude, longitude}]`, по порядку: старт, КП…, финиш; минимум 2 точки, иначе 400; точки с
неверными координатами отбрасываются, не больше 100), карта — как у дистанции: `mapUrl`, `mapTopLeftLat/Lng`,
`mapTopRightLat/Lng`, `mapBottomRightLat/Lng`; `source` (`COMPETITION_DISTANCE` / `MANUAL` / `WEB_IMPORT` /
`IOF_IMPORT`), `sourceDistanceId`. В ответе — ещё `clubId` (задел под дистанции тренера для клуба, этап 2;
пока всегда `null`), `isDeleted`, `updatedAt`. Файл карты заменённой карты дистанции соревнования не удаляется,
пока на него ссылается тренировочная дистанция.

## Устройства и пуши — `data/routing/DeviceRouting.kt` 🔒

| Метод | Путь | Тело / параметры | Описание |
|---|---|---|---|
| POST | `/api/devices/fcm-token` | `FcmTokenRequest` | Зарегистрировать FCM-токен устройства |
| DELETE | `/api/devices/fcm-token` | query `token` или `FcmTokenRequest` | Удалить FCM-токен |
| POST | `/api/devices/fcm-token/test-push` | query: `title`, `body` | Дебаг: отправить пуш самому себе |

## Онлайн-трекинг — отдельный процесс (`APP_MODE=tracking`), `tracking/`

Nginx проксирует `/api/live-track/` в контейнер `tracking`.

| Метод | Путь | Тело / параметры | Описание | Где |
|---|---|---|---|---|
| GET | `/health` | — | Liveness процесса трекинга (только внутри сети) | `TrackingModule.kt` |
| GET | `/api/live-track/health` | — | Состояние БД трекинга и основной БД | `TrackingModule.kt` |
| GET | `/api/live-track/competitions/{competitionId}/distances` | — | Дистанции соревнования, по которым есть треки | `LiveTrackRouting.kt` |
| GET | `/api/live-track/distances/{distanceId}/live` | query: `since` (курсор) | Живой снимок дистанции | `LiveTrackRouting.kt` |
| GET | `/api/live-track/distances/{distanceId}/tracks` | — | Треки дистанции | `LiveTrackRouting.kt` |
| POST 🔒 | `/api/live-track/sessions` | `StartSessionRequest` (`competitionId`, `participantId?`, `consent`, `clientSessionId?`, `recordedFrom?`) | Старт/возобновление сессии трекинга. `clientSessionId` — UUID сессии, созданной телефоном (трек мог начаться без сети), повтор с ним возвращает ту же сессию; `recordedFrom` — начало записи, не старше 48 ч (иначе 422). Сессия, о которой сервер узнал позже 5 мин после начала записи, после результата или КВ создаётся сразу закрытой — точки принимаются как досылка | `LiveTrackRouting.kt` |
| POST 🔒 | `/api/live-track/sessions/{sessionId}/points` | `PointsBatchRequest` | Батч GPS-точек | `LiveTrackRouting.kt` |
| POST 🔒 | `/api/live-track/sessions/{sessionId}/stop` | — | Ручная остановка сессии | `LiveTrackRouting.kt` |

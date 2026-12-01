package com.competra.domain.diary

/**
 * Канал получения тренировок с часов (`watch-sync.md`, раздел 2). [slug] — часть адреса
 * `/api/diary/connections/{provider}`.
 */
enum class DeviceProvider(val slug: String) {
    HEALTH_CONNECT("health-connect"),
    POLAR("polar");

    companion object {
        /** Провайдер по части адреса или имени enum; незнакомый — `null`. */
        fun of(value: String?): DeviceProvider? = entries.firstOrNull { it.slug == value || it.name == value }
    }
}

/** Состояние подключения: работает, отозвано у производителя, ошибка синхронизации. */
enum class DeviceConnectionStatus { ACTIVE, REVOKED, ERROR }

/** Категория ошибки синхронизации канала — как `reason` события `diary_device_sync_failed` (раздел 11). */
enum class DeviceSyncError { NO_PERMISSION, ROUTE_CONSENT, TOKEN_REVOKED, NETWORK, PARSE_ERROR }

/** Проверки значений, которые телефон присылает о Health Connect (`PUT /api/diary/connections/health-connect`). */
object DeviceSync {

    /** Длина подписи устройства (`device_connections.device_label`). */
    const val MAX_DEVICE_LABEL = 100

    /** Телефон сообщает только «работает» или «ошибка»; незнакомое и REVOKED — ACTIVE. */
    fun reportedStatusOf(value: String?): DeviceConnectionStatus =
        if (value == DeviceConnectionStatus.ERROR.name) DeviceConnectionStatus.ERROR else DeviceConnectionStatus.ACTIVE

    /** Код ошибки; незнакомое значение (или текст) не сохраняется. */
    fun errorOf(value: String?): DeviceSyncError? = DeviceSyncError.entries.firstOrNull { it.name == value }

    /** Подпись устройства без пробелов по краям, не длиннее [MAX_DEVICE_LABEL]; пустая — `null`. */
    fun deviceLabelOf(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_DEVICE_LABEL)

    /** Время из будущего (часы телефона спешат) — не позже [now]; отрицательное — нет. */
    fun lastSyncAtOf(value: Long?, now: Long): Long? = value?.takeIf { it > 0 }?.coerceAtMost(now)
}

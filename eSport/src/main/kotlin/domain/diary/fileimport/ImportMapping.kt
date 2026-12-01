package com.competra.domain.diary.fileimport


/**
 * Вид спорта и производитель из файла (спека, раздел 6.4): running / trail_running → бег, cycling → велосипед,
 * cross_country_skiing → лыжи, orienteering → ориентирование, training / strength_training → «Сила / ОФП»,
 * walking / hiking → «Ходьба / поход», остальное — выбирает пользователь.
 */
internal object ImportMapping {

    /** Номера `sport` FIT, которые сопоставляются (профиль FIT: 1 running, 2 cycling, 10 training, 12 cross_country_skiing). */
    private val FIT_SPORT_NAMES = mapOf(
        0 to "generic", 1 to "running", 2 to "cycling", 3 to "transition", 4 to "fitness_equipment", 5 to "swimming",
        6 to "basketball", 7 to "soccer", 8 to "tennis", 10 to "training", 11 to "walking", 12 to "cross_country_skiing",
        13 to "alpine_skiing", 14 to "snowboarding", 15 to "rowing", 16 to "mountaineering", 17 to "hiking",
        18 to "multisport", 19 to "paddling", 21 to "e_biking", 30 to "inline_skating", 31 to "rock_climbing",
        35 to "snowshoeing", 37 to "stand_up_paddleboarding", 41 to "kayaking", 62 to "hiit"
    )

    /** FIT `sport` = transition (T1/T2 мультиспорта) — такие сессии не импортируются. */
    const val FIT_SPORT_TRANSITION = 3

    /** Подвид FIT 20 = strength_training. */
    private const val FIT_SUB_SPORT_STRENGTH = 20

    /** Название вида спорта FIT по номеру; незнакомый — `sport_<n>`. */
    fun fitSportName(sport: Int?, subSport: Int?): String? {
        if (sport == null) return null
        if (sport == 10 && subSport == FIT_SUB_SPORT_STRENGTH) return "strength_training"
        return FIT_SPORT_NAMES[sport] ?: "sport_$sport"
    }

    /**
     * Вид спорта по названию из файла (FIT — по [fitSportName], GPX — `<type>`, TCX — `Sport`) и, у FIT, по имени
     * профиля спорта на часах (`sport_profile_name`): профиль «Orienteering» / «Ориентирование» — ориентирование,
     * даже если часы пишут его бегом.
     */
    fun sportType(name: String?, profileName: String? = null): SportType? {
        if (profileName != null && isOrienteering(profileName)) return SportType.ORIENTEERING
        val key = name?.trim()?.lowercase()?.replace(' ', '_')?.replace('-', '_') ?: return null
        if (isOrienteering(key)) return SportType.ORIENTEERING
        return when (key) {
            "running", "trail_running", "run" -> SportType.RUNNING
            "cycling", "biking" -> SportType.CYCLING
            "cross_country_skiing" -> SportType.SKIING
            "training", "strength_training" -> SportType.STRENGTH
            "walking", "hiking" -> SportType.WALKING_HIKING
            else -> null
        }
    }

    private fun isOrienteering(value: String): Boolean {
        val lower = value.lowercase()
        return "orienteering" in lower || "ориентир" in lower
    }

    /** Производитель FIT (`file_id.manufacturer`) → ключ аналитики. */
    fun fitManufacturer(code: Int?): String? = when (code) {
        null -> null
        1 -> "garmin"
        23 -> "suunto"
        32 -> "wahoo"
        123 -> "polar"
        265 -> "strava"
        294 -> "coros"
        else -> "other"
    }

    /** Производитель по тексту `creator` GPX или `<Creator><Name>` / `<Author><Name>` TCX. */
    fun sourceAppByText(text: String?): String? {
        val lower = text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            "garmin" in lower || "forerunner" in lower || "fenix" in lower || "connect api" in lower -> "garmin"
            "polar" in lower -> "polar"
            "suunto" in lower -> "suunto"
            "coros" in lower -> "coros"
            "wahoo" in lower -> "wahoo"
            "strava" in lower -> "strava"
            else -> "other"
        }
    }
}

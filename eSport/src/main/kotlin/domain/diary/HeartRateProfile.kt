package com.competra.domain.diary

/**
 * Проверка ЧСС макс / покоя из профиля пользователя: оба значения необязательны,
 * каждое — в [MIN_PROFILE_BPM]..[MAX_PROFILE_BPM], пульс покоя меньше максимального.
 */
object HeartRateProfile {

    const val MIN_PROFILE_BPM = 30
    const val MAX_PROFILE_BPM = 250

    /** Текст ошибки для пользователя или `null`, если значения допустимы. */
    fun validate(maxHeartRate: Int?, restingHeartRate: Int?): String? {
        val range = MIN_PROFILE_BPM..MAX_PROFILE_BPM
        if (maxHeartRate != null && maxHeartRate !in range) {
            return "ЧСС макс должна быть от $MIN_PROFILE_BPM до $MAX_PROFILE_BPM уд/мин"
        }
        if (restingHeartRate != null && restingHeartRate !in range) {
            return "ЧСС покоя должна быть от $MIN_PROFILE_BPM до $MAX_PROFILE_BPM уд/мин"
        }
        if (maxHeartRate != null && restingHeartRate != null && restingHeartRate >= maxHeartRate) {
            return "ЧСС покоя должна быть меньше ЧСС макс"
        }
        return null
    }
}

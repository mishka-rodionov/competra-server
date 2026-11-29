package com.competra.data.requests

import com.competra.domain.user.Gender
import com.google.gson.annotations.SerializedName

data class UserProfileRequest(
    @SerializedName("first_name") val firstName: String? = null,
    @SerializedName("last_name") val lastName: String? = null,
    @SerializedName("middle_name") val middleName: String? = null,
    @SerializedName("birth_date") val birthDate: String? = null,
    @SerializedName("phone_number") val phoneNumber: String? = null,
    @SerializedName("avatar_url") val avatarUrl: String? = null,
    @SerializedName("avatar_crop_x") val avatarCropX: Double? = null,
    @SerializedName("avatar_crop_y") val avatarCropY: Double? = null,
    @SerializedName("avatar_crop_width") val avatarCropWidth: Double? = null,
    @SerializedName("avatar_crop_height") val avatarCropHeight: Double? = null,
    @SerializedName("gender") val gender: Gender? = null,
    /**
     * true — заменить ЧСС макс и покоя значениями [maxHeartRate] / [restingHeartRate] (null сбрасывает
     * значение). Без флага ЧСС не меняются: PATCH аватара и других полей их не трогает.
     */
    @SerializedName("update_heart_rate") val updateHeartRate: Boolean? = null,
    @SerializedName("max_heart_rate") val maxHeartRate: Int? = null,
    @SerializedName("resting_heart_rate") val restingHeartRate: Int? = null
)

package com.trusttomorrow.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 기기별 사용 규칙. budgetMin = 0이면 블록이 끝날 때까지 시간 제한 없음, apps가 비어 있으면 모든 앱 허용. */
@Serializable
data class DeviceRule(
    val allowed: Boolean = false,
    val budgetMin: Int = 0,
    val apps: List<String> = emptyList(),
)

/** type: offline(기기 없이) / use(정한 만큼 사용) / rest(자유) */
@Serializable
data class Block(
    val id: String,
    val title: String = "",
    val start: String,
    val end: String,
    val type: String,
    val phone: DeviceRule? = null,
    val pc: DeviceRule? = null,
)

@Serializable
data class DaySchedule(
    val date: String,
    val blocks: List<Block> = emptyList(),
)

@Serializable
data class EscapeRecord(
    val month: String,
    val count: Int,
    val date: String,
    val blockId: String,
)

object Codec {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(s: DaySchedule): String = json.encodeToString(DaySchedule.serializer(), s)

    fun decode(text: String?): DaySchedule? =
        if (text.isNullOrBlank()) null
        else runCatching { json.decodeFromString(DaySchedule.serializer(), text) }.getOrNull()
}

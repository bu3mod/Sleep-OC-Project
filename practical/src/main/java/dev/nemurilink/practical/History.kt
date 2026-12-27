package dev.nemurilink.practical

/**
 * On-device history: parsed records kept in filesDir as JSON so the
 * list can grow past the 14 nights the device itself retains.
 * Pure (Android-free) so merge/serialization are unit-testable.
 */
object History {

    data class State(
        val recordsNewestFirst: List<SleepRecords.SleepRecord> = emptyList(),
        val setting: SleepRecords.SettingSummary? = null,
        val lastReadMillis: Long? = null
    )

    /** Merge by bed-in datetime; the incoming copy wins on a tie. */
    fun merge(
        existing: List<SleepRecords.SleepRecord>,
        incoming: List<SleepRecords.SleepRecord>
    ): List<SleepRecords.SleepRecord> {
        val byBedIn = LinkedHashMap<java.time.LocalDateTime, SleepRecords.SleepRecord>()
        for (r in existing) byBedIn[r.bedIn] = r
        for (r in incoming) byBedIn[r.bedIn] = r
        return byBedIn.values.sortedByDescending { it.bedIn }
    }

    fun toJson(state: State): String = MiniJson.stringify(
        linkedMapOf<String, Any?>(
            "app" to "Sleep-OC 27.2",
            "lastReadMillis" to state.lastReadMillis,
            "setting" to state.setting?.toJsonValue(),
            "recordsNewestFirst" to state.recordsNewestFirst.map { it.toJsonValue() }
        ), indent = 2
    )

    fun fromJson(text: String): State {
        val root = runCatching { MiniJson.parse(text).asMap() }.getOrDefault(emptyMap())
        if (root.isEmpty()) return State()
        val records = root["recordsNewestFirst"].asList()
            .mapNotNull { SleepRecords.SleepRecord.fromJsonValue(it.asMap()) }
            .sortedByDescending { it.bedIn }
        return State(
            recordsNewestFirst = records,
            setting = SleepRecords.SettingSummary.fromJsonValue(root["setting"].asMap()),
            lastReadMillis = root["lastReadMillis"].asLongOrNull()
        )
    }
}

package com.shadowparent.core

enum class Currency { STAR, GEM }

/** Parent's instant command. AUTO = follow schedules + purchased time. */
enum class Command { AUTO, LOCKED, UNLOCKED }

enum class Reason { PARENT_LOCK, PARENT_UNLOCK, SCHEDULE, TIME_LEFT, NO_TIME }

/** days use java.util.Calendar.DAY_OF_WEEK values: 1 = Sunday ... 7 = Saturday. */
data class Schedule(
    val id: String,
    val label: String,
    val days: List<Int>,
    val startMin: Int,
    val endMin: Int,
    val enabled: Boolean = true
)

data class AppInfo(val pkg: String, val label: String)

data class Preset(val label: String, val currency: Currency, val amount: Int)

data class Family(
    val id: String,
    val name: String,
    val parentUids: List<String>,
    val starMin: Int,
    val gemMin: Int,
    val dailyCap: Int,
    val pinSalt: String,
    val pinHash: String,
    val presets: List<Preset>
)

data class Child(
    val id: String,
    val familyId: String,
    val name: String,
    val emoji: String,
    val deviceUid: String?,
    val deviceName: String,
    val lastSeen: Long,
    val stars: Long,
    val gems: Long,
    val command: Command,
    val unlockUntil: Long,
    val schedules: List<Schedule>,
    val allowedApps: List<String>,
    val installedApps: List<AppInfo>,
    val starMin: Int,
    val gemMin: Int,
    val dailyCap: Int,
    val earnDay: String,
    val earnToday: Long,
    val pinSalt: String,
    val pinHash: String,
    val protection: Boolean,
    val appVersion: String,
    val pairCode: String?,
    val pairExpires: Long,
    val birthDate: String? = null,
    /** 0 = no photo; changes every time the photo changes (used as cache key). */
    val avatarVer: Int = 0
) {
    val paired: Boolean get() = !deviceUid.isNullOrEmpty()
}

data class LedgerEntry(
    val id: String,
    val kind: String,
    val currency: Currency,
    val amount: Long,
    val note: String,
    val source: String,
    val at: Long
)

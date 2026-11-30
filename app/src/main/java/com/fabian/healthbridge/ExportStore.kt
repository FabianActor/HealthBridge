package com.fabian.healthbridge

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** lastSyncToken、回填标记与上次导出结果的落盘位置（SharedPreferences，不依赖文件目录权限）。 */
object ExportStore {

    private const val PREFS = "healthbridge.export"
    private const val KEY_TOKEN = "lastSyncToken"
    private const val KEY_DATE = "lastSyncDate"
    private const val KEY_AT = "lastExportAt"
    private const val KEY_ROWS = "lastCsvRows"
    private const val KEY_BACKFILL_DONE = "backfillDone"
    private const val KEY_MORNING = "exportMorningMinute"
    private const val KEY_EVENING = "exportEveningMinute"
    private const val KEY_APPLIED = "exportTimesApplied"
    private const val KEY_SCHEDULE_ENABLED = "scheduleEnabled"
    private const val KEY_SCHEMA = "dataSchemaVersion"

    /** 导出数据口径版本；升到 8：修正运动平均速度的单位（m/s），
     *  latest.json 的睡眠分期改为按类型汇总，回填最近 30 天。 */
    const val SCHEMA_VERSION = 10

    data class Snapshot(
        val lastSyncToken: String?,
        val lastSyncDate: String?,
        val lastExportAt: String?,
        val lastCsvRows: Int,
        val backfillDone: Boolean,
    )

    fun save(context: Context, outcome: ExportOutcome) {
        prefs(context).edit()
            .putString(KEY_TOKEN, outcome.lastSyncToken)
            .putString(KEY_DATE, outcome.today.date.toString())
            .putString(KEY_AT, java.time.LocalDateTime.now().toString())
            .putInt(KEY_ROWS, outcome.csvDataRows)
            .apply()
    }

    fun read(context: Context): Snapshot {
        val p = prefs(context)
        return Snapshot(
            lastSyncToken = p.getString(KEY_TOKEN, null),
            lastSyncDate = p.getString(KEY_DATE, null),
            lastExportAt = p.getString(KEY_AT, null),
            lastCsvRows = p.getInt(KEY_ROWS, 0),
            backfillDone = p.getBoolean(KEY_BACKFILL_DONE, false),
        )
    }

    /** 增量游标；解析失败当作没有（下次重新从昨天开始扫）。 */
    fun lastSyncInstant(context: Context, zone: ZoneId): Instant? {
        val raw = read(context).lastSyncToken ?: return null
        return try {
            Instant.parse(raw)
        } catch (e: DateTimeParseException) {
            raw.let { java.time.OffsetDateTime.parse(it).toInstant() }
        }
    }

    fun backfillDone(context: Context): Boolean = read(context).backfillDone

    fun setBackfillDone(context: Context, done: Boolean) {
        prefs(context).edit().putBoolean(KEY_BACKFILL_DONE, done).apply()
    }

    fun schemaVersion(context: Context): Int = prefs(context).getInt(KEY_SCHEMA, 0)

    fun setSchemaVersion(context: Context, version: Int) {
        prefs(context).edit().putInt(KEY_SCHEMA, version).apply()
    }

    /** 默认 08:30 与 22:45（F 2026-11-30 定），用户可在界面上改。 */
    val DEFAULT_MORNING: LocalTime = LocalTime.of(8, 30)
    val DEFAULT_EVENING: LocalTime = LocalTime.of(22, 45)

    fun morningTime(context: Context): LocalTime =
        minuteToTime(prefs(context).getInt(KEY_MORNING, DEFAULT_MORNING.toSecondOfDay() / 60))

    fun eveningTime(context: Context): LocalTime =
        minuteToTime(prefs(context).getInt(KEY_EVENING, DEFAULT_EVENING.toSecondOfDay() / 60))

    fun saveTimes(context: Context, morning: LocalTime, evening: LocalTime) {
        prefs(context).edit()
            .putInt(KEY_MORNING, morning.hour * 60 + morning.minute)
            .putInt(KEY_EVENING, evening.hour * 60 + evening.minute)
            .putString(KEY_APPLIED, null)
            .apply()
    }

    /** 已排进 WorkManager 的那组时间签名；与当前设置不同就重排。 */
    fun appliedSchedule(context: Context): String? = prefs(context).getString(KEY_APPLIED, null)

    fun setAppliedSchedule(context: Context, signature: String?) {
        prefs(context).edit().putString(KEY_APPLIED, signature).apply()
    }

    /** 定时任务总开关；dev 版默认关，避免和正式版同时写同一个目录。 */
    fun isScheduleEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCHEDULE_ENABLED, !BuildConfig.IS_DEV)

    fun setScheduleEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCHEDULE_ENABLED, enabled).apply()
    }

    fun scheduleSignature(morning: LocalTime, evening: LocalTime): String =
        "${morning.toSecondOfDay()}/${evening.toSecondOfDay()}"

    private fun minuteToTime(minuteOfDay: Int): LocalTime =
        LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)

    fun reset(context: Context) {
        prefs(context).edit().clear().apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

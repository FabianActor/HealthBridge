package com.fabian.healthbridge

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * 6.1：每天两次，默认 08:30 与 22:45（F 2026-11-30 定），用户可在界面上改。
 * 两次各是一个独立的 24 小时周期任务，唯一名固定；时间改了就把两个任务重排。
 */
object ExportScheduler {

    const val MORNING_NAME = "healthbridge.export.morning"
    const val EVENING_NAME = "healthbridge.export.evening"

    /** 旧版本留下的任务名，升级后清一次。 */
    private val LEGACY_NAMES = listOf("healthbridge.export", "healthbridge.export.v2")

    @Volatile private var legacyCleared = false

    fun ensurePeriodic(context: Context) {
        val workManager = WorkManager.getInstance(context)
        if (!legacyCleared) {
            LEGACY_NAMES.forEach { workManager.cancelUniqueWork(it) }
            legacyCleared = true
        }
        if (!ExportStore.isScheduleEnabled(context)) {
            cancelAll(workManager)
            return
        }
        val morning = ExportStore.morningTime(context)
        val evening = ExportStore.eveningTime(context)
        val signature = ExportStore.scheduleSignature(morning, evening)
        if (signature == ExportStore.appliedSchedule(context)) return
        schedule(context, morning, evening)
    }

    /** 用户在设置里改了时间：先落盘，再重排两个任务。 */
    fun applyTimes(context: Context, morning: LocalTime, evening: LocalTime) {
        ExportStore.saveTimes(context, morning, evening)
        if (ExportStore.isScheduleEnabled(context)) schedule(context, morning, evening)
    }

    /** 定时任务总开关：关掉就取消两条周期任务（立即导出仍可用），打开后按当前时间重排。 */
    fun setEnabled(context: Context, enabled: Boolean) {
        ExportStore.setScheduleEnabled(context, enabled)
        val workManager = WorkManager.getInstance(context)
        if (enabled) {
            ExportStore.setAppliedSchedule(context, null)
            ensurePeriodic(context)
        } else {
            cancelAll(workManager)
        }
    }

    private fun cancelAll(workManager: WorkManager) {
        workManager.cancelUniqueWork(MORNING_NAME)
        workManager.cancelUniqueWork(EVENING_NAME)
    }

    private fun schedule(context: Context, morning: LocalTime, evening: LocalTime) {
        val workManager = WorkManager.getInstance(context)
        enqueue(workManager, MORNING_NAME, morning)
        enqueue(workManager, EVENING_NAME, evening)
        ExportStore.setAppliedSchedule(context, ExportStore.scheduleSignature(morning, evening))
    }

    private fun enqueue(workManager: WorkManager, name: String, at: LocalTime) {
        val request = PeriodicWorkRequestBuilder<ExportWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayUntil(at), TimeUnit.MILLISECONDS)
            .build()
        workManager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.REPLACE, request)
    }

    /** 距下一次 [time] 的毫秒数；今天已过就排到明天。 */
    fun delayUntil(time: LocalTime, now: ZonedDateTime = ZonedDateTime.now()): Long {
        var next = now.with(time)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next).toMillis()
    }
}

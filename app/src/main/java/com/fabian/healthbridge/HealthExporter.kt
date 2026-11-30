package com.fabian.healthbridge

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.reflect.KClass

/** 某一天的聚合结果。CSV 由它拼出，latest.json 也由它生成。 */
data class DayData(
    val date: LocalDate,
    val sleep: List<SleepSession>,
    /** 无步数记录时为 null（5.8 置 null 并进 missing）。 */
    val stepsTotal: Long?,
    /** 当天步数按写入来源拆分（来源 -> 步数）；用于核对 HC 的跨来源聚合。 */
    val stepsBySource: Map<String, Long> = emptyMap(),
    val heartRate: List<HeartRatePoint>,
    val restingHeartRate: Long?,
    val restingHeartRateAt: Instant? = null,
    val restingHeartRateSource: String = "",
    val activeCalories: Double?,
    /** OPPO 健康只写「消耗的卡路里总数」（含基础代谢），没有活动消耗这一项。 */
    val totalCalories: Double?,
    val exercises: List<ExerciseItem>,
    val weightKg: Double?,
    val weightAt: Instant? = null,
    val weightSource: String = "",
    val bodyFatPercent: Double?,
    val bodyFatAt: Instant? = null,
    val bodyFatSource: String = "",
    /** 当天距离合计（米）；无记录时 null。 */
    val distanceMeters: Double? = null,
    /** 当天速度样本的平均值（米/秒）；无样本时 null。 */
    val speedAvgMps: Double? = null,
    /** 当天血氧的最小/平均/最大值（百分比）；无样本时 null。 */
    val oxygenMin: Double? = null,
    val oxygenAvg: Double? = null,
    val oxygenMax: Double? = null,
    /** 当天血氧原始样本，CSV 逐条写。 */
    val oxygenPoints: List<OxygenPoint> = emptyList(),
    /** 当天速度原始样本，CSV 逐条写。 */
    val speedPoints: List<SpeedPoint> = emptyList(),
    val missing: MutableSet<String>,
)

data class OxygenPoint(val at: Instant, val percent: Double, val source: String)

data class SpeedPoint(val at: Instant, val mps: Double, val source: String)

/** 睡眠分期片段（深睡/浅睡/REM 等）。 */
data class SleepStageItem(val typeName: String, val start: Instant, val end: Instant)

data class SleepSession(
    val start: Instant,
    val end: Instant,
    val source: String,
    val stages: List<SleepStageItem> = emptyList(),
) {
    /** 在床总分钟数（含清醒段）。 */
    val inBedMinutes: Long
        get() = ChronoUnit.MINUTES.between(start, end)

    /** 实际睡着分钟数：深睡 + 浅睡 + REM（部分设备只给通用 sleeping）。 */
    val asleepMinutes: Long
        get() = stages.filter { it.typeName in ASLEEP_STAGE_NAMES }
            .sumOf { ChronoUnit.MINUTES.between(it.start, it.end) }

    /** 清醒分钟数 = 在床 − 睡着；含分期未覆盖的空档。 */
    val awakeMinutes: Long
        get() = inBedMinutes - asleepMinutes

    companion object {
        private val ASLEEP_STAGE_NAMES = setOf("deep", "light", "rem", "sleeping")
    }
}

data class HeartRatePoint(val at: Instant, val bpm: Long, val source: String)

data class ExerciseItem(
    val start: Instant,
    val end: Instant,
    val typeName: String,
    val avgHeartRate: Long?,
    val calories: Double?,
    val source: String,
    /** 这次运动覆盖的距离（米）；无记录时 null。 */
    val distanceMeters: Double? = null,
    /** 这次运动的平均速度（米/秒），由距离/时长算出；算不出时 null。 */
    val avgSpeedMps: Double? = null,
    /** 运动记录自带的标题（如 OPPO 的「健走」）；HC 类型码为 other 时靠它区分。 */
    val title: String? = null,
)

data class ExportOutcome(
    val today: DayData,
    val csvFile: File,
    val latestJsonFile: File,
    val csvDataRows: Int,
    /** 本次写过的天数（含今天；回填时是历史天数）。 */
    val writtenDays: Int,
    /** 本次写入的数据里时间最晚的那条记录（无数据为 null），作为下一次增量的游标。 */
    val lastSyncToken: String?,
)

/**
 * 读取 Health Connect 数据并写文件。
 *
 * - 首次运行：从 HC 里最早有步数的那一年开始按月回填，每天一个 CSV；
 *   没有记录的日子不建空文件（今天除外）。
 * - 之后：从上一次 lastSyncToken 往前多看一天找受影响的日期，逐日整日重读重建，
 *   这样迟到同步的数据能补进对应日期，且整天重写天然按记录 ID 去重。
 * - 归日口径（F 已批 ③）：跨零点记录按结束时间归档；查询窗口因此向前多看 24 小时。
 */
class HealthExporter(private val context: Context) {

    private companion object {
        const val TAG = "HealthBridge"
        const val SLEEP = "sleep_duration"
        const val STEPS = "steps_total"
        const val HEART = "heart_rate_avg"
        const val RESTING = "resting_heart_rate"
        const val CALORIES = "active_calories_total"
        const val TOTAL_CALORIES = "total_calories"
        const val DISTANCE = "distance_total"
        const val SPEED = "speed_avg"
        const val OXYGEN = "oxygen_saturation"
        const val EXERCISE = "exercise_type"
        const val WEIGHT = "weight"
        const val BODY_FAT = "body_fat"
    }

    private class Bundle {
        var sleep: List<SleepSessionRecord> = emptyList()
        var steps: List<StepsRecord> = emptyList()
        var heart: List<HeartRateRecord> = emptyList()
        var resting: List<RestingHeartRateRecord> = emptyList()
        var calories: List<ActiveCaloriesBurnedRecord> = emptyList()
        var totalCalories: List<TotalCaloriesBurnedRecord> = emptyList()
        var distances: List<DistanceRecord> = emptyList()
        var speeds: List<SpeedRecord> = emptyList()
        var oxygen: List<OxygenSaturationRecord> = emptyList()
        var exercises: List<ExerciseSessionRecord> = emptyList()
        var weight: List<WeightRecord> = emptyList()
        var bodyFat: List<BodyFatRecord> = emptyList()
        val readFailures = linkedSetOf<String>()
    }

    /** 单日的步数/消耗聚合；聚合值比逐条求和可靠（多条记录重叠时不会重复计）。 */
    private data class DayAggregates(
        val steps: Long?,
        val activeCalories: Double?,
        val totalCalories: Double?,
    )

    suspend fun export(
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): ExportOutcome {
        val client = HealthConnectClient.getOrCreate(context)
        val today = LocalDate.ofInstant(now, zone)
        var writtenDays = 0
        var latest: Instant? = null

        // 数据口径变化（v2：补总消耗）后重建全部历史文件；只跑一次
        if (ExportStore.schemaVersion(context) < ExportStore.SCHEMA_VERSION) {
            Log.d(TAG, "数据口径升级到 v${ExportStore.SCHEMA_VERSION}，重建历史")
            ExportStore.setBackfillDone(context, false)
            ExportStore.setSchemaVersion(context, ExportStore.SCHEMA_VERSION)
        }

        if (!ExportStore.backfillDone(context)) {
            val start = earliestDataDate(client, zone, now) ?: today.minusDays(30)
            Log.d(TAG, "首次回填：$start → $today")
            var cursor = start.withDayOfMonth(1)
            while (!cursor.isAfter(today)) {
                val monthStart = cursor.atStartOfDay(zone).toInstant()
                val monthEnd = minOf(cursor.plusMonths(1).atStartOfDay(zone).toInstant(), now)
                if (monthStart.isBefore(monthEnd)) {
                    val days = readDaysRange(client, monthStart.minus(1, ChronoUnit.DAYS), monthEnd, zone)
                    for ((date, day) in days) {
                        if (date.isAfter(today)) continue
                        writeDay(day, zone)
                        writtenDays++
                        latest = maxInstant(latest, day.latestInstant())
                    }
                }
                cursor = cursor.plusMonths(1)
            }
            ExportStore.setBackfillDone(context, true)
            Log.d(TAG, "回填完成：写 $writtenDays 天")
        }

        val incStart = ExportStore.lastSyncInstant(context, zone)
            ?.minus(1, ChronoUnit.DAYS)
            ?: today.minusDays(1).atStartOfDay(zone).toInstant()
        val affected = readDaysRange(client, incStart, now, zone).keys
            .filter { !it.isAfter(today) }
            .sorted()
        for (date in affected) {
            val day = readDay(client, date, zone, now)
            writeDay(day, zone)
            writtenDays++
            latest = maxInstant(latest, day.latestInstant())
        }

        // 今天必写，即使 0 行（9.1 让 Today 一打开就有今天文件）；latest.json 只描述今天。
        val todayDay = readDay(client, today, zone, now)
        val csv = CsvWriter()
        appendCsv(csv, todayDay, zone)
        val csvFile = ExportPaths.csv(today.toString())
        ExportPaths.atomicWrite(csvFile, csv.toBytes())
        latest = maxInstant(latest, todayDay.latestInstant())

        val lastSyncToken = latest?.let { DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(it.atZone(zone)) }
        val json = LatestJson.build(
            day = todayDay,
            generatedAt = now.atZone(zone).toOffsetDateTime(),
            recordCount = csv.dataRowCount,
            lastSyncToken = lastSyncToken,
            zone = zone,
        )
        val jsonFile = ExportPaths.json()
        ExportPaths.atomicWrite(jsonFile, json.toByteArray(Charsets.UTF_8))

        Log.d(TAG, "导出 $today：今天 ${csv.dataRowCount} 行，本次写 $writtenDays 天，token=$lastSyncToken")

        return ExportOutcome(
            today = todayDay,
            csvFile = csvFile,
            latestJsonFile = jsonFile,
            csvDataRows = csv.dataRowCount,
            writtenDays = writtenDays,
            lastSyncToken = lastSyncToken,
        )
    }

    /** 回填起点：从今年往前逐年查步数总量，第一个有数据的年份从 1 月 1 日开始。 */
    private suspend fun earliestDataDate(
        client: HealthConnectClient,
        zone: ZoneId,
        now: Instant,
    ): LocalDate? {
        var year = LocalDate.ofInstant(now, zone).year
        while (year >= 2018) {
            val start = LocalDate.of(year, 1, 1).atStartOfDay(zone).toInstant()
            val end = LocalDate.of(year + 1, 1, 1).atStartOfDay(zone).toInstant()
            val result = try {
                client.aggregate(
                    AggregateRequest(
                        metrics = setOf(StepsRecord.COUNT_TOTAL),
                        timeRangeFilter = TimeRangeFilter.between(start, end),
                    )
                )
            } catch (e: Exception) {
                Log.w(TAG, "探测 $year 年数据失败：${e.javaClass.simpleName}: ${e.message}")
                null
            }
            val count = result?.get(StepsRecord.COUNT_TOTAL) ?: 0L
            if (count > 0) return LocalDate.of(year, 1, 1)
            year--
        }
        return null
    }

    /** 一段窗口内逐日的聚合结果；用于回填和增量探测。 */
    private suspend fun readDaysRange(
        client: HealthConnectClient,
        start: Instant,
        end: Instant,
        zone: ZoneId,
    ): Map<LocalDate, DayData> {
        val bundle = readBundle(client, start, end)
        val out = linkedMapOf<LocalDate, DayData>()
        var date = LocalDate.ofInstant(start, zone)
        val lastDate = LocalDate.ofInstant(end, zone)
        while (!date.isAfter(lastDate)) {
            val agg = aggregateDay(client, date, zone, end)
            buildDay(date, bundle, zone, end, agg)?.let { out[date] = it }
            date = date.plusDays(1)
        }
        return out
    }

    private suspend fun readDay(
        client: HealthConnectClient,
        date: LocalDate,
        zone: ZoneId,
        now: Instant,
    ): DayData {
        val dayStart = date.atStartOfDay(zone).toInstant()
        val dayEnd = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), now)
        val bundle = readBundle(client, dayStart.minus(1, ChronoUnit.DAYS), dayEnd)
        val agg = aggregateDay(client, date, zone, now)
        return buildDay(date, bundle, zone, dayEnd, agg) ?: emptyDay(date, bundle.readFailures)
    }

    private suspend fun aggregateDay(
        client: HealthConnectClient,
        date: LocalDate,
        zone: ZoneId,
        windowEnd: Instant,
    ): DayAggregates? {
        val start = date.atStartOfDay(zone).toInstant()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), windowEnd)
        if (!start.isBefore(end)) return null
        return try {
            val agg = client.aggregate(
                AggregateRequest(
                    metrics = setOf(
                        StepsRecord.COUNT_TOTAL,
                        ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                        TotalCaloriesBurnedRecord.ENERGY_TOTAL,
                    ),
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                )
            )
            DayAggregates(
                steps = agg[StepsRecord.COUNT_TOTAL]?.takeIf { it > 0 },
                activeCalories = agg[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]
                    ?.inKilocalories?.takeIf { it > 0 },
                totalCalories = agg[TotalCaloriesBurnedRecord.ENERGY_TOTAL]
                    ?.inKilocalories?.takeIf { it > 0 },
            )
        } catch (e: Exception) {
            Log.w(TAG, "聚合 $date 失败：${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private fun emptyDay(date: LocalDate, failures: Set<String>): DayData = DayData(
        date = date,
        sleep = emptyList(),
        stepsTotal = null,
        heartRate = emptyList(),
        restingHeartRate = null,
        activeCalories = null,
        totalCalories = null,
        exercises = emptyList(),
        weightKg = null,
        bodyFatPercent = null,
        missing = (failures + listOf(SLEEP, STEPS, HEART, RESTING, CALORIES, TOTAL_CALORIES, DISTANCE, SPEED, OXYGEN, EXERCISE, WEIGHT, BODY_FAT)).toMutableSet(),
    )

    /** 把一段窗口的原始记录归到某一天；整天没有任何记录时返回 null（不建空文件）。
     *  有聚合结果时步数/消耗优先用聚合值（重叠记录不会重复计）。 */
    private fun buildDay(
        date: LocalDate,
        b: Bundle,
        zone: ZoneId,
        windowEnd: Instant,
        agg: DayAggregates? = null,
    ): DayData? {
        val dayStart = date.atStartOfDay(zone).toInstant()
        val dayEnd = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), windowEnd)
        if (!dayStart.isBefore(dayEnd)) return null

        fun inWindow(time: Instant) = time >= dayStart && time < dayEnd

        // HC 对 30 天以前只给一个兜底聚合值（实测恒为 1564.5 kcal），原始记录一条都读不到。
        // 这种"只有聚合值、没有原始记录"的日子不建文件，免得写出假数据。
        val hasRawRecord = b.sleep.any { inWindow(it.endTime) } ||
            b.steps.any { inWindow(it.endTime) } ||
            b.heart.any { rec -> rec.samples.any { inWindow(it.time) } } ||
            b.resting.any { inWindow(it.time) } ||
            b.calories.any { inWindow(it.endTime) } ||
            b.totalCalories.any { inWindow(it.endTime) } ||
            b.distances.any { inWindow(it.endTime) } ||
            b.speeds.any { rec -> rec.samples.any { inWindow(it.time) } } ||
            b.oxygen.any { inWindow(it.time) } ||
            b.exercises.any { inWindow(it.endTime) } ||
            b.weight.any { inWindow(it.time) } ||
            b.bodyFat.any { inWindow(it.time) }
        if (!hasRawRecord) return null

        val sleep = b.sleep
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.endTime) && it.endTime >= it.startTime }
            .sortedBy { it.startTime }
            .map { rec ->
                SleepSession(
                    start = rec.startTime,
                    end = rec.endTime,
                    source = rec.metadata.dataOrigin.packageName,
                    stages = rec.stages
                        .filter { it.endTime > it.startTime }
                        .map { st -> SleepStageItem(stageName(st.stage), st.startTime, st.endTime) },
                )
            }

        val stepRecords = b.steps
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.endTime) }
            .distinctBy { listOf(it.startTime, it.endTime, it.count, it.metadata.dataOrigin.packageName) }
        val stepsTotal = agg?.steps ?: stepRecords.takeIf { it.isNotEmpty() }?.sumOf { it.count }
        val stepsBySource = stepRecords
            .groupBy { it.metadata.dataOrigin.packageName }
            .mapValues { (_, records) -> records.sumOf { it.count } }
            .toSortedMap()

        val hr = b.heart
            .distinctBy { it.metadata.id }
            .flatMap { rec ->
                rec.samples
                    .filter { inWindow(it.time) }
                    .map { HeartRatePoint(it.time, it.beatsPerMinute, rec.metadata.dataOrigin.packageName) }
            }
            // 同一时刻同值同来源的样本可能来自两条重叠的 HC 记录，按内容再去一次重
            .distinctBy { listOf(it.at, it.bpm, it.source) }
            .sortedBy { it.at }

        val restingRecord = b.resting
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.time) }
            .maxByOrNull { it.time }

        val calorieRecords = b.calories
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.endTime) }
            .distinctBy { listOf(it.startTime, it.endTime, it.energy.inKilocalories, it.metadata.dataOrigin.packageName) }
        val calories = agg?.activeCalories
            ?: calorieRecords.takeIf { it.isNotEmpty() }?.sumOf { it.energy.inKilocalories }

        val totalCalorieRecords = b.totalCalories
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.endTime) }
            .distinctBy { listOf(it.startTime, it.endTime, it.energy.inKilocalories, it.metadata.dataOrigin.packageName) }
        val totalCalories = agg?.totalCalories
            ?: totalCalorieRecords
                .takeIf { it.isNotEmpty() }
                ?.sumOf { it.energy.inKilocalories }
                ?.takeIf { it > 0.0 }

        val distanceRecords = b.distances
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.endTime) }
            .distinctBy { listOf(it.startTime, it.endTime, it.distance.inMeters, it.metadata.dataOrigin.packageName) }
        val distanceMeters = distanceRecords
            .takeIf { it.isNotEmpty() }
            ?.sumOf { it.distance.inMeters }
            ?.takeIf { it > 0.0 }

        // 速度样本：时间 + 米/秒；同一时刻同值的重复样本按内容去重。
        val speedPoints = b.speeds
            .distinctBy { it.metadata.id }
            .flatMap { rec ->
                rec.samples
                    .filter { inWindow(it.time) }
                    .map { SpeedPoint(it.time, it.speed.inMetersPerSecond, rec.metadata.dataOrigin.packageName) }
            }
            .distinctBy { listOf(it.at, it.mps, it.source) }
            .sortedBy { it.at }
        val speedAvgMps = speedPoints
            .takeIf { it.isNotEmpty() }
            ?.map { it.mps }
            ?.average()

        // 血氧是瞬时记录，按样本取最小值/平均值/最大值。
        val oxygenPoints = b.oxygen
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.time) }
            .map { OxygenPoint(it.time, it.percentage.value, it.metadata.dataOrigin.packageName) }
            .distinctBy { listOf(it.at, it.percent, it.source) }
            .sortedBy { it.at }
        val oxygenValues = oxygenPoints.map { it.percent }
        val oxygenMin = oxygenValues.minOrNull()
        val oxygenAvg = oxygenValues.takeIf { it.isNotEmpty() }?.average()
        val oxygenMax = oxygenValues.maxOrNull()

        val exerciseRecords = b.exercises
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.endTime) }
            .distinctBy { listOf(it.startTime, it.endTime, it.exerciseType, it.metadata.dataOrigin.packageName) }
            .sortedBy { it.startTime }

        val hrSamples = b.heart.flatMap { it.samples }
        val exercises = exerciseRecords.map { rec ->
            val samples = hrSamples.filter { it.time >= rec.startTime && it.time <= rec.endTime }
            val avg = if (samples.isEmpty()) null else samples.sumOf { it.beatsPerMinute } / samples.size
            val kcal = calorieRecords
                .filter { it.endTime > rec.startTime && it.startTime < rec.endTime }
                .sumOf { it.energy.inKilocalories }
                .takeIf { it > 0.0 }
            val exDistance = distanceRecords
                .filter { it.endTime > rec.startTime && it.startTime < rec.endTime }
                .sumOf { it.distance.inMeters }
                .takeIf { it > 0.0 }
            val exSeconds = ChronoUnit.SECONDS.between(rec.startTime, rec.endTime).toDouble()
            ExerciseItem(
                start = rec.startTime,
                end = rec.endTime,
                typeName = exerciseTypeName(rec.exerciseType),
                avgHeartRate = avg,
                calories = kcal,
                source = rec.metadata.dataOrigin.packageName,
                distanceMeters = exDistance,
                avgSpeedMps = exDistance?.takeIf { exSeconds > 0 }?.div(exSeconds),
                title = rec.title?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

        val weightRecord = b.weight
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.time) }
            .maxByOrNull { it.time }

        val bodyFatRecord = b.bodyFat
            .distinctBy { it.metadata.id }
            .filter { inWindow(it.time) }
            .maxByOrNull { it.time }

        val hasAny = sleep.isNotEmpty() || stepsTotal != null || hr.isNotEmpty() ||
            restingRecord != null || calories != null || totalCalories != null ||
            distanceMeters != null || speedPoints.isNotEmpty() || oxygenPoints.isNotEmpty() ||
            exercises.isNotEmpty() || weightRecord != null || bodyFatRecord != null
        if (!hasAny) return null

        val missing = linkedSetOf<String>().apply {
            addAll(b.readFailures)
            if (sleep.isEmpty()) add(SLEEP)
            if (stepsTotal == null) add(STEPS)
            if (hr.isEmpty()) add(HEART)
            if (restingRecord == null) add(RESTING)
            if (calories == null) add(CALORIES)
            if (totalCalories == null) add(TOTAL_CALORIES)
            if (distanceMeters == null) add(DISTANCE)
            if (speedPoints.isEmpty()) add(SPEED)
            if (oxygenValues.isEmpty()) add(OXYGEN)
            if (exercises.isEmpty()) add(EXERCISE)
            if (weightRecord == null) add(WEIGHT)
            if (bodyFatRecord == null) add(BODY_FAT)
        }

        return DayData(
            date = date,
            sleep = sleep,
            stepsTotal = stepsTotal,
            stepsBySource = stepsBySource,
            heartRate = hr,
            restingHeartRate = restingRecord?.beatsPerMinute,
            restingHeartRateAt = restingRecord?.time,
            restingHeartRateSource = restingRecord?.metadata?.dataOrigin?.packageName ?: "",
            activeCalories = calories,
            totalCalories = totalCalories,
            exercises = exercises,
            weightKg = weightRecord?.weight?.inKilograms,
            weightAt = weightRecord?.time,
            weightSource = weightRecord?.metadata?.dataOrigin?.packageName ?: "",
            bodyFatPercent = bodyFatRecord?.percentage?.value,
            bodyFatAt = bodyFatRecord?.time,
            bodyFatSource = bodyFatRecord?.metadata?.dataOrigin?.packageName ?: "",
            distanceMeters = distanceMeters,
            speedAvgMps = speedAvgMps,
            oxygenMin = oxygenMin,
            oxygenAvg = oxygenAvg,
            oxygenMax = oxygenMax,
            oxygenPoints = oxygenPoints,
            speedPoints = speedPoints,
            missing = missing,
        )
    }

    private suspend fun readBundle(
        client: HealthConnectClient,
        start: Instant,
        end: Instant,
    ): Bundle {
        val b = Bundle()
        b.sleep = read(SleepSessionRecord::class, client, start, end, SLEEP, b.readFailures)
        b.steps = read(StepsRecord::class, client, start, end, STEPS, b.readFailures)
        b.heart = read(HeartRateRecord::class, client, start, end, HEART, b.readFailures)
        b.resting = read(RestingHeartRateRecord::class, client, start, end, RESTING, b.readFailures)
        b.calories = read(ActiveCaloriesBurnedRecord::class, client, start, end, CALORIES, b.readFailures)
        b.totalCalories = read(TotalCaloriesBurnedRecord::class, client, start, end, TOTAL_CALORIES, b.readFailures)
        b.distances = read(DistanceRecord::class, client, start, end, DISTANCE, b.readFailures)
        b.speeds = read(SpeedRecord::class, client, start, end, SPEED, b.readFailures)
        b.oxygen = read(OxygenSaturationRecord::class, client, start, end, OXYGEN, b.readFailures)
        b.exercises = read(ExerciseSessionRecord::class, client, start, end, EXERCISE, b.readFailures)
        b.weight = read(WeightRecord::class, client, start, end, WEIGHT, b.readFailures)
        b.bodyFat = read(BodyFatRecord::class, client, start, end, BODY_FAT, b.readFailures)
        return b
    }

    private suspend fun <T : Record> read(
        type: KClass<T>,
        client: HealthConnectClient,
        start: Instant,
        end: Instant,
        label: String,
        failures: MutableSet<String>,
    ): List<T> {
        return try {
            val out = ArrayList<T>()
            var token: String? = null
            do {
                val response = client.readRecords(
                    ReadRecordsRequest(
                        recordType = type,
                        timeRangeFilter = TimeRangeFilter.between(start, end),
                        pageToken = token,
                    )
                )
                out.addAll(response.records)
                token = response.pageToken
            } while (token != null)
            Log.d(TAG, "读取 $label ${out.size} 条")
            out
        } catch (e: Exception) {
            // 无权限或单项读取失败：跳过这一项，不整体放弃（3.4）
            Log.w(TAG, "读取 $label 失败：${e.javaClass.simpleName}: ${e.message}", e)
            failures.add(label)
            emptyList()
        }
    }

    private fun writeDay(day: DayData, zone: ZoneId) {
        val csv = CsvWriter()
        appendCsv(csv, day, zone)
        val target = ExportPaths.csv(day.date.toString())
        val bytes = csv.toBytes()
        // 内容没变就不动文件，避免历史日期每次增量都被重写（第 5 条归档规则）
        if (target.exists() && target.length() == bytes.size.toLong() &&
            target.readBytes().contentEquals(bytes)
        ) {
            return
        }
        ExportPaths.atomicWrite(target, bytes)
    }

    private fun appendCsv(csv: CsvWriter, day: DayData, zone: ZoneId) {
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")

        fun local(instant: Instant) = instant.atZone(zone)

        for (session in day.sleep) {
            val wake = local(session.end)
            val date = wake.toLocalDate().toString()
            val minutes = session.asleepMinutes
            csv.row(date, local(session.start).format(timeFmt), "sleep_start", local(session.start).format(timeFmt), "", session.source)
            csv.row(date, wake.format(timeFmt), "sleep_end", wake.format(timeFmt), "", session.source)
            csv.row(date, local(session.start).format(timeFmt), "sleep_duration", minutes.toString(), "min", session.source)
            for (stage in session.stages) {
                val start = local(stage.start)
                val stageMinutes = ChronoUnit.MINUTES.between(stage.start, stage.end)
                csv.row(date, start.format(timeFmt), "sleep_stage", stage.typeName, "", session.source)
                csv.row(date, start.format(timeFmt), "sleep_stage_duration", stageMinutes.toString(), "min", session.source)
            }
        }

        for (point in day.heartRate) {
            val t = local(point.at)
            csv.row(t.toLocalDate().toString(), t.format(timeFmt), "heart_rate", point.bpm.toString(), "bpm", point.source)
        }

        // 血氧是瞬时样本，逐条写。
        for (point in day.oxygenPoints) {
            val t = local(point.at)
            csv.row(t.toLocalDate().toString(), t.format(timeFmt), "oxygen_saturation", fmt1(point.percent), "%", point.source)
        }

        // 速度样本，逐条写。
        for (point in day.speedPoints) {
            val t = local(point.at)
            csv.row(t.toLocalDate().toString(), t.format(timeFmt), "speed", fmt2(point.mps), "m/s", point.source)
        }

        day.restingHeartRate?.let { bpm ->
            // 静息心率没有精确时刻，归到当天 00:00:00（与 10.5 的积累类口径一致）
            csv.row(day.date.toString(), "00:00:00", "resting_heart_rate", bpm.toString(), "bpm", day.restingHeartRateSource)
        }

        for (ex in day.exercises) {
            val end = local(ex.end)
            val date = end.toLocalDate().toString()
            val minutes = ChronoUnit.MINUTES.between(ex.start, ex.end)
            csv.row(date, local(ex.start).format(timeFmt), "exercise_type", ex.typeName, "", ex.source)
            ex.title?.let { csv.row(date, local(ex.start).format(timeFmt), "exercise_title", it, "", ex.source) }
            csv.row(date, local(ex.start).format(timeFmt), "exercise_duration", minutes.toString(), "min", ex.source)
            ex.avgHeartRate?.let {
                csv.row(date, local(ex.start).format(timeFmt), "exercise_avg_heart_rate", it.toString(), "bpm", ex.source)
            }
            ex.calories?.let {
                csv.row(date, local(ex.start).format(timeFmt), "exercise_calories", fmt1(it), "kcal", ex.source)
            }
            ex.distanceMeters?.let {
                csv.row(date, local(ex.start).format(timeFmt), "exercise_distance", fmt1(it), "m", ex.source)
            }
            ex.avgSpeedMps?.let {
                csv.row(date, local(ex.start).format(timeFmt), "exercise_avg_speed", fmt2(it), "m/s", ex.source)
            }
        }

        day.weightKg?.let { kg ->
            csv.row(day.date.toString(), "00:00:00", "weight", fmt1(kg), "kg", day.weightSource)
        }
        day.bodyFatPercent?.let { pct ->
            csv.row(day.date.toString(), "00:00:00", "body_fat", fmt1(pct), "%", day.bodyFatSource)
        }
        day.stepsTotal?.let { steps ->
            // 当日累计类统一 00:00:00（10.5）；规格 5.6 的 steps_total
            csv.row(day.date.toString(), "00:00:00", "steps_total", steps.toString(), "count", "")
        }
        for ((source, count) in day.stepsBySource) {
            csv.row(day.date.toString(), "00:00:00", "steps_source", count.toString(), "count", source)
        }
        day.totalCalories?.let { kcal ->
            // 当日累计类统一 00:00:00（10.5）；OPPO 只给总消耗
            csv.row(day.date.toString(), "00:00:00", "total_calories", fmt1(kcal), "kcal", "")
        }
        day.distanceMeters?.let { meters ->
            // 当日累计类统一 00:00:00（10.5）
            csv.row(day.date.toString(), "00:00:00", "distance_total", fmt1(meters), "m", "")
        }
        day.speedAvgMps?.let { mps ->
            csv.row(day.date.toString(), "00:00:00", "speed_avg", fmt2(mps), "m/s", "")
        }
        day.oxygenMin?.let { csv.row(day.date.toString(), "00:00:00", "oxygen_saturation_min", fmt1(it), "%", "") }
        day.oxygenAvg?.let { csv.row(day.date.toString(), "00:00:00", "oxygen_saturation_avg", fmt1(it), "%", "") }
        day.oxygenMax?.let { csv.row(day.date.toString(), "00:00:00", "oxygen_saturation_max", fmt1(it), "%", "") }
    }

    private fun fmt2(value: Double): String {
        val rounded = Math.round(value * 100.0) / 100.0
        return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
    }

    private fun fmt1(value: Double): String {
        val rounded = Math.round(value * 10.0) / 10.0
        return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
    }

    private fun maxInstant(a: Instant?, b: Instant?): Instant? = when {
        a == null -> b
        b == null -> a
        else -> if (a > b) a else b
    }

    private fun DayData.latestInstant(): Instant? {
        val candidates = buildList {
            sleep.forEach { add(it.end) }
            heartRate.forEach { add(it.at) }
            exercises.forEach { add(it.end) }
            restingHeartRateAt?.let { add(it) }
            weightAt?.let { add(it) }
            bodyFatAt?.let { add(it) }
        }
        return candidates.maxOrNull()
    }
}

internal fun exerciseTypeName(type: Int): String = when (type) {
    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "running"
    ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "walking"
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "cycling"
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "stationary_bike"
    ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "swimming_pool"
    ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "swimming_open_water"
    ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "strength_training"
    ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "stretching"
    ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS -> "calisthenics"
    ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "weightlifting"
    ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL -> "volleyball"
    ExerciseSessionRecord.EXERCISE_TYPE_BASEBALL -> "baseball"
    ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "yoga"
    ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "pilates"
    ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "hiking"
    ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> "dancing"
    ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "elliptical"
    ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "rowing_machine"
    ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING -> "stair_climbing"
    ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL -> "basketball"
    ExerciseSessionRecord.EXERCISE_TYPE_SOCCER -> "football_soccer"
    ExerciseSessionRecord.EXERCISE_TYPE_TENNIS -> "tennis"
    ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "badminton"
    ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS -> "table_tennis"
    ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "hiit"
    ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS -> "martial_arts"
    ExerciseSessionRecord.EXERCISE_TYPE_BOXING -> "boxing"
    ExerciseSessionRecord.EXERCISE_TYPE_GOLF -> "golf"
    ExerciseSessionRecord.EXERCISE_TYPE_SKIING -> "skiing"
    ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING -> "snowboarding"
    ExerciseSessionRecord.EXERCISE_TYPE_SKATING -> "skating"
    ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING -> "rock_climbing"
    ExerciseSessionRecord.EXERCISE_TYPE_SURFING -> "surfing"
    ExerciseSessionRecord.EXERCISE_TYPE_SCUBA_DIVING -> "scuba_diving"
    ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT -> "other_workout"
    else -> "unknown_$type"
}

/** 睡眠分期：HC 的整数常量转成可读名字。 */
internal fun stageName(stage: Int): String = when (stage) {
    SleepSessionRecord.STAGE_TYPE_AWAKE -> "awake"
    SleepSessionRecord.STAGE_TYPE_SLEEPING -> "sleeping"
    SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> "out_of_bed"
    SleepSessionRecord.STAGE_TYPE_LIGHT -> "light"
    SleepSessionRecord.STAGE_TYPE_DEEP -> "deep"
    SleepSessionRecord.STAGE_TYPE_REM -> "rem"
    SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED -> "awake_in_bed"
    else -> "unknown"
}

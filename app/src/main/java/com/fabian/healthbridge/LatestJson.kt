package com.fabian.healthbridge

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 生成 `latest.json`（规格 5.7 的字段，顺序固定）。
 *
 * 纯 Kotlin、不依赖 org.json：字段顺序和数字格式都由这里定死，
 * 同一天重导两次除 `generatedAt` 外逐字节一致（5.9）。
 */
internal object LatestJson {

    private val TS: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")

    fun build(
        day: DayData,
        generatedAt: OffsetDateTime,
        recordCount: Int,
        lastSyncToken: String?,
        zone: ZoneId,
    ): String {
        val sb = StringBuilder(1024)
        sb.append("{\n")
        field(sb, "schemaVersion", "1", last = false)
        field(sb, "generatedAt", quote(TS.format(generatedAt)), last = false)
        field(sb, "date", quote(day.date.toString()), last = false)
        field(sb, "lastSyncToken", lastSyncToken?.let(::quote) ?: "null", last = false)
        field(sb, "recordCount", recordCount.toString(), last = false)
        field(sb, "missing", stringArray(day.missing.toList()), last = false)

        // sleep
        if (day.sleep.isEmpty()) {
            field(sb, "sleep", "null", last = false)
        } else {
            sb.append("  \"sleep\": {\n")
            val totalMinutes = day.sleep.sumOf { it.asleepMinutes }
            sb.append("    \"totalMinutes\": ").append(totalMinutes).append(",\n")
            sb.append("    \"inBedMinutes\": ").append(day.sleep.sumOf { it.inBedMinutes }).append(",\n")
            sb.append("    \"awakeMinutes\": ").append(day.sleep.sumOf { it.awakeMinutes }).append(",\n")
            sb.append("    \"sessions\": [")
            day.sleep.forEachIndexed { index, session ->
                if (index > 0) sb.append(", ")
                sb.append("{\"start\": ").append(quote(TS.format(session.start.atZone(zone))))
                    .append(", \"end\": ").append(quote(TS.format(session.end.atZone(zone))))
                    .append(", \"inBedMinutes\": ").append(session.inBedMinutes)
                    .append(", \"asleepMinutes\": ").append(session.asleepMinutes)
                    .append(", \"awakeMinutes\": ").append(session.awakeMinutes)
                    .append(", \"stages\": {")
                val stageMinutes = linkedMapOf<String, Long>()
                for (stage in session.stages) {
                    val minutes = ChronoUnit.MINUTES.between(stage.start, stage.end)
                    stageMinutes[stage.typeName] = (stageMinutes[stage.typeName] ?: 0L) + minutes
                }
                val order = listOf("deep", "light", "rem", "awake", "out_of_bed", "sleeping", "awake_in_bed", "unknown")
                var first = true
                for (name in order + stageMinutes.keys.filter { it !in order }) {
                    val minutes = stageMinutes[name] ?: continue
                    if (!first) sb.append(", ")
                    first = false
                    sb.append(quote(name)).append(": ").append(minutes)
                }
                sb.append("}}")
            }
            sb.append("]\n  },\n")
        }

        field(sb, "steps", day.stepsTotal?.toString() ?: "null", last = false)
        if (day.stepsBySource.isNotEmpty()) {
            sb.append("  \"stepsBySource\": {")
            day.stepsBySource.entries.forEachIndexed { index, entry ->
                if (index > 0) sb.append(", ")
                sb.append(quote(entry.key)).append(": ").append(entry.value)
            }
            sb.append("},\n")
        }
        field(sb, "distanceMeters", day.distanceMeters?.let(::num1) ?: "null", last = false)
        field(sb, "speedAvgMps", day.speedAvgMps?.let(::num2) ?: "null", last = false)

        // oxygenSaturation：没有样本时整体 null
        if (day.oxygenMin == null || day.oxygenAvg == null || day.oxygenMax == null) {
            field(sb, "oxygenSaturation", "null", last = false)
        } else {
            sb.append("  \"oxygenSaturation\": {\"min\": ").append(num1(day.oxygenMin))
                .append(", \"avg\": ").append(num1(day.oxygenAvg))
                .append(", \"max\": ").append(num1(day.oxygenMax)).append("},\n")
        }

        // heartRate：没有样本时整体 null（5.8）
        if (day.heartRate.isEmpty()) {
            field(sb, "heartRate", "null", last = false)
        } else {
            val bpms = day.heartRate.map { it.bpm }
            sb.append("  \"heartRate\": {\"min\": ").append(bpms.min())
                .append(", \"avg\": ").append(bpms.average().roundToLong())
                .append(", \"max\": ").append(bpms.max()).append("},\n")
        }

        field(sb, "restingHeartRate", day.restingHeartRate?.toString() ?: "null", last = false)
        field(sb, "activeCalories", day.activeCalories?.let(::num1) ?: "null", last = false)
        field(sb, "totalCalories", day.totalCalories?.let(::num1) ?: "null", last = false)

        // exercises
        if (day.exercises.isEmpty()) {
            field(sb, "exercises", "[]", last = false)
        } else {
            sb.append("  \"exercises\": [\n")
            day.exercises.forEachIndexed { index, ex ->
                val minutes = ChronoUnit.MINUTES.between(ex.start, ex.end)
                sb.append("    {\"type\": ").append(quote(ex.typeName))
                if (ex.title != null) sb.append(", \"title\": ").append(quote(ex.title))
                sb.append(", \"start\": ").append(quote(TS.format(ex.start.atZone(zone))))
                    .append(", \"durationMinutes\": ").append(minutes)
                    .append(", \"avgHeartRate\": ").append(ex.avgHeartRate?.toString() ?: "null")
                    .append(", \"calories\": ").append(ex.calories?.let(::num1) ?: "null")
                    .append(", \"distanceMeters\": ").append(ex.distanceMeters?.let(::num1) ?: "null")
                    .append(", \"avgSpeedMps\": ").append(ex.avgSpeedMps?.let(::num2) ?: "null")
                    .append("}")
                if (index < day.exercises.lastIndex) sb.append(",")
                sb.append("\n")
            }
            sb.append("  ],\n")
        }

        field(sb, "weightKg", day.weightKg?.let(::num1) ?: "null", last = false)
        field(sb, "bodyFatPercent", day.bodyFatPercent?.let(::num1) ?: "null", last = true)
        sb.append("}\n")
        return sb.toString()
    }

    private fun field(sb: StringBuilder, name: String, value: String, last: Boolean) {
        sb.append("  \"").append(name).append("\": ").append(value)
        if (!last) sb.append(",")
        sb.append("\n")
    }

    private fun stringArray(values: List<String>): String =
        values.joinToString(prefix = "[", postfix = "]") { quote(it) }

    private fun num1(value: Double): String {
        val rounded = Math.round(value * 10.0) / 10.0
        return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
    }

    private fun num2(value: Double): String {
        val rounded = Math.round(value * 100.0) / 100.0
        return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
    }

    private fun Long.roundToLong(): Long = this

    private fun Double.roundToLong(): Long = Math.round(this)

    private fun quote(raw: String): String {
        val sb = StringBuilder(raw.length + 2)
        sb.append('"')
        for (c in raw) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }
}

package com.fabian.healthbridge

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

class LatestJsonTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val generatedAt: OffsetDateTime =
        OffsetDateTime.parse("2026-11-29T12:30:00+08:00")

    private fun instant(text: String): Instant = OffsetDateTime.parse(text).toInstant()

    @Test
    fun fullDay_matchesSchemaExactly() {
        val day = DayData(
            date = LocalDate.of(2026, 11, 29),
            sleep = listOf(
                SleepSession(
                    instant("2026-11-28T23:40:00+08:00"),
                    instant("2026-11-29T06:32:00+08:00"),
                    "com.xiaomi.health",
                    stages = listOf(
                        SleepStageItem(
                            "deep",
                            instant("2026-11-28T23:40:00+08:00"),
                            instant("2026-11-29T01:15:00+08:00"),
                        ),
                    ),
                )
            ),
            stepsTotal = 8342L,
            heartRate = listOf(
                HeartRatePoint(instant("2026-11-29T00:10:00+08:00"), 52L, "com.xiaomi.health"),
                HeartRatePoint(instant("2026-11-29T00:20:00+08:00"), 60L, "com.xiaomi.health"),
                HeartRatePoint(instant("2026-11-29T00:30:00+08:00"), 133L, "com.xiaomi.health"),
            ),
            restingHeartRate = 58L,
            activeCalories = 512.0,
            totalCalories = null,
            exercises = listOf(
                ExerciseItem(
                    start = instant("2026-11-29T07:10:00+08:00"),
                    end = instant("2026-11-29T07:48:00+08:00"),
                    typeName = "running",
                    avgHeartRate = 142L,
                    calories = 386.0,
                    source = "com.xiaomi.health",
                    distanceMeters = 4800.0,
                    avgSpeedMps = 7.5,
                )
            ),
            weightKg = 68.4,
            bodyFatPercent = 18.2,
            distanceMeters = 5230.5,
            speedAvgMps = 2.45,
            oxygenMin = 94.0,
            oxygenAvg = 96.0,
            oxygenMax = 98.0,
            missing = linkedSetOf(),
        )

        val expected = """
            {
              "schemaVersion": 1,
              "generatedAt": "2026-11-29T12:30:00+08:00",
              "date": "2026-11-29",
              "lastSyncToken": "2026-11-29T07:48:00+08:00",
              "recordCount": 42,
              "missing": [],
              "sleep": {
                "totalMinutes": 95,
                "inBedMinutes": 412,
                "awakeMinutes": 317,
                "sessions": [{"start": "2026-11-28T23:40:00+08:00", "end": "2026-11-29T06:32:00+08:00", "inBedMinutes": 412, "asleepMinutes": 95, "awakeMinutes": 317, "stages": {"deep": 95}}]
              },
              "steps": 8342,
              "distanceMeters": 5230.5,
              "speedAvgMps": 2.45,
              "oxygenSaturation": {"min": 94, "avg": 96, "max": 98},
              "heartRate": {"min": 52, "avg": 82, "max": 133},
              "restingHeartRate": 58,
              "activeCalories": 512,
              "totalCalories": null,
              "exercises": [
                {"type": "running", "start": "2026-11-29T07:10:00+08:00", "durationMinutes": 38, "avgHeartRate": 142, "calories": 386, "distanceMeters": 4800, "avgSpeedMps": 7.5}
              ],
              "weightKg": 68.4,
              "bodyFatPercent": 18.2
            }

        """.trimIndent().trimEnd() + "\n"

        val actual = LatestJson.build(
            day = day,
            generatedAt = generatedAt,
            recordCount = 42,
            lastSyncToken = "2026-11-29T07:48:00+08:00",
            zone = zone,
        )
        assertEquals(expected, actual)
    }

    @Test
    fun emptyDay_usesNullsAndMissingMetrics() {
        val missingNames = listOf(
            "sleep_duration", "steps_total", "heart_rate_avg", "resting_heart_rate",
            "active_calories_total", "distance_total", "speed_avg", "oxygen_saturation",
            "exercise_type", "weight", "body_fat",
        )
        val day = DayData(
            date = LocalDate.of(2026, 11, 29),
            sleep = emptyList(),
            stepsTotal = null,
            heartRate = emptyList(),
            restingHeartRate = null,
            activeCalories = null,
            totalCalories = null,
            exercises = emptyList(),
            weightKg = null,
            bodyFatPercent = null,
            missing = LinkedHashSet(missingNames),
        )

        val actual = LatestJson.build(day, generatedAt, 0, null, zone)

        assertEquals(
            """
            {
              "schemaVersion": 1,
              "generatedAt": "2026-11-29T12:30:00+08:00",
              "date": "2026-11-29",
              "lastSyncToken": null,
              "recordCount": 0,
              "missing": ["sleep_duration", "steps_total", "heart_rate_avg", "resting_heart_rate", "active_calories_total", "distance_total", "speed_avg", "oxygen_saturation", "exercise_type", "weight", "body_fat"],
              "sleep": null,
              "steps": null,
              "distanceMeters": null,
              "speedAvgMps": null,
              "oxygenSaturation": null,
              "heartRate": null,
              "restingHeartRate": null,
              "activeCalories": null,
              "totalCalories": null,
              "exercises": [],
              "weightKg": null,
              "bodyFatPercent": null
            }

            """.trimIndent().trimEnd() + "\n",
            actual,
        )
    }

    @Test
    fun sameInput_sameBytes() {
        val day = DayData(
            date = LocalDate.of(2026, 11, 29),
            sleep = emptyList(),
            stepsTotal = null,
            heartRate = emptyList(),
            restingHeartRate = null,
            activeCalories = null,
            totalCalories = null,
            exercises = emptyList(),
            weightKg = null,
            bodyFatPercent = null,
            missing = linkedSetOf(),
        )
        val a = LatestJson.build(day, generatedAt, 0, null, zone)
        val b = LatestJson.build(day, generatedAt, 0, null, zone)
        assertEquals(a, b)
    }
}

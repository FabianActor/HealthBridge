package com.fabian.healthbridge

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord

/**
 * 本 App 需要的全部只读权限：3.2 的 8 条 + 后台读取（需求方追加）。
 * ALL 用于授权请求；DATA 用于判定“数据能不能读”，后台那条是否可申请要等手机实测。
 */
object HealthPermissions {

    val DATA: Set<String> = linkedSetOf(
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(SpeedRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class),
        HealthPermission.getReadPermission(BodyFatRecord::class),
    )

    /** 读 30 天以前的历史数据；Android 14+ 的 HC 用「其他访问权限」单独授权。 */
    val HISTORY: String = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY

    /** 导出必需的权限（不含历史读取，缺历史只影响 30 天以前）。 */
    val REQUIRED: Set<String> = DATA + HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

    /** 授权页请求的完整集合；历史读取在功能可用时才加进去。 */
    val ALL: Set<String> = REQUIRED + HISTORY
}

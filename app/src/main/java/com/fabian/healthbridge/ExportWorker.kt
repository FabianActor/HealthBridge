package com.fabian.healthbridge

import android.content.Context
import android.os.Environment
import androidx.health.connect.client.HealthConnectClient
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * 后台周期任务：每个小时醒来一次，把当天数据全量重写一遍（5.9）。
 * 任何一步不满足（HC 不可用、没有读取权限、没有所有文件访问权限）都安静跳过，
 * 等主界面的按钮或下一次周期再试，不把失败堆成错误弹窗。
 */
class ExportWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext

        if (!ExportStore.isScheduleEnabled(app)) {
            return Result.success() // 用户暂停了定时任务
        }

        if (HealthConnectClient.getSdkStatus(app) != HealthConnectClient.SDK_AVAILABLE) {
            return Result.success() // 3.5：不可用就停，不重试
        }
        if (!Environment.isExternalStorageManager()) {
            return Result.success() // 等用户授权后再由按钮触发
        }

        val client = HealthConnectClient.getOrCreate(app)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }
            .getOrDefault(emptySet())
        if (!granted.containsAll(HealthPermissions.DATA)) {
            return Result.success() // 没授权就没有可导出的，等授权
        }

        return try {
            val outcome = HealthExporter(app).export()
            ExportStore.save(app, outcome)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

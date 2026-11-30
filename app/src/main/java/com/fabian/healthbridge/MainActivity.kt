package com.fabian.healthbridge

import android.app.AlertDialog
import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {

    private var client: HealthConnectClient? = null
    private lateinit var grantButton: Button
    private lateinit var exportButton: Button
    private lateinit var lastExportView: TextView
    private lateinit var statusView: TextView
    private lateinit var scheduleView: TextView
    private lateinit var scheduleToggleView: TextView
    private lateinit var hideRecentsView: TextView

    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    private val requestPermissions = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { granted ->
        renderPermissionState(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyWindowInsets()

        grantButton = findViewById(R.id.btn_grant)
        exportButton = findViewById(R.id.btn_export)
        lastExportView = findViewById(R.id.tv_last_export)
        statusView = findViewById(R.id.tv_status)
        scheduleView = findViewById(R.id.tv_schedule)
        scheduleView.setOnClickListener { showScheduleDialog() }
        scheduleToggleView = findViewById(R.id.tv_schedule_toggle)
        scheduleToggleView.setOnClickListener { toggleSchedule() }
        hideRecentsView = findViewById(R.id.tv_hide_recents)
        hideRecentsView.setOnClickListener { toggleHideFromRecents() }

        if (HealthConnectClient.getSdkStatus(this) != HealthConnectClient.SDK_AVAILABLE) {
            showUnavailable()
            return
        }

        client = HealthConnectClient.getOrCreate(this)
        ExportScheduler.ensurePeriodic(this)

        grantButton.setOnClickListener {
            // 部分厂商的 HC 虽把「读取历史数据」报为可用，但授权页没有入口、请求也会被丢弃，
            // 所以只请求常规的数据类型权限；历史权限仍保留在 Manifest 里，供未来的 HC 版本使用。
            requestPermissions.launch(HealthPermissions.REQUIRED)
        }
        exportButton.setOnClickListener {
            exportNow()
        }

        refreshPermissionState()
        refreshLastExport()
        renderSchedule()
        renderScheduleToggle()
        renderHideRecents()
        maybeShowFirstRunGuide()
        showRationaleIfRequested(intent)
    }

    /**
     * Health Connect 的授权页会通过 VIEW_PERMISSION_USAGE / 隐私说明入口打开本应用，
     * 这里给一屏数据用途说明，而不是直接落在主界面让用户一脸问号。
     */
    private fun showRationaleIfRequested(intent: Intent?) {
        val action = intent?.action ?: return
        if (action != ACTION_VIEW_PERMISSION_USAGE &&
            action != ACTION_SHOW_PERMISSIONS_RATIONALE
        ) {
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.rationale_title)
            .setMessage(R.string.rationale_message)
            .setPositiveButton(R.string.rationale_ok, null)
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showRationaleIfRequested(intent)
    }

    /** Android 15+ 强制 edge-to-edge，给系统栏 + 刘海留出内边距，不让按钮压到状态栏。 */
    private fun applyWindowInsets() {
        val root = findViewById<View>(R.id.root)
        val base = (24 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(base + bars.left, base + bars.top, base + bars.right, base + bars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        refreshLastExport()
        renderSchedule()
        renderScheduleToggle()
        renderHideRecents()
        applyHideFromRecents()
    }

    private fun showUnavailable() {
        statusView.text = getString(R.string.health_connect_unavailable)
        statusView.visibility = View.VISIBLE
        grantButton.isEnabled = false
        exportButton.isEnabled = false
    }

    private fun refreshPermissionState() {
        val current = client ?: return
        lifecycleScope.launch {
            val granted = runCatching { current.permissionController.getGrantedPermissions() }
                .getOrDefault(emptySet())
            renderPermissionState(granted)
        }
    }

    private fun renderPermissionState(granted: Set<String>) {
        val allGranted = granted.containsAll(HealthPermissions.DATA)
        grantButton.isEnabled = !allGranted
        grantButton.text = getString(
            if (allGranted) R.string.granted else R.string.grant_health_permission,
        )
    }

    private fun refreshLastExport() {
        val snapshot = ExportStore.read(this)
        val text = if (snapshot.lastExportAt == null) {
            getString(R.string.last_export_never)
        } else {
            val date = snapshot.lastSyncDate ?: "-"
            val at = snapshot.lastExportAt.substringAfter('T').take(8)
            getString(R.string.last_export_value, date, at, snapshot.lastCsvRows)
        }
        lastExportView.text = getString(R.string.last_export, text)
    }

    /** 6.7：首启一屏文案，引导 MIUI 省电/自启动设置，只弹一次；顺带显示省电策略当前状态。 */
    private fun maybeShowFirstRunGuide() {
        val prefs = getSharedPreferences("healthbridge.ui", MODE_PRIVATE)
        if (prefs.getBoolean(KEY_GUIDE_SHOWN, false)) return
        val power = getSystemService(PowerManager::class.java)
        val ignoring = power?.isIgnoringBatteryOptimizations(packageName) == true
        val message = getString(R.string.guide_message) + "\n\n" + getString(
            if (ignoring) R.string.guide_battery_ok else R.string.guide_battery_not,
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.guide_title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(R.string.guide_ok) { _, _ ->
                prefs.edit().putBoolean(KEY_GUIDE_SHOWN, true).apply()
            }
            .show()
    }

    private fun exportNow() {
        if (!Environment.isExternalStorageManager()) {
            Toast.makeText(this, R.string.need_all_files_access, Toast.LENGTH_LONG).show()
            openAllFilesAccessSettings()
            return
        }
        val current = client ?: return
        exportButton.isEnabled = false
        lifecycleScope.launch {
            val granted = runCatching { current.permissionController.getGrantedPermissions() }
                .getOrDefault(emptySet())
            if (!granted.containsAll(HealthPermissions.DATA)) {
                exportButton.isEnabled = true
                Toast.makeText(this@MainActivity, R.string.need_health_permission, Toast.LENGTH_LONG).show()
                return@launch
            }
            val outcome = withContext(Dispatchers.IO) {
                runCatching { HealthExporter(applicationContext).export() }
            }
            exportButton.isEnabled = true
            outcome.fold(
                onSuccess = { result ->
                    ExportStore.save(this@MainActivity, result)
                    refreshLastExport()
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.export_done, result.csvDataRows),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onFailure = {
                    Toast.makeText(this@MainActivity, R.string.export_failed, Toast.LENGTH_LONG).show()
                },
            )
        }
    }

    /** 主界面第二行：当前导出时间，点开改。 */
    private fun renderSchedule() {
        val morning = ExportStore.morningTime(this)
        val evening = ExportStore.eveningTime(this)
        scheduleView.text = getString(
            R.string.schedule_label,
            morning.format(timeFormat),
            evening.format(timeFormat),
        )
    }

    /** 定时任务开/关：关掉只是取消 WorkManager 的周期任务，立即导出不受影响。 */
    private fun renderScheduleToggle() {
        val on = ExportStore.isScheduleEnabled(this)
        scheduleToggleView.text = getString(
            R.string.schedule_toggle_label,
            getString(if (on) R.string.schedule_state_on else R.string.schedule_state_off),
        )
    }

    private fun toggleSchedule() {
        val next = !ExportStore.isScheduleEnabled(this)
        ExportScheduler.setEnabled(this, next)
        renderScheduleToggle()
        Toast.makeText(
            this,
            if (next) R.string.schedule_resumed else R.string.schedule_paused,
            Toast.LENGTH_LONG,
        ).show()
    }

    private fun showScheduleDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_schedule, null)
        val morningPicker = view.findViewById<TimePicker>(R.id.tp_morning)
        val eveningPicker = view.findViewById<TimePicker>(R.id.tp_evening)
        morningPicker.setIs24HourView(true)
        eveningPicker.setIs24HourView(true)
        val initialMorning = ExportStore.morningTime(this)
        val initialEvening = ExportStore.eveningTime(this)
        morningPicker.hour = initialMorning.hour
        morningPicker.minute = initialMorning.minute
        eveningPicker.hour = initialEvening.hour
        eveningPicker.minute = initialEvening.minute

        AlertDialog.Builder(this)
            .setTitle(R.string.schedule_title)
            .setView(view)
            .setPositiveButton(R.string.schedule_save) { _, _ ->
                val morning = LocalTime.of(morningPicker.hour, morningPicker.minute)
                val evening = LocalTime.of(eveningPicker.hour, eveningPicker.minute)
                if (morning == evening) {
                    Toast.makeText(this, R.string.schedule_same_time, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                ExportScheduler.applyTimes(this, morning, evening)
                renderSchedule()
                Toast.makeText(this, R.string.schedule_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.schedule_cancel, null)
            .show()
    }

    private fun renderHideRecents() {
        val hide = getSharedPreferences("healthbridge.ui", MODE_PRIVATE)
            .getBoolean(KEY_HIDE_RECENTS, false)
        hideRecentsView.text = getString(
            R.string.hide_recents_label,
            getString(if (hide) R.string.hide_state_on else R.string.hide_state_off),
        )
    }

    private fun toggleHideFromRecents() {
        val prefs = getSharedPreferences("healthbridge.ui", MODE_PRIVATE)
        val next = !prefs.getBoolean(KEY_HIDE_RECENTS, false)
        prefs.edit().putBoolean(KEY_HIDE_RECENTS, next).apply()
        renderHideRecents()
        applyHideFromRecents()
        Toast.makeText(
            this,
            if (next) R.string.hide_recents_on else R.string.hide_recents_off,
            Toast.LENGTH_LONG,
        ).show()
    }

    /** 可选设置：把当前任务从最近任务（Recents）里排除；关掉就恢复。 */
    private fun applyHideFromRecents() {
        val hide = getSharedPreferences("healthbridge.ui", MODE_PRIVATE)
            .getBoolean(KEY_HIDE_RECENTS, false)
        runCatching {
            val manager = getSystemService(ActivityManager::class.java) ?: return
            val tasks = manager.appTasks
            val mine = tasks.firstOrNull { it.taskInfo.id == taskId }
            (mine ?: tasks.firstOrNull())?.setExcludeFromRecents(hide)
        }
    }

    private fun openAllFilesAccessSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        }
    }

    private companion object {
        const val KEY_GUIDE_SHOWN = "first_run_guide_done"
        const val KEY_HIDE_RECENTS = "hide_from_recents"
        const val ACTION_VIEW_PERMISSION_USAGE = "android.intent.action.VIEW_PERMISSION_USAGE"
        const val ACTION_SHOW_PERMISSIONS_RATIONALE = "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE"
    }
}

# HealthBridge

把 Health Connect 里的健康数据只读导出成手机固定目录下的 CSV 与 JSON 文件，供外部应用读取。

> 理论上对所有支持 Health Connect 的健康记录软件都可用，但是不保证。

- 包名：`com.fabian.healthbridge`
- 输出目录：`/sdcard/Documents/HealthBridge/`
- 输出文件：`health-YYYY-MM-DD.csv`、`latest.json`
- 本 App 不联网、不发通知、不向 Health Connect 写入任何记录，也不调用任何外部接口。

## 1. 构建

构建环境：

| 组件 | 版本 |
| --- | --- |
| JDK | 17（Temurin 17.0.21.1+2） |
| Android SDK | `platforms;android-36`、`build-tools;36.0.0` |
| Gradle | 8.14.3 |
| AGP | 8.13.2 |
| Kotlin | 2.3.21 |

先在工程根目录建 `local.properties` 指向本机 SDK：

```properties
sdk.dir=<你的 Android SDK 路径>
```

```powershell
cd <仓库目录>
.\gradlew.bat :app:assembleDebug :app:assembleDev
```

产物：`app\build\outputs\apk\debug\app-debug.apk`（正式版）、`app\build\outputs\apk\dev\app-dev.apk`（开发版，包名 `.dev`、桌面名 `HealthBridge Dev`，可与正式版共存）。

### 与默认工程不同的两处取舍

1. **`android.overridePathCheck=true`**：工程路径含中文时，AGP 默认拒绝构建（`Your project path contains non-ASCII characters`）。该开关是 AGP 提供的官方绕过方式，已在中文路径下完整构建验证。路径全英文的环境可以删掉这一行。
2. **wrapper 指向腾讯镜像**：`gradle\wrapper\gradle-wrapper.properties` 的 `distributionUrl` 是 `https://mirrors.cloud.tencent.com/gradle/gradle-8.14.3-bin.zip`，并设 `validateDistributionUrl=false`。原因是 `services.gradle.org` 在部分网络下 HEAD 校验不稳。网络正常的环境可以改回官方地址。

## 2. 安装与验证

```powershell
adb mdns services                        # 无线调试端口每次开都变，先查
adb connect <ip>:<port>
adb devices
adb install -r 'app\build\outputs\apk\debug\app-debug.apk'
adb install -r 'app\build\outputs\apk\dev\app-dev.apk'   # 开发版，可与正式版共存
adb shell am start -n com.fabian.healthbridge/.MainActivity
adb shell ls -l /sdcard/Documents/HealthBridge/
```

`AndroidManifest.xml` 必须给 `.MainActivity` 同时声明两个 intent-filter，否则 HC 读取一律返回空、日志里报
`Incorrect health permission state ... does not specify handling android.intent.action.VIEW_PERMISSION_USAGE with android.intent.category.HEALTH_PERMISSIONS`：

- `androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE`（HC 的「数据用途」入口）
- `android.intent.action.VIEW_PERMISSION_USAGE` + category `android.intent.category.HEALTH_PERMISSIONS`（Android 14+ 平台权限页的数据用途入口）

## 3. 权限清单

| 权限 | 来源 | 说明 |
| --- | --- | --- |
| `health.READ_SLEEP`、`READ_STEPS`、`READ_HEART_RATE`、`READ_RESTING_HEART_RATE`、`READ_ACTIVE_CALORIES_BURNED`、`READ_EXERCISE`、`READ_WEIGHT`、`READ_BODY_FAT` | 只读需求 | 全部在 `AndroidManifest.xml` 显式声明 |
| `health.READ_TOTAL_CALORIES_BURNED` | 只读补充 | 部分健康软件只写「消耗的卡路里总数」，不写活动消耗记录；不加这条当日总消耗会一直为空 |
| `health.READ_DISTANCE`、`READ_SPEED`、`READ_OXYGEN_SATURATION` | 只读补充 | Health Connect 里可见、但常规字段表未列的三类；仍是只读 |
| `health.READ_HEALTH_DATA_IN_BACKGROUND` | 只读补充 | 后台 WorkManager 周期任务读取 Health Connect 必需；仍是只读 |
| `health.READ_TOTAL_CALORIES_BURNED` | 只读补充 | 部分健康软件只写「消耗的卡路里总数」而不写活动消耗，加这条才读得到消耗 |
| `health.READ_HEALTH_DATA_HISTORY` | 只读补充 | 用于读 30 天以前的全部历史；部分厂商的 HC 不提供单独授权入口，Manifest 声明保留 |
| `MANAGE_EXTERNAL_STORAGE` | 原子写需求 | 为在公共目录下直接写临时文件并原子 rename；用 MediaStore 无法原子覆盖 |
| `WAKE_LOCK`、`ACCESS_NETWORK_STATE`、`RECEIVE_BOOT_COMPLETED`、`FOREGROUND_SERVICE` | WorkManager 库自带 | 非本项目主动申请；其中 `RECEIVE_BOOT_COMPLETED` 承担重启后恢复，`ACCESS_NETWORK_STATE`/`FOREGROUND_SERVICE` 目前未使用 |
| `com.fabian.healthbridge.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | AGP 自动生成 | targetSdk 33+ 的自定义权限，非系统权限 |

不声明 `INTERNET`，不声明任何 `health.WRITE_*`，不声明 `POST_NOTIFICATIONS`。

## 4. 输出格式约定

- CSV 表头固定：`date,time,metric,value,unit,source`；UTF-8 无 BOM，行尾 LF，数值小数点用 `.`。
- **`time` 列**：当日累计类字段（`steps_total`、`steps_source`、`resting_heart_rate`、`total_calories`、`distance_total`、`speed_avg`、`oxygen_saturation_min/avg/max`、`weight`、`body_fat`）一律填 `00:00:00`；睡眠、训练与逐样本类字段（`heart_rate`、`oxygen_saturation`、`speed`、`sleep_stage*`）填各自的真实时间。选 `00:00:00` 是为了同一天重复导出时除 `generatedAt` 外逐字节一致。
- 跨零点的记录按醒来日期归档，不回头重写历史日期的文件。
- **目录**：`/storage/emulated/0/Documents/HealthBridge/`（`Environment.DIRECTORY_DOCUMENTS`）。App 私有目录 `/Android/data/` 第三方应用读不到，公共 `Documents` 已验证可读。
- **回填与增量**：首次运行回填 HC 里现有的全部历史（按年探测起点）；之后每次从 `lastSyncToken` 往前 1 天补缺口，整日重读重建，内容没变的文件不落盘（历史文件 mtime 不变）。
- **去重**：HC 里同一条记录可能带两个重叠的时间窗，按 `metadata.id` + 内容去重后写入。

## 5. 导出实现

- **CSV 内容**：一行一条原始记录。睡眠按会话写 `sleep_start` / `sleep_end` / `sleep_duration` 三行，并按 HC 的睡眠分期逐段写 `sleep_stage`（deep/light/rem/awake…）与 `sleep_stage_duration`（min）；训练按会话写 `exercise_type` / `exercise_title` / `exercise_duration` / `exercise_avg_heart_rate` / `exercise_calories`，有距离/速度时再写 `exercise_distance`（m）与 `exercise_avg_speed`（m/s）；心率按样本逐行，血氧按样本写 `oxygen_saturation`（%），速度按 HC 速度样本写 `speed`（m/s）；静息心率、体重、体脂、步数、当日总消耗、当日距离、当日平均速度、血氧日统计（`oxygen_saturation_min/avg/max`）每天 `00:00:00` 一行；步数再按来源写 `steps_source`（source 列为来源包名）。`heart_rate_min/avg/max`、`active_calories_total` 只进 `latest.json`（心率低/均/高可从逐样本现算）。
- **原子写**：`ExportPaths.atomicWrite` 写 `health-YYYY-MM-DD.csv.tmp` → `flush` + `fd.sync()` → `Files.move(..., ATOMIC_MOVE)` 覆盖目标；任一步失败删 tmp，旧文件保持完整。
- **`recordCount`**：CSV 数据行数（不含表头）。
- **`lastSyncToken`**：本次写入的数据里时间最晚的那条记录的开始/结束时刻，ISO8601 带时区（如 `2026-11-29T06:32:00+08:00`）；当天没有任何记录时为 `null`。取数据时间而不是导出时刻，是为了「同一天重导两次除 `generatedAt` 外逐字节一致」。
- **落盘**：`lastSyncToken`、`lastSyncDate`、`lastExportAt` 存 SharedPreferences（`ExportStore`），主界面「上次导出」直接读它。
- **周期任务**：两个 `PeriodicWorkRequest`，默认每天 **08:40** 与 **22:40** 各跑一次（Today 早读 08:45、早报 09:00，晚读 22:45、晚报 23:00），唯一名 `healthbridge.export.morning` / `.evening`。首次延迟用 `ExportScheduler.delayUntil` 对齐到下一个时间点；`ExportStore` 记录已排程的时间签名，用户改时间后只重排一次，不会每次启动都重置。`ExportWorker` 在 HC 不可用 / 无读取权限 / 无所有文件访问权限时安静跳过。
- **定时任务开关**：主界面「定时任务：开/关（点击切换）」。关掉时 `ExportScheduler.cancelAll` 取消两条周期任务，`ExportStore` 落 `scheduleEnabled=false`，Worker 入口也会再判一次；立即导出不受影响。开发版（`IS_DEV=true`）默认关，方便和正式版共用一个输出目录时手动控制谁在跑。
- **回填**：`HealthExporter.export` 首次跑从 2018 起逐年探测 HC 最早有步数的那天，再按月读取全部历史，每天一份 CSV；实测回填 30 多天，约 3 秒。受 HC 的 30 天读取窗口限制，能导出的最早日期取决于首次授权时间，更早的日期不会有原始记录。
- **增量**：之后每次从 `lastSyncToken` 减 1 天开始读，找出有记录的日期，整日重读重建；今天无论有没有数据都写一份。
- **步数与消耗的聚合口径**：步数、`activeCalories`、`totalCalories` 优先用 `HealthConnectClient.aggregate` 的当日聚合值（`StepsRecord.COUNT_TOTAL`、`ACTIVE_CALORIES_TOTAL`、`TotalCaloriesBurnedRecord.ENERGY_TOTAL`），没有聚合结果时才退回逐条求和。同一时段可能同时存在多条重叠记录，逐条求和会重复计。
- **30 天读取窗口**：HC 默认只允许读最近 30 天的原始记录；更早的日期 `readRecords` 返回空，`aggregate` 也可能只给一个固定的兜底值（实测不同日期返回同一个数）。因此 `buildDay` 要求当天至少有一条原始记录，只有聚合值、没有记录的日子不生成 CSV，避免写出假文件。有记录的日子，即使聚合值偶然是兜底值也不使用。
- **`latest.json`**：字段与顺序固定为 `schemaVersion`、`generatedAt`、`date`、`lastSyncToken`、`recordCount`、`missing`、`sleep`、`steps`、`distanceMeters`、`speedAvgMps`、`oxygenSaturation`、`heartRate`、`restingHeartRate`、`activeCalories`、`totalCalories`、`exercises`、`weightKg`、`bodyFatPercent`，由 `LatestJson` 手写拼接（不依赖 `org.json`，保证 JVM 单测可跑、字节稳定）。缺失项置 `null` 并写进 `missing`，元素用 metric 名（如 `steps_total`、`distance_total`、`oxygen_saturation`）。`sleep` 无数据整体为 `null`，有数据时 `{"totalMinutes":…,"inBedMinutes":…,"awakeMinutes":…,"sessions":[…]}`：`totalMinutes` 是实际睡着分钟，`inBedMinutes` 是整段，会话内 `stages` 按类型汇总分钟数；`stepsBySource` 仅在有步数来源时写（`{"来源包名": 步数}`，各来源原始记录相加，与去重后的 `steps` 口径不同）；`oxygenSaturation` 为 `{"min","avg","max"}`；运动项含 `distanceMeters`、`avgSpeedMps`、`title`（HC 记录标题，可空）。`latest.json` 同样走 tmp→fsync→rename。
- **幂等**：同一天重导两次，CSV 与 `latest.json` 除 `generatedAt` 外逐字节一致（`lastSyncToken` 取数据时间，不取导出时刻）。

### 单元测试

```powershell
.\gradlew.bat :app:verifyCsv      # JUnit4 跑 CSV 拼装 + latest.json 单测，7 个用例
```

`gradlew testDebugUnitTest` 在中文路径下会报 `ClassNotFoundException`（Gradle 测试 worker 起不来，非代码问题），所以另加了 `verifyCsv` 任务直接调 `JUnitCore`。测试依赖只有 `junit:junit:4.13.2`，`testImplementation`，不进 APK。

## 6. 界面说明

只做一个 Activity，从上到下是：授权按钮、立即导出按钮、上次导出行（`上次导出：2026-11-29 12:30:00，42 条`）、导出时间行（`导出时间：08:40 与 22:40（点击修改）`，点开是两个 24 小时时间选择器，保存后立即重排周期任务）、定时任务开关（`定时任务：开（点击切换）`）、最近任务隐藏开关（`最近任务中隐藏：关（点击切换）`，默认关）。

**数据用途说明**：HC 授权页和系统权限页会通过上面两个 intent 拉起本应用，此时弹一屏「HealthBridge 如何使用健康数据」，说明只读、写本地、不联网，点「知道了」关闭。主界面不会因为从这个入口进来而弹引导。

**首启引导**：第一次启动弹一屏文案，讲 MIUI 的省电策略、自启动、后台运行管理三处设置，用户点「知道了」后不再出现（flag 存 SharedPreferences）。所有机型都弹：文案对别的品牌同样适用，只是不点名的措辞。

**定时任务开关**：点一下切换开/关，状态存 `SharedPreferences("healthbridge.export")` 的 `scheduleEnabled`，默认开（开发版默认关）。关掉只取消两条周期任务，立即导出仍可用。

**最近任务隐藏**：点一下切换开/关，状态存 `SharedPreferences("healthbridge.ui")` 的 `hide_from_recents`，默认关。开启时用 `ActivityManager.AppTask#setExcludeFromRecents(true)` 把当前任务从**最近任务（Recents）**里排除，关掉立即恢复；切换后下次启动由 `onResume` 重新应用。范围只到 Recents：MIUI 的「后台运行管理」是系统设置页，App 没有 API 可自我隐藏，仍靠首启引导让用户自己关。

必要时多一个默认隐藏的 `tv_status`：`getSdkStatus()` 返回不可用时用它显示提示并停用两个按钮（Health Connect 不可用时要给出明确提示）。它不属于主界面的常规元素，仅在 Health Connect 不可用时出现。

## 7. 验证记录（示例数据）

设备：Android 15（API 36）真机。

| 项 | 结果 |
| --- | --- |
| 安装 | `adb install -r` 成功，包名 `com.fabian.healthbridge`，targetSdk 36 |
| 双版本共存 | 正式版 `com.fabian.healthbridge` 与开发版 `com.fabian.healthbridge.dev` 同时安装；aapt 实测桌面名分别为 `HealthBridge`、`HealthBridge Dev`，开发版默认不排定时任务 |
| 定时任务开关 | 开发版默认无 `ExportWorker` 作业；点开「定时任务」后出现两个作业（次日 08:40 与当日 22:40）；再点回关，`scheduleEnabled=false`、作业数归零 |
| 授权流程 | 全新安装点「授权 HEALTH CONNECT」→ HC 原生授权页 →「全部允许」→ `dumpsys package` 12 条 health 权限 `granted=true`、flags `USER_SET` |
| 读取 | 当日 CSV 数百数据行；步数与 HC 页面一致；睡眠两段合计约 7 小时；心率落在正常区间 |
| 缺项 | `missing` 中列出当日没有的指标（如 `weight`、`body_fat`），其余照常导出 |
| 原子写 | 导出后目录里无残留 `.tmp`，CSV 与 `latest.json` 完整可读 |
| 幂等 | 连续两次导出，CSV SHA256 相同，行数无重复 |
| 9.3 编码 | `adb shell cat` 可读，首字节 `64 61 74 65`（`date`），无 BOM，LF 行尾 |
| 存储权限 | 未授权时 Toast 提示并跳系统页；允许后 `appops get` = `allow`，导出成功 |
| 周期任务 | `dumpsys jobscheduler` 两个 `ExportWorker` 作业，与设置时间一致 |
| 导出时间可改 | 界面上改时间并保存，`shared_prefs` 写入分钟数，两个 Job 的 `TIME` 随之变化 |
| 目录与回填 | `/sdcard/Documents/HealthBridge/` 生成按日 CSV + `latest.json`，日志显示回填天数 |
| 步数历史 | 首次导出把 HC 的步数聚合按天补进 CSV（`steps_total`）；30 天窗口外的日期没有该行 |
| 距离/速度/血氧/分期 | 新增三类权限；血氧与速度逐样本写 CSV，睡眠分期逐段写 CSV，`latest.json` 只留按类型汇总；单日 CSV 可能到 100–200 KB |
| v8 修正 | 运动平均速度按秒计算（m/s），不再出现 2000+ m/s 的错值；`latest.json` 睡眠分期汇总后约 1 KB |
| v9 睡眠口径 | `sleep_duration` 改为实际睡着分钟（deep+light+rem+sleeping）；`latest.json` 增加 `inBedMinutes`/`awakeMinutes`。示例：整段 532 分、睡着 481 分、清醒 51 分，与手表「8 小时 01 分」一致 |
| v10 步数来源/训练标题 | 新增 `steps_source`（按来源拆分步数）与 `exercise_title`（如「健走」）；`latest.json` 增加 `stepsBySource` 与运动 `title`；聚合步数与各来源相加口径不同，不要互相校验 |
| 增量 | 第二次导出只写有变化的日期；`md5sum` 对比其余 CSV 不变，仅 `latest.json` 因 `generatedAt` 变化 |
| 去重 | 回填区间个别日期曾出现重复行；按 `metadata.id` + 内容去重后复检 `no dupes` |
| 总消耗 | `latest.json` 的 `totalCalories` 与 CSV 的 `total_calories` 行一致（11-30 为 1143 kcal） |
| 30 天边界 | 10-29 及以后有心率/睡眠；更早日期 `readRecords` 为空、`aggregate` 只返回固定兜底值，已跳过不写文件 |
| 首启引导 | 首次启动弹出，三条 MIUI 设置 + 「知道了」，点后 `first_run_guide_done=true` |
| 最近任务隐藏 | 开：多任务列表里本应用卡片消失；关：卡片立即回来；`dumpsys activity recents` 的 `mHiddenTasks` 同步变化 |
| 隐私说明 | `am start -a android.intent.action.VIEW_PERMISSION_USAGE -c android.intent.category.HEALTH_PERMISSIONS` 能拉起说明弹框 |

尚未验证：9.4（重启后 1 小时内时间戳前进，需重启手机）、9.5（连续一天不被省电策略杀掉，需等一天）。

## 8. 待定项

- 「所有文件访问」权限缺失时，当前实现是 Toast + 跳系统设置页（临时口径，最终界面口径未确认）。
- 9.4/9.5 待手机重启与 24 小时观察；「连续 24 小时每小时都有输出」「重启后 1 小时内」与「每天两次」的口径冲突，待需求方统一。
- `latest.json` 保留全量结构（含 `lastSyncToken`/`lastExportAt`/`recordCount` 等状态字段），不是只留三字段。
- 主界面目前是六行（授权、立即导出、上次导出、导出时间、定时任务、最近任务隐藏），比最初设计的三元素多三行，待需求同步；「后台列表」按确认指**最近任务（Recents）**，不含 MIUI 后台运行管理列表。
- 距离、速度、血氧、睡眠分期、运动距离/配速、`steps_total`、`total_calories`、`steps_source`、`exercise_title` 与原字段清单相比是追加项，形态由需求方追加确认；字段表本身未改。
- 睡眠 `sleep_duration` 取实际睡着分钟，而字段定义可按「结束−开始」算整段时长；两者语义不同，`latest.json` 用 `inBedMinutes`/`awakeMinutes` 区分，待需求方确认最终口径。

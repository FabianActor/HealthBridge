---
title: HealthBridge 健康数据导入 skill 使用与分享说明
summary: 说明从 OPPO 健康 → Health Connect → HealthBridge → 手机导出目录 → Today 健康记录的完整链路，以及安装 App、授予健康与存储权限、设置每天两次导出时间（默认 08:40 / 22:40，可改）、验证导出和分享给他人的步骤。
---

# HealthBridge 健康数据导入

## 这套东西解决什么问题

Today 安卓版没有声明 Health Connect 权限，读不到手表数据。HealthBridge 是一个只读的安卓小 App，把 Health Connect 里由 OPPO 健康同步上来的数据导出成普通文件；Today 侧的 skill 再读这些文件，写成每天一条健康记录。

## 完整链路

```text
OPPO 手表
  → OPPO 健康（手机 App）
  → Health Connect（系统健康数据中枢）
  → HealthBridge（只读导出 App）
  → <导出目录>/health-YYYY-MM-DD.csv + latest.json
  → Today skill（本目录）
  → 健康记录 health/healthbridge-daily-YYYY-MM-DD.md
```

App 不联网、不上传、不写 Health Connect，只在手机上写这两个文件。

本文用 `<导出目录>` 表示手机上的实际导出目录，`<健康记录目录>` 表示 Today 的健康记录目录；请按本机实际路径替换。

## 前置条件

- 一台 Android 手机。Android 8.0 及以上可安装 HealthBridge；Health Connect 在 Android 13 及以下需要单独安装 App，Android 14 及以上系统内置。
- OPPO 手表已和手机上的 OPPO 健康配对，OPPO 健康已开启向 Health Connect 写入（在 OPPO 健康的设置或第三方数据里找 Health Connect 同步）。
- 安装 HealthBridge APK（包名 `com.fabian.healthbridge`）。
- 给 HealthBridge 授予：Health Connect 只读权限（睡眠、步数、心率、静息心率、活动消耗、总消耗、运动、距离、速度、血氧、体重、体脂、后台读取，共 13 项）和「所有文件访问」权限。
- 关闭系统对 HealthBridge 的省电限制，允许自启动，否则定时导出会被系统杀掉。
- Today 能读手机文件（第一次读手机文件时按提示授权）。

## 安装与授权（第一次）

1. 安装 APK。debug 包需要从文件管理器或浏览器打开安装，系统会问是否允许安装未知来源应用，选允许。
2. 打开 HealthBridge，点「授权 HEALTH CONNECT」，在 Health Connect 页面选「全部允许」。
3. 首次启动会弹一屏说明，点「知道了」。按说明去系统设置：
   - 应用信息 → 省电策略 → 无限制；
   - 允许自启动；
   - 关闭「后台运行管理」对该 App 的限制。
4. 点「立即导出」。第一次会请求「所有文件访问」权限，允许后会自动回填最近 30 天内的历史数据（按天生成 CSV；更早的数据受 Health Connect 读取窗口限制，导不出），通常几秒完成。
5. 用文件管理器确认 `<导出目录>/` 下有 `health-YYYY-MM-DD.csv` 和 `latest.json`。

## 设置每天两次导出

1. 主界面有一行「导出时间：08:40 与 22:40（点击修改）」。
2. 点开是两个 24 小时制时间选择器，分别设早上和晚上。
3. 保存后 App 会立即重排两个定时任务，不需要重启。
4. 默认 08:40 / 22:40 只是建议值：让导出发生在你通常看数据之前，留 10–15 分钟余量即可。改成别的时间不影响 skill，skill 只认文件，不认固定时钟。
5. 两个任务名是 `healthbridge.export.morning` / `.evening`；手机重启后 WorkManager 会自动恢复，前提是 App 没有被「强行停止」。

## 验证

- 点「立即导出」，看主界面「上次导出：YYYY-MM-DD HH:mm:ss，N 条」是否更新。
- 看目录里当天 CSV 的修改时间。
- `latest.json` 里 `generatedAt` 是本次导出时刻，`date` 是数据归属日，`missing` 列出当天没拿到的指标。
- 如果目录里只有旧日期文件，说明定时任务没跑：先检查省电策略和自启动，再点「立即导出」。

## 在 Today 里使用

- 把 `healthbridge-health-import/` 整个目录放到 Today 的 skills 目录（与其他 skill 同级），或走 Today 当前的技能导入入口；`SKILL.md` 必须在目录根。
- 然后直接说「导入今天的 HealthBridge 数据」「补一下 11 月 25 日的健康记录」，或让每天的健康任务调用它。
- skill 会读手机文件、按固定口径整理，并写入健康记录；不会改手机上的原始文件。

## 常见问题

- **Health Connect 里看不到 HealthBridge**：确认 App 已安装并点过授权；Android 13 及以下确认 Health Connect App 已安装。
- **导出的数据是空的**：先看 OPPO 健康是否在往 Health Connect 写数据。Health Connect 里能看到数据，HealthBridge 才能导出。
- **历史日没有步数、体重、体脂、活动消耗**：体重、体脂、活动消耗在 OPPO 健康里本来就没有记录；步数受 Health Connect 30 天读取窗口限制，最早只能到首次授权时的窗口边缘，更早的日期没有 `steps_total` 行。历史 CSV 里有睡眠、逐样本心率、静息心率、训练，1.2 起每天还有 `steps_total` 和 `total_calories`；1.3 起还有睡眠分期、血氧、距离/速度（有记录才写）；1.4 起有按来源的 `steps_source` 和训练标题 `exercise_title`。缺就是没有记录，不是丢数据。
- **更早的日期没有 CSV，或只有一行 `total_calories`**：Health Connect 默认只允许读最近 30 天；0.2.0 以前还可能留下 `total_calories,1564.5` 的兜底占位文件，那不是真实数据，可以直接删掉。
- **当天文件一直不更新**：检查省电策略、自启动、后台运行限制；必要时打开 App 点「立即导出」。手机重启后任务通常会自动恢复。
- **睡眠只有十几分钟或超过 12 小时**：多为手表误判（未摘表、只记录到片段、含白天补睡）。skill 会保留原值并标注，不当作真实睡眠用于趋势。

## 分享给别人

- 分享两样东西：`healthbridge-health-import/` 目录（`SKILL.md` 和这份 README）和 `app-debug.apk`。
- 对方需要自己安装、自己授权；权限、账号和健康数据都不会随文件转移。
- 不要分享 `<导出目录>/` 里的 CSV 和 `latest.json`，里面是个人健康数据。
- 对方用的不是 OPPO 手表也可以，只要数据能进 Health Connect，这套链路同样可用。
- 本 skill 按 CSV 格式 `schemaVersion 1` 编写；App 改字段后需要同步更新 skill。

## 数据与隐私

- HealthBridge 不申请网络权限，不上传数据。
- 所有文件只存在手机本地；分享 APK 不包含任何健康数据。
- Today 侧只读文件，写入的是本机健康记录。

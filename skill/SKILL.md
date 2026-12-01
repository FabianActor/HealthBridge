---
name: healthbridge-health-import
title: HealthBridge 健康数据导入
summary: 读取手机 <导出目录>/ 的按天 CSV 与 latest.json，按固定口径合并睡眠段、计算心率低/均/高与静息心率、标注手表误判和缺失指标，每个日期写成一条 health/healthbridge-daily-YYYY-MM-DD.md；导出时间（默认 08:40、22:40）由 App 配置，不在 skill 内写死。
description: 当需要导入或读取 HealthBridge / OPPO 健康导出的健康数据、生成手机健康日小结、补写 healthbridge-daily 记录时使用。触发词：HealthBridge、health-YYYY-MM-DD.csv、latest.json、OPPO 健康导出、健康数据导入、healthbridge-daily。
version: 1.4.3
---

# HealthBridge 健康数据导入

## 用途

Today 安卓版没有声明 Health Connect 权限，读不到手表数据。HealthBridge 是手机上的只读导出 App，把 Health Connect 里由 OPPO 健康同步上来的数据落成普通文件；本 skill 负责读这些文件、按统一口径整理，并写成 Today 的健康记录。

只读：不修改手机上的 CSV/JSON，不向 Health Connect 写数据，不改 App 设置。

本文用 `<导出目录>` 表示手机上的实际导出目录，`<健康记录目录>` 表示 Today 的健康记录目录；请按本机实际路径替换。

## 一、读取数据

1. 先用 `DeviceList` 找 Android 设备，再用 `fs.list` 在手机的 Documents 下确认实际目录名，记作 `<导出目录>`；不同机型或系统版本可能不同，以实际列出的为准。
2. 目录里应有 `health-YYYY-MM-DD.csv` 和 `latest.json`。
3. 用 `fs.read` 按 UTF-8 读文本；CSV 现在含血氧与心率逐样本，单日可能 100–200 KB，一次读不完整就按 `lineStart`/`lineEnd` 分段读，不要跳过。
4. 设备不可达或文件读不到时，直接说明缺哪个文件、哪一步失败；不要用旧数据、其他日期或猜测补上。

## 二、文件与字段

### 2.1 每日 CSV

- 文件名：`health-YYYY-MM-DD.csv`，`YYYY-MM-DD` 是记录归属日（本地日期）。
- 编码：UTF-8 无 BOM，行尾 LF，数值小数点用 `.`，无千分位。
- 表头固定：`date,time,metric,value,unit,source`。

| 列       | 含义                                                                                                   |
| -------- | ------------------------------------------------------------------------------------------------------ |
| `date`   | 记录归属日 `YYYY-MM-DD`                                                                                |
| `time`   | 本地时刻 `HH:mm:ss`；当日累计类字段固定 `00:00:00`                                                     |
| `metric` | 指标名，见下表                                                                                         |
| `value`  | 数值或字符串；含逗号时按 RFC 4180 用双引号包裹                                                         |
| `unit`   | `min`、`count`、`bpm`、`kcal`、`kg`、`m`、`m/s`、`%` 之一；睡眠起止和运动类型为空字符串（旧版本可能写 `-`），都按无单位处理 |
| `source` | `healthconnect:<RecordType>:<recordId>`，同一条记录拆成的多行共享同一个 recordId                       |

`metric` 取值：

| metric                    | value 含义                              | unit   | time 列    | 说明                                                  |
| ------------------------- | --------------------------------------- | ------ | ---------- | ----------------------------------------------------- |
| `sleep_start`             | 睡眠段开始 `HH:mm:ss`                   | 空     | 入睡时刻   | 与同 recordId 的 `sleep_end`、`sleep_duration` 是一段 |
| `sleep_end`               | 睡眠段结束 `HH:mm:ss`                   | 空     | 醒来时刻   | `date` 是醒来日                                       |
| `sleep_duration`          | 实际睡着时长（整数分钟）                | `min`  | 入睡时刻   | v1.4 起按 deep+light+rem+sleeping 计；整段=end−start，清醒段看 `sleep_stage=awake` |
| `sleep_stage`             | 睡眠分期（deep/light/rem/awake/out_of_bed/sleeping/awake_in_bed/unknown） | 空 | 分期开始时刻 | v1.3 起；与同 recordId 的 `sleep_stage_duration` 是一段 |
| `sleep_stage_duration`    | 该分期时长（整数分钟）                  | `min`  | 分期开始时刻 | v1.3 起；逐段明细，用来算深睡/浅睡/REM/清醒占比      |
| `steps_total`             | 当日累计步数                            | `count` | `00:00:00` | 每天一行，取 HC 聚合；仅最近 30 天                    |
| `steps_source`            | 某来源的当日步数                        | `count` | `00:00:00` | v1.4 起；source 列是来源包名；各来源相加与 `steps_total` 口径不同，别互相校验 |
| `heart_rate`              | 单次心率采样                            | `bpm`  | 采样时刻   | 每次采样一行                                          |
| `oxygen_saturation`       | 单次血氧采样                            | `%`    | 采样时刻   | v1.3 起；逐样本一行                                    |
| `speed`                   | 单次速度采样                            | `m/s`  | 采样时刻   | v1.3 起；HC 速度样本，不是配速                        |
| `resting_heart_rate`      | 静息心率                                | `bpm`  | `00:00:00` | 当天最后一条                                          |
| `exercise_type`           | 运动类型（Health Connect 枚举名，小写） | 空     | 开始时刻   | 与同 recordId 的时长/心率/消耗是一段训练              |
| `exercise_title`          | 训练标题（HC 记录自带，如「健走」）     | 空     | 开始时刻   | v1.4 起；可能为空，比 `exercise_type` 更可读           |
| `exercise_duration`       | 该次训练时长（整数分钟）                | `min`  | 开始时刻   |                                                       |
| `exercise_avg_heart_rate` | 该次训练平均心率                        | `bpm`  | 开始时刻   | 可能没有                                              |
| `exercise_calories`       | 该次训练消耗                            | `kcal` | 开始时刻   | 可能没有                                              |
| `exercise_distance`       | 该次训练距离                            | `m`    | 开始时刻   | v1.3 起；可能没有                                      |
| `exercise_avg_speed`      | 该次训练平均速度                        | `m/s`  | 开始时刻   | v1.3 起；由距离/时长算得，不是配速                    |
| `total_calories`          | 当日总消耗（含基础代谢）                | `kcal` | `00:00:00` | 每天一行，取自 HC 聚合                                |
| `distance_total`          | 当日距离合计                            | `m`    | `00:00:00` | v1.3 起；有记录的日才写                                |
| `speed_avg`               | 当日平均速度                            | `m/s`  | `00:00:00` | v1.3 起；当天速度样本的均值，不是配速                 |
| `oxygen_saturation_min`   | 当日血氧最低                            | `%`    | `00:00:00` | v1.3 起；有样本才写                                    |
| `oxygen_saturation_avg`   | 当日血氧平均                            | `%`    | `00:00:00` | v1.3 起；有样本才写                                    |
| `oxygen_saturation_max`   | 当日血氧最高                            | `%`    | `00:00:00` | v1.3 起；有样本才写                                    |
| `weight`                  | 体重                                    | `kg`   | `00:00:00` | 当天最后一条                                          |
| `body_fat`                | 体脂率                                  | `%`    | `00:00:00` | 当天最后一条                                          |

关键点：**CSV 有 `steps_total`、`total_calories`、`distance_total`、`speed_avg`、`oxygen_saturation_*` 和睡眠分期，没有 `heart_rate_min/avg/max` 和 `active_calories_total`**。步数、总消耗都取 HC 聚合值，可能比健康软件首页显示的小（差额是 App 读不到的部分）；心率低/均/高要从逐样本 `heart_rate` 行现算；血氧日统计直接读 `oxygen_saturation_*`，不要用逐样本重算去覆盖。活动消耗只写在 `latest.json`，不要拿总消耗当运动消耗。v1.4 起还有 `steps_source`（各来源原始相加，与去重后的 `steps_total` 可能不一致）和 `exercise_title`（如「健走」）；`sleep_duration` 是实际睡着分钟，不是整段。

### 2.2 latest.json

与 CSV 同目录，只描述**最后一次导出那天**，每次导出整体重写。

| 字段               | 含义                                                                        |
| ------------------ | --------------------------------------------------------------------------- |
| `schemaVersion`    | 固定 `1`                                                                    |
| `generatedAt`      | 导出时刻，ISO 8601 带 `+08:00`                                              |
| `date`             | 数据归属日 `YYYY-MM-DD`                                                     |
| `lastSyncToken`    | 本次写入的数据里时间最晚一条记录的时刻；当天无记录为 `null`                 |
| `recordCount`      | 当日 CSV 的数据行数（不含表头）                                             |
| `missing`          | 缺失指标名数组，元素用 CSV 的 metric 名                                     |
| `sleep`            | `null` 或 `{totalMinutes, inBedMinutes, awakeMinutes, sessions:[{start,end,totalMinutes,inBedMinutes,awakeMinutes,stages}]}`；`totalMinutes` 是实际睡着，`inBedMinutes` 是整段，stages 按类型汇总分钟数，时间带 `+08:00` |
| `steps`            | 当日累计步数，或 `null`                                                     |
| `stepsBySource`    | 有步数时写 `{来源包名: 步数}`，各来源原始记录相加；仅非空时出现               |
| `distanceMeters`   | 当日距离合计（米），或 `null`                                               |
| `speedAvgMps`      | 当日平均速度（m/s），或 `null`                                              |
| `oxygenSaturation` | `null` 或 `{min,avg,max}`（%）                                              |
| `heartRate`        | `null` 或 `{min,avg,max}`                                                   |
| `restingHeartRate` | 静息心率，或 `null`                                                         |
| `activeCalories`   | 当日活动消耗（千卡），或 `null`                                             |
| `totalCalories`    | 当日总消耗（千卡，含基础代谢），或 `null`                                  |
| `exercises`        | 数组，元素含 `type`、`title`、`start`、`durationMinutes`、`avgHeartRate`、`calories`、`distanceMeters`、`avgSpeedMps` |
| `weightKg`         | 体重（kg），或 `null`                                                       |
| `bodyFatPercent`   | 体脂率（%），或 `null`                                                      |

缺失项在 JSON 里置 `null`，同时出现在 `missing` 数组。`sleep` 无数据时整体为 `null`。

### 2.3 哪个文件有什么

| 指标         | 每日 CSV       | latest.json        |
| ------------ | -------------- | ------------------ |
| 睡眠段       | 有             | 有（当天聚合）     |
| 睡眠分期     | 有（逐段）     | 有（按类型汇总分钟） |
| 逐样本心率   | 有             | 无                 |
| 心率低/均/高 | 无，需现算     | 有                 |
| 血氧         | 有（逐样本 + 日统计） | 有（当日 min/avg/max） |
| 距离 / 速度  | 有（日合计 + 训练项） | 有（当天聚合） |
| 静息心率     | 有（若有记录） | 有（若有记录）     |
| 步数         | 有（v1.2 起每天一行） | 有（当天聚合） |
| 活动消耗     | 无             | 有（仅最后导出日） |
| 总消耗       | 有（有原始记录的日子） | 有（当天聚合）     |
| 训练         | 有             | 有                 |
| 体重 / 体脂  | 有（若有记录） | 有（若有记录）     |

历史日的步数直接读 CSV 的 `steps_total`；`latest.json` 的步数只对应它自己的 `date`，不要拿去补其他日期。活动消耗仍只有 `latest.json` 有。

### 2.4 30 天读取窗口

- Health Connect 默认只让 App 读最近 30 天的数据；更早的日期没有 CSV 是平台限制，不是导出失败。
- 步数同样受这个窗口限制：最早只能到首次授权时的 30 天窗口边缘，再早的日期 CSV 里没有 `steps_total`，不要按历史趋势补。
- 0.2.0 以前的版本可能在更早日期留下只有一行 `total_calories,1564.5` 的 CSV，那是兜底占位值，不是当天真实消耗；0.2.0 起不再生成，看到就忽略或删掉。
- 想留更长的历史，只能持续导出、把文件存着；卸载重装 App 会让 30 天窗口从当天重新算。

## 三、时区与日期归属

- 统一用 `Asia/Shanghai`。CSV 里的时间已经是设备本地时间，不做 UTC 换算。
- 睡眠按**醒来日**归档：主睡眠通常是**前一天晚上入睡、当天早晨醒来**的那一觉；午睡、小睡也按醒来（结束）时刻归到当天，可能出现在同一天的后半天。`date` 是醒来日，`sleep_start` 的时间可能早于当天。例：`health-2026-11-30.csv` 里的主睡眠是 11-29 夜—11-30 早，不是 11-30 夜。
- 不要把某天的睡眠挪回前一天，也不要回头重写历史文件。
- 判断导出时是否睡到一半：如果导出文件里最后一刻仍在睡眠中（最后一笔 `sleep_end` 或 `sleep_stage` 的结束紧贴 `generatedAt`），说明导出那一刻人还在睡，这一觉只导到半截；等下一次导出再取完整，不要把它当整夜睡眠写进报告。
- “今天”取当前 Clock 的本地日期；文件 `date` 与本地日期不一致时，以文件 `date` 为准并说明。
- `generatedAt`、`lastSyncToken`、`sleep.sessions` 里的偏移直接引用，不换算。

## 四、睡眠段合并

同一份 CSV 里可能有多段睡眠，按以下顺序处理：

> **日期归属**：本节合并的是「当天醒来」的睡眠。主睡眠通常前一晚入睡、当天早上醒来；午睡、小睡也按醒来时刻归到当天，写日记录时不要只写夜间那一觉，也不要把次日才结束的睡眠提前算进来。

1. **按 recordId 聚合**：`source` 里的 recordId 相同的一组 `sleep_start` / `sleep_end` / `sleep_duration` 是同一段。缺任一字段的段丢弃，并在日记录里注明“有 1 段睡眠字段不全，未计入”。
2. **定段**：开始取 `sleep_start`，结束取 `sleep_end`，时长用 `sleep_duration`（v1.4 起是实际睡着分钟）；整段时长 = 结束 − 开始，两者的差是清醒；不要用起止差覆盖 `sleep_duration`。
3. **合并相邻段**：按开始时间排序，相邻两段间隔 ≤ 30 分钟、且两段都 ≥ 30 分钟时，视为同一晚被手表拆段，合并为一段（开始取第一段开始，结束取最后一段结束）。小于 30 分钟的段不参与合并。
4. **分类**：
   - 合并后 ≥ 30 分钟且 ≤ 12 小时：有效睡眠。
   - 合并后 < 30 分钟：碎片，记为“零睡”，不计入主睡眠。
   - 合并后 > 12 小时：保留原值，但标注可信度低。
5. **主睡眠**：有效睡眠里最长的一段；其余有效段按“另有 HH:mm–HH:mm（N 分钟）”列出。
6. **判定与标注**（默认口径，除非用户明确要求，不临时改阈值）：
   - 单段 < 30 分钟：`（碎片，疑似手表误判，不计入睡眠）`
   - 主睡眠 < 60 分钟：`（睡眠过短，疑似手表误判或只记录到片段，不当作整夜睡眠，不纳入趋势）`
   - 主睡眠 > 12 小时：`（超过 12 小时，可信度低：可能未摘表或含白天补睡，不纳入趋势）`
7. **输出**：写主睡眠的入睡、醒来和时长；再补充其他段和碎片。例：
   - `- 睡眠：23:30 入睡，07:15 醒，共 7 小时 45 分。`
   - `- 睡眠：01:30 入睡，07:20 醒，共 5 小时 50 分；另有 13:05–13:25（20 分钟）1 段零睡。`
   - `- 睡眠：14:02 入睡，14:17 醒，共 15 分钟（睡眠过短，疑似手表误判，不当作整夜睡眠）。`
   - `- 睡眠：21:40 入睡，11:05 醒，共 13 小时 25 分（超过 12 小时，可信度低：可能未摘表或含白天补睡）；另有 20:10–20:28（18 分钟）1 段零睡。`
8. **趋势只用主睡眠时长**，不把午睡和夜间睡眠相加；有误判标注的日子不参与趋势判断。

## 五、心率与静息心率

### 5.1 心率低 / 均 / 高

- 当天有 `latest.json` 且 `date` 对得上：直接用 `heartRate.min` / `avg` / `max`，与 App 和 Health Connect 的聚合一致。
- 历史日只有 CSV：对该日所有 `heart_rate` 行计算：
  - 最低 = 最小值；
  - 最高 = 最大值；
  - 平均 = 所有样本的算术平均，四舍五入到整数。
- 平均按采样点等权，采样间隔不均匀，只作参考；不要用训练平均心率代替全天平均。
- 没有任何 `heart_rate` 行：写“心率无记录”，不要用静息心率或训练心率反推。
- 当天是部分数据时，在“口径”里说明平均值只覆盖到导出时刻。

### 5.2 静息心率

- 优先用 `latest.json.restingHeartRate`；历史日取 CSV 的 `resting_heart_rate`。
- 正常每天一条，`time` 为 `00:00:00`；若出现多条，取最后一条，并在日记录里注明“当天有多个静息心率，取最后一条”。
- 没有记录时写“静息心率无记录”。**不要用最低心率代替静息心率**；OPPO 手表不写这项时，缺就是缺。

## 六、缺失值的写法

| 指标        | 数据来源                                | 没有时怎么写                                            |
| ----------- | --------------------------------------- | ------------------------------------------------------- |
| 睡眠        | CSV `sleep_*`                           | `睡眠：无记录`                                          |
| 睡眠分期    | CSV `sleep_stage*`                      | `无睡眠分期`（有睡眠段但没有分期时）                    |
| 心率        | CSV `heart_rate` 或 latest.json         | `心率：无记录`                                          |
| 静息心率    | CSV `resting_heart_rate` 或 latest.json | `静息心率无记录`                                        |
| 血氧        | CSV `oxygen_saturation*` 或 latest.json | `血氧无记录`；只有逐样本时现算 min/avg/max               |
| 距离 / 速度 | CSV `distance_total`/`speed_avg` 或 latest.json | `距离无记录` / `速度无记录`（本机记录很少，缺是正常） |
| 步数        | CSV `steps_total` 或 latest.json        | `步数无记录`；30 天窗口外的历史日写 `该日无步数指标`   |
| 活动消耗    | 仅 latest.json，且仅最后导出日          | 当天：`无记录`；历史日：`该 CSV 未含活动消耗指标，无值` |
| 总消耗      | CSV `total_calories` 或 latest.json     | `无记录`                                                |
| 体重 / 体脂 | CSV `weight` / `body_fat`               | `无记录`                                                |
| 运动        | CSV `exercise_type`                     | `无运动记录`                                            |

规则：

- 缺失就写“无值/无记录”，**不要填 0、不要插值、不要抄邻近日期**。
- 缺失项统一收进“缺失”一行，用中文指标名列出；不要只写 `null`。
- `latest.json.missing` 是 App 侧的权威缺失清单；与 CSV 现算结果冲突时，以能直接读到的原始记录为准，并在口径里说明差异。
- 历史 CSV 通常有 `heart_rate`、`sleep_*`、`resting_heart_rate`、`exercise_*`、`steps_total`、`total_calories`；v1.3 起还有 `sleep_stage*`、`oxygen_saturation*`、`distance_total`、`speed_avg`，v1.4 起有 `steps_source`、`exercise_title`，但不是每天都有（取决于手表哪几天记了这些数据）。没有体重、体脂、活动消耗属于数据源限制，不是丢数据。v1.1 及更早版本导出的历史文件可能没有 `steps_total`、`total_calories` 或分期/血氧，以文件里有没有这一行为准。

## 七、写成日记录

路径固定：`health/healthbridge-daily-YYYY-MM-DD.md`，一天一条，标题用 `## YYYY-MM-DD HealthBridge 导出记录`。

### 7.1 模板

```markdown
## 2026-01-15 HealthBridge 导出记录

- 数据源：手机 Health Connect（OPPO 健康同步），文件 <导出目录>/health-YYYY-MM-DD.csv，300 条记录，导出时间 07:05，lastSyncToken 2026-01-15T06:40:00+08:00。
- 主睡眠（前一晚—当天早）：23:30 入睡，07:15 醒，共 7 小时 45 分；深睡 114 分、浅睡 223 分、REM 144 分、清醒 51 分。
- 心率：最低 50、平均 65、最高 120，静息 55。
- 血氧：最低 71%、平均 95%、最高 99%。
- 步数：6000 步（当日累计）。
- 总消耗：1145 千卡（含基础代谢）。
- 距离：1397 米，平均速度 0.6 m/s。
- 缺失：体重、体脂、活动消耗、运动类型均无值。
- 口径：这是截至 07:05 的导出数据，之后的记录未包含；单日只能看状态，判趋势要等全天数据或多日回填。
```

### 7.2 各行的写法

- **数据源**：路径写 `<导出目录>/health-YYYY-MM-DD.csv`；`N 条记录` 用 `latest.json.recordCount`，历史日用 CSV 数据行数；导出时间用 `generatedAt` 的本地 `HH:mm`。
  - 当天有 `latest.json` 且日期一致：追加 `，lastSyncToken <原值>`。
  - 历史回填：写 `，YYYY-MM-DD HH:mm 由 HealthBridge 回填导出`，时间取文件修改时间（`fs.list` 的 `modified` 转 `Asia/Shanghai`）；拿不到就写“导出时间未知”，不要编。
- **睡眠**：主睡眠写前一晚入睡、当天早晨醒来那一觉；午睡、小睡同样按醒来日归到当天，接在主睡眠后面（如「另有 13:00–13:40 午睡 40 分钟」）。按第四节合并。
- **睡眠分期**（有才写）：`深睡 X 分、浅睡 Y 分、REM Z 分、清醒 W 分`；取 CSV `sleep_stage_duration` 按类型求和，或 `latest.json.sleep.sessions[].stages`。没有分期就不写这句，不要用总时长反推。
- **心率**：`最低 X、平均 Y、最高 Z，静息 R`；静息缺失写 `静息心率无记录`；整项缺失写 `心率：无记录`。
- **血氧**（有才写）：`血氧：最低 X%、平均 Y%、最高 Z%`；当天用 `latest.json.oxygenSaturation`，历史日读 CSV `oxygen_saturation_min/avg/max`，只有逐样本时现算。低值只陈述数值和样本量，不做医学判断。
- **步数**：当天写 `N 步（截至 HH:mm）`，历史日写 `N 步（当日累计）`，取 CSV 的 `steps_total`；该日没有 `steps_total` 时写 `该日无步数指标`。
- **总消耗**（有才写）：`总消耗 N 千卡（含基础代谢）`；取 CSV 的 `total_calories`，当天也可用 `latest.json.totalCalories`。它与运动消耗是两回事，不要相加或相减。
- **距离 / 速度**（有才写）：`距离：N 米，平均速度 X m/s`；取 CSV `distance_total` / `speed_avg`，当天也可用 `latest.json.distanceMeters` / `speedAvgMps`。本机记录稀疏，没有就不写，不要从步数推算。
- **运动**（有才写）：`跑步 38 分钟，平均心率 142，消耗 386 千卡，距离 1397 米（07:10）`；没有距离/消耗的项就省略，多项用顿号分隔。
- **体重 / 体脂**（有才写）：`68.4 kg，18.2%`；只有一项就只写一项。
- **缺失**：把当天所有无值项用中文列出，末尾加“均无值”；没有缺失就写 `缺失：无`。
- **口径**：普通当天写“这是截至 HH:mm 的导出数据，之后的记录未包含；单日只能看状态，判趋势要等全天数据或多日回填。”历史回填写“历史回填数据（YYYY-MM-DD 一次性导出），不是当日实时；单日只能看状态，判趋势要等多日。”
- 有误判标注时，把标注放在对应句子后面，不单独开一行。

### 7.3 硬性要求

- 标题用 `##`，与现有 `health/healthbridge-daily-*.md` 保持一致。
- 一天只有一条记录；再次导入同一天时**整条重写**，不追加第二条、不保留旧段落。
- 数值保留原始精度：体重体脂 1 位小数，心率整数，睡眠分钟取整。
- 不把整份 CSV 贴进记录；只写汇总。
- 不写医学判断；异常只说数据质量和可能原因。

## 八、下游消费：早晚报内容偏好

- 本 skill 只负责把数据整理成日记录，简报不直接读 CSV。原因是早报和晚报各自独立运行，能不能访问手机文件没有保证，所以只读健康记忆里的日小结。
- 早报要结合日记录，读昨天和当天两份：昨天那份看昨日的活动、生命体征等，当天那份看昨晚的睡眠情况（前一晚到当天早上）；晚报读今日记录，看今日的活动、生命体征情况等。
- 导出时间必须早于对应的简报时间，默认导出 08:40 和 22:40 对应 08:45 和 22:45（简报 09:00 和 23:00）；改了导出时间，简报引用的日小结日期要跟着改。
- 下游链路按时间顺序：**先导出，再读取（本 skill 整理日记录），最后出早晚报**。读取必须安排在导出完成之后、对应简报开始之前；手机客户端可以设置定时任务自动读取，默认导出时间下即 08:35 与 22:50 左右；本 skill 不自行创建定时任务。
- 误判和缺失按「缺失值的写法」那节处理，简报不要重新补算，也不要拿 `latest.json` 的步数去补历史日。

## 九、增量与去重

### 9.1 每次处理哪些日期

按顺序确定集合，不遍历全部历史重写：

1. 本地今天（`Asia/Shanghai`）；
2. 导出目录里有 CSV、但 `health/` 下还没有对应日文件的日期（补缺）；
3. 用户明确指定的日期。

判趋势时可以读整个 `health/` 目录，但只读不改。

### 9.2 同一天重复导入

- 以最后一次导出为准：CSV 是整日重写，`latest.json.generatedAt` 是最后导出时刻。
- 重新计算整日摘要，与已有文件比对：内容有实质变化才覆盖；没有变化不动文件。
- **绝不累加**：睡眠段、步数、活动消耗都不能把两次导出的值相加。

### 9.3 去重键

App 侧已按 `metadata.id` + 内容去重，导入侧仍要复核：

- 睡眠：`recordId`；同 id 的 3 行只算一段。
- 心率：`date + time + value + source` 完全相同只算一次。
- 训练：`recordId`；同 id 的 4 行只算一次训练。
- 静息心率 / 体重 / 体脂：每天每指标取最后一条；同值重复忽略，不同值以最后一条为准并注明。

### 9.4 不做什么

- 不为没有 CSV 的日期创建日记录。
- 不删除、不改写已有历史日文件，除非用户明确要求。
- 不因为当天文件暂时缺失就把前一天的记录复制过来。

## 十、导出时间与调度

- App 默认每天两次导出：**08:40** 和 **22:40**（`Asia/Shanghai`），可在 App 主界面「导出时间」里改成任意时间。
- 这两个时间只是默认建议值，**不是 skill 的常量**；skill 不假设固定时钟，也不因某个时间点没有文件就判定失败。
- 判断数据新鲜度看 `latest.json.generatedAt`；没有 `latest.json` 或日期对不上时，看 CSV 的文件修改时间。
- 如果按用户的设置早该有当天文件却没有：先让用户打开 HealthBridge 点「立即导出」，再重读；不要自己改 App 的导出时间，也不要擅自创建定时任务（除非用户明确要求）。
- 导出时间是采集时刻，不是测量时刻；睡眠和心率的真实时间以 CSV 的 `time` 为准。

## 十一、失败与边界

- **手机不可达**：说明“手机当前不可达，读不到 <导出目录>/”，可重试一次；仍失败就停，不猜数据。
- **目录不存在或为空**：说明 HealthBridge 未安装、未授予存储权限，或从未导出；引导看 README 的前置条件。
- **CSV 读不出**：确认按 UTF-8 文本读、表头是 `date,time,metric,value,unit,source`；重试一次后仍失败就报文件问题，不跳过、不伪造。
- **latest.json 损坏**：以 CSV 为准，注明 `latest.json` 不可用、步数和活动消耗无法取。
- **数据异常**：超过 12 小时、单段不足 30 分钟、静息心率缺失等，按第四、六节标注；保留原值，不做医学判断。
- **只读边界**：不修改手机文件，不写 Health Connect，不改 App 设置；不把个人健康数值写进本 skill 或 README。

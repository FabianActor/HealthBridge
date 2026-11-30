package com.fabian.healthbridge

/**
 * CSV 拼装：表头固定 date,time,metric,value,unit,source；UTF-8 无 BOM + LF。
 * 字段按 RFC 4180 处理：含逗号/引号/换行的值加双引号，内部引号翻倍。
 */
class CsvWriter {

    private val sb = StringBuilder()
    private var rows = 0

    init {
        sb.append(HEADER).append('\n')
    }

    fun row(
        date: String,
        time: String,
        metric: String,
        value: String,
        unit: String,
        source: String,
    ) {
        sb.append(escape(date)).append(',')
            .append(escape(time)).append(',')
            .append(escape(metric)).append(',')
            .append(escape(value)).append(',')
            .append(escape(unit)).append(',')
            .append(escape(source)).append('\n')
        rows++
    }

    val dataRowCount: Int get() = rows

    fun toBytes(): ByteArray = sb.toString().toByteArray(Charsets.UTF_8)

    private fun escape(raw: String): String {
        if (raw.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) return raw
        return "\"" + raw.replace("\"", "\"\"") + "\""
    }

    companion object {
        const val HEADER = "date,time,metric,value,unit,source"
    }
}

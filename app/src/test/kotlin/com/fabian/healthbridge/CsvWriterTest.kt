package com.fabian.healthbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvWriterTest {

    private fun decode(bytes: ByteArray): String = String(bytes, Charsets.UTF_8)

    @Test
    fun header_is_exact_and_lf_terminated() {
        val text = decode(CsvWriter().toBytes())
        assertEquals("date,time,metric,value,unit,source\n", text)
        assertFalse(text.contains("\r"))
    }

    @Test
    fun values_with_comma_quote_and_newline_are_escaped() {
        val csv = CsvWriter()
        csv.row("2026-11-29", "07:01:00", "weight", "68.5", "kg", "com.a,b")
        csv.row("2026-11-29", "07:01:00", "weight", "68.6", "kg", "he said \"hi\"")
        val text = decode(csv.toBytes())

        assertTrue(text.contains("\"com.a,b\""))
        assertTrue(text.contains("\"he said \"\"hi\"\"\""))
    }

    @Test
    fun row_count_excludes_header() {
        val csv = CsvWriter()
        assertEquals(0, csv.dataRowCount)
        csv.row("2026-11-29", "00:00:00", "steps_total", "8123", "count", "com.coloros.health")
        csv.row("2026-11-29", "00:00:00", "weight", "68.5", "kg", "com.coloros.health")
        assertEquals(2, csv.dataRowCount)
        assertEquals(3, decode(csv.toBytes()).trimEnd('\n').lines().size)
    }

    @Test
    fun utf8_source_is_not_mangled_and_no_bom() {
        val csv = CsvWriter()
        csv.row("2026-11-29", "23:40:00", "sleep_start", "23:40:00", "", "健康")
        val bytes = csv.toBytes()
        // 无 BOM：前 3 字节不应是 EF BB BF，应直接是 "dat"
        assertEquals('d'.code.toByte(), bytes[0])
        assertEquals('a'.code.toByte(), bytes[1])
        assertEquals('t'.code.toByte(), bytes[2])
        assertTrue(decode(bytes).contains("健康"))
    }
}

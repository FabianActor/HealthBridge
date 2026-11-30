package com.fabian.healthbridge

import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 导出目录与原子写。
 *
 * 2026-11-30 起按需求方改动清单换到公共存储 Documents/HealthBridge/（Today 实测能读手机公共存储
 * 根目录下的 Documents）。仍走 MANAGE_EXTERNAL_STORAGE（5.9 的 A 方案），因为 tmp → fsync → rename
 * 要求临时文件和目标文件同一文件系统，MediaStore 做不到原子覆盖。
 */
object ExportPaths {

    const val DIR_NAME = "HealthBridge"

    fun dir(): File {
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        return File(base, DIR_NAME).apply { if (!exists()) mkdirs() }
    }

    fun csv(date: String): File = File(dir(), "health-$date.csv")

    fun json(): File = File(dir(), "latest.json")

    /**
     * 写 tmp → flush + fsync → rename 覆盖目标。
     * 任何一步失败都删掉 tmp，目标文件保持上一次的完整内容。
     */
    fun atomicWrite(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: error("目标文件没有父目录: $target")
        if (!parent.exists()) parent.mkdirs()

        val tmp = File(parent, target.name + ".tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (e: Exception) {
                if (!tmp.renameTo(target)) throw e
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}

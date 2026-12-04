package com.fkdeepal.tools.ext.timber

import android.util.Log
import timber.log.Timber
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把 Timber 日志写进文件。
 *
 * 之前的问题：①只写 INFO 以上，代码里绝大多数是 Timber.d，直接被丢；②写完不 flush，
 * 进程被杀时缓冲区还在内存里，所以日志文件看着一直是空的。
 * 现在改成 DEBUG 及以上全部写、每行立刻 flush，文件超过 4MB 自动清空重来，避免占满空间。
 */
class FileLoggingTree(val file: File) : Timber.Tree() {

    private var writer: FileWriter? = null
    private val maxBytes = 4L * 1024 * 1024
    private val dateFormat by lazy { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()) }

    @Synchronized
    private fun ensureWriter(): FileWriter? {
        return try {
            file.parentFile?.let { if (!it.exists()) it.mkdirs() }
            if (file.length() > maxBytes) {
                file.delete()
                writer?.let { runCatching { it.close() } }
                writer = null
            }
            if (writer == null) {
                writer = FileWriter(file, true)
            }
            writer
        } catch (t: Throwable) {
            Log.e("FileLoggingTree", "打开日志文件失败: ${t.message}", t)
            null
        }
    }

    @Synchronized
    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (priority == Log.VERBOSE) return
        val w = ensureWriter() ?: return
        runCatching {
            w.write(String.format("[%s] %s: %s\n", dateFormat.format(Date()), tag, message))
            if (t != null) {
                w.write(Log.getStackTraceString(t))
                w.write("\n")
            }
            w.flush()
        }.onFailure {
            Log.e("FileLoggingTree", it.localizedMessage, it)
        }
    }

    @Synchronized
    fun close() {
        runCatching { writer?.flush(); writer?.close() }
        writer = null
    }
}

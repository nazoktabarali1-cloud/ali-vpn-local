package com.ali.vpn

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashLog {

    private const val FILE_NAME = "last_crash.log"
    private const val MAX_BYTES = 64 * 1024L

    @Volatile
    private var installed = false

    fun installHandler(context: Context) {
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                write(appCtx, thread.name, throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun write(context: Context, threadName: String, throwable: Throwable) {
        val file = File(context.filesDir, FILE_NAME)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val entry = "=== Crash at $ts (thread: $threadName) ===\n$sw\n\n"

        if (file.exists() && file.length() > MAX_BYTES) {
            file.writeText(entry, Charsets.UTF_8)
        } else {
            file.appendText(entry, Charsets.UTF_8)
        }
    }

    fun read(context: Context): String {
        val file = File(context.filesDir, FILE_NAME)
        return if (file.exists()) {
            runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }
    }

    fun clear(context: Context) {
        runCatching {
            File(context.filesDir, FILE_NAME).delete()
        }
    }

    // متدهای مورد نیاز LogsDialog.kt
    fun readReport(context: Context): String = read(context)

    fun clearReport(context: Context) = clear(context)
}

package dev.nemurilink.practical

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Last-resort crash log: writes the stack trace to files/crash.log
 * (app-private) and then chains to the previous handler so the
 * system crash dialog still appears. Installed first thing in
 * MainActivity.onCreate.
 */
object CrashReport {

    @Volatile private var installed = false

    fun install(filesDir: File) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val stamp = SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", Locale.JAPAN
                ).format(Date())
                File(filesDir, "crash.log").appendText(
                    "=== $stamp thread=${thread.name} ===\n$sw\n"
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }
}

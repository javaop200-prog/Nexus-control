package com.example.util

import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-safe, fixed-capacity circular buffer of recent errors and uncaught crash stack traces
 * for the in-app floating debug log viewer.
 */
object LogBuffer {
    private const val MAX_ENTRIES = 200

    private val lock = Any()
    private val entries = ArrayDeque<String>(MAX_ENTRIES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun log(message: String) {
        if (message.isBlank()) return
        val threadName = Thread.currentThread().name
        synchronized(lock) {
            val timestamp = timeFormat.format(Date())
            val entry = "[$timestamp] [$threadName] $message"
            if (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(entry)
        }
    }

    fun log(throwable: Throwable) {
        val threadName = Thread.currentThread().name
        val stack = StringWriter().also { sw ->
            PrintWriter(sw).use { pw ->
                throwable.printStackTrace(pw)
            }
        }.toString().trimEnd()
        val summary = "${throwable.javaClass.name}: ${throwable.message ?: "(no message)"}"
        synchronized(lock) {
            val timestamp = timeFormat.format(Date())
            val entry = "[$timestamp] [$threadName] $summary\n$stack"
            if (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(entry)
        }
    }

    fun getLogs(): String {
        synchronized(lock) {
            if (entries.isEmpty()) {
                return "No errors logged yet."
            }
            return entries.joinToString(separator = "\n\n----------------------------------------\n\n")
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }
}

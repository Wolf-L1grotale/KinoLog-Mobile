package com.kinolog.app.util

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object Util {
    val DB_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun now(): String = LocalDateTime.now().format(DB_FORMAT)

    /** '1' if true else '0' (SQLite boolean). */
    fun fnb(b: Boolean): String = if (b) "1" else "0"

    /** Parse "1"/"true" to boolean. */
    fun parseBool(s: String?): Boolean = s == "1" || s == "true"

    fun parseYear(s: String?): Int {
        return s?.trim()?.toIntOrNull() ?: 0
    }

    fun todayString(): String = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

    /** Parse DB timestamp; null if malformed. */
    fun parseTs(s: String?): LocalDateTime? {
        if (s == null || s.isBlank()) return null
        return try {
            LocalDateTime.parse(s, DB_FORMAT)
        } catch (e: Exception) {
            try {
                LocalDateTime.parse(s)
            } catch (e2: Exception) {
                null
            }
        }
    }

    fun relTime(s: String?): String {
        val ts = parseTs(s) ?: return ""
        val diff = java.time.Duration.between(ts, LocalDateTime.now()).seconds
        return when {
            diff < 60 -> "только что"
            diff < 3600 -> "${diff / 60} мин назад"
            diff < 86400 -> "${diff / 3600} ч назад"
            diff < 86400 * 30 -> "${diff / 86400} дн назад"
            else -> ts.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        }
    }

    /** ISO date string -> LocalDate; null on failure. */
    fun isoDate(s: String?): LocalDate? {
        if (s == null || s.isBlank()) return null
        return try {
            LocalDate.parse(s.trim().substring(0, Math.min(10, s.trim().length)))
        } catch (e: Exception) {
            null
        }
    }

    /** Russian relative label for planned date: "сегодня", "завтра", "через N дней", "N дней назад". */
    fun plannedLabel(s: String?): String {
        val d = isoDate(s) ?: return ""
        val today = LocalDate.now()
        val diff = d.compareTo(today)
        return when {
            diff == 0 -> "сегодня"
            diff == 1 -> "завтра"
            diff > 1 -> "через $diff дней"
            diff == -1 -> "вчера"
            else -> "$(-diff) дней назад"
        }
    }
}

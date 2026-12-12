package io.github.parthkinkar.openink.tasks

import io.github.parthkinkar.openink.model.TaskItem
import io.github.parthkinkar.openink.model.TaskLink
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Words for due dates, times and page links, shared by the Tasks page, panel, Home card and reminders. */
object TaskFormat {
    /** Follows the tablet's 12 / 24-hour setting (set from MainActivity). */
    var use24h = false

    fun time(minute: Int): String {
        val t = LocalTime.of(minute / 60, minute % 60)
        return t.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mm a", Locale.getDefault()))
    }

    /** "Today", "Tomorrow", "Yesterday", "Friday" (within a week), else "12 Dec" / "12 Dec 2027". */
    fun day(d: LocalDate, today: LocalDate = LocalDate.now()): String {
        val diff = ChronoUnit.DAYS.between(today, d)
        return when {
            diff == 0L -> "Today"
            diff == 1L -> "Tomorrow"
            diff == -1L -> "Yesterday"
            diff in 2..6 -> d.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())
            d.year == today.year -> d.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
            else -> d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        }
    }

    /** "Today · 5:00 PM", "Yesterday · Overdue", "Tomorrow"; null without a date. */
    fun due(t: TaskItem, today: LocalDate = LocalDate.now()): String? {
        val d = t.dueDate ?: return null
        val parts = mutableListOf(day(d, today))
        t.dueMinute?.let { parts += time(it) }
        if (t.overdue(today) && d.isBefore(today)) parts += "Overdue"
        return parts.joinToString(" · ")
    }

    /** "Physics notes · p. 12", "Calculus · Canvas", or just the title. */
    fun linkLabel(notebookTitle: String, link: TaskLink): String = when {
        link.regionKey == null -> notebookTitle
        link.pageNumber > 0 -> "$notebookTitle · p. ${link.pageNumber}"
        else -> "$notebookTitle · Canvas"
    }

    /** Short form inside a notebook: "p. 12" or "Canvas". */
    fun pageLabel(link: TaskLink): String? = when {
        link.regionKey == null -> null
        link.pageNumber > 0 -> "p. ${link.pageNumber}"
        else -> "Canvas"
    }
}

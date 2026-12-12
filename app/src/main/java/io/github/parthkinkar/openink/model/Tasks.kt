package io.github.parthkinkar.openink.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The to-do list. Openink's own list is always the main copy: saved on the tablet
 * (`files/tasks.json`) and synced through Google Drive like the notes.
 *
 * Every change stamps [TaskItem.updatedAt] / [TaskList.updatedAt]; when two devices changed the same
 * task, the newer change wins (see `TaskStore.merge`).
 */
enum class TaskRepeat(val label: String) {
    NONE("None"), DAILY("Daily"), WEEKDAYS("Weekdays"), WEEKLY("Weekly"), MONTHLY("Monthly"), YEARLY("Yearly");

    /** The next due date after [from] (the date the task was due). */
    fun next(from: LocalDate): LocalDate = when (this) {
        NONE -> from
        DAILY -> from.plusDays(1)
        WEEKDAYS -> {
            var d = from.plusDays(1)
            while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) d = d.plusDays(1)
            d
        }
        WEEKLY -> from.plusWeeks(1)
        MONTHLY -> from.plusMonths(1)
        YEARLY -> from.plusYears(1)
    }
}

data class Subtask(val id: String, val title: String, val done: Boolean = false)

/**
 * Where a task came from: a notebook, the page (or canvas tile) [regionKey], and the tick mark
 * ([markId], a `TaskMarkElement` beside the ink) when it was made with the lasso. [pageNumber] is
 * the page's number when last seen (1-based; 0 = a canvas), for the label only.
 */
data class TaskLink(
    val notebookId: String,
    val regionKey: String? = null,
    val markId: String? = null,
    val pageNumber: Int = 0,
)

data class TaskItem(
    val id: String,
    val title: String,
    val notes: String = "",
    val done: Boolean = false,
    /** Due date as days since 1970-01-01 (local calendar); null = no date. */
    val dueDay: Long? = null,
    /** Due time, minutes after midnight; null = no time (only with a date). */
    val dueMinute: Int? = null,
    val repeat: TaskRepeat = TaskRepeat.NONE,
    /** A user list; null = Inbox. */
    val listId: String? = null,
    val subtasks: List<Subtask> = emptyList(),
    val link: TaskLink? = null,
    /** Order in the lists (smaller first). */
    val position: Double = 0.0,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val doneAt: Long = 0,
) {
    val dueDate: LocalDate? get() = dueDay?.let { LocalDate.ofEpochDay(it) }

    /** When a reminder fires: the due time, or 9:00 on the due day without a time. */
    fun remindAt(zone: ZoneId = ZoneId.systemDefault()): Long? {
        val d = dueDate ?: return null
        val t = dueMinute?.let { LocalTime.of(it / 60, it % 60) } ?: LocalTime.of(9, 0)
        return LocalDateTime.of(d, t).atZone(zone).toInstant().toEpochMilli()
    }

    fun overdue(today: LocalDate = LocalDate.now()): Boolean {
        val d = dueDate ?: return false
        if (done) return false
        if (d.isBefore(today)) return true
        if (d.isAfter(today) || dueMinute == null) return false
        return LocalTime.now().isAfter(LocalTime.of(dueMinute / 60, dueMinute % 60))
    }
}

/** A list of the user's own ("Physics", "Exams"). [colorArgb] is one of the folder colours. */
data class TaskList(
    val id: String,
    val name: String,
    val colorArgb: Int,
    val position: Double = 0.0,
    val updatedAt: Long = 0,
)

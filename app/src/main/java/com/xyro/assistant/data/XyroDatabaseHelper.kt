package com.xyro.assistant.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.xyro.assistant.model.CalendarEventItem
import com.xyro.assistant.model.CommandHistoryItem
import com.xyro.assistant.model.HabitItem
import com.xyro.assistant.model.TaskItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class XyroDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE habits (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                streak INTEGER NOT NULL DEFAULT 0,
                last_done_date TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE tasks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                due_label TEXT NOT NULL DEFAULT 'Today',
                priority TEXT NOT NULL DEFAULT 'Normal',
                completed INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE calendar_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                time_label TEXT NOT NULL,
                trigger_at_millis INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE command_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_text TEXT NOT NULL,
                reply_text TEXT NOT NULL,
                category TEXT NOT NULL,
                language TEXT NOT NULL,
                timestamp_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )

        // Seed helpful starter data so Xyro feels immediately alive
        seedDefaults(db)
    }

    private fun seedDefaults(db: SQLiteDatabase) {
        val sampleHabits = listOf(
            "Drink 3L Water" to 5,
            "Morning Walk / Yoga" to 3,
            "Read 20 Minutes" to 2
        )
        for ((title, streak) in sampleHabits) {
            db.insert("habits", null, ContentValues().apply {
                put("title", title)
                put("streak", streak)
                putNull("last_done_date")
            })
        }

        val sampleTasks = listOf(
            Triple("Check today's priorities", "Today", "High"),
            Triple("Call family in the evening", "Today", "Normal")
        )
        for ((title, due, priority) in sampleTasks) {
            db.insert("tasks", null, ContentValues().apply {
                put("title", title)
                put("due_label", due)
                put("priority", priority)
                put("completed", 0)
            })
        }

        db.insert("calendar_events", null, ContentValues().apply {
            put("title", "Daily Planning Review")
            put("time_label", "Today 20:00")
            putNull("trigger_at_millis")
        })
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS habits")
        db.execSQL("DROP TABLE IF EXISTS tasks")
        db.execSQL("DROP TABLE IF EXISTS calendar_events")
        db.execSQL("DROP TABLE IF EXISTS command_history")
        onCreate(db)
    }

    private fun todayStr(): String = dateFmt.format(Date())

    // --- Habits ---
    fun addHabit(title: String): Long {
        return writableDatabase.insert("habits", null, ContentValues().apply {
            put("title", title.trim())
            put("streak", 0)
            putNull("last_done_date")
        })
    }

    fun getHabits(): List<HabitItem> {
        val today = todayStr()
        val list = mutableListOf<HabitItem>()
        readableDatabase.rawQuery("SELECT id, title, streak, last_done_date FROM habits ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) {
                val lastDate = c.getString(3)
                list.add(
                    HabitItem(
                        id = c.getLong(0),
                        title = c.getString(1),
                        streak = c.getInt(2),
                        completedToday = lastDate == today
                    )
                )
            }
        }
        return list
    }

    fun toggleHabitDone(id: Long): HabitItem? {
        val today = todayStr()
        val habits = getHabits()
        val item = habits.firstOrNull { it.id == id } ?: return null
        val newCompleted = !item.completedToday
        val newStreak = if (newCompleted) item.streak + 1 else (item.streak - 1).coerceAtLeast(0)
        writableDatabase.update(
            "habits",
            ContentValues().apply {
                put("streak", newStreak)
                if (newCompleted) put("last_done_date", today) else putNull("last_done_date")
            },
            "id = ?",
            arrayOf(id.toString())
        )
        return item.copy(streak = newStreak, completedToday = newCompleted)
    }

    fun completeHabitByQuery(query: String): HabitItem? {
        val q = query.trim().lowercase(Locale.ROOT)
        val match = getHabits().firstOrNull {
            !it.completedToday && (q.isEmpty() || it.title.lowercase(Locale.ROOT).contains(q))
        } ?: return null
        return toggleHabitDone(match.id)
    }

    fun deleteHabit(id: Long) {
        writableDatabase.delete("habits", "id = ?", arrayOf(id.toString()))
    }

    // --- Tasks ---
    fun addTask(title: String, dueLabel: String = "Today", priority: String = "Normal"): Long {
        return writableDatabase.insert("tasks", null, ContentValues().apply {
            put("title", title.trim())
            put("due_label", dueLabel)
            put("priority", priority)
            put("completed", 0)
        })
    }

    fun getTasks(): List<TaskItem> {
        val list = mutableListOf<TaskItem>()
        readableDatabase.rawQuery(
            "SELECT id, title, due_label, priority, completed FROM tasks ORDER BY completed ASC, id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TaskItem(
                        id = c.getLong(0),
                        title = c.getString(1),
                        dueLabel = c.getString(2),
                        priority = c.getString(3),
                        completed = c.getInt(4) == 1
                    )
                )
            }
        }
        return list
    }

    fun toggleTaskDone(id: Long): TaskItem? {
        val item = getTasks().firstOrNull { it.id == id } ?: return null
        val newDone = !item.completed
        writableDatabase.update(
            "tasks",
            ContentValues().apply { put("completed", if (newDone) 1 else 0) },
            "id = ?",
            arrayOf(id.toString())
        )
        return item.copy(completed = newDone)
    }

    fun completeTaskByQuery(query: String): TaskItem? {
        val q = query.trim().lowercase(Locale.ROOT)
        val match = getTasks().firstOrNull {
            !it.completed && (q.isEmpty() || it.title.lowercase(Locale.ROOT).contains(q))
        } ?: return null
        return toggleTaskDone(match.id)
    }

    fun deleteTask(id: Long) {
        writableDatabase.delete("tasks", "id = ?", arrayOf(id.toString()))
    }

    // --- Calendar Events ---
    fun addEvent(title: String, timeLabel: String, triggerAtMillis: Long? = null): Long {
        return writableDatabase.insert("calendar_events", null, ContentValues().apply {
            put("title", title.trim())
            put("time_label", timeLabel.trim())
            if (triggerAtMillis != null) put("trigger_at_millis", triggerAtMillis) else putNull("trigger_at_millis")
        })
    }

    fun getEvents(): List<CalendarEventItem> {
        val list = mutableListOf<CalendarEventItem>()
        readableDatabase.rawQuery(
            "SELECT id, title, time_label, trigger_at_millis FROM calendar_events ORDER BY id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CalendarEventItem(
                        id = c.getLong(0),
                        title = c.getString(1),
                        timeLabel = c.getString(2),
                        triggerAtMillis = if (c.isNull(3)) null else c.getLong(3)
                    )
                )
            }
        }
        return list
    }

    fun deleteEvent(id: Long) {
        writableDatabase.delete("calendar_events", "id = ?", arrayOf(id.toString()))
    }

    // --- Command History ---
    fun logCommand(userText: String, replyText: String, category: String, language: String) {
        writableDatabase.insert("command_history", null, ContentValues().apply {
            put("user_text", userText)
            put("reply_text", replyText)
            put("category", category)
            put("language", language)
            put("timestamp_millis", System.currentTimeMillis())
        })
        // Trim to last 100 entries
        writableDatabase.execSQL(
            "DELETE FROM command_history WHERE id NOT IN (SELECT id FROM command_history ORDER BY id DESC LIMIT 100)"
        )
    }

    fun getHistory(limit: Int = 40): List<CommandHistoryItem> {
        val list = mutableListOf<CommandHistoryItem>()
        readableDatabase.rawQuery(
            "SELECT id, user_text, reply_text, category, language, timestamp_millis FROM command_history ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CommandHistoryItem(
                        id = c.getLong(0),
                        userText = c.getString(1),
                        replyText = c.getString(2),
                        category = c.getString(3),
                        language = c.getString(4),
                        timestampMillis = c.getLong(5)
                    )
                )
            }
        }
        return list
    }

    companion object {
        private const val DB_NAME = "xyro_assistant.db"
        private const val DB_VERSION = 1
    }
}

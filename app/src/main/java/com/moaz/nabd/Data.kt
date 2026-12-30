package com.moaz.nabd

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

data class Tx(val id: Long, val amount: Int, val note: String, val cat: String, val type: String, val ts: Long)
data class Task(val id: Long, val title: String, val high: Boolean, val done: Boolean)
data class Rem(val id: Long, val title: String, val timeLabel: String, val at: Long)

private class Db(ctx: Context) : SQLiteOpenHelper(ctx, "nabd.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tx(id INTEGER PRIMARY KEY AUTOINCREMENT, amount INTEGER, note TEXT, cat TEXT, type TEXT, ts INTEGER)")
        db.execSQL("CREATE TABLE task(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, high INTEGER, done INTEGER, ts INTEGER)")
        db.execSQL("CREATE TABLE rem(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, timeLabel TEXT, at INTEGER, ts INTEGER)")
        db.execSQL("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}
}

/**
 * The local database behind every screen. The first launch is seeded with the preview's own
 * starting numbers so the app opens looking exactly like the file he sent; from then on
 * everything he does is written here.
 */
class Store(ctx: Context) {
    private val helper = Db(ctx)

    var income by mutableStateOf(18500)
        private set
    var txs by mutableStateOf<List<Tx>>(emptyList())
        private set
    var tasks by mutableStateOf<List<Task>>(emptyList())
        private set
    var rems by mutableStateOf<List<Rem>>(emptyList())
        private set

    init {
        seedIfEmpty()
        reload()
    }

    private fun seedIfEmpty() {
        val db = helper.readableDatabase
        val empty = db.rawQuery("SELECT COUNT(*) FROM tx", null).use { it.moveToFirst() && it.getInt(0) == 0 }
        if (!empty) return
        val w = helper.writableDatabase
        fun tx(a: Int, n: String, c: String) {
            w.insert("tx", null, ContentValues().apply {
                put("amount", a); put("note", n); put("cat", c); put("type", "EXPENSE"); put("ts", System.currentTimeMillis())
            })
        }
        tx(145, "قهوة وفطار", "طعام ومشروبات")
        tx(320, "بنزين العربية", "مواصلات")
        tx(480, "فاتورة الإنترنت", "فواتير")
        tx(260, "فيتامينات وصيدلية", "صحة")
        fun task(t: String, high: Boolean) {
            w.insert("task", null, ContentValues().apply {
                put("title", t); put("high", if (high) 1 else 0); put("done", 0); put("ts", System.currentTimeMillis())
            })
        }
        task("مراجعة عرض المشروع النهائي", true)
        task("تجديد اشتراك الجيم", false)
        fun rem(t: String, whenLabel: String, at: Long) {
            w.insert("rem", null, ContentValues().apply {
                put("title", t); put("timeLabel", whenLabel); put("at", at); put("ts", System.currentTimeMillis())
            })
        }
        rem("مكالمة مهندس التصميم", "اليوم الساعة 4:00 م", System.currentTimeMillis() + 3 * 3600_000L)
        rem("موعد دكتور الأسنان", "بكرة الساعة 6:00 م", System.currentTimeMillis() + 27 * 3600_000L)
        w.insert("meta", null, ContentValues().apply { put("k", "income"); put("v", "18500") })
    }

    fun reload() {
        val db = helper.readableDatabase
        txs = db.rawQuery("SELECT id,amount,note,cat,type,ts FROM tx ORDER BY id DESC", null).use { c ->
            val out = ArrayList<Tx>()
            while (c.moveToNext()) out.add(Tx(c.getLong(0), c.getInt(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5)))
            out
        }
        tasks = db.rawQuery("SELECT id,title,high,done FROM task ORDER BY done ASC, high DESC, id DESC", null).use { c ->
            val out = ArrayList<Task>()
            while (c.moveToNext()) out.add(Task(c.getLong(0), c.getString(1), c.getInt(2) == 1, c.getInt(3) == 1))
            out
        }
        rems = db.rawQuery("SELECT id,title,timeLabel,at FROM rem ORDER BY at ASC", null).use { c ->
            val out = ArrayList<Rem>()
            while (c.moveToNext()) out.add(Rem(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
            out
        }
        income = db.rawQuery("SELECT v FROM meta WHERE k='income'", null).use {
            if (it.moveToFirst()) it.getString(0).toIntOrNull() ?: 18500 else 18500
        }
    }

    fun addTx(amount: Int, note: String, cat: String): Long {
        val id = helper.writableDatabase.insert("tx", null, ContentValues().apply {
            put("amount", amount); put("note", note); put("cat", cat); put("type", "EXPENSE"); put("ts", System.currentTimeMillis())
        })
        reload()
        return id
    }

    fun addTask(title: String, high: Boolean): Long {
        val id = helper.writableDatabase.insert("task", null, ContentValues().apply {
            put("title", title); put("high", if (high) 1 else 0); put("done", 0); put("ts", System.currentTimeMillis())
        })
        reload()
        return id
    }

    fun addRem(title: String, timeLabel: String, at: Long): Long {
        val id = helper.writableDatabase.insert("rem", null, ContentValues().apply {
            put("title", title); put("timeLabel", timeLabel); put("at", at); put("ts", System.currentTimeMillis())
        })
        reload()
        return id
    }

    fun toggleTask(id: Long) {
        val t = tasks.firstOrNull { it.id == id } ?: return
        helper.writableDatabase.execSQL("UPDATE task SET done=${if (t.done) 0 else 1} WHERE id=$id")
        reload()
    }

    fun delete(kind: String, id: Long) {
        val table = when (kind) {
            "tx" -> "tx"
            "task" -> "task"
            "rem" -> "rem"
            else -> return
        }
        helper.writableDatabase.delete(table, "id=?", arrayOf(id.toString()))
        reload()
    }

    val spentToday: Int get() = txs.filter { it.type == "EXPENSE" }.sumOf { it.amount }
    val totalExpenses: Int get() = txs.filter { it.type == "EXPENSE" }.sumOf { it.amount }
    val balance: Int get() = income - totalExpenses
    val openTasks: Int get() = tasks.count { !it.done }

    // ---- timer persistence -------------------------------------------------

    fun saveTimer(json: String?) {
        val w = helper.writableDatabase
        if (json == null) w.delete("meta", "k='timer'", null)
        else w.insertWithOnConflict("meta", null, ContentValues().apply { put("k", "timer"); put("v", json) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadTimer(): JSONObject? {
        val v = helper.readableDatabase.rawQuery("SELECT v FROM meta WHERE k='timer'", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: return null
        return runCatching { JSONObject(v) }.getOrNull()
    }
}

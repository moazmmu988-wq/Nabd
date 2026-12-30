package com.moaz.nabd

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

data class Tx(val id: Long, val amount: Int, val note: String, val cat: String, val type: String, val ts: Long)
data class Task(val id: Long, val title: String, val high: Boolean, val done: Boolean)
data class Rem(val id: Long, val title: String, val timeLabel: String, val at: Long)

/** Rows the design preview started with, by their exact text, so they can be removed once. */
private val PREVIEW_TX = arrayOf("قهوة وفطار", "بنزين العربية", "فاتورة الإنترنت", "فيتامينات وصيدلية")
private val PREVIEW_TASKS = arrayOf("مراجعة عرض المشروع النهائي", "تجديد اشتراك الجيم")
private val PREVIEW_REMS = arrayOf("مكالمة مهندس التصميم", "موعد دكتور الأسنان")

private class Db(ctx: Context) : SQLiteOpenHelper(ctx, "nabd.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tx(id INTEGER PRIMARY KEY AUTOINCREMENT, amount INTEGER, note TEXT, cat TEXT, type TEXT, ts INTEGER)")
        db.execSQL("CREATE TABLE task(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, high INTEGER, done INTEGER, ts INTEGER)")
        db.execSQL("CREATE TABLE rem(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, timeLabel TEXT, at INTEGER, ts INTEGER)")
        db.execSQL("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT)")
        db.execSQL("INSERT OR REPLACE INTO meta(k,v) VALUES('income','0')")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) dropPreviewSeed(db)
    }

    /** The demo content from the preview: removed from an install that already showed it, and
     *  nothing he typed himself is touched (his rows carry his own wording). */
    private fun dropPreviewSeed(db: SQLiteDatabase) {
        fun args(a: Array<String>) = a.joinToString(",") { "'" + it.replace("'", "''") + "'" }
        db.delete("tx", "note IN (" + args(PREVIEW_TX) + ")", null)
        db.delete("task", "title IN (" + args(PREVIEW_TASKS) + ")", null)
        db.delete("rem", "title IN (" + args(PREVIEW_REMS) + ")", null)
        db.execSQL("UPDATE meta SET v='0' WHERE k='income' AND v='18500'")
    }
}

/**
 * The local database behind every screen. It opens empty: the preview's starting numbers were
 * demo content and are gone, so the first screen he sees is his own.
 */
class Store(ctx: Context) {
    private val helper = Db(ctx)

    var income by mutableStateOf(0)
        private set
    var txs by mutableStateOf<List<Tx>>(emptyList())
        private set
    var tasks by mutableStateOf<List<Task>>(emptyList())
        private set
    var rems by mutableStateOf<List<Rem>>(emptyList())
        private set

    init {
        reload()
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
            if (it.moveToFirst()) it.getString(0).toIntOrNull() ?: 0 else 0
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

    /** Money coming in is not a negative expense: it is its own row, and it moves the balance. */
    fun addIncome(amount: Int, note: String, cat: String): Long {
        val w = helper.writableDatabase
        val id = w.insert("tx", null, ContentValues().apply {
            put("amount", amount); put("note", note); put("cat", cat)
            put("type", "INCOME"); put("ts", System.currentTimeMillis())
        })
        w.execSQL("UPDATE meta SET v = CAST(CAST(v AS INTEGER) + $amount AS TEXT) WHERE k='income'")
        reload()
        return id
    }

    /** The task he just said he finished, found by the words he used for it. */
    fun completeTask(spoken: String): Task? {
        val want = Apps.squash(spoken)
        if (want.isEmpty()) return null
        val hit = tasks.firstOrNull { !it.done && Apps.squash(it.title) == want }
            ?: tasks.firstOrNull { !it.done && Apps.squash(it.title).contains(want) }
            ?: tasks.firstOrNull { !it.done && want.contains(Apps.squash(it.title)) }
            ?: return null
        toggleTask(hit.id)
        return hit
    }

    fun lastCommand(): String? {
        val v = helper.readableDatabase.rawQuery("SELECT v FROM meta WHERE k='last'", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return v?.ifBlank { null }
    }

    fun rememberCommand(text: String) {
        helper.writableDatabase.insertWithOnConflict(
            "meta", null,
            ContentValues().apply { put("k", "last"); put("v", text.take(300)) },
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    /** What he spent today and this month, from the rows themselves. */
    fun spentSince(from: Long): Int = txs
        .filter { it.type == "EXPENSE" && it.ts >= from }
        .sumOf { it.amount }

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

/**
 * الأسماء اللي بيسمي بيها التطبيقات، محفوظة أول مرة تتعرّف.
 *
 * When a spoken name is resolved to an app, the pair is kept. The next time he says it the
 * answer is immediate and unambiguous, with no fuzzy search over every app on the phone and no
 * chance of landing on a different app whose name happens to be close.
 */
object Aliases {
    private const val PREFS = "nabd_alias"
    private const val KEY = "map"
    private const val MAX = 120

    private fun read(ctx: Context): JSONObject = runCatching {
        JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
    }.getOrDefault(JSONObject())

    /** The package he meant last time he said this, if that app is still on the phone. */
    fun find(ctx: Context, spoken: String): String? {
        val key = Apps.squash(spoken)
        if (key.isBlank()) return null
        return read(ctx).optString(key, "").ifBlank { null }
    }

    fun remember(ctx: Context, spoken: String, pkg: String) {
        val key = Apps.squash(spoken)
        if (key.isBlank() || pkg.isBlank()) return
        runCatching {
            val all = read(ctx)
            if (all.optString(key) == pkg) return
            all.put(key, pkg)
            // Keep the map small: the newest names are the ones he still uses.
            if (all.length() > MAX) {
                val keys = all.keys().asSequence().toList()
                for (k in keys.take(all.length() - MAX)) all.remove(k)
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, all.toString()).apply()
        }
    }

    fun forget(ctx: Context, spoken: String) {
        val key = Apps.squash(spoken)
        runCatching {
            val all = read(ctx)
            if (!all.has(key)) return
            all.remove(key)
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, all.toString()).apply()
        }
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, "{}").apply()
    }
}


/**
 * ذاكرة صغيرة للحاجات اللي بتتقال مرة واحدة: «ردود قصيرة»، «الصوت واطي»، واسم التطبيق اللي
 * بيقول عليه. بتتبعت للموديل مع كل نداء، فمش لازم تتقال تاني.
 */
object Tone {
    private const val PREFS = "nabd_tone"
    private const val KEY = "notes"

    private fun read(ctx: Context): JSONObject = runCatching {
        JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
    }.getOrDefault(JSONObject())

    private fun write(ctx: Context, o: JSONObject) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, o.toString()).apply()
    }

    fun remember(ctx: Context, key: String, sentence: String) {
        runCatching {
            val o = read(ctx)
            o.put(key, sentence)
            write(ctx, o)
        }
    }

    fun get(ctx: Context, key: String): String? = read(ctx).optString(key).ifBlank { null }

    fun forget(ctx: Context, key: String) {
        runCatching {
            val o = read(ctx)
            if (!o.has(key)) return
            o.remove(key)
            write(ctx, o)
        }
    }

    /** What the model is told about him, in one line. */
    fun describe(ctx: Context): String {
        val o = read(ctx)
        if (o.length() == 0) return ""
        val said = o.keys().asSequence().mapNotNull { o.optString(it).ifBlank { null } }.toList()
        return if (said.isEmpty()) "" else "حاجات معاذ قالها عن نفسه: " + said.joinToString("، ") + "."
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, "{}").apply()
    }
}

/**
 * الصيغة اللي اتصلّحت مرة: لما يقول «لأ مش كده، قصدي…» ويتنفّذ صح، الجملة الجديدة بتتحفظ
 * ومعناها، فلو قالها تاني تتنفّذ على طول من غير ما يسأل.
 */
object Synonyms {
    private const val PREFS = "nabd_syn"
    private const val KEY = "map"
    private const val MAX = 200

    private fun read(ctx: Context): JSONObject = runCatching {
        JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
    }.getOrDefault(JSONObject())

    fun find(ctx: Context, sentence: String): String? {
        val key = Egyptian.fold(sentence)
        if (key.isBlank()) return null
        return read(ctx).optString(key).ifBlank { null }
    }

    fun save(ctx: Context, sentence: String, step: Egyptian.Step) {
        val key = Egyptian.fold(sentence)
        if (key.isBlank() || !step.known) return
        runCatching {
            val all = read(ctx)
            all.put(key, step.kind.name + "|" + step.target + "|" + step.extra)
            if (all.length() > MAX) {
                for (k in all.keys().asSequence().toList().take(all.length() - MAX)) all.remove(k)
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, all.toString()).apply()
        }
    }

    /** The saved meaning back as a step, so it can be carried out without parsing again. */
    fun step(ctx: Context, sentence: String): Egyptian.Step? {
        val raw = find(ctx, sentence) ?: return null
        val parts = raw.split("|")
        if (parts.size < 3) return null
        val kind = runCatching { Egyptian.Kind.valueOf(parts[0]) }.getOrNull() ?: return null
        return Egyptian.Step(kind, parts[1], parts[2], sentence)
    }
}

/** أكتر التطبيقات اللي بيفتحها، عشان الأقرب في السؤال يبقى هو اللي بيستخدمه فعلًا. */
object AppUse {
    private const val PREFS = "nabd_appuse"
    private const val KEY = "counts"

    private fun read(ctx: Context): JSONObject = runCatching {
        JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
    }.getOrDefault(JSONObject())

    fun hit(ctx: Context, pkg: String) {
        if (pkg.isBlank()) return
        runCatching {
            val o = read(ctx)
            o.put(pkg, o.optInt(pkg) + 1)
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, o.toString()).apply()
        }
    }

    fun count(ctx: Context, pkg: String): Int = read(ctx).optInt(pkg)

    /** Most opened first, and nothing at all until he has opened something through نَبْض. */
    fun ranked(ctx: Context): List<Pair<String, Int>> {
        val o = read(ctx)
        val out = ArrayList<Pair<String, Int>>()
        for (k in o.keys()) {
            val n = o.optInt(k)
            if (n > 0) out.add(k to n)
        }
        return out.sortedByDescending { it.second }
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, "{}").apply()
    }
}


/**
 * الرسالة المستنية تأكيده. مفيش رسالة بتخرج باسمه من غير «أكد».
 */
object Pending {
    private const val PREFS = "nabd_pending"
    private const val KEY = "one"

    fun save(ctx: Context, number: String, contact: String, message: String) {
        runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(
                KEY,
                JSONObject().put("number", number).put("contact", contact).put("message", message).toString()
            ).apply()
        }
    }

    /** The pending message, and it is gone the moment it is read: one yes, one message. */
    fun take(ctx: Context): Triple<String, String, String>? {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null) ?: return null
        prefs.edit().remove(KEY).apply()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return Triple(o.optString("number"), o.optString("contact"), o.optString("message"))
    }

    fun peek(ctx: Context): Triple<String, String, String>? {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return Triple(o.optString("number"), o.optString("contact"), o.optString("message"))
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}

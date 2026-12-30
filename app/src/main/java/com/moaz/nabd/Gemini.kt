package com.moaz.nabd

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * The only place that talks to Gemini. Everything goes through [endpoint], so swapping the
 * direct API call for a proxy later is a one-line change here and nothing else moves.
 */
object Gemini {

    /** Point this at a proxy and the key never has to exist in the APK. */
    const val BASE = "https://generativelanguage.googleapis.com/v1beta"

    /**
     * Model ids are checked against the live list before use: Google retires ids for new
     * keys (gemini-2.5-flash already answers 404 "no longer available to new users").
     */
    private val PREFERRED = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.5-flash",
        "gemini-flash-lite-latest",
        "gemini-flash-latest"
    )

    private val SYSTEM = """
انت «نبض»، مساعد صوتي مصري على تليفون المستخدم. اسمه معاذ.
- اتكلم بالعامية المصرية الطبيعية، ودود ومحترم، من غير مبالغة.
- ردودك قصيرة: جملة أو جملتين، لأنها بتتقرأ بصوت عالي.
- من غير رموز تعبيرية، من غير ماركداون، من غير قوائم، ومن غير إيموجي.
- لو الرسالة الصوتية مش مسموعة أو فاضية، قول بصراحة إنك مسمعتش حاجة واطلب منه يعيد.
- لو مش متأكد من حاجة، قول إنك مش متأكد، وما تخترعش معلومات.
""".trimIndent()

    class ApiError(val userMessage: String, val code: Int) : Exception(userMessage)

    /** The standing instruction plus what is true right now: the clock, his lessons, his taste. */
    private fun systemNow(): String {
        val extra = listOf(clock(), learned(), preferences()).filter { it.isNotBlank() }
        return if (extra.isEmpty()) SYSTEM else SYSTEM + "\n" + extra.joinToString("\n")
    }

    private const val CACHE_MAX = 40
    private const val CACHE_TTL_MS = 10 * 60_000L
    private const val MEMORY_TURNS = 10

    /**
     * The app itself, so the model can be told the time, what he taught the app, and how he
     * likes to be answered. Set once by the command layer; nothing here needs the caller to
     * carry it through.
     */
    @Volatile private var app: Context? = null

    fun attach(ctx: Context) {
        app = ctx.applicationContext
    }

    /** The last few things he asked and what it said: «طب وليه؟» needs the turn before it. */
    private val turns = ArrayList<Pair<String, String>>()

    @Synchronized
    private fun history(): List<Pair<String, String>> = turns.toList()

    @Synchronized
    private fun rememberTurn(question: String, answer: String) {
        turns.add(question to answer)
        while (turns.size > MEMORY_TURNS) turns.removeAt(0)
    }

    @Synchronized
    fun forgetTurns() {
        turns.clear()
    }

    private fun weekday(d: Int): String = when (d) {
        java.util.Calendar.SUNDAY -> "الأحد"
        java.util.Calendar.MONDAY -> "الاتنين"
        java.util.Calendar.TUESDAY -> "التلاتا"
        java.util.Calendar.WEDNESDAY -> "الأربعا"
        java.util.Calendar.THURSDAY -> "الخميس"
        java.util.Calendar.FRIDAY -> "الجمعة"
        else -> "السبت"
    }

    /**
     * The day and the hour, in his own timezone, on every single call. Without this «كام الساعة»
     * and «بكرة ولا النهاردة» were guesses made from whatever the model remembered of its own.
     */
    fun clock(now: Long = System.currentTimeMillis()): String {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val h = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val m = cal.get(java.util.Calendar.MINUTE)
        val suffix = if (h < 12) "الصبح" else if (h < 17) "بعد الضهر" else "بالليل"
        return String.format(
            java.util.Locale.US,
            "دلوقتي: %s %d/%d/%d، الساعة %02d:%02d %s.",
            weekday(cal.get(java.util.Calendar.DAY_OF_WEEK)),
            cal.get(java.util.Calendar.DAY_OF_MONTH),
            cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.YEAR),
            h, m, suffix
        )
    }

    /** What he taught it by hand, so the model stops suggesting things it already knows how to do. */
    private fun learned(): String {
        val ctx = app ?: return ""
        val lessons = runCatching { Lessons.all(ctx) }.getOrDefault(emptyList())
        if (lessons.isEmpty()) return ""
        return "حاجات معاذ علّمني إياها وبتنفّذ على الشاشة: " +
            lessons.take(20).joinToString("، ") { "«${it.command}»" } + "."
    }

    /** His own preferences, said once and kept. */
    private fun preferences(): String {
        val ctx = app ?: return ""
        return runCatching { Tone.describe(ctx) }.getOrDefault("")
    }

    // ---- models ----------------------------------------------------------

    fun listModels(key: String): List<String> {
        val (code, body) = get("$BASE/models?pageSize=200", key)
        if (code != 200) throw ApiError(mapError(code, body), code)
        val arr = JSONObject(body).optJSONArray("models") ?: JSONArray()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val name = m.optString("name").removePrefix("models/")
            val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
            var canGenerate = false
            for (j in 0 until methods.length()) {
                if (methods.getString(j) == "generateContent") canGenerate = true
            }
            if (!canGenerate) continue
            val n = name.lowercase()
            if (n.contains("tts") || n.contains("image") || n.contains("embedding") ||
                n.contains("transcribe") || n.contains("native-audio") || n.contains("live")
            ) continue
            out.add(name)
        }
        if (out.isEmpty()) throw ApiError("مفيش موديل متاح للمفتاح ده.", code)
        return out
    }

    fun chooseModel(models: List<String>): String {
        for (p in PREFERRED) {
            if (models.contains(p)) return p
        }
        val flash = models.firstOrNull { it.contains("flash") && !it.contains("pro") }
        return flash ?: models.first()
    }

    // ---- generation ------------------------------------------------------

    /**
     * The last few answers, kept in memory for ten minutes. Asking the same thing twice is a
     * round trip he pays for with a pause, and the same question in the same minute has the same
     * answer. Nothing is written to disk: this dies with the process.
     */
    private val cache = LinkedHashMap<String, Pair<Long, String>>()

    @Synchronized
    private fun recall(question: String): String? {
        val hit = cache[question] ?: return null
        if (System.currentTimeMillis() - hit.first > CACHE_TTL_MS) {
            cache.remove(question)
            return null
        }
        return hit.second
    }

    @Synchronized
    private fun remember(question: String, answer: String) {
        cache[question] = System.currentTimeMillis() to answer
        while (cache.size > CACHE_MAX) {
            val oldest = cache.keys.firstOrNull() ?: break
            cache.remove(oldest)
        }
    }

    /** Sends the recorded WAV (or a text prompt when [wav] is null) and returns the reply text. */
    fun reply(key: String, model: String, wav: ByteArray?, prompt: String? = null): String {
        val question = if (wav == null) prompt?.trim()?.lowercase() else null
        if (question != null && question.isNotEmpty()) recall(question)?.let { return it }
        val answer = generate(key, model, wav, prompt)
        if (question != null && question.isNotEmpty()) remember(question, answer)
        rememberTurn(prompt?.trim()?.takeIf { it.isNotEmpty() } ?: "رسالة صوتية", answer)
        return answer
    }

    private fun generate(key: String, model: String, wav: ByteArray?, prompt: String?): String {
        val fallbacks = ArrayList<String>()
        fallbacks.add(model)
        for (m in listOf("gemini-3.5-flash-lite", "gemini-3.5-flash")) if (m != model) fallbacks.add(m)

        var lastError: ApiError? = null
        for ((index, m) in fallbacks.withIndex()) {
            try {
                return once(key, m, wav, prompt)
            } catch (e: ApiError) {
                lastError = e
                val retryable = e.code == 429 || e.code == 500 || e.code == 503 || e.code == 0
                if (!retryable) throw e
                if (index == 0) {
                    try {
                        Thread.sleep(700)
                        return once(key, m, wav, prompt)
                    } catch (e2: ApiError) {
                        lastError = e2
                        if (e2.code != 429 && e2.code != 500 && e2.code != 503 && e2.code != 0) throw e2
                    }
                }
            }
        }
        throw lastError ?: ApiError("حصلت مشكلة مش معروفة.", 0)
    }

    private fun once(key: String, model: String, wav: ByteArray?, prompt: String?): String {
        val parts = JSONArray()
        if (wav != null) {
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "audio/wav")
                        .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))
                )
            )
            parts.put(JSONObject().put("text", prompt ?: "اسمع الرسالة الصوتية دي ورد عليها."))
        } else {
            parts.put(JSONObject().put("text", prompt ?: ""))
        }
        val contents = JSONArray()
        for ((asked, said) in history()) {
            contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", asked))))
            contents.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", said))))
        }
        contents.put(JSONObject().put("role", "user").put("parts", parts))
        val body = JSONObject()
            .put("contents", contents)
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put("text", systemNow())
                    )
                )
            )
            .put(
                "generationConfig",
                JSONObject().put("temperature", 0.7).put("maxOutputTokens", 320)
            )
            .toString()

        val (code, text) = post("$BASE/models/$model:generateContent", key, body)
        if (code != 200) throw ApiError(mapError(code, text), code)
        val root = JSONObject(text)
        val cands = root.optJSONArray("candidates")
            ?: throw ApiError(mapError(code, text), code)
        if (cands.length() == 0) throw ApiError("نبض مردّش بحاجة. جرّب تاني.", code)
        val cand = cands.getJSONObject(0)
        val content = cand.optJSONObject("content") ?: throw ApiError("نبض مردّش بحاجة. جرّب تاني.", code)
        val out = StringBuilder()
        val ps = content.optJSONArray("parts") ?: JSONArray()
        for (i in 0 until ps.length()) {
            val t = ps.getJSONObject(i).optString("text", "")
            if (t.isNotEmpty()) out.append(t)
        }
        val clean = sanitize(out.toString())
        if (clean.isEmpty()) {
            val reason = cand.optString("finishReason", "")
            if (reason == "SAFETY") throw ApiError("مش قادر أرد على الكلام ده.", code)
            throw ApiError("نبض مردّش بحاجة. جرّب تاني.", code)
        }
        return clean
    }

    /** Strips markdown, emoji and stray artefacts so the reply reads well out loud. */
    fun sanitize(raw: String): String {
        var s = raw
        s = s.replace(Regex("```[\\s\\S]*?```"), " ")
        s = s.replace("&amp;", " و ")
        s = s.replace(Regex("[\\p{So}\\p{Sk}\\p{Cs}\\uFE0F\\u200D]"), "")
        s = s.replace(Regex("[*_#`>]+"), "")
        s = s.replace(Regex("\\s+"), " ")
        return s.trim()
    }

    private fun mapError(code: Int, body: String): String {
        val b = body.lowercase()
        return when {
            code == 0 -> "مفيش اتصال بالإنترنت. اتأكد من الشبكة."
            code == 400 && (b.contains("api key not valid") || b.contains("api_key_invalid") || b.contains("invalid argument")) ->
                "المفتاح مش مقبول. محتاج مفتاح Gemini صحيح."
            code == 403 -> "المفتاح مش مسموح له بالخدمة دي."
            code == 404 -> "الموديل مش متاح للمفتاح ده."
            code == 429 -> "الحد المسموح خلص مؤقتًا. استنى دقيقة وجرّب تاني."
            code == 503 -> "خدمة Gemini عليها ضغط دلوقتي. جرّب تاني بعد شوية."
            code >= 500 -> "خدمة Gemini مش متاحة دلوقتي. جرّب تاني."
            else -> "حصلت مشكلة من Gemini (كود $code)."
        }
    }

    // ---- http ------------------------------------------------------------

    internal fun get(url: String, key: String): Pair<Int, String> = request(url, key, null)

    internal fun post(url: String, key: String, body: String): Pair<Int, String> =
        request(url, key, body)

    private fun request(url: String, key: String, body: String?): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection)
            conn.connectTimeout = 6_000
            conn.readTimeout = 25_000
            conn.requestMethod = if (body == null) "GET" else "POST"
            conn.setRequestProperty("x-goog-api-key", key)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            } ?: ""
            return code to text
        } catch (e: IOException) {
            return 0 to (e.message ?: "network")
        } finally {
            conn?.disconnect()
        }
    }
}

/** Picks a model once, then remembers it. Google retires model ids, so it asks the live list. */
object ModelChoice {
    private const val PREFS = "nabd"
    private const val KEY = "model"

    fun resolve(ctx: android.content.Context, key: String): String {
        val prefs = ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY, null)
        if (!saved.isNullOrBlank()) return saved
        val chosen = Gemini.chooseModel(Gemini.listModels(key))
        prefs.edit().putString(KEY, chosen).apply()
        return chosen
    }
}

/**
 * Gemini's own speech model. Its voice is the one that sounds like a person; the device engine
 * stays as the fallback for when there is no key or no network.
 */
object GeminiTts {

    class Audio(val pcm: ByteArray, val sampleRate: Int)

    /** Gravelly first: Algenib is the gruff one, the rest are deep and firm behind it. */
    private val VOICES = listOf("Algenib", "Charon", "Orus", "Iapetus", "Fenrir")
    private val PREFERRED_MODELS = listOf(
        "gemini-2.5-flash-preview-tts",
        "gemini-2.5-pro-preview-tts"
    )

    private const val PREFS = "nabd"
    private const val KEY_MODEL = "tts_model"

    fun listModels(key: String): List<String> {
        val (code, body) = Gemini.get("${Gemini.BASE}/models?pageSize=200", key)
        if (code != 200) throw Gemini.ApiError("مفيش موديل صوت متاح للمفتاح ده.", code)
        val arr = org.json.JSONObject(body).optJSONArray("models") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val name = m.optString("name").removePrefix("models/")
            if (!name.lowercase().contains("tts")) continue
            val methods = m.optJSONArray("supportedGenerationMethods")
            var can = false
            if (methods != null) for (j in 0 until methods.length()) {
                if (methods.getString(j) == "generateContent") can = true
            }
            if (can) out.add(name)
        }
        return out
    }

    fun chooseModel(models: List<String>): String? {
        for (p in PREFERRED_MODELS) if (models.contains(p)) return p
        return models.firstOrNull { it.contains("flash") } ?: models.firstOrNull()
    }

    private fun resolveModel(ctx: Context, key: String): String {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_MODEL, null)?.let { if (it.isNotBlank()) return it }
        val chosen = chooseModel(listModels(key)) ?: throw Gemini.ApiError("مفيش موديل صوت متاح للمفتاح ده.", 404)
        prefs.edit().putString(KEY_MODEL, chosen).apply()
        return chosen
    }

    /**
     * Says [text] the way he asked for it: a deep, gruff Egyptian man, unhurried.
     * Returns raw 16-bit mono PCM; the caller plays it and waits for the last frame.
     */
    fun synth(ctx: Context, key: String, text: String, voice: String = VOICES.first()): Audio {
        val model = resolveModel(ctx, key)
        val instruction = "اقرأ الكلام ده بصوت راجل مصري عميق وخشن، بتمهل وبطء طبيعي وثقة، من غير مبالغة:\n"
        val body = org.json.JSONObject()
            .put(
                "contents",
                org.json.JSONArray().put(
                    org.json.JSONObject().put(
                        "parts",
                        org.json.JSONArray().put(org.json.JSONObject().put("text", instruction + text))
                    )
                )
            )
            .put(
                "generationConfig",
                org.json.JSONObject()
                    .put("responseModalities", org.json.JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig",
                        org.json.JSONObject().put(
                            "voiceConfig",
                            org.json.JSONObject().put(
                                "prebuiltVoiceConfig",
                                org.json.JSONObject().put("voiceName", voice)
                            )
                        )
                    )
            )
            .toString()

        val (code, response) = Gemini.post("${Gemini.BASE}/models/$model:generateContent", key, body)
        if (code != 200) throw Gemini.ApiError("صوت Gemini مش راضي يشتغل (كود $code).", code)

        val root = org.json.JSONObject(response)
        val cand = root.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw Gemini.ApiError("مفيش صوت رجع من Gemini.", code)
        val parts = cand.optJSONObject("content")?.optJSONArray("parts")
            ?: throw Gemini.ApiError("مفيش صوت رجع من Gemini.", code)
        var pcm: ByteArray? = null
        var rate = 24_000
        for (i in 0 until parts.length()) {
            val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
            val data = inline.optString("data")
            if (data.isBlank()) continue
            pcm = Base64.decode(data, Base64.DEFAULT)
            val mime = inline.optString("mimeType")
            Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull()?.let { rate = it }
            break
        }
        val bytes = pcm ?: throw Gemini.ApiError("مفيش صوت رجع من Gemini.", code)
        return Audio(bytes, rate)
    }
}

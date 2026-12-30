package com.moaz.nabd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnitTest {

    @Test
    fun wavHeaderIsRiffWavePcm16Mono() {
        val pcm = ByteArray(3200) { 1 }
        val wav = Wav.build(pcm, 16000)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        // 16000 Hz, 1 channel, 16 bit -> byte rate 32000
        assertEquals(32000, (wav[28].toInt() and 0xFF) or ((wav[29].toInt() and 0xFF) shl 8))
    }

    @Test
    fun sanitizeStripsEmojiAndMarkdown() {
        val raw = "**أهلاً** 🌸 بيك! `كود` &amp; تمام"
        val out = Gemini.sanitize(raw)
        assertTrue(out, !out.contains("*"))
        assertTrue(out, !out.contains("🌸"))
        assertTrue(out, !out.contains("&amp;"))
        assertTrue(out, out.contains("أهلاً"))
    }

    @Test
    fun spokenNamesFoldToSomethingComparable() {
        // The words he actually says, with the filler stripped and the letters folded.
        assertEquals("واتساب", Apps.norm("افتح لي واتساب"))
        assertEquals("الاعدادات", Apps.norm("الإعدادات"))
        assertEquals("يوتيوب", Apps.norm("يوتيوب"))
        assertEquals("", Apps.norm("افتح"))
        // «ال» at the start is not a word to match on.
        assertTrue(Apps.norm("الكاميرا").contains("كاميرا"))
    }

    @Test
    fun numbersAddUpTheWayHeSaysThem() {
        assertEquals(150, Numbers.toInt("دفعت مية وخمسين جنيه قهوة"))
        assertEquals(300, Numbers.toInt("تلتمية"))
        assertEquals(75, Numbers.toInt("خمسة وسبعين"))
        assertEquals(250, Numbers.toInt("ميتين وخمسين"))
        assertEquals(1000, Numbers.toInt("ألف"))
        assertEquals(null, Numbers.toInt("دفعت قهوة"))
    }

    @Test
    fun theBareNameWakesItAndAMentionDoesNot() {
        assertTrue(WakeWord.matches("نبض"))
        assertTrue(WakeWord.matches("نبض افتح واتساب"))
        assertTrue(WakeWord.matches("يا نبض"))
        assertFalse(WakeWord.matches("قلبي فيه نبض"))
        assertFalse(WakeWord.matches("دفعت خمسين جنيه"))
        assertEquals("افتح واتساب", WakeWord.command("نبض افتح واتساب"))
    }

    @Test
    fun aReplyIsSaidInWordsNotDigits() {
        assertEquals("مصروف مية وخمسين ج.م", Speech.spoken("مصروف 150 ج.م"))
        assertEquals("مية وخمسين", Speech.words(150))
        assertEquals("تلتمية وسبعة", Speech.words(307))
        assertEquals("ألفين وخمسمية", Speech.words(2500))
        assertEquals("بكرة الساعة تسعة", Speech.spoken("بكرة الساعة 9"))
        assertEquals("مفيش أرقام هنا", Speech.spoken("مفيش أرقام هنا"))
    }

    @Test
    fun modelChoicePrefersFlashLite() {
        val models = listOf("gemini-pro-latest", "gemini-3.5-flash", "gemini-3.5-flash-lite")
        assertEquals("gemini-3.5-flash-lite", Gemini.chooseModel(models))
    }

    @Test
    fun heNamesASettingsScreenTheWayHeSpeaksIt() {
        assertEquals(SettingsScreens.WIFI, SettingsScreens.find("الواي فاي")?.action)
        assertEquals(SettingsScreens.WIFI, SettingsScreens.find("واي فاي")?.action)
        assertEquals(SettingsScreens.WIFI, SettingsScreens.find("الشبكة")?.action)
        assertEquals(SettingsScreens.WIFI, SettingsScreens.find("wi-fi")?.action)
        assertEquals(SettingsScreens.BLUETOOTH, SettingsScreens.find("البلوتوث")?.action)
        assertEquals(SettingsScreens.SOUND, SettingsScreens.find("الصوت")?.action)
        assertEquals(SettingsScreens.DISPLAY, SettingsScreens.find("السطوع")?.action)
        assertEquals(SettingsScreens.ABOUT, SettingsScreens.find("عن التليفون")?.action)
        // «افتح الإعدادات على الواي فاي»: the screen part carries the words only.
        assertEquals(SettingsScreens.WIFI, SettingsScreens.find("على الواي فاي")?.action)
        assertNull(SettingsScreens.find("واتساب"))
        assertNull(SettingsScreens.find(""))
    }
}

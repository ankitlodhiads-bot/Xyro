package com.xyro.assistant.nlu

import com.xyro.assistant.model.XyroIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordMatcherTest {

    @Test
    fun `detects hey xyro with command`() {
        val r = WakeWordMatcher.match("Hey Xyro light chalu kar do")
        assertTrue(r.detected)
        assertEquals("hey xyro", r.matchedPhrase)
        assertEquals("light chalu kar do", r.remainderCommand)
    }

    @Test
    fun `detects wake word alone for active listening window`() {
        val r = WakeWordMatcher.match("Suno Xyro")
        assertTrue(r.detected)
        assertEquals("", r.remainderCommand)
    }

    @Test
    fun `detects expanded phonetic variants when not strict`() {
        assertTrue(WakeWordMatcher.match("ok zero volume 80%").detected)
        assertTrue(WakeWordMatcher.match("hey ziro wifi kholo").detected)
        assertTrue(WakeWordMatcher.match("hey gyro light on").detected)
        assertTrue(WakeWordMatcher.match("hey jairo torch on").detected)
        assertTrue(WakeWordMatcher.match("सुनो जीरो टॉर्च जलाओ").detected)
    }

    @Test
    fun `strict mode rejects phonetic fallback`() {
        val r = WakeWordMatcher.match("ok zero volume 80%", strictMode = true)
        assertFalse(r.detected)
    }

    @Test
    fun `detects devanagari hindi wake phrase`() {
        val r = WakeWordMatcher.match("सुनो ज़ायरो लाइट चालू कर दो")
        assertTrue(r.detected)
        assertEquals("लाइट चालू कर दो", r.remainderCommand)
    }

    @Test
    fun `supports custom wake word`() {
        val r = WakeWordMatcher.match("hey buddy torch on", customWakePhrase = "buddy")
        assertTrue(r.detected)
        assertEquals("torch on", r.remainderCommand)
    }

    @Test
    fun `does not trigger on unrelated speech`() {
        assertFalse(WakeWordMatcher.match("kal subah chai peene chalenge").detected)
    }

    @Test
    fun `does not match partial substring inside another word`() {
        assertFalse(WakeWordMatcher.match("subzero temperature today").detected)
    }

    @Test
    fun `mute and unmute assistant commands detected accurately`() {
        assertTrue(WakeWordMatcher.isMuteCommand("mute xyro"))
        assertTrue(WakeWordMatcher.isMuteCommand("xyro mute"))
        assertTrue(WakeWordMatcher.isMuteCommand("ज़ायरो चुप हो जाओ"))
        assertFalse(WakeWordMatcher.isMuteCommand("unmute xyro"))

        assertTrue(WakeWordMatcher.isUnmuteCommand("unmute xyro"))
        assertTrue(WakeWordMatcher.isUnmuteCommand("xyro unmute"))
        assertTrue(WakeWordMatcher.isUnmuteCommand("xyro suno"))
        assertTrue(WakeWordMatcher.isUnmuteCommand("अनम्यूट ज़ायरो"))

        assertEquals(XyroIntent.MuteAssistant, XyroNluEngine.parse("mute xyro").intent)
        assertEquals(XyroIntent.MuteAssistant, XyroNluEngine.parse("xyro mute").intent)
        assertEquals(XyroIntent.UnmuteAssistant, XyroNluEngine.parse("unmute xyro").intent)
    }

    @Test
    fun `detects nukta stripped hindi and fuzzy greeting wake variants`() {
        assertTrue(WakeWordMatcher.match("हे सायरो").detected)
        assertTrue(WakeWordMatcher.match("है जीरो लाइट चालू कर दो").detected)
        assertTrue(WakeWordMatcher.match("अरे ज़ायरो").detected)
        assertTrue(WakeWordMatcher.match("ज़ायरो सुनो").detected)
        assertTrue(WakeWordMatcher.match("hey xiro wifi kholo").detected)
        assertTrue(WakeWordMatcher.match("ok syro").detected)
        assertTrue(WakeWordMatcher.match("hey zyro").detected)
    }
}

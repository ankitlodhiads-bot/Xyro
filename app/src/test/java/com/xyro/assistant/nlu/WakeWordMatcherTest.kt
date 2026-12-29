package com.xyro.assistant.nlu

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
    fun `detects phonetic variants when not strict`() {
        val r1 = WakeWordMatcher.match("ok zero volume 80%")
        assertTrue(r1.detected)
        assertEquals("volume 80%", r1.remainderCommand)

        val r2 = WakeWordMatcher.match("hey ziro wifi kholo")
        assertTrue(r2.detected)
        assertEquals("wifi kholo", r2.remainderCommand)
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
}

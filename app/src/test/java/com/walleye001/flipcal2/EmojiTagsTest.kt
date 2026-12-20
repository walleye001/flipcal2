package com.walleye001.flipcal2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiTagsTest {
    @Test
    fun displaysLegacyAndEmojiTagsBeforeTitle() {
        assertEquals("🏠 Meeting", EmojiTags.title("Meeting", "Home"))
        assertEquals("💼 Meeting", EmojiTags.title("Meeting", "Work"))
        assertEquals("🏷️ Meeting", EmojiTags.title("Meeting", "Old custom tag"))
        assertEquals("👩‍💻 Meeting", EmojiTags.title("Meeting", "👩‍💻"))
        assertTrue(EmojiTags.isEmojiOnly("👩‍💻"))
        assertFalse(EmojiTags.isEmojiOnly("Home"))
    }
}

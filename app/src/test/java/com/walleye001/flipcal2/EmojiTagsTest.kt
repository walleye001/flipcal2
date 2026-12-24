package com.walleye001.flipcal2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiTagsTest {
    @Test
    fun displaysTextAndEmojiTagsBeforeTitle() {
        assertEquals("Home Meeting", EmojiTags.title("Meeting", "Home"))
        assertEquals("Work Meeting", EmojiTags.title("Meeting", "Work"))
        assertEquals("Old custom tag Meeting", EmojiTags.title("Meeting", "Old custom tag"))
        assertEquals("👩‍💻 Meeting", EmojiTags.title("Meeting", "👩‍💻"))
        assertEquals("Meeting", EmojiTags.title("Meeting", ""))
        assertTrue(EmojiTags.matchesTitle("Meeting", "Home", "🏠 Meeting"))
        assertTrue(EmojiTags.matchesTitle("Meeting", "Custom", "🏷️ Meeting"))
        assertFalse(EmojiTags.matchesTitle("Meeting", "Custom", "Other Meeting"))
        assertTrue(EmojiTags.isEmojiOnly("👩‍💻"))
        assertFalse(EmojiTags.isEmojiOnly("Home"))
    }
}

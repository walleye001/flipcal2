package com.walleye001.flipcal2

internal object EmojiTags {
    val presets = listOf(
        "None" to "",
        "🏠 Home" to "🏠",
        "💼 Work" to "💼",
        "👪 Family" to "👪",
        "⭐ Personal" to "⭐",
        "🎉 Celebration" to "🎉",
        "🏥 Health" to "🏥",
        "📚 School" to "📚",
        "✈️ Travel" to "✈️",
        "🛒 Shopping" to "🛒"
    )

    fun display(tag: String): String = when {
        tag.isEmpty() -> ""
        tag.equals("Home", ignoreCase = true) -> "🏠"
        tag.equals("Work", ignoreCase = true) -> "💼"
        isEmojiOnly(tag) -> tag
        else -> "🏷️"
    }

    fun isEmojiOnly(value: String): Boolean {
        if (value.isEmpty()) return false
        var index = 0
        var hasEmoji = false
        while (index < value.length) {
            val cp = value.codePointAt(index)
            when {
                cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF -> hasEmoji = true
                cp == 0x200D || cp == 0xFE0F || cp == 0x20E3 -> Unit
                (cp in 0x30..0x39 || cp == 0x23 || cp == 0x2A) && value.contains('\u20E3') -> hasEmoji = true
                else -> return false
            }
            index += Character.charCount(cp)
        }
        return hasEmoji
    }

    fun title(title: String, tag: String): String = display(tag).let { if (it.isEmpty()) title else "$it $title" }
}

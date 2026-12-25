package com.ifyou.axonory.ui.inbox

internal data class Preview(val first: String, val rest: String) {
    companion object {
        fun from(text: String): Preview {
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            return Preview(lines.firstOrNull() ?: "Без текста", lines.drop(1).joinToString(" "))
        }
    }
}

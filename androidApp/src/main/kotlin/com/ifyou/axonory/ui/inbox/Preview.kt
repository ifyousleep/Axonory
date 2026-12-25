package com.ifyou.axonory.ui.inbox

import com.ifyou.axonory.AppStrings

internal data class Preview(val first: String, val rest: String) {
    companion object {
        fun from(text: String): Preview {
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            return Preview(lines.firstOrNull() ?: AppStrings.current.emptyEntry, lines.drop(1).joinToString(" "))
        }
    }
}

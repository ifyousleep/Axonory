package com.ifyou.axonory.texts

import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.Problem

/** What an import, export or copy has left out or renamed. Empty when there is nothing to tell. */
val VaultResult.report get() = listOf(part("Пропущено", skipped), part("Имя изменено", renamed))
    .filter { it.isNotEmpty() }.joinToString(" ")

private fun part(title: String, list: List<Problem>) = if (list.isEmpty()) "" else "$title: ${list.size}. " +
    list.take(5).joinToString("; ") + if (list.size > 5) "; …" else ""

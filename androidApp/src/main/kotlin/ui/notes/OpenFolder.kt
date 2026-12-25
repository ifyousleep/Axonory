package com.ifyou.axonory.ui.notes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.texts.FileRow
import com.ifyou.axonory.texts.fileRows
import com.ifyou.axonory.vault.Item

/** The folder of the section with files. */
internal class OpenFolder {
    var path by mutableStateOf("")
        private set
    var files by mutableStateOf(emptyList<Item>())
        private set
    var rows by mutableStateOf(emptyList<FileRow>())
        private set
    /** False when the folder could not be read, so that it is not shown as empty. */
    var listed by mutableStateOf(true)
        private set
    /** The file that the user asked to see here. */
    var revealed by mutableStateOf<String?>(null)
        private set

    fun open(path: String, items: List<Item>?) {
        this.path = path
        list(items)
    }

    /** The same folder, read again. */
    fun list(items: List<Item>?) {
        files = items.orEmpty()
        rows = fileRows(files)
        listed = items != null
    }

    fun reveal(name: String?) {
        revealed = name
    }
}

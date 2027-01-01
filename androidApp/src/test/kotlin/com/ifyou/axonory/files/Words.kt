package com.ifyou.axonory.files

import com.ifyou.axonory.storage.Note
import java.io.File

/** What the user has written. The vault dates a note on its own. */
internal fun String.words() = Note(this).body
internal fun File.words() = readText().words()

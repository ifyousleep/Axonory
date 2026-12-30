package com.ifyou.axonory.files

/** Short ways to the files of a vault. The app itself reads them through its stores. */
internal fun WorkingBrowser.list(folder: String) = notes.list(folder).checked().items
internal fun WorkingBrowser.open(path: String) = requireNotNull(notes.read(path).checked().document)
internal fun sha(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

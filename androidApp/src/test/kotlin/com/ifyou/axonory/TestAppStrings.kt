package com.ifyou.axonory

/** Pure JVM English [AppStringResolver] for unit tests that do not spin up Android resources. */
internal object TestAppStrings : AppStringResolver {
    override val unconfirmed = "Change not confirmed. Check the current properties and draft."
    override val entryNotConfirmed = "Entry not confirmed"
    override val doneUnread = "Done. Could not refresh the list; retry reading."
    override val fileChangedReopen = "File changed. Reopen it."
    override val writeFailed = "Write failed."
    override val couldNotCompleteAction = "Could not complete action."
    override val emptyEntry = "Empty"
    override val newNoteFileName = "New note.md"

    override val missProject = "Project is no longer available."
    override val missTask = "Task is no longer in this project. The file may have been modified outside the app."
    override val missEntry = "Entry is no longer in Inbox. Check the file."
    override val missChanged = "Card changed. Reopen it."
    override val missNote = "Could not open note. Check it in the list."
    override fun missFile(path: String) = "Check $path in Files."

    override val attemptAskDelete = "Could not check what deletion would affect."
    override val attemptDelete = "Deletion not confirmed. Check the list and Trash."
    override val attemptReadTrash = "Could not read Trash."
    override val attemptChangeTrash = "Action not confirmed. Reopen Trash."
    override val attemptOpenFolder = "Folder unavailable. Choose it again."
    override val attemptOpenNote = "Could not open note. Check access, UTF-8 encoding, and draft. Name limit is 120 bytes."
    override val attemptOpenFile = "Could not open file. Check it in the list."
    override val attemptOpenCard = "Could not open card."
    override val attemptOpenProject = "Could not refresh project. Check files and retry."
    override val attemptOpenLoose = "Could not read list. Retry."
    override val attemptReadLists = "Could not read lists. Retry."
    override val attemptAssign = "Project change not confirmed. Check the file before retrying."
    override val attemptCreate = "Creation not confirmed. Check the file list before retrying."
    override val attemptCreateFolder = "Folder creation not confirmed. Check the folder list before retrying."
    override val attemptRename = "Rename not confirmed. Check the file list before retrying."

    override val formNotCreated = "Creation not confirmed. Check the name, folder, and file list before retrying."
    override val formNameUnchangedExternal = "Name unchanged: file was modified outside the app. Review the text and retry."
    override fun formAlreadyCreated(path: String) = "File already created · $path. No need to retry; open it."
    override fun formChangePath(problemText: String) = "$problemText. Change the path."
    override fun newNoteFileName(index: Int) = if (index == 1) newNoteFileName else "New note $index.md"
    override val couldNotReopenNote = "Could not reopen note."
    override val vaultImportCanceled = "Import canceled. Select a primary storage folder with UTF-8 Markdown files."
    override val vaultCopyNotCreated = "Copy not created. Open a working vault and retry."
    override val vaultExportNotStarted = "Export not started. Open a working vault and retry."
    override val vaultExportFailed = "Export failed. Check access and select an empty local folder."
    override val vaultExportComplete = "Export complete"
    override fun vaultExportWarnings(report: String) = "Export completed with warnings or renames. $report"
    override val vaultInspectFailed = "Could not inspect vault."
    override val vaultRemoveFailed = "Could not remove vault. Retry."
    override val vaultDeleted = "Vault deleted"
    override fun vaultDisconnected(path: String) = """Vault disconnected. Files remain in "$path"."""
    override fun vaultOpened(path: String) = "Vault opened: $path."
    override val vaultLastOpenFailed = "Could not open the last vault. Choose another one."
    override val vaultBusy = "Vault in use."
    override val vaultOpenFailed = "Could not open vault."
    override val vaultEnterFailed = "Vault not opened. Check folder access and free space."

    override val folderBadName = """Invalid folder name. Remove leading dot and characters / \ " * : < > ? |"""
    override val folderAlreadyExists = """An Axonory vault already exists here. Tap "Open existing" or choose another location."""
    override val folderNoVaultFound =
        """No Axonory vault found in this folder. To import notes from here, choose "Import folder copy". The folder was not modified."""
    override val folderCorruptedService =
        "Service folder .axonory is corrupted or was created by a different version. " +
            "Your files were not modified and can still be read with any editor."
    override val folderPickSubfolder =
        """Cannot create a vault here: choose a subfolder of internal storage, such as "Documents"."""
    override val internalStoragePrefix = "Internal storage/"
    override fun folderNameTaken(name: String) = """"$name" already exists here. Change the name or choose another location."""
    override fun folderNoAccess(path: String) = """No access to vault folder "$path". Tap "Open existing" and select it again."""
    override fun folderVaultInSubfolder(name: String) = """The vault is inside a subfolder. Select "$name" directly."""
    override fun vaultLossLinked(path: String, drafts: Int) =
        """This vault will be removed from the list. Files remain unchanged in "$path". """ +
            """To reconnect it, tap "Open existing" and select that folder.""" +
            if (drafts == 0) "" else " Unsaved drafts ($drafts) stay inside the app and reappear with it."
    override val vaultLossUnreadable = "Contents cannot be read, so it is unknown what will be erased. This cannot be undone."
    override fun vaultLossPrivate(notes: Int, drafts: Int, attachments: Int, trashed: Int) =
        "Deleting this vault will erase all notes ($notes), unsaved drafts ($drafts), " +
            "attachments ($attachments) and trash entries ($trashed). " +
            "This cannot be undone. Folders you imported from or exported to will not be modified."
    override fun vaultWrongFolder(path: String) =
        """Folder "$path" now holds a different vault. Tap "Open existing" and select the right folder."""
    override fun vaultCopyAlreadyConnected(path: String) =
        "This is a copy of an already connected vault: $path. The copy was not opened or modified."
    override fun vaultExportRenamed(count: Int, preview: String, more: Boolean) =
        "System renamed entries: $count. $preview" + if (more) "; …" else ""
}

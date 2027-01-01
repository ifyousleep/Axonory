package com.ifyou.axonory

import android.content.Context

/** Localized strings used by Android controllers, file adapters, and writers outside Composable scopes. */
internal interface AppStringResolver {
    // Common
    val unconfirmed: String
    val entryNotConfirmed: String
    val doneUnread: String
    val fileChangedReopen: String
    val writeFailed: String
    val couldNotCompleteAction: String
    val emptyEntry: String
    val newNoteFileName: String

    // Session & misses
    val missProject: String
    val missTask: String
    val missEntry: String
    val missChanged: String
    val missNote: String
    fun missFile(path: String): String

    // WindowDesk attempts
    val attemptAskDelete: String
    val attemptDelete: String
    val attemptReadTrash: String
    val attemptChangeTrash: String
    val attemptOpenFolder: String
    val attemptOpenNote: String
    val attemptOpenFile: String
    val attemptOpenCard: String
    val attemptOpenProject: String
    val attemptOpenLoose: String
    val attemptReadLists: String
    val attemptAssign: String
    val attemptCreate: String
    val attemptCreateFolder: String
    val attemptRename: String

    // Forms, notes, vaults
    val formNotCreated: String
    val formNameUnchangedExternal: String
    fun formAlreadyCreated(path: String): String
    fun formChangePath(problemText: String): String
    fun newNoteFileName(index: Int): String
    val couldNotReopenNote: String
    val vaultImportCanceled: String
    val vaultCopyNotCreated: String
    val vaultExportNotStarted: String
    val vaultExportFailed: String
    val vaultExportComplete: String
    fun vaultExportWarnings(report: String): String
    val vaultInspectFailed: String
    val vaultRemoveFailed: String
    val vaultDeleted: String
    fun vaultDisconnected(path: String): String
    fun vaultOpened(path: String): String
    val vaultLastOpenFailed: String
    val vaultBusy: String
    val vaultOpenFailed: String
    val vaultEnterFailed: String

    // FolderFiles & Vaults
    val folderBadName: String
    val folderAlreadyExists: String
    val folderNoVaultFound: String
    val folderCorruptedService: String
    val folderPickSubfolder: String
    val internalStoragePrefix: String
    fun folderNameTaken(name: String): String
    fun folderNoAccess(path: String): String
    fun folderVaultInSubfolder(name: String): String
    fun vaultLossLinked(path: String, drafts: Int): String
    val vaultLossUnreadable: String
    fun vaultLossPrivate(notes: Int, drafts: Int, attachments: Int, trashed: Int): String
    fun vaultWrongFolder(path: String): String
    fun vaultCopyAlreadyConnected(path: String): String
    fun vaultExportRenamed(count: Int, preview: String, more: Boolean): String
}

/** Android resource-backed [AppStringResolver] reading from `strings.xml` and localized overrides. */
internal class ResourceAppStrings(private val context: Context) : AppStringResolver {
    override val unconfirmed get() = context.getString(R.string.msg_unconfirmed)
    override val entryNotConfirmed get() = context.getString(R.string.msg_entry_not_confirmed)
    override val doneUnread get() = context.getString(R.string.msg_done_unread)
    override val fileChangedReopen get() = context.getString(R.string.msg_file_changed_reopen)
    override val writeFailed get() = context.getString(R.string.msg_write_failed)
    override val couldNotCompleteAction get() = context.getString(R.string.msg_could_not_complete_action)
    override val emptyEntry get() = context.getString(R.string.msg_empty_entry)
    override val newNoteFileName get() = context.getString(R.string.new_note_filename)

    override val missProject get() = context.getString(R.string.miss_project)
    override val missTask get() = context.getString(R.string.miss_task)
    override val missEntry get() = context.getString(R.string.miss_entry)
    override val missChanged get() = context.getString(R.string.miss_changed)
    override val missNote get() = context.getString(R.string.miss_note)
    override fun missFile(path: String) = context.getString(R.string.miss_file, path)

    override val attemptAskDelete get() = context.getString(R.string.attempt_ask_delete)
    override val attemptDelete get() = context.getString(R.string.attempt_delete)
    override val attemptReadTrash get() = context.getString(R.string.attempt_read_trash)
    override val attemptChangeTrash get() = context.getString(R.string.attempt_change_trash)
    override val attemptOpenFolder get() = context.getString(R.string.attempt_open_folder)
    override val attemptOpenNote get() = context.getString(R.string.attempt_open_note)
    override val attemptOpenFile get() = context.getString(R.string.attempt_open_file)
    override val attemptOpenCard get() = context.getString(R.string.attempt_open_card)
    override val attemptOpenProject get() = context.getString(R.string.attempt_open_project)
    override val attemptOpenLoose get() = context.getString(R.string.attempt_open_loose)
    override val attemptReadLists get() = context.getString(R.string.attempt_read_lists)
    override val attemptAssign get() = context.getString(R.string.attempt_assign)
    override val attemptCreate get() = context.getString(R.string.attempt_create)
    override val attemptCreateFolder get() = context.getString(R.string.attempt_create_folder)
    override val attemptRename get() = context.getString(R.string.attempt_rename)

    override val formNotCreated get() = context.getString(R.string.form_not_created)
    override val formNameUnchangedExternal get() = context.getString(R.string.form_name_unchanged_external)
    override fun formAlreadyCreated(path: String) = context.getString(R.string.form_already_created, path)
    override fun formChangePath(problemText: String) = context.getString(R.string.form_change_path, problemText)
    override fun newNoteFileName(index: Int) =
        if (index == 1) newNoteFileName else context.getString(R.string.new_note_filename_numbered, index)
    override val couldNotReopenNote get() = context.getString(R.string.could_not_reopen_note)

    override val vaultImportCanceled get() = context.getString(R.string.vault_import_canceled)
    override val vaultCopyNotCreated get() = context.getString(R.string.vault_copy_not_created)
    override val vaultExportNotStarted get() = context.getString(R.string.vault_export_not_started)
    override val vaultExportFailed get() = context.getString(R.string.vault_export_failed)
    override val vaultExportComplete get() = context.getString(R.string.vault_export_complete)
    override fun vaultExportWarnings(report: String) = context.getString(R.string.vault_export_warnings, report)
    override val vaultInspectFailed get() = context.getString(R.string.vault_inspect_failed)
    override val vaultRemoveFailed get() = context.getString(R.string.vault_remove_failed)
    override val vaultDeleted get() = context.getString(R.string.vault_deleted)
    override fun vaultDisconnected(path: String) = context.getString(R.string.vault_disconnected, path)
    override fun vaultOpened(path: String) = context.getString(R.string.vault_opened, path)
    override val vaultLastOpenFailed get() = context.getString(R.string.vault_last_open_failed)
    override val vaultBusy get() = context.getString(R.string.vault_busy)
    override val vaultOpenFailed get() = context.getString(R.string.vault_open_failed)
    override val vaultEnterFailed get() = context.getString(R.string.vault_enter_failed)

    override val folderBadName get() = context.getString(R.string.folder_bad_name)
    override val folderAlreadyExists get() = context.getString(R.string.folder_already_exists)
    override val folderNoVaultFound get() = context.getString(R.string.folder_no_vault_found)
    override val folderCorruptedService get() = context.getString(R.string.folder_corrupted_service)
    override val folderPickSubfolder get() = context.getString(R.string.folder_pick_subfolder)
    override val internalStoragePrefix get() = context.getString(R.string.internal_storage_prefix)
    override fun folderNameTaken(name: String) = context.getString(R.string.folder_name_taken, name)
    override fun folderNoAccess(path: String) = context.getString(R.string.folder_no_access, path)
    override fun folderVaultInSubfolder(name: String) = context.getString(R.string.folder_vault_in_subfolder, name)
    override fun vaultLossLinked(path: String, drafts: Int) = if (drafts == 0) {
        context.getString(R.string.vault_loss_linked, path)
    } else {
        context.getString(R.string.vault_loss_linked_with_drafts, path, drafts)
    }
    override val vaultLossUnreadable get() = context.getString(R.string.vault_loss_unreadable)
    override fun vaultLossPrivate(notes: Int, drafts: Int, attachments: Int, trashed: Int) =
        context.getString(R.string.vault_loss_private, notes, drafts, attachments, trashed)
    override fun vaultWrongFolder(path: String) = context.getString(R.string.vault_wrong_folder, path)
    override fun vaultCopyAlreadyConnected(path: String) = context.getString(R.string.vault_copy_already_connected, path)
    override fun vaultExportRenamed(count: Int, preview: String, more: Boolean) = if (more) {
        context.getString(R.string.vault_export_renamed_more, count, preview)
    } else {
        context.getString(R.string.vault_export_renamed, count, preview)
    }
}

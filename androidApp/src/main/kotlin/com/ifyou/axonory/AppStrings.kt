package com.ifyou.axonory

/** Localized strings used by Android controllers, file adapters, and writers outside Composable scopes. */
internal interface AppTextBundle {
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
    val vaultOpenFailed: String
    val vaultEnterFailed: String

    // FolderFiles & Vaults
    val folderBadName: String
    val folderAlreadyExists: String
    val folderNoVaultFound: String
    val folderCorruptedService: String
    val folderPickSubfolder: String
    val internalStoragePrefix: String
    fun vaultName(idPrefix: String): String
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

internal object EnglishAppStrings : AppTextBundle {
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
    override val vaultOpenFailed = "Could not open vault."
    override val vaultEnterFailed = "Vault not opened. Check folder access and free space."

    override val folderBadName = """Invalid folder name. Remove leading dot and characters / \ " * : < > ? |"""
    override val folderAlreadyExists = """An Axonory vault already exists here. Tap "Open existing" or choose another location."""
    override val folderNoVaultFound =
        """No Axonory vault found in this folder. To import notes from here, choose "Import folder copy". The folder was not modified."""
    override val folderCorruptedService =
        "Service folder .axonory is corrupted or was created by a different version. Your files were not modified and can still be read with any editor."
    override val folderPickSubfolder =
        """Cannot create a vault here: choose a subfolder of internal storage, such as "Documents"."""
    override val internalStoragePrefix = "Internal storage/"
    override fun vaultName(idPrefix: String) = "Vault · $idPrefix"
    override fun folderNameTaken(name: String) = """"$name" already exists here. Change the name or choose another location."""
    override fun folderNoAccess(path: String) = """No access to vault folder "$path". Tap "Open existing" and select it again."""
    override fun folderVaultInSubfolder(name: String) = """The vault is inside a subfolder. Select "$name" directly."""
    override fun vaultLossLinked(path: String, drafts: Int) =
        """This vault will be removed from the list. Files remain unchanged in "$path". To reconnect it, tap "Open existing" and select that folder.""" +
            if (drafts == 0) "" else " Unsaved drafts ($drafts) stay inside the app and reappear with it."
    override val vaultLossUnreadable = "Contents cannot be read, so it is unknown what will be erased. This cannot be undone."
    override fun vaultLossPrivate(notes: Int, drafts: Int, attachments: Int, trashed: Int) =
        "The following will be erased: $notes notes, $drafts unsaved drafts, $attachments attachments, $trashed trash entries. This cannot be undone. Folders you imported from or exported to will not be modified."
    override fun vaultWrongFolder(path: String) =
        """Folder "$path" now holds a different vault. Tap "Open existing" and select the right folder."""
    override fun vaultCopyAlreadyConnected(path: String) =
        "This is a copy of an already connected vault: $path. The copy was not opened or modified."
    override fun vaultExportRenamed(count: Int, preview: String, more: Boolean) =
        "System renamed entries: $count. $preview" + if (more) "; …" else ""
}

internal object RussianAppStrings : AppTextBundle {
    override val unconfirmed = "Изменение не подтверждено. Проверьте свойства и черновик."
    override val entryNotConfirmed = "Запись не подтверждена"
    override val doneUnread = "Готово. Не удалось обновить список; повторите чтение."
    override val fileChangedReopen = "Файл изменился. Откройте его заново."
    override val writeFailed = "Ошибка записи."
    override val couldNotCompleteAction = "Не удалось выполнить действие."
    override val emptyEntry = "Пусто"
    override val newNoteFileName = "Новая заметка.md"

    override val missProject = "Проект больше недоступен."
    override val missTask = "Задачи больше нет в этом проекте. Возможно, файл изменился вне приложения."
    override val missEntry = "Записи больше нет в Inbox. Проверьте файл."
    override val missChanged = "Карточка изменилась. Откройте её заново."
    override val missNote = "Не удалось открыть заметку. Проверьте её в списке."
    override fun missFile(path: String) = "Проверьте $path в разделе «Файлы»."

    override val attemptAskDelete = "Не удалось проверить последствия удаления."
    override val attemptDelete = "Удаление не подтверждено. Проверьте список и корзину."
    override val attemptReadTrash = "Не удалось прочитать корзину."
    override val attemptChangeTrash = "Действие не подтверждено. Откройте корзину заново."
    override val attemptOpenFolder = "Папка недоступна. Выберите её заново."
    override val attemptOpenNote = "Не удалось открыть заметку. Проверьте доступ, кодировку UTF-8 и черновик. Лимит имени — 120 байт."
    override val attemptOpenFile = "Не удалось открыть файл. Проверьте его в списке."
    override val attemptOpenCard = "Не удалось открыть карточку."
    override val attemptOpenProject = "Не удалось обновить проект. Проверьте файлы и повторите."
    override val attemptOpenLoose = "Не удалось прочитать список. Повторите."
    override val attemptReadLists = "Не удалось прочитать списки. Повторите."
    override val attemptAssign = "Смена проекта не подтверждена. Проверьте файл перед повтором."
    override val attemptCreate = "Создание не подтверждено. Проверьте список файлов перед повтором."
    override val attemptRename = "Переименование не подтверждено. Проверьте список файлов перед повтором."

    override val formNotCreated = "Создание не подтверждено. Проверьте имя, папку и список файлов перед повтором."
    override val formNameUnchangedExternal = "Имя не изменено: файл изменили вне приложения. Проверьте текст и повторите."
    override fun formAlreadyCreated(path: String) = "Файл уже создан · $path. Повторять не нужно — откройте его."
    override fun formChangePath(problemText: String) = "$problemText. Измените путь."
    override fun newNoteFileName(index: Int) = if (index == 1) newNoteFileName else "Новая заметка $index.md"
    override val couldNotReopenNote = "Не удалось переоткрыть заметку."
    override val vaultImportCanceled = "Импорт отменён. Выберите папку во внутренней памяти с файлами Markdown в UTF-8."
    override val vaultCopyNotCreated = "Копия не создана. Откройте рабочее хранилище и повторите."
    override val vaultExportNotStarted = "Экспорт не запущен. Откройте рабочее хранилище и повторите."
    override val vaultExportFailed = "Ошибка экспорта. Проверьте доступ и выберите пустую локальную папку."
    override val vaultExportComplete = "Экспорт завершён"
    override fun vaultExportWarnings(report: String) = "Экспорт завершён с предупреждениями или переименованиями. $report"
    override val vaultInspectFailed = "Не удалось проверить хранилище."
    override val vaultRemoveFailed = "Не удалось удалить хранилище. Повторите."
    override val vaultDeleted = "Хранилище удалено"
    override fun vaultDisconnected(path: String) = "Хранилище отключено. Файлы остались в «$path»."
    override fun vaultOpened(path: String) = "Хранилище открыто: $path."
    override val vaultLastOpenFailed = "Не удалось открыть последнее хранилище. Выберите другое."
    override val vaultOpenFailed = "Не удалось открыть хранилище."
    override val vaultEnterFailed = "Хранилище не открыто. Проверьте доступ к папке и свободное место."

    override val folderBadName = """Недопустимое имя папки. Уберите точку в начале и символы / \ " * : < > ? |"""
    override val folderAlreadyExists = "Здесь уже есть хранилище Axonory. Нажмите «Открыть существующее» или выберите другое место."
    override val folderNoVaultFound =
        "В этой папке нет хранилища Axonory. Для импорта выберите «Импортировать копию папки». Папка не изменена."
    override val folderCorruptedService =
        "Служебная папка .axonory повреждена или создана другой версией. Ваши файлы не изменены и читаются любым редактором."
    override val folderPickSubfolder =
        "Нельзя создать хранилище здесь: выберите подпапку во внутренней памяти, например «Документы»."
    override val internalStoragePrefix = "Внутренняя память/"
    override fun vaultName(idPrefix: String) = "Хранилище · $idPrefix"
    override fun folderNameTaken(name: String) = "«$name» уже существует здесь. Измените имя или выберите другое место."
    override fun folderNoAccess(path: String) = "Нет доступа к папке хранилища «$path». Нажмите «Открыть существующее» и выберите её снова."
    override fun folderVaultInSubfolder(name: String) = "Хранилище находится во вложенной папке. Выберите «$name» напрямую."
    override fun vaultLossLinked(path: String, drafts: Int) =
        "Хранилище исчезнет из списка. Файлы останутся без изменений в «$path». Чтобы подключить снова, нажмите «Открыть существующее» и выберите ту же папку." +
            if (drafts == 0) "" else " Несохранённые черновики ($drafts) останутся в приложении и появятся вместе с ним."
    override val vaultLossUnreadable = "Не удалось прочитать содержимое — неизвестно, что будет удалено. Действие необратимо."
    override fun vaultLossPrivate(notes: Int, drafts: Int, attachments: Int, trashed: Int) =
        "Будет удалено: заметок — $notes, несохранённых черновиков — $drafts, вложений — $attachments, записей в корзине — $trashed. Действие необратимо. Папки, из которых вы импортировали или экспортировали, не изменятся."
    override fun vaultWrongFolder(path: String) =
        "В папке «$path» теперь другое хранилище. Нажмите «Открыть существующее» и выберите нужную папку."
    override fun vaultCopyAlreadyConnected(path: String) =
        "Это копия уже подключённого хранилища: $path. Копия не открыта и не изменена."
    override fun vaultExportRenamed(count: Int, preview: String, more: Boolean) =
        "Система переименовала записи: $count. $preview" + if (more) "; …" else ""
}

/** Active localization bundle for non-Composable Android classes. Defaults to English. */
internal object AppStrings {
    @Volatile
    var current: AppTextBundle = EnglishAppStrings

    fun useLanguage(code: String) {
        current = if (code.startsWith("ru", ignoreCase = true)) RussianAppStrings else EnglishAppStrings
    }
}

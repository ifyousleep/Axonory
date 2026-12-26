package com.ifyou.axonory.files

import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.storage.VaultFolder
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.window.Browser
import com.ifyou.axonory.window.Unread
import com.ifyou.axonory.workflow.NoteStore
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID

/** A private vault has no location, its files are reachable only through the app. */
class WorkingBrowser(
    val vault: WorkingVault,
    val location: FolderLink? = null,
    override val label: String = location?.name ?: vault.identity.take(8),
) : Browser {
    val identity get() = vault.identity
    val store: NoteStore get() = vault.store
    override val key get() = identity
    override val notes: Notes get() = vault

    /** A private vault goes to a folder with its first copy or export, so its names are as strict. */
    override val portable get() = true
}

/** A refusal arrives as an exception, which the writer explains. */
fun VaultResult.checked() = apply { if (status != Status.OK) throw Unread(this) }

internal fun privateName(id: String, strings: AppStringResolver) = strings.vaultName(id.take(8))

private const val ERASED = ".deleted"

/** Private vaults by UUID. What an interrupted removal has left is finished on the way. */
internal fun privateVaults(roots: File): List<String> {
    val (erased, rest) = roots.listFiles().orEmpty().partition { it.name.endsWith(ERASED) }
    erased.forEach { it.deleteRecursively() }
    return rest.filter { Paths.validName(it.name) && it.resolve(VaultFolder.INDEX).isFile }.map { it.name }.sorted()
}

/** A vault disappears at once or not at all, never by halves. */
internal fun eraseVault(roots: File, id: String) {
    require(UUID.fromString(id).toString() == id && roots == roots.canonicalFile)
    val gone = roots.resolve(id + ERASED)
    Files.move(roots.resolve(id).toPath(), gone.toPath(), ATOMIC_MOVE)
    gone.deleteRecursively()
}

package com.ifyou.axonory.files

import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.vault.Status
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

private const val AUTHORITY = "com.android.externalstorage.documents"

/** The primary volume in a folder of the test. Somebody else may write to a file as soon as it is there. */
internal class DiskProvider : DocumentsProvider() {
    lateinit var base: File
    var created: (File) -> Unit = {}
    val deleted = mutableListOf<String>()

    private fun file(id: String) = base.resolve(id.removePrefix("primary:"))
    private fun cursor(ids: List<String>) = MatrixCursor(
        arrayOf(
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_SIZE,
        ),
    ).apply {
        for (id in ids) {
            val file = file(id)
            val mime = if (file.isDirectory) Document.MIME_TYPE_DIR else "text/markdown"
            addRow(arrayOf<Any>(file.name, id, mime, Document.FLAG_SUPPORTS_WRITE, file.lastModified(), file.length()))
        }
    }

    override fun onCreate() = true
    override fun queryRoots(projection: Array<out String>?): Cursor = error("not used")
    override fun queryDocument(documentId: String, projection: Array<out String>?) = cursor(listOf(documentId))
    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?) =
        cursor(file(parentDocumentId).list()!!.map { "$parentDocumentId/$it" })
    override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith("$parentDocumentId/")
    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode))

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val file = file(parentDocumentId).resolve(displayName)
        check(file.createNewFile())
        created(file)
        return "$parentDocumentId/$displayName"
    }

    override fun deleteDocument(documentId: String) {
        deleted += documentId
        check(file(documentId).delete())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SafTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var provider: DiskProvider
    private lateinit var saf: Saf

    @Before fun connect() {
        val info = ProviderInfo().apply {
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        }
        provider = Robolectric.buildContentProvider(DiskProvider::class.java).create(info).get()
        provider.base = folder.root
        folder.newFolder("Notes")
        saf = Saf(RuntimeEnvironment.getApplication().contentResolver, DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Notes"))
    }

    @Test fun newFileGetsItsText() {
        assertEquals("a.md", saf.create(saf.root, "a.md", "мысль".encodeToByteArray()).name)
        assertEquals("мысль", folder.root.resolve("Notes/a.md").readText())
    }

    @Test fun textFromOutsideInANewFileSurvivesTheRefusal() {
        provider.created = { it.writeText("чужой текст") }
        assertThrows(IllegalStateException::class.java) { saf.create(saf.root, "a.md", "мысль".encodeToByteArray()) }
        assertEquals("чужой текст", folder.root.resolve("Notes/a.md").readText())
        assertTrue(provider.deleted.isEmpty())
    }

    @Test fun discoveryUsesGrantedTreeAndSkipsInvalidBytes() {
        val drafts = folder.newFolder("drafts").canonicalFile
        val key = Folders(DiskDocs(folder.root), "tree", "Notes", drafts, TestAppStrings).create("Vault").link.key
        val root = folder.root.resolve(key)
        val bytes = "\uFEFFПривет\r\n".encodeToByteArray()
        root.resolve("ok.md").writeBytes(bytes)
        root.resolve("broken.md").writeBytes(byteArrayOf(-1))
        root.resolve("big.md").writeBytes(ByteArray(4194305))
        root.resolve("nested").mkdir()
        root.resolve("nested/extra.md").writeText("extra")
        assertTrue(saf.children("primary:$key").any { it.name == ".axonory" && it.directory })
        val other = folder.newFolder("other").canonicalFile
        val vault = Folders(saf, saf.tree.toString(), "primary:$key", other, TestAppStrings).open().vault
        val offer = vault.discover { true }!!
        assertEquals(1, offer.count)
        assertEquals(Status.OK, offer.accept().status)
        assertEquals("ok.md", vault.list("").items.single().name)
        assertArrayEquals(bytes, root.resolve("ok.md").readBytes())
        assertTrue(provider.deleted.isEmpty())
    }
}

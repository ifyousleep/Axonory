package com.ifyou.axonory.files

import android.net.Uri
import androidx.core.net.toUri

/** A hint for the system folder picker. The system ignores it when the directory does not exist. */
internal val DOCUMENTS_TREE_URI: Uri =
    "content://com.android.externalstorage.documents/document/primary%3ADocuments".toUri()

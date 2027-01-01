package com.ifyou.axonory.notes

enum class OmissionKind { NOTE, ATTACHMENT, PREVIOUS, TRASH }

/** Only archiveName identifies the omitted payload. Several rows and versions can share a display path. */
data class BackupOmission(val archiveName: String, val path: String, val kind: OmissionKind)

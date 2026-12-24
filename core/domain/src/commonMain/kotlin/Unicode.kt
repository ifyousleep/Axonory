package com.ifyou.axonory.vault

import kotlin.native.HiddenFromObjC

/** Canonical composition. Visually equal names may arrive decomposed from macOS. */
@HiddenFromObjC
expect fun nfc(text: String): String

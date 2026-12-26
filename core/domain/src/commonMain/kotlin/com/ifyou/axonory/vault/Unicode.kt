package com.ifyou.axonory.vault

import kotlin.native.HiddenFromObjC

/** Canonical composition. Visually equal names may arrive decomposed from macOS.
 * Latin and Cyrillic letters without combining marks are composed already, and the system need not be asked. */
@HiddenFromObjC
public fun nfc(text: String): String = if (text.all { it < '\u0300' || it in '\u0400'..'\u0482' }) text else composed(text)

internal expect fun composed(text: String): String

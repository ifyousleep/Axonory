package com.ifyou.axonory.vault

import platform.Foundation.NSString
import platform.Foundation.precomposedStringWithCanonicalMapping

@Suppress("CAST_NEVER_SUCCEEDS")
@kotlin.native.HiddenFromObjC
actual fun nfc(text: String): String = (text as NSString).precomposedStringWithCanonicalMapping

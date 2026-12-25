package com.ifyou.axonory.vault

import platform.Foundation.NSString
import platform.Foundation.precomposedStringWithCanonicalMapping

@Suppress("CAST_NEVER_SUCCEEDS")
internal actual fun composed(text: String): String = (text as NSString).precomposedStringWithCanonicalMapping

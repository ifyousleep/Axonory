package com.ifyou.axonory.vault

import java.text.Normalizer

internal actual fun composed(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)

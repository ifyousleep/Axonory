package com.ifyou.axonory.ui.vault

internal class VaultActions(val create: (copy: Boolean) -> Unit, val open: () -> Unit, val import: () -> Unit, val export: () -> Unit)

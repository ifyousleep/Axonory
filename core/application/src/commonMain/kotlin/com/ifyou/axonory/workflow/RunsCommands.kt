package com.ifyou.axonory.workflow

/** Reads or changes a vault past the window, so the lists on the screen and the open text would not know about it.
 * The modules of the core may do that. An app sends an intent to a shared store. */
@RequiresOptIn("Send an intent to a store of :core:presentation instead.", RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class RunsCommands

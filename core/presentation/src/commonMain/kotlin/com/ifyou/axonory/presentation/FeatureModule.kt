package com.ifyou.axonory.presentation

/** The part of the window that a feature in a module of its own is built on. An app sends an intent to the store of that feature. */
@RequiresOptIn("Only the feature modules build stores. Send an intent to one instead.", RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.CONSTRUCTOR)
annotation class FeatureModule

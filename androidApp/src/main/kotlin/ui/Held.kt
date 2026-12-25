package com.ifyou.axonory.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.presentation.Feature

/** A shared store for the screens: they read the state and send intents. */
internal class Held<Intent : Any, State : Any, Label : Any>(private val feature: Feature<Intent, State, Label>, label: (Label) -> Unit) {
    var state by mutableStateOf(feature.state)
        private set
    private val watch = feature.watch({ state = it }, label)

    fun send(intent: Intent) = feature.accept(intent)
    fun close() {
        watch.stop()
        feature.close()
    }
}

/** A text of a shared store in its field. The store knows neither the cursor nor the selection. */
internal class Field {
    private var last by mutableStateOf(TextFieldValue())
    fun of(text: String) = last.takeIf { it.text == text } ?: TextFieldValue(text)
    fun put(value: TextFieldValue) {
        last = value
    }
}

package com.ifyou.axonory.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.Queue
import com.ifyou.axonory.presentation.Then

/** A shared store for the screens: they read the state and send intents. */
internal class Held<Intent : Any, State : Any, Label : Any>(private val feature: Feature<Intent, State, Label>, label: (Label) -> Unit) {
    var state by mutableStateOf(feature.state)
        private set
    init { feature.watch({ state = it }, label) }

    fun send(intent: Intent) = feature.accept(intent)
}

/** The writer as the shared stores see it. */
internal class WriterQueue(private val writer: Writer) : Queue {
    override val busy get() = writer.busy
    override fun step(attempt: Attempt, work: () -> Then?, failed: () -> Unit) =
        writer.perform(attempt.text, { checkNotNull(work()) }, failed) { it.show() }
}

private val Attempt.text get() = when (this) {
    Attempt.ASK_DELETE -> "Не удалось проверить, что затронет удаление."
    Attempt.DELETE -> "Удаление не подтверждено. Проверьте список и корзину."
    Attempt.READ_TRASH -> "Корзина не прочитана."
    Attempt.CHANGE_TRASH -> "Действие не подтверждено. Откройте корзину заново."
}

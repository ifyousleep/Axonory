package com.ifyou.axonory.drafts

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Seen
import com.ifyou.axonory.window.VaultSteps
import com.ifyou.axonory.window.WindowLabel
import com.ifyou.axonory.window.WindowSteps
import com.ifyou.axonory.window.WindowStore
import com.ifyou.axonory.window.home

/** The question before unsaved text is given up. */
data class DraftState(val discarding: KnowledgeNote? = null)

sealed interface DraftIntent {
    /** Saves the text that waits behind a card, as its editor would. */
    class Save(val note: KnowledgeNote) : DraftIntent
    class Ask(val note: KnowledgeNote) : DraftIntent

    /** Gives up the text of the open question. Without the question nothing is lost. */
    data object Discard : DraftIntent
    data object Keep : DraftIntent
}

sealed interface DraftLabel {
    /** What the step came to. A conflict has already opened the text with its choices. */
    class Settled(val outcome: Outcome) : DraftLabel
}

/** Unsaved text of a note that is not open in the editor. The rules of saving are those of the editor. */
class DraftStore(window: WindowStore) :
    Feature<DraftIntent, DraftState, DraftLabel>(
        store(
            "Drafts",
            DraftState(),
            { DraftSteps(window.steps) },
        ) { question: DraftQuestion ->
            DraftState(question.note)
        },
    )

private class DraftQuestion(val note: KnowledgeNote? = null)

private class DraftSteps(window: WindowSteps) : VaultSteps<DraftIntent, DraftState, DraftQuestion, DraftLabel>(window) {
    override fun forget() = dispatch(DraftQuestion())

    override fun executeIntent(intent: DraftIntent) = when (intent) {
        is DraftIntent.Save -> settle(intent.note) { it.save(it.initial) }

        is DraftIntent.Ask -> if (window.desk.busy) Unit else dispatch(DraftQuestion(intent.note))

        DraftIntent.Discard -> state.discarding?.let { note ->
            dispatch(DraftQuestion())
            settle(note) { it.discard() }
        } ?: Unit

        DraftIntent.Keep -> dispatch(DraftQuestion())
    }

    private fun settle(note: KnowledgeNote, work: (Document) -> Outcome) {
        val services = window.services ?: return
        val place = window.now.place ?: return
        val reader = window.reader() ?: return
        // The editor has choices of its own for the open text, which may be newer than its draft.
        if (window.desk.busy || window.desk.document != null) return
        val id = note.version.noteId
        window.see(Seen.Blamed(null))
        window.quiet()
        window.desk.run(Attempt.CHANGE, {
            val document = reader.page(note.path).document
            check(document.version?.noteId == id)
            val outcome = work(document)
            // The step is over by now. Trouble with the lists must not look like its failure.
            val lists = checkNotNull(reader.glance(place.project))
            val next = after(place, id, outcome, lists.board?.note(id))
            val result = if (next.project == place.project) lists else checkNotNull(reader.glance(next.project))
            Triple(outcome, result, reader.again(result, next))
        }) { (outcome, result, screen) ->
            if (window.services !== services) return@run
            if (screen != null) {
                window.show(screen)
            } else {
                window.see(Seen.Accepted(result))
                window.tell(WindowLabel.Unread)
            }
            publish(DraftLabel.Settled(outcome))
        }
    }

    /** The saved text may have put its card into another list, and a conflict is settled next to the text. */
    private fun after(place: Place, id: String, outcome: Outcome, fresh: KnowledgeNote?): Place = when {
        place.pick != Pick.Card(id) -> place
        outcome.document.conflict -> place.copy(source = true)
        else -> fresh?.let(::home)?.takeIf { it != place.route }?.let { place.copy(route = it) } ?: place
    }
}

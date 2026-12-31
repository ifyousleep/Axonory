package com.ifyou.axonory.window

import com.ifyou.axonory.notes.Discoverable
import com.ifyou.axonory.notes.NewFiles
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.safely
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.views.BoardResult
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Identity binds a click to the exact offer shown, even if a later check finds the same count. */
class FileOffer internal constructor(val count: Int)

/** Edits from outside. Every step of the user goes first, then the reading goes on from where it was. */
internal class Checks(private val window: WindowSteps) {
    /** What was opened, until its notes are counted. */
    var greeting: String? = null

    /** The last check has found something that the window does not show yet. */
    @Volatile private var owed = false
    private var searchIndexed = false
    private var offered: NewFiles? = null
    private var discover = true
    private var took = Duration.ZERO
    private var ended = TimeSource.Monotonic.markNow()

    /** Another vault has notes of its own. */
    fun forget() {
        window.desk.whenIdle(null)
        offered = null
        discover = true
        greeting = null
        owed = false
        searchIndexed = false
        took = Duration.ZERO
    }

    fun stop() {
        window.desk.whenIdle(null)
        window.see(Seen.Progress(window.now.reading?.copy(stopped = true)))
    }

    fun resume() {
        window.see(Seen.Progress(window.now.reading?.copy(stopped = false)))
        look()
    }

    /** A check of a large vault is not repeated with every step between the lists, unless the user may have been elsewhere. */
    fun look(returned: Boolean = false) {
        if (window.scenarios == null || window.now.reading?.stopped == true) return
        val fresh = window.now.reading == null && took > LONG && ended.elapsedNow() < PAUSE
        if (returned) discover = true
        if (!discover && !returned && fresh) return
        window.desk.whenIdle(Check())
    }

    fun decide(intent: WindowIntent.DecideFiles) {
        if (intent.offer !== window.now.offer || window.desk.busy) return
        val files = offered ?: return
        offered = null
        window.see(Seen.Offered(null))
        if (!intent.add) return
        val services = window.services ?: return
        val scenarios = services.scenarios ?: return
        val project = window.now.place?.project ?: window.now.scope
        val place = window.now.place?.takeIf { window.desk.document != null }
        val reader = window.reader()
        window.desk.run(Attempt.CHANGE, {
            val result = files.accept()
            if (result.status != Status.OK) throw Unread(result)
            val board = scenarios.glance(project)
            val listed = place?.let { runCatching { reader?.listed(it) }.getOrNull() }
            Triple(board, result.skipped.isNotEmpty(), listed)
        }, { look(true) }) { (board, skipped, listed) ->
            if (window.services === services) {
                if (window.now.place == place) listed?.let(window::see)
                adopt(board)
                searchIndexed = false
                if (skipped || board.pending) {
                    look(true)
                } else if (!discover) {
                    window.desk.whenIdle(IndexSearch())
                }
            }
        }
    }

    private inner class Check : Idle {
        private var survey = false
        private var services: Services? = null
        private var project: String? = null

        override fun prepare() {
            // Any other project would need a step, and a step comes first.
            survey = discover
            services = window.services
            project = window.now.place?.project ?: window.now.scope
        }

        override fun read(go: Go): Then? {
            val services = services
            val scenarios = services?.scenarios ?: return null
            val begun = TimeSource.Monotonic.markNow()
            val found = try {
                scenarios.check(project) { done, total ->
                    window.desk.post {
                        if (window.services === services &&
                            window.now.reading?.stopped == false
                        ) {
                            window.see(Seen.Progress(Reading(done, total)))
                        }
                    }
                    go.on()
                } ?: if (owed) scenarios.glance(project) else null
            } catch (_: Exception) {
                // Otherwise the window would wait for this reading for ever.
                BoardResult(null, BoardReply.UNREAD, Status.FAILED)
            }
            if (found?.pending == true) return null
            owed = found != null
            val source = services.vault.notes as? Discoverable
            val offer = if (survey) source?.discover(go::on) else null
            if (survey && !go.on()) return null
            val spent = begun.elapsedNow()
            return Then(null) {
                if (window.services !== services) return@Then
                if (survey) {
                    discover = false
                    offered = offer
                    window.see(Seen.Offered(offer?.let { FileOffer(it.count) }))
                }
                took = spent
                ended = TimeSource.Monotonic.markNow()
                owed = false
                window.see(Seen.Progress(null))
                if (found != null) adopt(found)
                if (!searchIndexed && (found == null || found.board != null)) {
                    window.desk.whenIdle(IndexSearch())
                }
            }
        }
    }

    private inner class IndexSearch : Idle {
        private var services: Services? = null

        override fun prepare() {
            services = window.services
        }

        override fun read(go: Go): Then? {
            val active = services
            val scenarios = active?.scenarios ?: return Then(null) { searchIndexed = true }
            var preempted = false
            val finished = runCatching {
                scenarios.indexSearch { _, _ -> go.on().also { if (!it) preempted = true } }
            }.getOrDefault(false)
            if (preempted) return null
            return Then(null) {
                if (window.services !== active) return@Then
                if (finished) {
                    searchIndexed = true
                    window.notifyIndexed()
                }
            }
        }
    }

    /** The files behind the lists have changed while nobody was waiting. An open text is left alone. */
    private fun adopt(result: BoardResult) {
        window.see(Seen.Accepted(result))
        window.tell(WindowLabel.Read(result, window.desk.document != null))
        val board = result.board
        val greeting = greeting
        this.greeting = null
        if (greeting != null && board != null) window.tell(WindowLabel.Greeted(greeting, board))
        val reader = window.reader() ?: return
        val place = window.now.place ?: return
        if (window.desk.document != null) {
            val cached = window.now.folders
            if (cached.isNotEmpty() && board != null) {
                val services = window.services
                window.desk.aside(
                    safely({
                        val retained = reader.retained(cached, board)
                        if (retained.size == cached.size) null else reader.listed(place, retained)
                    }) { listed ->
                        // A newer reading or navigation wins; never replace the editor or another vault's previews.
                        if (listed != null && window.services === services && window.now.place == place &&
                            window.now.folders === cached && !window.desk.busy
                        ) {
                            window.see(listed)
                        }
                    },
                )
            }
            window.see(Seen.Settled(open = true))
            // Its links may lead elsewhere by now.
            return window.page.again()
        }
        // The card and the folder of the window may have changed, too. The user may be typing in a form, so this is not a step
        // that everybody waits for. A step that has begun meanwhile reads for itself.
        val services = window.services
        window.desk.aside(
            safely({ reader.read(place, Look.GLANCE, lenient = true) }) {
                val now = window.now
                val stale = window.services !== services || now.place != place
                if (stale || window.desk.busy || window.desk.document != null) return@safely
                val words = window.desk.message
                window.show(it, again = false, origin = now.origin, revealed = now.revealed)
                if (words.isNotEmpty()) window.desk.message = words
            },
        )
    }

    private companion object {
        val LONG = 500.milliseconds
        val PAUSE = 30.seconds
    }
}

package com.ifyou.axonory.window

import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.views.BoardController
import kotlin.concurrent.Volatile

/** What reads and changes the open vault. Scenarios are missing for the demo. */
internal class Services(val vault: Browser, val scenarios: BoardController?, @Volatile var thoughtDraft: String? = null)

/** The way into a vault and out of it. */
internal class Entrance(private val window: WindowSteps, private val checks: Checks) {
    fun enter(door: Door) {
        val columns = window.now.columns
        val pages = window.now.pages
        val leaving = Leaving(window)
        window.desk.run(Attempt.ENTER, {
            // A copy of the vault should have the text, too.
            leaving.save()
            door.open().arrival?.let {
                val scenarios = it.store?.let(::BoardController)
                val services = Services(it.vault, scenarios, scenarios?.thoughtDraft()?.text)
                Triple(
                    it,
                    services,
                    Reader(
                        it.vault.notes,
                        services.scenarios,
                        columns,
                        pages = pages,
                    ).read(it.place, Look.GLANCE, lenient = true, whole = it.whole),
                )
            }
        }, {
            leaving.stay()
            window.stayed()
            door.failed()
        }) { found ->
            if (found == null) {
                leaving.stay()
                window.stayed()
                return@run door.entered(null, null)
            }
            val (arrival, services, screen) = found
            door.leaving()
            val previous = window.services
            window.services = services
            window.part(previous)
            window.see(
                Seen.Entered(
                    arrival.vault.run {
                        Opened(key, label, portable, services.scenarios != null)
                    },
                    arrival.others,
                    arrival.atNotes,
                ),
            )
            window.show(screen, kept = true)
            if (window.now.reading != null) checks.greeting = arrival.greeting
            door.entered(arrival, screen.result)
        }
    }

    fun leave() {
        val previous = window.services
        window.services = null
        window.part(previous)
        window.desk.show(null, false)
        window.see(Seen.Left)
    }
}

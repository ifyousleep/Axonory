package com.ifyou.axonory.window

import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.views.BoardController

/** What reads and changes the open vault. Scenarios are missing for the demo. */
internal class Services(val vault: Browser, val scenarios: BoardController?)

/** The way into a vault and out of it. */
internal class Entrance(private val window: WindowSteps, private val checks: Checks) {
    fun enter(door: Door) {
        val columns = window.now.columns
        window.desk.run(Attempt.ENTER, {
            door.open().arrival?.let {
                val services = Services(it.vault, it.store?.let(::BoardController))
                Triple(
                    it,
                    services,
                    Reader(it.vault.notes, services.scenarios, columns).read(it.place, Look.GLANCE, lenient = true, whole = it.whole),
                )
            }
        }, door::failed) { found ->
            if (found == null) return@run door.entered(null, null)
            val (arrival, services, screen) = found
            door.leaving()
            window.part()
            window.services = services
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
        window.part()
        window.desk.show(null, false)
        window.services = null
        window.see(Seen.Left)
    }
}

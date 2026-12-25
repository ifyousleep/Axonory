package com.ifyou.axonory.window

import com.ifyou.axonory.presentation.*

/** The way into a vault and out of it. */
internal class Entrance(private val window: WindowSteps, private val checks: Checks) {
    fun enter(door: Door) {
        val columns = window.now.columns
        window.desk.run(Attempt.ENTER, {
            door.open().arrival?.let { it to Reader(it.vault.notes, it.board, columns).read(it.place, Look.GLANCE, lenient = true, whole = it.whole) }
        }, door::failed) { found ->
            if (found == null) return@run door.entered(null, null)
            val (arrival, screen) = found
            door.leaving()
            checks.forget()
            window.see(Seen.Entered(arrival))
            window.show(screen, kept = true)
            if (window.now.reading != null) checks.greeting = arrival.greeting
            door.entered(arrival, screen.result)
        }
    }

    fun leave() {
        checks.forget()
        window.desk.show(null, false)
        window.see(Seen.Left)
    }
}
